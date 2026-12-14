/*
 * Copyright 2025 Adobe. All rights reserved.
 * This file is licensed to you under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License. You may obtain a copy
 * of the License at http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under
 * the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR REPRESENTATIONS
 * OF ANY KIND, either express or implied. See the License for the specific language
 * governing permissions and limitations under the License.
 */

package com.adobe.marketing.mobile.concierge.network

import com.adobe.marketing.mobile.concierge.ConciergeAuthTokenHolder
import com.adobe.marketing.mobile.concierge.ConciergeConstants
import com.adobe.marketing.mobile.concierge.ConciergeSessionManager
import com.adobe.marketing.mobile.concierge.ConciergeState
import com.adobe.marketing.mobile.concierge.ConciergeStateRepository
import com.adobe.marketing.mobile.concierge.ConciergeXdmValue
import com.adobe.marketing.mobile.concierge.ui.state.Feedback
import com.adobe.marketing.mobile.concierge.ui.state.FeedbackType
import com.adobe.marketing.mobile.services.HttpConnecting
import com.adobe.marketing.mobile.services.HttpMethod
import com.adobe.marketing.mobile.services.Log
import com.adobe.marketing.mobile.services.NetworkCallback
import com.adobe.marketing.mobile.services.NetworkRequest
import com.adobe.marketing.mobile.services.ServiceProvider
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.SimpleTimeZone
import java.util.TimeZone
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import org.json.JSONArray

/**
 * Seam for supplying conversation responses to [ConciergeChatViewModel]. Production uses
 * [ConciergeConversationServiceClient]; a debug-only fake implements this to feed canned responses
 * through the real ViewModel/render pipeline without a backend.
 */
internal interface ConversationService {
    fun chat(
        message: String,
        xdmFields: Map<String, Any> = emptyMap(),
        sessionId: String? = null
    ): Flow<ParsedConversationMessage>
    fun sendDataHandoff(
        routingHint: String,
        xdmFields: Map<String, Any>,
        sessionId: String? = null
    ): Flow<ParsedConversationMessage>
    suspend fun sendFeedback(feedback: Feedback): Boolean
    // Keep existing fake implementations compatible; production enforces the submission boundary.
    suspend fun sendFeedback(feedback: Feedback, generation: Long): Boolean = sendFeedback(feedback)

    /**
     * Requests voice session credentials. Emits at most one [VoiceSessionBootstrap] and completes
     * when the stream closes; completing without an emission means the bootstrap failed. Services
     * without voice support complete immediately.
     *
     * The app's auth token is resolved and sent where a chat turn sends it. The service doesn't pass
     * it to the agent during voice yet.
     *
     * [xdmFields] is the held XDM context snapshot. The service keeps the bootstrap's `xdm` for the
     * voice session and sends it with every voice turn, so later context updates don't reach a
     * running voice session. Pass [sessionId] from the same resolution as the snapshot.
     */
    fun bootstrapVoiceSession(
        xdmFields: Map<String, Any> = emptyMap(),
        sessionId: String? = null
    ): Flow<VoiceSessionBootstrap> = emptyFlow()
    fun cleanup()
}

/**
 * A conversation flow that can notify its collector immediately before the network request starts.
 *
 * Data handoffs use this boundary to start their first-response timeout after request preparation
 * (including auth-token resolution), rather than charging that preparation time to the service.
 */
internal interface RequestStartedFlow<T> : Flow<T> {
    fun onRequestStarted(callback: () -> Unit): Flow<T>
}

private class DefaultRequestStartedFlow<T>(
    private val flowFactory: (() -> Unit) -> Flow<T>
) : RequestStartedFlow<T>, Flow<T> by flowFactory({}) {
    override fun onRequestStarted(callback: () -> Unit): Flow<T> = flowFactory(callback)
}

internal data class XdmTime(val timestamp: String, val localTime: String, val localTimezoneOffset: Int)

internal fun createXdmTime(now: Date, timeZone: TimeZone): XdmTime {
    val offsetMinutes = timeZone.getOffset(now.time) / 60000
    val localTime = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US).apply {
        this.timeZone = SimpleTimeZone(offsetMinutes * 60000, "")
    }.format(now)
    val offsetHours = kotlin.math.abs(offsetMinutes) / 60
    val offsetRemainderMinutes = kotlin.math.abs(offsetMinutes) % 60
    val offsetSign = if (offsetMinutes >= 0) "+" else "-"
    return XdmTime(
        timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            this.timeZone = TimeZone.getTimeZone("UTC")
        }.format(now),
        localTime = "$localTime$offsetSign${"%02d:%02d".format(Locale.US, offsetHours, offsetRemainderMinutes)}",
        localTimezoneOffset = -offsetMinutes
    )
}

internal class ConciergeConversationServiceClient(
    private val stateRepository: ConciergeStateRepository = ConciergeStateRepository.instance,
    private val sessionManager: ConciergeSessionManager = ConciergeSessionManager.instance,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val feedbackDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val dateProvider: () -> Date = ::Date,
    private val timeZoneProvider: () -> TimeZone = { TimeZone.getDefault() }
) : ConversationService {

    companion object {
        private const val TAG = "ConciergeConversationServiceClient"

        private const val DEFAULT_CONNECT_TIMEOUT = 30

        // Inactivity budget between streamed reads. Kept below the data-handoff turn ceiling
        // (ConciergeConstants.DataHandoff.DELIVERY_TIMEOUT_MS) so a stalled socket surfaces as a
        // read failure rather than being masked by the turn cap, and aligned with the iOS SDK.
        private const val DEFAULT_READ_TIMEOUT = 15
    }
    
    /**
     * Builds the conversations endpoint, with the region segment when one is configured. Chat
     * turns and voice bootstraps share it.
     */
    private fun endpoint(state: ConciergeState, sessionId: String): String {
        val servicePath = "/brand-concierge" + state.conciergeRegion?.let { "/$it" }.orEmpty()
        return "https://${state.conciergeServer}$servicePath/conversations" +
                "?configId=${state.conciergeConfigId}" +
                "&sessionId=$sessionId" +
                "&requestId=${UUID.randomUUID()}"
    }


    /**
     * Initiates a chat conversation and returns a cold Flow of parsed conversation messages.
     *
     * Behavior:
     * - Establishes an HTTP SSE connection and consumes events on Dispatchers.IO
     * - Uses [SSEParser] to parse the raw SSE stream into [StreamingEvent]s
     * - Converts DataReceived/EventReceived to [ParsedConversationMessage] and emits them downstream
     * - On HTTP errors or stream errors, throws an exception to the collector
     *
     * The lifecycle events (Started/Closed) are handled internally and are not emitted as messages.
     */
    override fun chat(
        message: String,
        xdmFields: Map<String, Any>,
        sessionId: String?
    ): Flow<ParsedConversationMessage> =
        conversation(message, xdmFields, sessionId ?: sessionManager.getSessionId())

    override fun sendDataHandoff(
        routingHint: String,
        xdmFields: Map<String, Any>,
        sessionId: String?
    ): Flow<ParsedConversationMessage> =
        conversation(routingHint, xdmFields, sessionId ?: sessionManager.getSessionId())

    private fun conversation(
        message: String,
        xdmFields: Map<String, Any>,
        sessionId: String
    ): Flow<ParsedConversationMessage> {
        val generation = stateRepository.state.value.resetGeneration
        return DefaultRequestStartedFlow { onRequestStarted ->
            flow {
                var eventOrDataReceived = false
                streamConversationEvents(
                    generation,
                    onRequestStarted,
                    prepareRequest = { state ->
                        createConversationServiceRequest(
                            endpoint(state, sessionId),
                            createRequestBody(message, state, xdmFields)
                        )
                    }
                ) { event ->
                    when (event) {
                        is StreamingEvent.EventReceived -> {
                            val parsed = ConversationResponseParser.parseConversationData(event.data)
                            eventOrDataReceived = true
                            parsed.forEach { emit(it) }
                        }

                        is StreamingEvent.DataReceived -> {
                            val parsed = ConversationResponseParser.parseConversationData(event.data)
                            eventOrDataReceived = true
                            parsed.forEach { emit(it) }
                        }

                        is StreamingEvent.Closed -> {
                            // Emit a final completion when the stream closes without data.
                            if (!eventOrDataReceived) {
                                emit(ParsedConversationMessage("", ConversationState.COMPLETED))
                            }
                        }

                        is StreamingEvent.Retry -> {
                            // TODO: Implement retry logic if needed
                        }

                        else -> {
                            // Started is informational; processResponse rethrows Error.
                        }
                    }
                }
            }.flowOn(Dispatchers.IO)
        }
    }

    /**
     * Sends a `voice: {"action": "start"}` conversation event to the conversations endpoint (with the
     * region, like a chat turn) and emits the first
     * `livekit_session` credentials it streams back, at most once. The flow completes when the
     * stream closes, so a stream that closes without credentials completes without an emission.
     */
    override fun bootstrapVoiceSession(
        xdmFields: Map<String, Any>,
        sessionId: String?
    ): Flow<VoiceSessionBootstrap> {
        val resolvedSessionId = sessionId ?: sessionManager.getSessionId()
        val generation = stateRepository.state.value.resetGeneration
        return flow {
            var bootstrapped = false
            streamConversationEvents(
                generation,
                onRequestStarted = {},
                // The response carries the LiveKit URL and token.
                logPayload = false,
                prepareRequest = { state ->
                    createConversationServiceRequest(
                        endpoint(state, resolvedSessionId),
                        createVoiceBootstrapRequestBody(state, xdmFields)
                    )
                }
            ) { event ->
                if (bootstrapped) return@streamConversationEvents
                val data = when (event) {
                    is StreamingEvent.DataReceived -> event.data
                    is StreamingEvent.EventReceived -> event.data
                    else -> return@streamConversationEvents
                }
                ConversationResponseParser.parseVoiceBootstrap(data)?.let {
                    bootstrapped = true
                    emit(it)
                }
            }
        }.flowOn(Dispatchers.IO)
    }

    /**
     * Prepares and sends one streaming conversation request bound to [generation], delivering each
     * [StreamingEvent] to [onEvent]. Cancellation closes the connection proactively. With
     * [logPayload] false, the response's content stays out of the debug log.
     */
    private suspend fun streamConversationEvents(
        generation: Long,
        onRequestStarted: () -> Unit,
        logPayload: Boolean = true,
        prepareRequest: suspend (ConciergeState) -> NetworkRequest,
        onEvent: suspend (StreamingEvent) -> Unit
    ) {
        val state = stateRepository.withConversation(generation) { stateRepository.state.value }
        val request = prepareRequest(state)

        stateRepository.withConversation(generation) { sessionManager.refreshSessionActivity() }
        onRequestStarted()
        val connection = connect(request, generation)

        coroutineScope {
            val cancellationCloser = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    connection.close()
                }
            }
            try {
                processResponse(connection, logPayload).collect { event ->
                    stateRepository.withConversation(generation) { }
                    onEvent(event)
                }
            } finally {
                cancellationCloser.cancel()
                connection.close()
            }
        }
    }

    /**
     * Resolves the app-supplied auth token and renders it as the `data` field of the enclosing
     * object, or null when no token is available so the `data` key can be omitted from the
     * payload entirely rather than sent as null or empty.
     */
    private suspend fun authDataPart(): String? {
        val token = runInterruptible { ConciergeAuthTokenHolder.resolveToken() } ?: return null
        return """"data": {"type": "auth", "payload": {"token": "${token.escapedForJson()}"}}"""
    }

    /**
     * Escapes a value so it can be embedded in a JSON string literal.
     */
    private fun String.escapedForJson(): String = buildString(length) {
        for (c in this@escapedForJson) {
            when {
                c == '\\' -> append("\\\\")
                c == '"' -> append("\\\"")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c.code < 0x20 -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
        }
    }

    /**
     * Serializes the identityMap verbatim for the request body's `xdm.identityMap`, so every
     * namespace (not just ECID) is forwarded. [JSONObject] escapes keys and values, keeping
     * customer-supplied ids injection-safe. Returns an empty object when the map is unavailable.
     */
    private fun identityMapJson(state: ConciergeState): String {
        // JSONObject.toString() returns null (rather than throwing) if the map can't be
        // serialized; fall back to an empty object in that case.
        val json: String? = JSONObject(state.identityMap.orEmpty()).toString()
        return json ?: "{}"
    }

    /**
     * Creates the JSON request body for the conversation request.
     */
    private suspend fun createRequestBody(
        message: String,
        state: ConciergeState,
        xdmFields: Map<String, Any>
    ): String {
        // Validate before resolving the auth token so a misconfigured turn never asks the app for one.
        requireSurfaces(state)
        return createConversationEventBody(
            state,
            listOfNotNull(""""message": "${message.escapedForJson()}"""", authDataPart()),
            xdmFields
        )
    }

    /**
     * Creates the JSON request body for a voice-bootstrap request. Same envelope as a chat turn
     * (surfaces, identityMap, consent, and the auth token in `data`), but `conversation` carries the
     * `voice: {"action": "start"}` marker instead of a message. The service rejects `voice` together
     * with `message`. The held XDM context in [xdmFields] goes into `xdm` as in a chat turn.
     */
    private suspend fun createVoiceBootstrapRequestBody(state: ConciergeState, xdmFields: Map<String, Any>): String {
        // Validate before resolving the auth token, as for a chat turn.
        requireSurfaces(state)
        return createConversationEventBody(
            state,
            listOfNotNull(""""voice": {"action": "${ConciergeConstants.VoiceBootstrap.ACTION_START}"}""", authDataPart()),
            xdmFields
        )
    }

    /**
     * Wraps the given `conversation` fields (after `surfaces`) in the single-event envelope shared
     * by chat-turn and voice-bootstrap requests.
     */
    private fun createConversationEventBody(
        state: ConciergeState,
        conversationParts: List<String>,
        xdmFields: Map<String, Any>
    ): String {
        val surfaces = requireSurfaces(state)
        val conversationFields = (
            listOf(""""surfaces": ${surfaces.joinToString(",", "[", "]") { "\"${it.escapedForJson()}\"" }}""") +
                conversationParts
            ).joinToString(",")
        return """
        {
            "events": [
                {
                    "meta": {
                         "consent": {
                            "state": "${state.consent?.escapedForJson() ?: "null"}"
                        }
                    },
                    "query": {
                        "conversation": {
                            $conversationFields
                        }
                    },
                    "xdm": ${createXdmObject(state, xdmFields)}
                }
            ]
        }
    """.trimIndent()
    }

    private fun requireSurfaces(state: ConciergeState): List<String> = state.surfaces.also { surfaces ->
        check(surfaces.any { it.isNotBlank() }) {
            "Unable to create Concierge request payload. No surfaces were provided."
        }
    }

    private fun createXdmObject(state: ConciergeState, xdmFields: Map<String, Any>): JSONObject {
        val time = currentXdmTime()
        val xdm = JSONObject().apply {
            xdmFields.forEach { (key, value) ->
                require(key !in ConciergeConstants.DataHandoff.RESERVED_XDM_KEYS) {
                    "XDM fields must not overwrite reserved key '$key'."
                }
                ConciergeXdmValue.validateField(key, value, allowNull = false)
                put(key, value.toJsonValue())
            }
        }
        val placeContext = (xdm.opt("placeContext") as? JSONObject) ?: JSONObject()
        placeContext
            .put("localTimezoneOffset", time.localTimezoneOffset)
            .put("localTime", time.localTime)
        return xdm
            .put("identityMap", JSONObject(identityMapJson(state)))
            .put("timestamp", time.timestamp)
            .put("placeContext", placeContext)
    }

    private fun currentXdmTime(): XdmTime = createXdmTime(dateProvider(), timeZoneProvider())

    private fun Any.toJsonValue(): Any = when (this) {
        is Map<*, *> -> JSONObject().apply {
            forEach { (key, value) ->
                put(
                    key as? String ?: throw IllegalArgumentException("XDM object keys must be strings"),
                    value?.toJsonValue() ?: JSONObject.NULL
                )
            }
        }

        is List<*> -> JSONArray().apply {
            forEach { value ->
                put(value?.toJsonValue() ?: JSONObject.NULL)
            }
        }

        else -> this
    }

    /**
     * Establishes the network connection asynchronously and resumes with the connection.
     *
     * @param request NetworkRequest to use for establishing the SSE connection
     * @throws IOException when connection could not be established
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun connect(request: NetworkRequest, generation: Long? = null): HttpConnecting =
        suspendCancellableCoroutine { continuation ->
            val callback = object : NetworkCallback {
                override fun call(connection: HttpConnecting?) {
                    when {
                        connection == null -> continuation.resumeWithException(
                            IOException("Failed to establish connection")
                        )

                        continuation.isActive -> continuation.resume(connection) { connection.close() }
                        else -> connection.close()
                    }
                }
            }

            if (generation != null) {
                stateRepository.withConversation(generation) {
                    ServiceProvider.getInstance().networkService.connectAsync(request, callback)
                }
            } else {
                ServiceProvider.getInstance().networkService.connectAsync(request, callback)
            }

            continuation.invokeOnCancellation {
                Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "Connection cancelled")
            }
        }

    /**
     * Creates a POST [NetworkRequest] configured for Server-Sent Events (SSE).
     *
     * @param url endpoint URL
     * @param body JSON request body
     * @param additionalHeaders optional additional headers
     * @param connectTimeout connection timeout in seconds
     * @param readTimeout read timeout in seconds
     */
    private fun createConversationServiceRequest(
        url: String,
        body: String,
        additionalHeaders: Map<String, String> = emptyMap(),
        connectTimeout: Int = DEFAULT_CONNECT_TIMEOUT,
        readTimeout: Int = DEFAULT_READ_TIMEOUT
    ): NetworkRequest {
        val headers = mapOf(
            "Accept" to "text/event-stream",
            "Cache-Control" to "no-cache",
            "Content-Type" to "application/json",
        ) + additionalHeaders


        return NetworkRequest(
            url,
            HttpMethod.POST,
            body.toByteArray(StandardCharsets.UTF_8),
            headers,
            connectTimeout,
            readTimeout
        )
    }


    /**
     * Consumes the HTTP response stream and returns a Flow of [StreamingEvent].
     *
     * Behavior:
     * - Validates HTTP status; on non-2xx throws an [IOException]
     * - Delegates parsing to [SSEParser.process], which emits Started, data events, and Closed;
     *   [logPayload] is passed to the parser
     * - Re-throws on [StreamingEvent.Error]
     * - Always closes the underlying [HttpConnecting]
     */
    private fun processResponse(
        connection: HttpConnecting,
        logPayload: Boolean
    ): Flow<StreamingEvent> = flow {
        try {
            validateResponseCode(connection)

            val input = connection.inputStream ?: throw IOException("Input stream is null")
            BufferedReader(
                InputStreamReader(input, StandardCharsets.UTF_8)
            ).use { reader ->
                SSEParser(logPayload).process(reader).collect { event ->
                    when (event) {
                        is StreamingEvent.Started -> {
                            Log.trace(
                                ConciergeConstants.EXTENSION_NAME,
                                TAG,
                                "Streaming connection started"
                            )
                        }

                        is StreamingEvent.DataReceived -> emit(event)
                        is StreamingEvent.EventReceived -> emit(event)
                        is StreamingEvent.Error -> {
                            Log.error(
                                ConciergeConstants.EXTENSION_NAME,
                                TAG,
                                "Streaming error: ${event.exception.message}"
                            )
                            connection.close()
                            throw event.exception
                        }

                        is StreamingEvent.Retry -> {
                            Log.debug(
                                ConciergeConstants.EXTENSION_NAME,
                                TAG,
                                "Server requested retry interval: ${event.delayMillis} ms"
                            )
                            emit(StreamingEvent.Retry(event.delayMillis))
                        }

                        is StreamingEvent.Closed -> {
                            Log.debug(
                                ConciergeConstants.EXTENSION_NAME,
                                TAG,
                                "Streaming connection closed: ${event.reason}"
                            )
                            connection.close()
                            emit(event)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.warning(
                ConciergeConstants.EXTENSION_NAME,
                TAG,
                "Streaming response processing error: ${e.message}"
            )
            throw e
        } finally {
            connection.close()
        }
    }

    /**
     * Validates the HTTP response code.
     * @throws ConciergeHttpStatusException if the response code indicates an error (not in 200-299 range)
     */
    @Throws(IOException::class)
    private fun validateResponseCode(connection: HttpConnecting) {
        val responseCode = connection.responseCode
        if (responseCode !in 200..299) {
            throw ConciergeHttpStatusException(
                responseCode,
                "HTTP error: $responseCode ${connection.responseMessage}"
            )
        }
    }

    /**
     * Sends feedback for a conversation turn to the conversation service.
     *
     * @param feedback The feedback containing turnId, rating, categories, and notes
     * @return true if the feedback was successfully sent, false otherwise
     */
    override suspend fun sendFeedback(feedback: Feedback): Boolean =
        sendFeedback(feedback, stateRepository.state.value.resetGeneration)

    override suspend fun sendFeedback(feedback: Feedback, generation: Long): Boolean = withContext(feedbackDispatcher) {
        try {
            val state = stateRepository.withConversation(generation) { stateRepository.state.value }
            val sessionId = stateRepository.withConversation(generation) { sessionManager.getSessionId() }
            val requestBody = createFeedbackRequestBody(feedback, state)
            val request = createFeedbackRequest(endpoint(state, sessionId), requestBody)

            stateRepository.withConversation(generation) { sessionManager.refreshSessionActivity() }
            val connection = connect(request, generation)

            try {
                validateResponseCode(connection)
                true
            } finally {
                connection.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(ConciergeConstants.EXTENSION_NAME, TAG, "Failed to send feedback: ${e.message}")
            false
        }
    }

    /**
     * Creates the feedback request body in XDM format
     */
    private suspend fun createFeedbackRequestBody(feedback: Feedback, state: ConciergeState): String {
        val time = currentXdmTime()

        val rawArray = if (feedback.notes.isNotBlank()) {
            """[{"text": "${feedback.notes.escapedForJson()}","purpose": "user input"}]"""
        } else {
            "[]"
        }

        val isPositive = feedback.feedbackType == FeedbackType.POSITIVE

        val feedbackField = """"feedback": {
                    "source": "end-user",
                    "raw": $rawArray,
                    "rating": {
                        "score": ${if (isPositive) 1 else 0},
                        "classification": "${if (isPositive) "Thumbs Up" else "Thumbs Down"}",
                        "reasons": [${feedback.selectedCategories.joinToString(",") { "\"${it.escapedForJson()}\"" }}]
                    }
                }"""

        val xdmConversationFields = listOfNotNull(
            feedbackField,
            feedback.conversationId?.let { """"conversationID": "${it.escapedForJson()}"""" },
            """"turnID": "${feedback.interactionId.escapedForJson()}"""",
            authDataPart()
        ).joinToString(",")

        // TODO: this has to be formalized in a JSON structure once the data model is finalized.
        return """
{
    "events": [{
        "meta": {
            "consent": {
                "state": "${state.consent?.escapedForJson() ?: "null"}"
            }
        },
        "xdm": {
            "identityMap": ${identityMapJson(state)},
            "conversation": {
                $xdmConversationFields
            },
            "eventType": "conversation.feedback",
            "timestamp": "${time.timestamp}",
            "placeContext": {
                "localTimezoneOffset": ${time.localTimezoneOffset},
                "localTime": "${time.localTime}"
            },
            "implementationDetails": {
            	"environment": "app",
            	"name": "https:\/\/ns.adobe.com\/experience\/mobilesdk\/android",
                "version": "3.5.0+${ConciergeConstants.VERSION}"
            }
        }
    }]
}
""".trimIndent()
    }

    /**
     * Creates a POST [NetworkRequest] for sending feedback.
     */
    private fun createFeedbackRequest(
        url: String,
        body: String,
        connectTimeout: Int = DEFAULT_CONNECT_TIMEOUT,
        readTimeout: Int = DEFAULT_READ_TIMEOUT
    ): NetworkRequest = NetworkRequest(
        url,
        HttpMethod.POST,
        body.toByteArray(StandardCharsets.UTF_8),
        mapOf("Content-Type" to "application/json"),
        connectTimeout,
        readTimeout
    )

    /**
     * Cleanup method to cancel any ongoing network operations.
     * Should be called when the client is no longer needed to prevent memory leaks.
     */
    override fun cleanup() {
        scope.cancel()
        Log.debug(
            ConciergeConstants.EXTENSION_NAME,
            TAG,
            "ConciergeConversationServiceClient cleanup completed"
        )
    }
}