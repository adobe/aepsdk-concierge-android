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

package com.adobe.marketing.mobile.concierge.ui.chat

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.viewModelScope
import com.adobe.marketing.mobile.Event
import com.adobe.marketing.mobile.MobileCore
import com.adobe.marketing.mobile.concierge.ActiveConciergeDataHandoffForwarder
import com.adobe.marketing.mobile.concierge.ConciergeDataHandoffEvent
import com.adobe.marketing.mobile.concierge.ConciergeDataHandoffForwarder
import com.adobe.marketing.mobile.concierge.ConciergeDataHandoffRejectReason
import com.adobe.marketing.mobile.concierge.ConciergeConstants
import com.adobe.marketing.mobile.concierge.ConciergeSessionManager
import com.adobe.marketing.mobile.concierge.ConciergeState
import com.adobe.marketing.mobile.concierge.ConciergeStateRepository
import com.adobe.marketing.mobile.concierge.ConciergeTrackingEvent
import com.adobe.marketing.mobile.concierge.ConciergeVoiceTransportHolder
import com.adobe.marketing.mobile.concierge.DataHandoffDeliveryResult
import com.adobe.marketing.mobile.concierge.cards.NativeCardController
import com.adobe.marketing.mobile.concierge.network.Citation
import com.adobe.marketing.mobile.concierge.network.ConciergeConversationServiceClient
import com.adobe.marketing.mobile.concierge.network.ConciergeHttpStatusException
import com.adobe.marketing.mobile.concierge.network.ConversationService
import com.adobe.marketing.mobile.concierge.network.ConversationState
import com.adobe.marketing.mobile.concierge.network.CtaButton
import com.adobe.marketing.mobile.concierge.network.CUSTOM_ELEMENT_TYPE
import com.adobe.marketing.mobile.concierge.network.LinkHint
import com.adobe.marketing.mobile.concierge.network.MultimodalElement
import com.adobe.marketing.mobile.concierge.network.ParsedConversationMessage
import com.adobe.marketing.mobile.concierge.network.ParsedMultimodalItem
import com.adobe.marketing.mobile.concierge.network.RawMultimodalElement
import com.adobe.marketing.mobile.concierge.network.RequestStartedFlow
import com.adobe.marketing.mobile.concierge.network.VoiceSessionBootstrap
import com.adobe.marketing.mobile.concierge.ui.components.card.ProductActionButton
import com.adobe.marketing.mobile.concierge.ui.components.footer.FeedbackState
import com.adobe.marketing.mobile.concierge.ui.config.WelcomeConfig
import com.adobe.marketing.mobile.concierge.ui.stt.AndroidSpeechCapturing
import com.adobe.marketing.mobile.concierge.ui.stt.SpeechCaptureError
import com.adobe.marketing.mobile.concierge.ui.stt.SpeechCaptureListener
import com.adobe.marketing.mobile.concierge.ui.stt.SpeechCapturing
import com.adobe.marketing.mobile.concierge.ui.state.ChatEvent
import com.adobe.marketing.mobile.concierge.ui.state.ChatMessage
import com.adobe.marketing.mobile.concierge.ui.state.ChatScreenState
import com.adobe.marketing.mobile.concierge.ui.state.DisclaimerClickedEvent
import com.adobe.marketing.mobile.concierge.ui.state.Feedback
import com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent
import com.adobe.marketing.mobile.concierge.ui.state.FeedbackType
import com.adobe.marketing.mobile.concierge.ui.state.MessageContent
import com.adobe.marketing.mobile.concierge.ui.state.MessageInteractionEvent
import com.adobe.marketing.mobile.concierge.ui.state.MicEvent
import com.adobe.marketing.mobile.concierge.ui.state.UserInputState
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeThemeConfig
import com.adobe.marketing.mobile.concierge.ui.theme.toWelcomeConfig
import com.adobe.marketing.mobile.concierge.utils.WelcomeResponseParser
import com.adobe.marketing.mobile.concierge.utils.citation.CitationUtils
import com.adobe.marketing.mobile.concierge.utils.image.DefaultImageProvider
import com.adobe.marketing.mobile.concierge.utils.image.ImageProvider
import com.adobe.marketing.mobile.concierge.utils.isAllowedUrlScheme
import com.adobe.marketing.mobile.concierge.utils.isBlockedUrlScheme
import com.adobe.marketing.mobile.concierge.utils.tryOpenAsAppLink
import com.adobe.marketing.mobile.concierge.utils.tryOpenWithSystemHandler
import com.adobe.marketing.mobile.concierge.VoiceTransport
import com.adobe.marketing.mobile.concierge.voice.VoiceSession
import com.adobe.marketing.mobile.concierge.voice.VoiceSessionController
import com.adobe.marketing.mobile.concierge.voice.VoiceSessionFailure
import com.adobe.marketing.mobile.concierge.voice.VoiceSessionListener
import com.adobe.marketing.mobile.concierge.voice.VoiceSessionOwnership
import com.adobe.marketing.mobile.concierge.voice.VoiceSessionState
import com.adobe.marketing.mobile.concierge.voice.VoiceTranscriptRole
import com.adobe.marketing.mobile.concierge.voice.VoiceTurnFailure
import com.adobe.marketing.mobile.concierge.voice.VoiceTurnResult
import com.adobe.marketing.mobile.services.Log
import com.adobe.marketing.mobile.services.ServiceProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

class ConciergeChatViewModel : AndroidViewModel {
    companion object {
        private const val TAG = "ConciergeChatViewModel"
        private const val MAX_PENDING_CONVERSATION_REQUESTS = 64

        /**
         * User-facing fallback shown in the chat when a conversation cannot be completed
         * (for example, due to a network, server, or parsing error). Intentionally generic —
         * the underlying technical detail is sent to logs and telemetry, never to the user.
         */
        private const val DEFAULT_CONVERSATION_ERROR_MESSAGE =
            "Sorry, I encountered an error. Please try again."

        /** Web's default for the `voice.turn.failed` copy. */
        internal const val DEFAULT_VOICE_TURN_FAILED_MESSAGE =
            "Sorry, I couldn't process that. Please try again."

        /** Web's default for the `voice.turn.messageSendFailed` copy. */
        internal const val DEFAULT_VOICE_MESSAGE_SEND_FAILED_MESSAGE =
            "Sorry, your message couldn't be sent. Please try again."

        private fun deriveChatState(turnState: ChatScreenState, isVoiceActive: Boolean): ChatScreenState = when {
            turnState is ChatScreenState.Processing -> turnState
            isVoiceActive -> turnState as? ChatScreenState.VoiceSession
                ?: ChatScreenState.VoiceSession(feedback = turnState.feedback)
            turnState is ChatScreenState.VoiceSession -> ChatScreenState.Idle(feedback = turnState.feedback)
            else -> turnState
        }

        /**
         * Initializes the welcome config using the parser example
         * In the finalized implementation, the config contained in the mock response would
         * be fetched from a concierge configuration service.
         */
        private fun initializeWelcomeConfig(): WelcomeConfig {
            // Setup a mock welcome response
            val mockResponse = """
                {
                "welcome.heading": "Explore what you can do with Adobe apps.",
                "welcome.subheading": "Choose an option or tell us what interests you and we'll point you in the right direction.",
                "welcome.examples": [
                    {
                        "text": "I'd like to explore templates to see what I can create.",
                        "image": "https://main--milo--adobecom.aem.page/drafts/methomas/assets/media_142fd6e4e46332d8f41f5aef982448361c0c8c65e.png",
                        "backgroundColor": "#FFFFFF"
                    },
                    {
                        "text": "I want to touch up and enhance my photos.",
                        "image": "https://main--milo--adobecom.aem.page/drafts/methomas/assets/media_1e188097a1bc580b26c8be07d894205c5c6ca5560.png",
                        "backgroundColor": "#FFFFFF"
                    },
                    {
                        "text": "I'd like to edit PDFs and make them interactive.",
                        "image": "https://main--milo--adobecom.aem.page/drafts/methomas/assets/media_1f6fed23045bbbd57fc17dadc3aa06bcc362f84cb.png",
                        "backgroundColor": "#FFFFFF"
                    },
                    {
                        "text": "I want to turn my clips into polished videos.",
                        "image": "https://main--milo--adobecom.aem.page/drafts/methomas/assets/media_16c2ca834ea8f2977296082ae6f55f305a96674ac.png",
                        "backgroundColor": "#FFFFFF"
                    }
                ]
            }
            """.trimIndent()

            val welcomeData = WelcomeResponseParser.parseWelcomeData(mockResponse)

            // Use default values if none are configured
            return WelcomeConfig(
                showWelcomeCard = true,
                welcomeHeader = welcomeData?.heading ?: ConciergeConstants.WelcomeCard.DEFAULT_HEADING,
                subHeader = welcomeData?.subheading ?: ConciergeConstants.WelcomeCard.DEFAULT_SUBHEADING,
                suggestedPrompts = welcomeData?.prompts ?: emptyList()
            )
        }
    }

    /**
     * Tracks the overall state of the chat flow
     */
    private val _state = MutableStateFlow<ChatScreenState>(
        ChatScreenState.Idle()
    )
    internal val state: StateFlow<ChatScreenState> = _state.asStateFlow()

    /**
     * Whether a voice conversation is running (connecting or connected). While it is, the chat
     * state is [ChatScreenState.VoiceSession].
     */
    private val _isVoiceSessionActive = MutableStateFlow(false)
    internal val isVoiceSessionActive: StateFlow<Boolean> = _isVoiceSessionActive.asStateFlow()

    /**
     * Whether the active voice conversation is still connecting, or is restoring a lost
     * connection.
     */
    private val _isVoiceConnecting = MutableStateFlow(false)
    internal val isVoiceConnecting: StateFlow<Boolean> = _isVoiceConnecting.asStateFlow()

    /**
     * Index of the transcript bubble a running voice conversation keeps at the top of the list:
     * the latest user bubble, or the agent's first one when it speaks before the user.
     * [MessageList] reserves space below it, as for a typed turn, so the scroll reaches it and the
     * agent's replies show below it. Null when no voice conversation runs.
     */
    private val _voiceScrollAnchorIndex = MutableStateFlow<Int?>(null)
    internal val voiceScrollAnchorIndex: StateFlow<Int?> = _voiceScrollAnchorIndex.asStateFlow()

    /**
     * Whether the voice control can be used: it can always stop a running conversation, and can
     * start one when the identity is ready and the chat is idle and not dictating.
     */
    internal val voiceEnabled: StateFlow<Boolean>

    /**
     * Tracks state of the user input area (text input, voice recording, etc.)
     */
    private val _inputState = MutableStateFlow<UserInputState>(
        UserInputState.Empty
    )
    internal val inputState: StateFlow<UserInputState> = _inputState.asStateFlow()

    /**
     * Flips only when the input transitions between empty and non-empty.
     * Collected by the screen-level composable so it doesn't recompose on every character typed.
     */
    internal val isInputEmpty: StateFlow<Boolean> = _inputState
        .map { it is UserInputState.Empty || it is UserInputState.Error }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /**
     * List of chat messages in the conversation
     */
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    internal val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    /**
     * Tracks the current conversation ID from the backend response
     */
    private var currentConversationId: String? = null

    /**
     * Tracks whether the app has audio recording permission
     */
    private val _hasAudioPermission = MutableStateFlow(checkAudioPermission())
    val hasAudioPermission: StateFlow<Boolean> = _hasAudioPermission.asStateFlow()

    /**
     * Tracks whether the welcome card should be shown
     */
    private val _showWelcomeCard = MutableStateFlow(false)
    val showWelcomeCard: StateFlow<Boolean> = _showWelcomeCard.asStateFlow()

    /**
     * Configuration for the welcome card
     */
    private val _welcomeConfig = MutableStateFlow(initializeWelcomeConfig())
    internal val welcomeConfig: StateFlow<WelcomeConfig> = _welcomeConfig.asStateFlow()

    private val stateRepository: ConciergeStateRepository
    private val sessionManager: ConciergeSessionManager
    private val sessionDispatcher: CoroutineDispatcher

    /**
     * The transport the app registered with `Concierge.setVoiceTransport`, or null when it has
     * registered none. Without it the voice control is hidden. A running conversation keeps the
     * transport it started with.
     */
    private val voiceTransport: StateFlow<VoiceTransport?>

    /**
     * Whether the voice control should be offered: a transport is registered, or a
     * conversation is still running and must stay stoppable.
     */
    internal val isVoiceAvailable: StateFlow<Boolean>

    private val voiceSessionFactory: (VoiceTransport, VoiceSessionListener) -> VoiceSession

    // Voice session callbacks are delivered on this dispatcher.
    private val voiceCallbackDispatcher: CoroutineDispatcher

    // Shared by every chat in the app, so only one of them runs a voice conversation at a time.
    private val voiceOwnership: VoiceSessionOwnership

    /**
     * One voice conversation, from requesting its credentials until it ends. Only the run held in
     * [activeVoice] is live; callbacks for any other session are stale and dropped. Confined to
     * the main thread.
     */
    private class VoiceRun(val transport: VoiceTransport, val claim: VoiceSessionOwnership.Claim) {
        var session: VoiceSession? = null
        var bootstrapJob: Job? = null

        // The held XDM context sent with the bootstrap, which the service uses for every voice turn.
        var xdmFields: Map<String, Any> = emptyMap()

        // The transcript bubble each role is still speaking into, by index into the messages.
        val openMessageIndices = mutableMapOf<VoiceTranscriptRole, Int>()

        // The current turn's reply bubble, kept after it closes so the turn's end can rewrite it.
        // Cleared when the user's next bubble opens.
        var replyIndex: Int? = null

        // The empty reply bubble shown as the thinking indicator while the turn waits for its
        // reply. The reply's first text fills it, as in a typed turn.
        var thinkingIndex: Int? = null
        private val reservationReleased = AtomicBoolean(false)

        fun releaseReservation(release: () -> Unit) {
            if (reservationReleased.compareAndSet(false, true)) release()
        }
    }

    @Volatile
    private var activeVoice: VoiceRun? = null
        set(value) {
            field = value
            _isVoiceSessionActive.value = value != null
            updateChatState()
        }

    private val voiceSessionListener = object : VoiceSessionListener {
        override fun onStateChanged(session: VoiceSession, state: VoiceSessionState) {
            onVoiceCallback { handleVoiceSessionState(session, state) }
        }

        override fun onTranscriptUpdated(
            session: VoiceSession,
            text: String,
            role: VoiceTranscriptRole,
            isFinal: Boolean
        ) {
            onVoiceCallback { handleVoiceTranscript(session, text, role, isFinal) }
        }

        override fun onTurnFinished(session: VoiceSession, result: VoiceTurnResult) {
            onVoiceCallback { handleVoiceTurnFinished(session, result) }
        }

        override fun onAwaitingReplyChanged(session: VoiceSession, awaitingReply: Boolean) {
            onVoiceCallback { handleVoiceAwaitingReply(session, awaitingReply) }
        }
    }

    // Copy that replaces the voice agent's reply when a voice turn fails. The theme lives in
    // Compose, so ConciergeChat pushes it in with updateVoiceCopyFromTheme.
    @Volatile
    private var voiceTurnFailedMessage = DEFAULT_VOICE_TURN_FAILED_MESSAGE

    @Volatile
    private var voiceMessageSendFailedMessage = DEFAULT_VOICE_MESSAGE_SEND_FAILED_MESSAGE
    
    /**
     * Updates the welcome configuration from a theme config
     * @param themeConfig The theme configuration containing welcome data
     */
    fun updateWelcomeConfigFromTheme(themeConfig: ConciergeThemeConfig?) {
        if (themeConfig != null) {
            _welcomeConfig.value = themeConfig.toWelcomeConfig(showWelcomeCard = true)
        }
    }

    /**
     * Updates the copy shown when a voice turn fails from a theme config, falling back to web's
     * defaults for copy the theme doesn't set.
     */
    internal fun updateVoiceCopyFromTheme(themeConfig: ConciergeThemeConfig?) {
        val text = themeConfig?.text
        voiceTurnFailedMessage = text?.voiceTurnFailed ?: DEFAULT_VOICE_TURN_FAILED_MESSAGE
        voiceMessageSendFailedMessage = text?.voiceTurnMessageSendFailed ?: DEFAULT_VOICE_MESSAGE_SEND_FAILED_MESSAGE
    }

    /**
     * Data store collection for persisting concierge
     */
    private val conciergeNamedCollection =
        ServiceProvider.getInstance().dataStoreService.getNamedCollection(ConciergeConstants.DATA_STORE_NAME)

    /**
     * Tracks whether the Concierge chat interface is active/open
     */
    private val _isConciergeActive = MutableStateFlow(false)
    val isConciergeActive: StateFlow<Boolean> = _isConciergeActive.asStateFlow()

    private var lastChatOpen: Long? = null

    /**
     * URL to show in the in-app fullscreen WebView overlay, or null when overlay is dismissed.
     */
    private val _webviewOverlay = MutableStateFlow<String?>(null)
    internal val webviewOverlay: StateFlow<String?> = _webviewOverlay.asStateFlow()

    /**
     * Opens the given URL in the in-app fullscreen WebView overlay.
     */
    internal fun openWebviewOverlay(url: String) {
        _webviewOverlay.value = url
    }

    /**
     * Dismisses the in-app WebView overlay.
     */
    internal fun dismissWebviewOverlay() {
        _webviewOverlay.value = null
    }

    /**
     * Handles a link click: host callback first, then App Link if host app is verified handler,
     * else WebView overlay. Dispatches a `LinkClicked` tracking event tagged with the [origin].
     *
     * @param url The URL to open
     * @param origin The surface that produced the click (see [ConciergeConstants.TrackingEvent.LinkClickOrigin])
     * @param handleLink Optional host callback; return true if handled
     * @param trackedUrl The URL reported in the `LinkClicked` tracking event; defaults to [url]
     */
    internal fun handleLinkClick(
        url: String,
        origin: String,
        handleLink: ((String) -> Boolean)?,
        trackedUrl: String = url
    ) {
        if (url.isBlank()) return
        dispatchTrackingEvent(ConciergeTrackingEvent.LinkClicked(linkUrl = trackedUrl, origin = origin))
        when {
            handleLink?.invoke(url) == true -> {
                Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "handleLinkClick: handled by host callback")
            }
            tryOpenAsAppLink(getApplication(), url) -> {
                Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "handleLinkClick: opened as App Link")
            }
            isBlockedUrlScheme(url) -> {
                Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "handleLinkClick: blocked scheme, ignoring")
            }
            !isAllowedUrlScheme(url) -> {
                // Non-http/https scheme (e.g. tel:, geo:, mailto:) — forward to system.
                Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "handleLinkClick: forwarding system scheme to device")
                tryOpenWithSystemHandler(getApplication(), url)
            }
            else -> {
                Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "handleLinkClick: opening in WebView overlay")
                openWebviewOverlay(url)
            }
        }
    }

    /**
     * Speech capturing implementation that will be used for this session
     */
    private val speechCapturing: SpeechCapturing

    /**
     * Image provider for handling image loading and caching
     */
    internal val imageProvider: ImageProvider

    /**
     * Chat service client for handling conversation API calls
     */
    private val chatService: ConversationService

    /**
     * Dispatch function for sending tracking events to the AEP Event Hub.
     * Defaults to MobileCore::dispatchEvent; injectable for testing.
     */
    private val dispatch: ((Event) -> Unit)?

    /**
     * Prevents duplicate responseStarted events within a single conversation turn.
     * Reset at the start of each new user message.
     */
    private var responseStartedDispatched = false

    /**
     * Native JSON renderers of this chat and their element occurrences.
     * Main-thread confined.
     */
    internal val nativeCards: NativeCardController

    /** Identifies the turn being streamed; native card occurrences are keyed by it. */
    private var turnSequence = 0L
    private var currentTurnId = "turn-0"

    /** The latest backend interaction id seen in the turn being streamed. */
    private var currentTurnInteractionId: String? = null

    private sealed class ConversationRequest {
        data class Chat(
            val message: String,
            val contextSnapshot: ConciergeStateRepository.XdmContextSnapshot
        ) : ConversationRequest()
        class DataHandoff(
            val handoff: ConciergeDataHandoffEvent,
            val contextSnapshot: ConciergeStateRepository.XdmContextSnapshot,
            private val completion: (DataHandoffDeliveryResult) -> Unit,
            private val onCompleted: (DataHandoff) -> Unit,
            private val onReservationReleased: () -> Unit
        ) : ConversationRequest() {
            private val completed = AtomicBoolean(false)
            private val reservationReleased = AtomicBoolean(false)

            @Volatile
            var requestJob: Job? = null

            @Volatile
            var timeoutJob: Job? = null

            @Volatile
            var firstChunkJob: Job? = null

            private val firstChunkReceived = AtomicBoolean(false)
            private val firstChunkTimeoutArmed = AtomicBoolean(false)

            @Volatile
            private var terminalResult: DataHandoffDeliveryResult? = null

            val isCompleted: Boolean
                get() = completed.get()

            val timedOut: Boolean
                get() = terminalResult ==
                    DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_TIMEOUT)

            fun complete(result: DataHandoffDeliveryResult) {
                if (markCompleted(result)) {
                    completion(result)
                }
            }

            fun completeAfterReleasingReservation(result: DataHandoffDeliveryResult) {
                if (markCompleted(result)) {
                    releaseReservation()
                    completion(result)
                }
            }

            fun timeout() {
                completeAfterReleasingReservation(
                    DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_TIMEOUT)
                )
                requestJob?.cancel()
            }

            fun armFirstChunkTimeout(scope: CoroutineScope) {
                if (!firstChunkTimeoutArmed.compareAndSet(false, true)) return
                if (isCompleted || firstChunkReceived.get()) return

                // RequestStartedFlow invokes this from its IO flow immediately before connect().
                // Start undispatched so the delay deadline is registered before that callback
                // returns, rather than waiting for the main dispatcher to run this coroutine.
                val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    delay(ConciergeConstants.DataHandoff.FIRST_CHUNK_TIMEOUT_MS)
                    timeout()
                }
                firstChunkJob = job
                if (isCompleted || firstChunkReceived.get()) {
                    job.cancel()
                    firstChunkJob = null
                }
            }

            /**
             * Disarms the first-chunk cap. Once the service has streamed anything at all it is
             * demonstrably not wedged, so only the turn ceiling should still bound the request.
             * Idempotent - called for every chunk, acts on the first.
             */
            fun noteChunkReceived() {
                if (firstChunkReceived.compareAndSet(false, true)) {
                    firstChunkJob?.cancel()
                    firstChunkJob = null
                }
            }

            fun releaseReservation() {
                if (reservationReleased.compareAndSet(false, true)) {
                    onReservationReleased()
                }
            }

            private fun markCompleted(result: DataHandoffDeliveryResult): Boolean {
                if (!completed.compareAndSet(false, true)) {
                    return false
                }
                terminalResult = result
                timeoutJob?.cancel()
                firstChunkJob?.cancel()
                onCompleted(this)
                return true
            }
        }
    }

    private sealed class ConversationStreamResult {
        object Delivered : ConversationStreamResult()
        object Empty : ConversationStreamResult()

        /** @param detail the underlying error text, when the stream provided one. */
        data class Failed(val detail: String?) : ConversationStreamResult()

        /**
         * The connection dropped on a chat turn that was running while the app was in the
         * background. The turn was rolled back without showing an error so it can be resent.
         *
         * @param detail the underlying transport error text, when available.
         */
        data class Interrupted(val detail: String?) : ConversationStreamResult()
    }

    // Whether the host app is in the background (its process lifecycle has stopped). A chat turn
    // whose stream fails while backgrounded waits on this to clear before it is resent.
    private val isAppInBackground = MutableStateFlow(false)

    // Whether the current chat attempt ran at any point while the app was in the background.
    // Reset at the start of every attempt.
    private var chatAttemptBackgrounded = false

    // The whole app's lifecycle (ProcessLifecycleOwner in production), so moving between the host
    // app's own activities isn't treated as backgrounding. Owned by the ViewModel so a pending
    // resend doesn't depend on the chat UI staying composed. Null disables background recovery.
    // Lifecycle observers must be added on the main thread, where ViewModelProvider creates this.
    private val appLifecycle: Lifecycle?
    private val appLifecycleObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) = onAppForegrounded()
        override fun onStop(owner: LifecycleOwner) = onAppBackgrounded()
    }

    private val conversationRequests = Channel<ConversationRequest>(MAX_PENDING_CONVERSATION_REQUESTS)

    // reserveDataHandoffSlot() only ever admits one data handoff at a time, so this is never
    // more than a single in-flight request.
    @Volatile
    private var currentDataHandoff: ConversationRequest.DataHandoff? = null
    private var currentChatJob: Job? = null
    private val feedbackJobs = mutableSetOf<Job>()
    private val resetParticipant = Any()
    private var observedResetGeneration = 0L
    private val _identityResetInProgress = MutableStateFlow(false)
    internal val identityResetInProgress: StateFlow<Boolean> = _identityResetInProgress.asStateFlow()

    // Total conversation requests (chat or data handoff) currently queued or processing.
    // Chat messages increment/decrement this unconditionally as a queue-depth count; a data
    // handoff instead requires it to be exactly 0 to be admitted at all (reserveDataHandoffSlot),
    // making this field double as both a FIFO depth counter and a single-occupant exclusivity gate.
    // A voice conversation takes the same exclusive slot for its whole run, so handoffs arriving
    // during it are rejected with CHAT_IN_PROGRESS.
    private val pendingConversationRequests = PendingRequestCounter()

    @Volatile
    private var isDataHandoffSessionActive = false

    private val dataHandoffForwarder = object : ConciergeDataHandoffForwarder {
        override fun forward(
            result: ConciergeDataHandoffEvent,
            completion: (DataHandoffDeliveryResult) -> Unit
        ) {
            enqueueDataHandoff(result, completion)
        }
    }

    constructor(application: Application) : this(
        application,
        AndroidSpeechCapturing(application),
        DefaultImageProvider(),
        ConciergeConversationServiceClient(),
        dispatch = MobileCore::dispatchEvent,
        appLifecycle = ProcessLifecycleOwner.get().lifecycle,
        voiceOwnership = VoiceSessionOwnership.shared
    )

    internal constructor(application: Application, speechCapturing: AndroidSpeechCapturing) : this(
        application,
        speechCapturing,
        DefaultImageProvider(),
        ConciergeConversationServiceClient(),
        dispatch = MobileCore::dispatchEvent,
        appLifecycle = ProcessLifecycleOwner.get().lifecycle,
        voiceOwnership = VoiceSessionOwnership.shared
    )

    internal constructor(
        application: Application,
        speechCapturing: SpeechCapturing,
        chatClient: ConversationService,
        sessionDispatcher: CoroutineDispatcher = Dispatchers.IO,
        appLifecycle: Lifecycle? = null
    ) : this(
        application, speechCapturing, DefaultImageProvider(), chatClient,
        sessionDispatcher = sessionDispatcher,
        dispatch = null,
        appLifecycle = appLifecycle
    )

    internal constructor(
        application: Application,
        speechCapturing: SpeechCapturing,
        imageProvider: ImageProvider,
        chatService: ConversationService,
        stateRepository: ConciergeStateRepository = ConciergeStateRepository.instance,
        sessionManager: ConciergeSessionManager = ConciergeSessionManager.instance,
        sessionDispatcher: CoroutineDispatcher = Dispatchers.IO,
        appLifecycle: Lifecycle? = null,
        voiceTransport: StateFlow<VoiceTransport?> = ConciergeVoiceTransportHolder.transport,
        voiceSessionFactory: ((VoiceTransport, VoiceSessionListener) -> VoiceSession)? = null,
        voiceCallbackDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
        voiceOwnership: VoiceSessionOwnership = VoiceSessionOwnership(),
        dispatch: ((Event) -> Unit)? = null
    ) : super(application) {
        this.speechCapturing = speechCapturing
        this.imageProvider = imageProvider
        this.chatService = chatService
        this.dispatch = dispatch
        this.stateRepository = stateRepository
        this.sessionManager = sessionManager
        this.sessionDispatcher = sessionDispatcher
        this.appLifecycle = appLifecycle
        this.voiceTransport = voiceTransport
        this.voiceSessionFactory = voiceSessionFactory ?: { transport, listener ->
            VoiceSessionController(transport, listener, ::checkAudioPermission)
        }
        this.voiceCallbackDispatcher = voiceCallbackDispatcher
        this.voiceOwnership = voiceOwnership
        isVoiceAvailable = combine(voiceTransport, _isVoiceSessionActive) { transport, isActive ->
            transport != null || isActive
        }.stateIn(viewModelScope, SharingStarted.Eagerly, voiceTransport.value != null)
        // A claim while this chat has no conversation belongs to another chat's conversation.
        val canStartVoice = combine(voiceTransport, voiceOwnership.currentClaim) { transport, claim ->
            transport != null && claim == null
        }
        voiceEnabled = combine(
            stateRepository.state, _state, _inputState, _isVoiceSessionActive, canStartVoice
        ) { conciergeState, chatState, inputState, isActive, canStart ->
            isVoiceEnabled(conciergeState, chatState, inputState, isActive, canStart)
        }.stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            isVoiceEnabled(
                stateRepository.state.value, _state.value, _inputState.value, false,
                voiceTransport.value != null && voiceOwnership.currentClaim.value == null
            )
        )
        observedResetGeneration = stateRepository.state.value.resetGeneration
        captureListener = createCaptureListener(observedResetGeneration)
        stateRepository.registerResetParticipant(resetParticipant)
        this.nativeCards = NativeCardController(scope = viewModelScope)
        speechCapturing.setListener(captureListener)
        startConversationProcessor()
        viewModelScope.launch {
            combine(pendingConversationRequests.count, stateRepository.state) { pending, state ->
                pending > 0 || state.resetInProgress
            }.collect(nativeCards::setBusy)
        }
        viewModelScope.launch {
            stateRepository.state.collect { state ->
                _identityResetInProgress.value = state.resetInProgress
                if (state.resetGeneration != observedResetGeneration) {
                    observedResetGeneration = state.resetGeneration
                    endConversationForIdentityReset(state.resetGeneration)
                }
            }
        }

        // Initialize welcome card state based on config and user history
        checkAndShowWelcomeCard()

        // Lifecycle observers must be added on the main thread, where ViewModels are created.
        appLifecycle?.addObserver(appLifecycleObserver)
    }

    /**
     * Checks if the welcome card should be shown based on configuration
     */
    private fun checkAndShowWelcomeCard() {
        // Show welcome card every time chat is opened if config allows
        if (welcomeConfig.value.showWelcomeCard) {
            _showWelcomeCard.value = true
        }
        dispatchTrackingEvent(ConciergeTrackingEvent.SessionInitialized)
    }

    private fun dispatchTrackingEvent(trackingEvent: ConciergeTrackingEvent) {
        val event = trackingEvent.toEvent()
        // Deliberately logs only the event identity, not `event` itself: the payload can carry
        // free-form user text (`query`, `notes`) and app-supplied `xdmFields`, which this SDK
        // treats as potential PII and strips from the outbound Edge request. The full payload is
        // still available on the event hub for an opt-in Assurance session.
        Log.debug(ConciergeConstants.LOG_TAG, TAG, "Dispatching tracking event: ${event.name}")
        dispatch?.invoke(event)
    }

    /**
     * Returns whether the user is a returning user (has seen the welcome card before)
     */
    internal fun isReturningUser(): Boolean {
        return conciergeNamedCollection.getBoolean(ConciergeConstants.DataStoreKeys.KEY_HAS_SEEN_WELCOME, false)
    }

    /**
     * Marks the user as a returning user (has seen and interacted with the welcome card)
     */
    private fun markUserAsReturning() {
        conciergeNamedCollection.setBoolean(ConciergeConstants.DataStoreKeys.KEY_HAS_SEEN_WELCOME, true)
    }

    /**
     * Dismisses the welcome card
     */
    fun dismissWelcomeCard() {
        _showWelcomeCard.value = false
    }

    private var captureListener = createCaptureListener(0)

    private fun createCaptureListener(generation: Long) = object : SpeechCaptureListener {
        override fun onSpeechStarted() {
            if (!isSpeechGenerationAdmitted(generation)) return
            _inputState.update { UserInputState.Recording("") }
        }

        override fun onSpeechEnded() {
            // no-op for now
        }

        override fun onPartialTranscription(text: String) {
            if (!isSpeechGenerationAdmitted(generation)) return
            handlePartialTranscription(text)
        }

        override fun onTranscriptionResult(text: String) {
            if (!isSpeechGenerationAdmitted(generation)) return
            handleTranscriptionResult(text)
        }

        override fun onError(error: SpeechCaptureError) {
            if (!isSpeechGenerationAdmitted(generation)) return
            handleSpeechError(error)
        }

        override fun onAudioLevelChanged(level: Float) {
            if (!isSpeechGenerationAdmitted(generation)) return
            val current = _inputState.value
            if (current is UserInputState.Recording) {
                _inputState.update { current.copy(audioLevel = level) }
            }
        }
    }

    /**
     * Process incoming events from the UI
     * @param event The event to process
     */
    internal fun processEvent(event: ChatEvent, handleLink: ((String) -> Boolean)? = null) {
        if (stateRepository.state.value.resetInProgress) {
            Log.warning(ConciergeConstants.EXTENSION_NAME, TAG, "Chat action ignored while identity reset is pending.")
            return
        }
        when (event) {
            is ChatEvent.Error -> handleProcessingError(event.message)
            is ChatEvent.Reset -> handleResetChat()
            is ChatEvent.SendMessage -> handleSendMessage(event.message)
            is MicEvent.StartRecording -> {
                if (activeVoice != null) {
                    Log.warning(ConciergeConstants.EXTENSION_NAME, TAG, "Dictation ignored while a voice conversation is running.")
                    return
                }
                dispatchTrackingEvent(ConciergeTrackingEvent.MicButtonClicked)
                startSpeechRecognition()
            }
            is MicEvent.StopRecording -> { handleStopRecording() }
            is FeedbackEvent.ThumbsUp -> handleFeedback(
                event.interactionId,
                ConciergeConstants.ChatInteraction.POSITIVE
            )
            is FeedbackEvent.ThumbsDown -> handleFeedback(
                event.interactionId,
                ConciergeConstants.ChatInteraction.NEGATIVE
            )
            is FeedbackEvent.SubmitFeedback -> handleFeedbackSubmission(event.feedback)
            is FeedbackEvent.DismissFeedbackDialog -> handleDismissFeedbackDialog()
            is MessageInteractionEvent.ProductActionClick -> handleProductActionClick(event.button, handleLink)
            is MessageInteractionEvent.ProductImageClick -> handleProductImageClick(event.element, handleLink)
            is MessageInteractionEvent.PromptSuggestionClick -> handlePromptSuggestionClick(event.suggestion)
            is MessageInteractionEvent.WelcomePromptSuggestionClick -> handleWelcomePromptSuggestionClick(event.suggestion)
            is DisclaimerClickedEvent -> handleDisclaimerLinkClickedEvent(event.url)
            is MessageInteractionEvent.CtaButtonClick -> handleCtaClicked(event.ctaButton, handleLink)
        }
    }

    /**
     * Handle product action button clicks
     * @param button The [ProductActionButton] that was pressed
     */
    private fun handleProductActionClick(button: ProductActionButton, handleLink: ((String) -> Boolean)?) {
        val origin = ConciergeConstants.TrackingEvent.LinkClickOrigin.PRODUCT_CARD
        // Report the card's real product name; fall back to the button label only when the payload
        // carried no product name (e.g. a bare text action).
        val element = mutableMapOf<String, Any>("productName" to (button.productName ?: button.text))
        button.url?.let { element["productPageURL"] = it }
        dispatchTrackingEvent(ConciergeTrackingEvent.CardClicked(element))

        if (button.url.isNullOrEmpty()) {
            Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "No URL on action button, skipping navigation.")
            return
        }
        Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "Button pressed: ${button.text}, opening URL: ${button.url}")
        handleLinkClick(button.url, origin, handleLink)
    }

    /**
     * Handle product image clicks
     * @param element The [MultimodalElement] image that was clicked
     */
    private fun handleProductImageClick(element: MultimodalElement, handleLink: ((String) -> Boolean)?) {
        dispatchTrackingEvent(ConciergeTrackingEvent.CardClicked(buildCardElementDict(element.content)))

        val url = element.content["productPageURL"] as? String
        if (url.isNullOrEmpty()) {
            Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "No URL on card image, skipping navigation.")
            return
        }
        Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "Multimodal element image clicked: ${element.id}, opening URL: $url")
        handleLinkClick(url, ConciergeConstants.TrackingEvent.LinkClickOrigin.PRODUCT_CARD, handleLink)
    }

    private fun buildCardElementDict(content: Map<String, Any>): Map<String, Any> {
        val dict = mutableMapOf<String, Any>()
        content["productName"]?.let { dict["productName"] = it }
        content["productDescription"]?.let { dict["productDescription"] = it }
        content["productPageURL"]?.let { dict["productPageURL"] = it }
        content["productPrice"]?.let { dict["productPrice"] = it }
        content["productBadge"]?.let { dict["productBadge"] = it }
        return dict
    }

    /**
     * Handle welcome prompt suggestion clicks
     * @param suggestion The suggestion text that was clicked
     */
    private fun handleWelcomePromptSuggestionClick(suggestion: String) {
        Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "Welcome Prompt suggestion clicked: $suggestion")
        dispatchTrackingEvent(ConciergeTrackingEvent.WelcomePromptSuggestionClicked(suggestion))
        sendPromptSuggestion(suggestion)
    }

    /**
     * Handle disclaimer link clicks
     * @param suggestion The suggestion text that was clicked
     */
    private fun handleDisclaimerLinkClickedEvent(url: String) {
        Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "Disclaimer Link clicked: $url")
        dispatchTrackingEvent(ConciergeTrackingEvent.DisclaimerLinkClicked(url))
    }

    /**
     * Handle cta clicks: tracks the click with the raw CTA url, then opens [CtaButton.clickUrl]
     * (the url with the CTA's summary appended). Tracking never includes the summary.
     * @param cta The CTA button that was clicked
     * @param handleLink Optional host callback; return true if handled
     */
    private fun handleCtaClicked(cta: CtaButton, handleLink: ((String) -> Boolean)?) {
        Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "CTA Button Clicked Link clicked {label: ${cta.label}, url: ${cta.url}, hasSummary: ${cta.summary != null}}")
        dispatchTrackingEvent(ConciergeTrackingEvent.CtaButtonClicked(label = cta.label, linkUrl = cta.url))
        handleLinkClick(cta.clickUrl, ConciergeConstants.TrackingEvent.LinkClickOrigin.CTA, handleLink, trackedUrl = cta.url)
    }

    /**
     * Handle prompt suggestion clicks
     * @param suggestion The suggestion text that was clicked
     */
    private fun handlePromptSuggestionClick(suggestion: String) {
        Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "Prompt suggestion clicked: $suggestion")
        dispatchTrackingEvent(ConciergeTrackingEvent.PromptSuggestionClicked(suggestion))
        sendPromptSuggestion(suggestion)
    }

    /**
     * Sends a tapped prompt suggestion. During a voice conversation it goes to the voice agent as
     * the user's next turn, like on web; otherwise it is sent as a typed message.
     */
    private fun sendPromptSuggestion(suggestion: String) {
        val run = activeVoice ?: return handleSendMessage(suggestion)
        if (stateRepository.state.value.resetInProgress) {
            Log.warning(ConciergeConstants.EXTENSION_NAME, TAG, "Prompt suggestion rejected while identity reset is pending.")
            return
        }
        if (run.session?.sendText(suggestion) != true) {
            Log.warning(
                ConciergeConstants.EXTENSION_NAME,
                TAG,
                "Prompt suggestion ignored. The voice conversation is connecting or a turn is waiting for its reply."
            )
            return
        }
        // The context the service sends with this turn, not the repository's current one.
        dispatchTrackingEvent(ConciergeTrackingEvent.QuerySubmitted(suggestion.trim(), run.xdmFields))
    }

    /**
     * Helper to update feedback dialog state
     * @param feedback The feedback data to set, or null to clear
     */
    private fun updateFeedback(feedback: Feedback?) {
        updateChatState { currentState ->
            when (currentState) {
                is ChatScreenState.Idle -> currentState.copy(feedback = feedback)
                is ChatScreenState.Processing -> currentState.copy(feedback = feedback)
                is ChatScreenState.VoiceSession -> currentState.copy(feedback = feedback)
                is ChatScreenState.Error -> currentState.copy(feedback = feedback)
            }
        }
    }

    /**
     * Handles user feedback for responses
     * @param interactionId The interaction ID to associate with the feedback
     * @param feedbackType The type of feedback ("positive" or "negative")
     */
    private fun handleFeedback(interactionId: String, feedbackType: String) {
        // Show feedback dialog based on the type
        val type = when (feedbackType) {
            ConciergeConstants.ChatInteraction.POSITIVE -> FeedbackType.POSITIVE
            ConciergeConstants.ChatInteraction.NEGATIVE -> FeedbackType.NEGATIVE
            else -> return
        }

        updateFeedback(Feedback(interactionId, type))
    }

    /**
     * Handles feedback submission from the dialog
     * @param feedback The feedback data
     */
    private fun handleFeedbackSubmission(feedback: Feedback) {
        val submissionState = stateRepository.state.value
        if (submissionState.resetInProgress) {
            Log.warning(ConciergeConstants.EXTENSION_NAME, TAG, "Feedback rejected while identity reset is pending.")
            return
        }
        val generation = submissionState.resetGeneration
        val feedbackWithConversationId = feedback.copy(conversationId = currentConversationId)
        // Update feedback state
        val feedbackState = when (feedback.feedbackType) {
            FeedbackType.POSITIVE -> FeedbackState.Positive
            FeedbackType.NEGATIVE -> FeedbackState.Negative
        }

        // Find and update the message with the feedback state
        _messages.update { currentMessages ->
            currentMessages.map { message ->
                if (message.interactionId == feedback.interactionId) {
                    message.copy(feedbackState = feedbackState)
                } else {
                    message
                }
            }
        }

        // Hide dialog
        updateFeedback(null)

        dispatchTrackingEvent(ConciergeTrackingEvent.FeedbackSubmitted(
            conversationId = currentConversationId ?: "",
            interactionId = feedback.interactionId,
            feedbackType = when (feedback.feedbackType) {
                FeedbackType.POSITIVE -> ConciergeConstants.ChatInteraction.POSITIVE
                FeedbackType.NEGATIVE -> ConciergeConstants.ChatInteraction.NEGATIVE
            },
            selectedOptions = feedback.selectedCategories,
            notes = feedback.notes
        ))

        // Send feedback to the conversation service
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            stateRepository.withConversation(generation) { }

            val success = chatService.sendFeedback(feedbackWithConversationId, generation)
            if (success) {
                Log.debug(
                    TAG,
                    "handleFeedbackSubmission",
                    "Feedback sent successfully for turnId: ${feedback.interactionId}, conversationId: ${feedbackWithConversationId.conversationId}"
                )
            } else {
                Log.warning(
                    TAG,
                    "handleFeedbackSubmission",
                    "Failed to send feedback for turnId: ${feedback.interactionId}, conversationId: ${feedbackWithConversationId.conversationId}"
                )
            }
        }
        feedbackJobs.add(job)
        job.invokeOnCompletion { feedbackJobs.remove(job) }
        job.start()
    }

    /**
     * Handles dismissing the feedback dialog
     */
    private fun handleDismissFeedbackDialog() {
        updateFeedback(null)
    }

    /**
     * Called when the text input state changes (e.g. user types or deletes text)
     * @param currentText The current text content being edited
     */
    internal fun onTextStateChanged(currentText: String) {
        if (stateRepository.state.value.resetInProgress) return
        _inputState.value = if (currentText.isNotEmpty()) {
            UserInputState.Editing(currentText)
        } else {
            UserInputState.Empty
        }
    }

    /**
     * Handles errors that occur during message processing
     * @param message The error message to display
     */
    private fun handleProcessingError(message: String) {
        Log.error(
            ConciergeConstants.EXTENSION_NAME,
            TAG,
            "Processing error: $message"
        )
        updateChatState { currentState ->
            // An open feedback dialog belongs to an earlier, completed turn - it's unrelated to
            // this failure, so carry it forward rather than silently closing it and discarding
            // whatever the user was part-way through entering.
            ChatScreenState.Error(DEFAULT_CONVERSATION_ERROR_MESSAGE, feedback = currentState.feedback)
        }
    }

    /**
     * Resets the chat to the initial idle state
     */
    private fun handleResetChat() {
        stopVoiceSession()
        updateChatState {
            ChatScreenState.Idle()
        }
        _inputState.update { UserInputState.Empty }
    }

    /**
     * Handles sending a user message
     * @param messageText The text of the message to send
     */
    private fun handleSendMessage(messageText: String) {
        if (messageText.isBlank()) return
        if (stateRepository.state.value.resetInProgress) {
            Log.warning(ConciergeConstants.EXTENSION_NAME, TAG, "Message rejected while identity reset is pending.")
            return
        }
        if (activeVoice != null) {
            Log.warning(ConciergeConstants.EXTENSION_NAME, TAG, "Message rejected while a voice conversation is running.")
            return
        }

        val contextSnapshot = stateRepository.captureXDMContext()
        pendingConversationRequests.incrementAndGet()
        val request = ConversationRequest.Chat(messageText, contextSnapshot)
        if (conversationRequests.trySend(request).isFailure) {
            pendingConversationRequests.decrementAndGet()
            Log.warning(
                ConciergeConstants.EXTENSION_NAME,
                TAG,
                "Unable to queue chat message because the conversation queue is full or closed."
            )
            handleProcessingError("Unable to queue chat message")
            return
        }

        if (_showWelcomeCard.value) {
            dismissWelcomeCard()
        }
        markUserAsReturning()
        _inputState.update { UserInputState.Empty }
        // Carry forward any feedback dialog left open on an earlier turn.
        updateChatState { currentState -> ChatScreenState.Processing(feedback = currentState.feedback) }
    }

    /**
     * Drains the shared conversation queue one request at a time.
     *
     * Every request is isolated: an escaping throw is contained here rather than ending the
     * `for` loop, because this coroutine is the only consumer of [conversationRequests]. Losing it
     * would strand every later chat message unprocessed and leave [pendingConversationRequests]
     * permanently above zero, so every later handoff would be rejected with `CHAT_IN_PROGRESS`
     * forever. A [CancellationException] is only allowed to stop the loop when this coroutine has
     * genuinely been cancelled (the ViewModel is going away).
     */
    private fun startConversationProcessor() {
        viewModelScope.launch {
            for (request in conversationRequests) {
                when (request) {
                    is ConversationRequest.Chat -> {
                        try {
                            supervisorScope {
                                val turn = async(start = CoroutineStart.LAZY) {
                                    val sessionId = withContext(sessionDispatcher) {
                                        stateRepository.withConversation(request.contextSnapshot.generation) {
                                            sessionManager.getSessionId()
                                        }
                                    }
                                    stateRepository.withConversation(request.contextSnapshot.generation) {
                                        val xdmFields = stateRepository.resolveXDMContext(request.contextSnapshot, sessionId)
                                        dispatchTrackingEvent(ConciergeTrackingEvent.QuerySubmitted(request.message, xdmFields))
                                    }
                                    val xdmFields = stateRepository.resolveXDMContext(request.contextSnapshot, sessionId)
                                    processChatRequest(request.message, xdmFields, sessionId, request.contextSnapshot)
                                }
                                currentChatJob = turn
                                turn.await()
                            }
                        } catch (e: CancellationException) {
                            if (!isActive) throw e
                            Log.warning(
                                ConciergeConstants.EXTENSION_NAME,
                                TAG,
                                "Chat request was cancelled: ${e.message}"
                            )
                            resetProcessingStateToIdle()
                        } catch (e: Exception) {
                            Log.warning(
                                ConciergeConstants.EXTENSION_NAME,
                                TAG,
                                "Chat request failed unexpectedly: ${e.message}"
                            )
                            handleProcessingError("Unable to prepare chat request: ${e.message}")
                        } finally {
                            currentChatJob = null
                            pendingConversationRequests.decrementAndGet()
                        }
                    }
                    is ConversationRequest.DataHandoff -> {
                        try {
                            processDataHandoffRequest(request)
                        } catch (e: CancellationException) {
                            request.complete(
                                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION)
                            )
                            if (!isActive) throw e
                            Log.warning(
                                ConciergeConstants.EXTENSION_NAME,
                                TAG,
                                "Data handoff request was cancelled: ${e.message}"
                            )
                            resetProcessingStateToIdle()
                        } catch (e: Exception) {
                            Log.warning(
                                ConciergeConstants.EXTENSION_NAME,
                                TAG,
                                "Data handoff request failed unexpectedly: ${e.message}"
                            )
                            request.complete(
                                DataHandoffDeliveryResult.Failed(
                                    ConciergeDataHandoffRejectReason.DELIVERY_FAILED,
                                    e.message
                                )
                            )
                            resetProcessingStateToIdle()
                        } finally {
                            request.releaseReservation()
                        }
                    }
                }
            }
        }
    }

    /**
     * Runs [block], rethrowing [CancellationException] but reporting any other exception via
     * [handleConversationError] and returning [onError]'s value instead.
     */
    private suspend fun <T> reportingConversationErrors(
        errorPrefix: String,
        onError: () -> T,
        block: suspend () -> T
    ): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleConversationError("$errorPrefix: ${e.message}")
        onError()
    }

    private suspend fun processChatRequest(
        messageText: String,
        xdmFields: Map<String, Any>,
        sessionId: String,
        contextSnapshot: ConciergeStateRepository.XdmContextSnapshot
    ) {
        val generation = contextSnapshot.generation
        stateRepository.withConversation(generation) { }
        responseStartedDispatched = false

        appendUserMessage(messageText)

        // Transition to processing state, carrying forward any feedback dialog left open on an
        // earlier turn.
        updateChatState { currentState ->
            ChatScreenState.Processing(feedback = currentState.feedback)
        }

        reportingConversationErrors("Failed to send message", onError = {}) {
            // The OS can drop the streaming connection while the app is in the background. Rather
            // than greeting the user with an error when they return, resend the question once the
            // app is back in the foreground. Only one resend is attempted per message.
            var resendAvailable = true
            var attemptSessionId = sessionId
            var attemptXdmFields = xdmFields
            while (true) {
                chatAttemptBackgrounded = isAppInBackground.value
                val result = streamConversation(
                    chatService.chat(messageText.trim(), attemptXdmFields, attemptSessionId).onEach {
                        stateRepository.withConversation(generation) { }
                    },
                    isDataHandoff = false,
                    resendAvailable = resendAvailable,
                    attemptBackgrounded = { chatAttemptBackgrounded }
                )
                if (result !is ConversationStreamResult.Interrupted) break
                resendAvailable = false
                isAppInBackground.first { !it }
                stateRepository.withConversation(generation) { }
                // The app may have stayed in the background past the session timeout. Sending on
                // the expired session would also revive it, since every request refreshes its
                // activity timestamp, so resend on a new session with that session's XDM context.
                val activeSessionId = withContext(sessionDispatcher) {
                    stateRepository.withConversation(generation) { sessionManager.currentSessionIdOrNull() }
                }
                if (activeSessionId != attemptSessionId) {
                    attemptSessionId = withContext(sessionDispatcher) {
                        stateRepository.withConversation(generation) { sessionManager.getSessionId() }
                    }
                    attemptXdmFields = stateRepository.resolveXDMContext(contextSnapshot, attemptSessionId)
                    Log.debug(
                        ConciergeConstants.EXTENSION_NAME,
                        TAG,
                        "Session expired while the app was in the background; resending on a new session."
                    )
                }
                // The discarded attempt may already have reported ResponseStarted; the resend is
                // a new interaction, so let it report its own.
                responseStartedDispatched = false
                Log.debug(
                    ConciergeConstants.EXTENSION_NAME,
                    TAG,
                    "Resending chat message interrupted while the app was in the background."
                )
            }
        }
    }

    /**
     * Called when the host app moves to the background (process lifecycle `ON_STOP`).
     *
     * A voice conversation keeps running only if its transport continues in the background and
     * the session has already called `connect`, which started the microphone while the app was in
     * the foreground. Any other conversation is stopped, including one still waiting for its
     * credentials or its session start: Android does not let it start the microphone from the
     * background.
     */
    private fun onAppBackgrounded() {
        isAppInBackground.value = true
        chatAttemptBackgrounded = true
        if (activeVoice?.session?.continuesInBackground != true) {
            stopVoiceSession()
        }
    }

    /**
     * Called when the host app returns to the foreground (process lifecycle `ON_START`). Resumes a
     * chat turn waiting to be resent after its connection dropped in the background.
     */
    private fun onAppForegrounded() {
        isAppInBackground.value = false
    }

    private fun appendUserMessage(messageText: String) {
        _messages.update { currentMessages ->
            currentMessages + ChatMessage(
                content = MessageContent.Text(messageText),
                isFromUser = true,
                timestamp = System.currentTimeMillis()
            )
        }
    }

    /**
     * Appends [messageText] as an agent-styled bubble.
     *
     * Used for a data handoff's `localMessage`. It is deliberately *not* a user message: nobody
     * typed it, app code fired the handoff after some real-world event, so attributing it to the
     * user misrepresents the transcript and makes the recommendations that follow read as though
     * the user asked for them. Matches the iOS SDK, which appends the same string with
     * `.basic(isUserMessage: false)`.
     *
     * Marked [ChatMessage.sseComplete] because it is static, complete copy that never streams,
     * and left feedback-ineligible - it is host-supplied text, not a model response.
     */
    private fun appendAgentMessage(messageText: String) {
        _messages.update { currentMessages ->
            currentMessages + ChatMessage(
                content = MessageContent.Text(messageText),
                isFromUser = false,
                timestamp = System.currentTimeMillis(),
                sseComplete = true
            )
        }
    }

    internal fun enqueueDataHandoff(
        result: ConciergeDataHandoffEvent,
        completion: (DataHandoffDeliveryResult) -> Unit
    ) {
        if (!isDataHandoffSessionActive || stateRepository.state.value.resetInProgress) {
            completion(DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION))
            return
        }
        if (!reserveDataHandoffSlot()) {
            completion(DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.CHAT_IN_PROGRESS))
            return
        }

        // Capture the held context here rather than when the processor picks the request up, so
        // that a chat turn and a data handoff both snapshot at submit time. Otherwise an
        // updateXDMContext made after sendDataHandoff returns could still land in this handoff.
        val contextSnapshot = stateRepository.captureXDMContext()

        val request = ConversationRequest.DataHandoff(
            result,
            contextSnapshot,
            completion,
            { handoff -> if (currentDataHandoff === handoff) currentDataHandoff = null },
            { pendingConversationRequests.decrementAndGet() }
        )
        currentDataHandoff = request
        if (!isDataHandoffSessionActive || stateRepository.state.value.resetInProgress) {
            request.releaseReservation()
            request.complete(DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION))
            return
        }
        // Mark the chat busy as soon as the slot is reserved rather than waiting for the processor
        // to pick the request up. Between those two points the reservation already rejects further
        // handoffs with CHAT_IN_PROGRESS, so leaving the composer enabled would let a chat message
        // slip into the queue behind the handoff and sit there - cleared from the input and absent
        // from the transcript - until the handoff's turn finished.
        updateChatState { currentState -> ChatScreenState.Processing(feedback = currentState.feedback) }
        request.timeoutJob = viewModelScope.launch {
            delay(ConciergeConstants.DataHandoff.DELIVERY_TIMEOUT_MS)
            request.timeout()
        }
        // The request can be completed (e.g. by deactivation) before the assignment above lands,
        // in which case markCompleted cancelled a still-null job; cancel it here instead so the
        // timer doesn't outlive the request it was bounding.
        if (request.isCompleted) {
            request.timeoutJob?.cancel()
        }
        if (conversationRequests.trySend(request).isFailure) {
            request.releaseReservation()
            request.complete(DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_FAILED))
            resetProcessingStateToIdle()
        }
    }

    private fun reserveDataHandoffSlot(): Boolean = pendingConversationRequests.compareAndSet(0, 1)

    private suspend fun processDataHandoffRequest(request: ConversationRequest.DataHandoff) {
        stateRepository.withConversation(request.contextSnapshot.generation) { }
        // enqueueDataHandoff marks the chat busy when it reserves the slot, so both of these
        // early exits have to hand the composer back - nothing further in this function runs to
        // do it for them, and a stuck Processing state outlives the handoff and the chat session.
        if (request.isCompleted) {
            resetProcessingStateToIdle()
            return
        }
        if (!isDataHandoffSessionActive) {
            request.releaseReservation()
            request.complete(DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION))
            resetProcessingStateToIdle()
            return
        }

        val sessionId = withContext(sessionDispatcher) {
            stateRepository.withConversation(request.contextSnapshot.generation) { sessionManager.getSessionId() }
        }
        if (request.isCompleted || !isDataHandoffSessionActive) {
            request.releaseReservation()
            request.complete(DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION))
            resetProcessingStateToIdle()
            return
        }
        stateRepository.withConversation(request.contextSnapshot.generation) { }
        val mergedXdmFields = stateRepository.mergeXdmFields(
            stateRepository.resolveXDMContext(request.contextSnapshot, sessionId),
            request.handoff.xdmFields
        )
        responseStartedDispatched = false
        request.handoff.localMessage?.let(::appendAgentMessage)
        // Carry forward any feedback dialog left open on an earlier turn.
        updateChatState { currentState ->
            ChatScreenState.Processing(feedback = currentState.feedback)
        }

        val result = try {
            supervisorScope {
                val responseJob = async {
                    val conversation = chatService.sendDataHandoff(
                        request.handoff.routingHint,
                        mergedXdmFields,
                        sessionId
                    )
                    val timedConversation = if (conversation is RequestStartedFlow<*>) {
                        @Suppress("UNCHECKED_CAST")
                        (conversation as RequestStartedFlow<ParsedConversationMessage>)
                            .onRequestStarted { request.armFirstChunkTimeout(viewModelScope) }
                    } else {
                        // Custom/debug services have no request-preparation boundary. Their flow
                        // starts the request when collection starts, so arm the cap there.
                        conversation.onStart { request.armFirstChunkTimeout(viewModelScope) }
                    }
                    streamConversation(
                        timedConversation.onEach {
                            stateRepository.withConversation(request.contextSnapshot.generation) { }
                        },
                        isDataHandoff = true
                    )
                }
                request.requestJob = responseJob
                if (request.isCompleted) {
                    responseJob.cancel()
                }
                when (val streamResult = responseJob.await()) {
                    is ConversationStreamResult.Delivered -> DataHandoffDeliveryResult.Delivered
                    is ConversationStreamResult.Empty ->
                        DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.EMPTY_RESPONSE)
                    is ConversationStreamResult.Failed ->
                        DataHandoffDeliveryResult.Failed(
                            ConciergeDataHandoffRejectReason.DELIVERY_FAILED,
                            streamResult.detail
                        )
                    // Handoffs never opt into background recovery; mapped for exhaustiveness.
                    is ConversationStreamResult.Interrupted ->
                        DataHandoffDeliveryResult.Failed(
                            ConciergeDataHandoffRejectReason.DELIVERY_FAILED,
                            streamResult.detail
                        )
                }
            }
        } catch (e: CancellationException) {
            if (request.isCompleted) {
                // streamConversation already removed this turn's placeholder and partial response.
                // Handoff failures stay silent; localMessage was appended before turnStartIndex
                // and remains visible, matching iOS.
                if (request.timedOut) {
                    handleConversationError(
                        "Data handoff timed out",
                        renderInTranscript = false
                    )
                } else {
                    resetProcessingStateToIdle()
                }
                return
            }
            request.releaseReservation()
            request.complete(DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION))
            throw e
        } catch (e: Exception) {
            // Reached only when the service call throws synchronously before streamConversation
            // runs, so this turn has nothing in the transcript yet beyond localMessage.
            Log.warning(
                ConciergeConstants.EXTENSION_NAME,
                TAG,
                "Failed to forward data handoff (routingHint=${request.handoff.routingHint}): ${e.message}"
            )
            handleConversationError(
                "Failed to forward data handoff: ${e.message}",
                renderInTranscript = false
            )
            DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_FAILED, e.message)
        } finally {
            request.requestJob = null
        }
        request.completeAfterReleasingReservation(result)
    }

    /**
     * Consumes a conversation stream into the transcript.
     *
     * A failure - a mid-stream ERROR frame or a thrown exception - is always a finished turn. For
     * typed chat, the whole turn is replaced with generic error copy. For a data handoff, everything
     * added by the streamed response is removed and failure UX is left to the host app. The caller's
     * completion callback still reports the typed rejection reason.
     *
     * @param isDataHandoff when true, failures, empty responses, and cancellations roll back
     * everything the streamed response added and leave no failure bubble. Any `localMessage`
     * remains because it was already shown before this turn began. Chat instead renders its
     * failures, and treats a response with nothing renderable (no visible text and no accepted
     * element) as one, so its placeholder is never left behind.
     * @param resendAvailable whether the caller can still resend a typed chat turn that was
     * interrupted while the app was in the background.
     * @param attemptBackgrounded whether the app was in the background at any point during this
     * typed chat attempt. Such an attempt is interrupted when it fails with a transport
     * [IOException] (not a [ConciergeHttpStatusException], which is a deliberate server rejection)
     * or its stream ends without the COMPLETED state the service sends on every successful
     * response. When [resendAvailable], the turn is rolled back without rendering an error and
     * [ConversationStreamResult.Interrupted] is returned so the caller can resend it; otherwise the
     * normal error is shown rather than presenting a partial answer as final. A transport failure
     * after the COMPLETED response arrived ends a typed chat turn as if the stream had closed
     * cleanly: the delivered answer is kept, and an empty response gets the empty-response handling.
     */
    private suspend fun streamConversation(
        conversation: Flow<ParsedConversationMessage>,
        isDataHandoff: Boolean,
        resendAvailable: Boolean = false,
        attemptBackgrounded: () -> Boolean = { false }
    ): ConversationStreamResult {
        currentTurnId = "turn-${++turnSequence}"
        currentTurnInteractionId = null
        val contentBuilder = StringBuilder()
        var hasVisibleContent = false
        var hasCompleted = false
        var completedPromptSuggestions = emptyList<String>()
        var hasError = false
        var failureDetail: String? = null

        // Snapshot the transcript length before this turn adds anything, so a cancelled or empty
        // turn can be rolled back completely. appendOrderedElementMessages can append more than
        // one trailing message for a single turn - one message per CTA, plus a card-carousel
        // message - so removing only the last message can leave some of them on screen after a
        // turn the caller was told failed.
        val turnStartIndex = _messages.value.size

        // Create an empty assistant message once the request reaches the front of the queue.
        val assistantMessage = ChatMessage(
            content = MessageContent.Text(""),
            isFromUser = false,
            timestamp = System.currentTimeMillis(),
            citations = emptyList()
        )
        _messages.update { currentMessages -> currentMessages + assistantMessage }

        // Ends a turn that wasn't failed or interrupted: with what it rendered, or as an empty
        // response. Shared by a cleanly closed stream and one whose teardown failed after COMPLETED.
        fun finishTurn(): ConversationStreamResult {
            if (hasVisibleContent) {
                finishConversation()
                return ConversationStreamResult.Delivered
            }
            // Nothing renderable: no text, and no element was accepted (e.g. only custom
            // elements without a registered renderer). Never leave the placeholder behind.
            if (isDataHandoff) {
                // The caller receives EMPTY_RESPONSE; the transcript stays unchanged and
                // the host app owns failure UX.
                Log.warning(
                    ConciergeConstants.EXTENSION_NAME,
                    TAG,
                    "Conversation completed with no renderable content"
                )
                truncateMessagesTo(turnStartIndex)
                resetProcessingStateToIdle()
            } else {
                // A typed chat turn shows the standard error copy, like an ERROR frame, plus
                // any follow-up suggestions the response supplied.
                _messages.update { currentMessages ->
                    currentMessages.take(turnStartIndex) + assistantMessage
                }
                disposeRemovedNativeCards()
                handleConversationError(
                    "Conversation completed with no renderable content",
                    promptSuggestions = completedPromptSuggestions
                )
            }
            return ConversationStreamResult.Empty
        }

        return try {
            conversation.takeWhile { parsedMessage ->
                // Any emission proves the service isn't wedged, so stand the first-chunk cap down
                // and let the turn ceiling alone bound the rest of the response.
                if (isDataHandoff) {
                    currentDataHandoff?.noteChunkReceived()
                }
                if (parsedMessage.state == ConversationState.ERROR) {
                    hasError = true
                    failureDetail = parsedMessage.messageContent.ifBlank { null }
                    // A partial response may have already appended ordered-element messages
                    // (cards, CTAs) before this error arrived on the same stream. Roll the whole
                    // turn back to a single fresh placeholder so typed chat can replace it with
                    // generic error copy. Handoffs remove that placeholder below and stay silent.
                    if (isDataHandoff) {
                        truncateMessagesTo(turnStartIndex)
                        handleConversationError(
                            "Conversation error: ${parsedMessage.messageContent}",
                            renderInTranscript = false
                        )
                    } else {
                        _messages.update { currentMessages ->
                            currentMessages.take(turnStartIndex) + assistantMessage
                        }
                        disposeRemovedNativeCards()
                        onParsedMessage(parsedMessage, contentBuilder)
                    }
                    false
                } else {
                    true
                }
            }.collect { parsedMessage ->
                val renderedContent = onParsedMessage(parsedMessage, contentBuilder)
                hasVisibleContent = hasVisibleContent || renderedContent
                hasCompleted = hasCompleted || parsedMessage.state == ConversationState.COMPLETED
                if (parsedMessage.state == ConversationState.COMPLETED) {
                    completedPromptSuggestions = parsedMessage.promptSuggestions
                }
            }
            when {
                hasError -> ConversationStreamResult.Failed(failureDetail)
                !isDataHandoff && !hasCompleted && attemptBackgrounded() -> {
                    // A connection closed cleanly mid-response (EOF without COMPLETED) is as
                    // incomplete as one that threw, so don't present the partial answer as final.
                    Log.warning(
                        ConciergeConstants.EXTENSION_NAME,
                        TAG,
                        "Conversation stream ended before completion while the app was in the background"
                    )
                    if (resendAvailable) {
                        truncateMessagesTo(turnStartIndex)
                        ConversationStreamResult.Interrupted("Stream ended before completion")
                    } else {
                        // Roll back to a single fresh placeholder for the error copy, as for an
                        // ERROR state, since the partial response may have appended cards or CTAs.
                        _messages.update { currentMessages ->
                            currentMessages.take(turnStartIndex) + assistantMessage
                        }
                        disposeRemovedNativeCards()
                        handleConversationError("Stream ended before completion")
                        ConversationStreamResult.Failed("Stream ended before completion")
                    }
                }
                else -> finishTurn()
            }
        } catch (e: CancellationException) {
            // This turn's content is streamConversation's responsibility, so roll it back here for
            // a handoff (e.g. timeout/deactivation cancellation) before propagating. Chat keeps its
            // partial content (its scope is usually shutting down).
            if (isDataHandoff) {
                truncateMessagesTo(turnStartIndex)
            }
            throw e
        } catch (e: Exception) {
            val isTransportFailure = e is IOException && e !is ConciergeHttpStatusException
            if (!isDataHandoff && isTransportFailure && hasCompleted) {
                // The response arrived in full (and ResponseCompleted was reported); only the
                // trailing connection teardown failed, so end the turn exactly as if the stream had
                // closed cleanly rather than replacing it with a transport error or resending it.
                Log.debug(
                    ConciergeConstants.EXTENSION_NAME,
                    TAG,
                    "Conversation stream dropped after the response completed: ${e.message}"
                )
                return finishTurn()
            }
            if (!isDataHandoff && isTransportFailure && resendAvailable && attemptBackgrounded()) {
                Log.warning(
                    ConciergeConstants.EXTENSION_NAME,
                    TAG,
                    "Conversation stream interrupted while the app was in the background: ${e.message}"
                )
                truncateMessagesTo(turnStartIndex)
                return ConversationStreamResult.Interrupted(e.message)
            }
            if (isDataHandoff) {
                truncateMessagesTo(turnStartIndex)
            }
            handleConversationError(
                "Failed to process response: ${e.message}",
                renderInTranscript = !isDataHandoff
            )
            ConversationStreamResult.Failed(e.message)
        }
    }

    /**
     * Truncates the transcript back to [index], dropping everything a turn added. Used to roll
     * back an empty or canceled data handoff turn in one step, rather than removing a fixed
     * number of trailing messages.
     */
    private fun truncateMessagesTo(index: Int) {
        _messages.update { currentMessages ->
            if (index in 0..currentMessages.size) currentMessages.take(index) else currentMessages
        }
        disposeRemovedNativeCards()
    }

    /** Disposes native cards whose transcript message was rolled back. */
    private fun disposeRemovedNativeCards() {
        nativeCards.disposeAllExcept(
            _messages.value.mapNotNullTo(HashSet()) { (it.content as? MessageContent.NativeCard)?.cardId }
        )
    }

    private fun finishConversation() {
        updateChatState { currentState ->
            when (currentState) {
                is ChatScreenState.Processing -> ChatScreenState.Idle(feedback = currentState.feedback)
                else -> currentState
            }
        }
    }

    /**
     * Handles parsed event data by extracting conversation messages and updating the UI
     *
     * @param parsedMessage The parsed conversation message
     * @param contentBuilder StringBuilder tracking the full content
     * @return whether this update added renderable content to the transcript.
     */
    private fun onParsedMessage(
        parsedMessage: ParsedConversationMessage,
        contentBuilder: StringBuilder
    ): Boolean {
        Log.debug(
            ConciergeConstants.EXTENSION_NAME,
            TAG,
            "Parsed message: ${parsedMessage.messageContent}, state: ${parsedMessage.state}"
        )

        // Follow the backend's current conversationId rather than pinning to the first value
        // ever seen - the backend rolls the session after an idle timeout, after which it
        // answers on a new conversation, and pinning would tag later turns' tracking events and
        // feedback with a conversation that has already ended.
        parsedMessage.conversationId?.let { conversationId ->
            if (currentConversationId != conversationId) {
                currentConversationId = conversationId
                Log.debug(TAG, "onParsedMessage", "Captured conversationId: $conversationId")
            }
        }
        parsedMessage.interactionId?.let { currentTurnInteractionId = it }

        return when (parsedMessage.state) {
            ConversationState.IN_PROGRESS -> {
                val hasVisibleContent = parsedMessage.messageContent.isNotBlank()
                if (!responseStartedDispatched && hasVisibleContent) {
                    responseStartedDispatched = true
                    dispatchTrackingEvent(ConciergeTrackingEvent.ResponseStarted(
                        conversationId = currentConversationId ?: "",
                        interactionId = parsedMessage.interactionId ?: ""
                    ))
                }
                appendToAssistantMessage(parsedMessage, contentBuilder)
                hasVisibleContent
            }

            ConversationState.COMPLETED -> {
                // For COMPLETED state, replace content if there is text or ordered elements.
                // If both are absent, keep existing streamed content and just transition to Idle.
                val hasVisibleContent = replaceAssistantMessageContent(parsedMessage)
                // Ensure ResponseStarted precedes ResponseCompleted even if the server jumped
                // straight to COMPLETED without an IN_PROGRESS chunk.
                if (!responseStartedDispatched && hasVisibleContent) {
                    responseStartedDispatched = true
                    dispatchTrackingEvent(ConciergeTrackingEvent.ResponseStarted(
                        conversationId = currentConversationId ?: "",
                        interactionId = parsedMessage.interactionId ?: ""
                    ))
                }
                dispatchTrackingEvent(ConciergeTrackingEvent.ResponseCompleted(
                    conversationId = currentConversationId ?: "",
                    interactionId = parsedMessage.interactionId ?: ""
                ))
                updateChatState { currentState ->
                    when (currentState) {
                        is ChatScreenState.Processing -> ChatScreenState.Idle(
                            feedback = currentState.feedback
                        )
                        else -> currentState
                    }
                }
                hasVisibleContent
            }

            ConversationState.ERROR -> {
                handleConversationError("Conversation error: ${parsedMessage.messageContent}")
                false
            }

            else -> {
                appendToAssistantMessage(parsedMessage, contentBuilder)
                parsedMessage.messageContent.isNotBlank()
            }
        }
    }

    /**
     * Appends new content to the assistant message
     * @param parsedMessage The parsed message containing content
     * @param contentBuilder StringBuilder tracking the full content
     */
    private fun appendToAssistantMessage(
        parsedMessage: ParsedConversationMessage,
        contentBuilder: StringBuilder
    ) {
        if (parsedMessage.messageContent.isNotBlank()) {
            contentBuilder.append(parsedMessage.messageContent)
        }

        // Create text-only message content for streaming updates
        val messageContent = MessageContent.Text(contentBuilder.toString())

        Log.debug(
            ConciergeConstants.EXTENSION_NAME,
            TAG,
            "Appending text content with length (${contentBuilder.length} chars)"
        )

        // Use the interactionId as the turnId for feedback
        updateAssistantMessageContent(messageContent, interactionId = parsedMessage.interactionId)
    }

    /**
     * Replaces the assistant message content with the final complete message
     *
     * @param parsedMessage The parsed message containing the final complete content
     * @return whether the final content contains text or accepted render targets.
     */
    private fun replaceAssistantMessageContent(parsedMessage: ParsedConversationMessage): Boolean {
        if (hasElementCandidates(parsedMessage)) {
            // Native cards are activated here, once the turn has completed.
            val renderTargets = resolveElementRenderTargets(parsedMessage)
            if (renderTargets.isEmpty() && parsedMessage.messageContent.isBlank()) {
                setLastAssistantMessageSseComplete(parsedMessage.feedbackEligible)
                return false
            }
            if (parsedMessage.messageContent.isNotEmpty()) {
                // Text + ordered elements: keep the text message, then append elements.
                // Suppress interactionId (and thus feedback controls) when CTAs are present —
                // service-intent responses are deterministic and don't warrant thumbs up/down.
                val hasCtas = parsedMessage.orderedElements.any { it is ParsedMultimodalItem.Cta }
                Log.debug(
                    ConciergeConstants.EXTENSION_NAME,
                    TAG,
                    "Replacing with final Text message (${parsedMessage.messageContent.length} chars), then appending ${parsedMessage.orderedElements.size} ordered elements."
                )
                updateAssistantMessageContent(
                    MessageContent.Text(parsedMessage.messageContent),
                    // Suggestions go on an element row when there is one (see appendOrderedElementMessages).
                    parsedMessage.promptSuggestions.takeIf { renderTargets.isEmpty() }.orEmpty(),
                    parsedMessage.sources,
                    interactionId = if (hasCtas) null else parsedMessage.interactionId,
                    sseComplete = true,
                    feedbackEligible = if (hasCtas) false else parsedMessage.feedbackEligible,
                    linkHints = parsedMessage.linkHints
                )
            } else {
                // No text, ordered elements only: remove the streaming placeholder so feedback
                // controls don't appear on an empty bubble.
                Log.debug(
                    ConciergeConstants.EXTENSION_NAME,
                    TAG,
                    "No text content, removing placeholder and appending ${renderTargets.size} ordered elements."
                )
                removeLastAssistantPlaceholder()
            }
            appendOrderedElementMessages(renderTargets, parsedMessage.promptSuggestions)
            return parsedMessage.messageContent.isNotBlank() || renderTargets.isNotEmpty()
        } else {
            if (parsedMessage.messageContent.isBlank() && parsedMessage.multimodalElements.isEmpty()) {
                setLastAssistantMessageSseComplete(parsedMessage.feedbackEligible)
                return false
            }
            // Legacy path: text-only or mixed message
            val messageContent = if (parsedMessage.multimodalElements.isEmpty()) {
                MessageContent.Text(parsedMessage.messageContent)
            } else {
                MessageContent.Mixed(
                    text = parsedMessage.messageContent,
                    multimodalElements = parsedMessage.multimodalElements
                )
            }

            val logMessage = if (parsedMessage.multimodalElements.isEmpty()) {
                "Replacing with final Text message with length (${parsedMessage.messageContent.length} chars)"
            } else {
                "Replacing with final Mixed message with text (${parsedMessage.messageContent.length} chars) and ${parsedMessage.multimodalElements.size} multimodal elements."
            }

            Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, logMessage)

            updateAssistantMessageContent(
                messageContent,
                parsedMessage.promptSuggestions,
                parsedMessage.sources,
                parsedMessage.interactionId,
                sseComplete = true,
                feedbackEligible = parsedMessage.feedbackEligible,
                linkHints = parsedMessage.linkHints
            )
            return true
        }
    }

    /** How one response element is placed in the transcript. */
    private sealed class ElementRenderTarget {
        data class BuiltInCard(val element: MultimodalElement) : ElementRenderTarget()
        data class Cta(val button: CtaButton) : ElementRenderTarget()
        data class NativeCard(val cardId: String) : ElementRenderTarget()
    }

    /** True when elements need resolution before their visibility can be determined. */
    private fun hasElementCandidates(parsedMessage: ParsedConversationMessage): Boolean =
        parsedMessage.orderedElements.isNotEmpty() ||
            parsedMessage.rawElements.any { it.type == CUSTOM_ELEMENT_TYPE }

    /**
     * Routes custom elements only to their registered renderer; other elements use their parsed
     * built-in representation. Custom elements without an accepted renderer are omitted.
     */
    private fun resolveElementRenderTargets(parsedMessage: ParsedConversationMessage): List<ElementRenderTarget> {
        // Services that only fill orderedElements (no raw dictionaries) keep built-in rendering.
        if (parsedMessage.rawElements.isEmpty()) {
            return parsedMessage.orderedElements.map(::toBuiltInRenderTarget)
        }
        return parsedMessage.rawElements.mapNotNull { element ->
            if (element.type != CUSTOM_ELEMENT_TYPE) return@mapNotNull element.parsedBuiltIn?.let(::toBuiltInRenderTarget)
            val rendererId = element.rendererId ?: return@mapNotNull null
            if (!nativeCards.hasRenderer(rendererId)) {
                Log.warning(
                    ConciergeConstants.EXTENSION_NAME,
                    TAG,
                    "Dropping custom element ${element.position + 1}: no renderer registered for rendererId '$rendererId'."
                )
                return@mapNotNull null
            }
            when (val activation = nativeCards.activate(toActivationRequest(element))) {
                is NativeCardController.ActivationResult.Activated -> ElementRenderTarget.NativeCard(activation.cardId)
                // Already in the transcript from an earlier pass over this same response.
                is NativeCardController.ActivationResult.AlreadyActive -> null
                NativeCardController.ActivationResult.Rejected -> null
            }
        }
    }

    private fun toActivationRequest(element: RawMultimodalElement) = NativeCardController.ActivationRequest(
        element = element.payload,
        rendererId = element.rendererId.orEmpty(),
        turnId = currentTurnId,
        sessionId = sessionManager.currentSessionIdOrNull(),
        conversationId = currentConversationId,
        interactionId = currentTurnInteractionId,
        position = element.position
    )

    private fun toBuiltInRenderTarget(item: ParsedMultimodalItem): ElementRenderTarget = when (item) {
        is ParsedMultimodalItem.Card -> ElementRenderTarget.BuiltInCard(item.element)
        is ParsedMultimodalItem.Cta -> ElementRenderTarget.Cta(item.button)
    }

    /**
     * Appends one message per render target, in response order.
     * - Built-in product cards are batched into one Mixed message at the first one's position.
     * - Each CTA becomes its own CtaButton message.
     * - Each native card becomes its own NativeCard message; it is never merged into a carousel.
     *
     * Prompt suggestions are never dropped: they go on the product-card message, else on the last
     * native card, else on the last CTA. With no element rows, the turn's text message carries them.
     */
    private fun appendOrderedElementMessages(
        renderTargets: List<ElementRenderTarget>,
        promptSuggestions: List<String> = emptyList()
    ) {
        val builtInCardElements = renderTargets
            .filterIsInstance<ElementRenderTarget.BuiltInCard>()
            .map { it.element }
        var cardMessageAppended = false

        if (builtInCardElements.isNotEmpty()) {
            val displayMode = if (builtInCardElements.size == 1) "single" else "carousel"
            val elementDicts = builtInCardElements.map { element -> buildCardElementDict(element.content) }
            dispatchTrackingEvent(ConciergeTrackingEvent.CardsRendered(displayMode, elementDicts))
        }

        val suggestionsIndex = when {
            builtInCardElements.isNotEmpty() -> renderTargets.indexOfFirst { it is ElementRenderTarget.BuiltInCard }
            renderTargets.any { it is ElementRenderTarget.NativeCard } -> renderTargets.indexOfLast { it is ElementRenderTarget.NativeCard }
            else -> renderTargets.indexOfLast { it is ElementRenderTarget.Cta }
        }
        val newMessages = mutableListOf<ChatMessage>()
        renderTargets.forEachIndexed { index, element ->
            val suggestions = if (index == suggestionsIndex) promptSuggestions else emptyList()
            val message = when (element) {
                is ElementRenderTarget.Cta -> ChatMessage(
                    content = MessageContent.CtaButton(element.button),
                    isFromUser = false,
                    timestamp = System.currentTimeMillis(),
                    sseComplete = true,
                    promptSuggestions = suggestions
                )
                is ElementRenderTarget.BuiltInCard -> if (cardMessageAppended) {
                    null
                } else {
                    cardMessageAppended = true
                    ChatMessage(
                        content = MessageContent.Mixed(text = "", multimodalElements = builtInCardElements),
                        isFromUser = false,
                        timestamp = System.currentTimeMillis(),
                        sseComplete = true,
                        promptSuggestions = suggestions
                    )
                }
                is ElementRenderTarget.NativeCard -> ChatMessage(
                    content = MessageContent.NativeCard(element.cardId),
                    isFromUser = false,
                    timestamp = System.currentTimeMillis(),
                    sseComplete = true,
                    promptSuggestions = suggestions
                )
            } ?: return@forEachIndexed
            newMessages += message
        }
        if (newMessages.isNotEmpty()) {
            _messages.update { it + newMessages }
        }
    }

    /**
     * Updates the assistant message content in the UI
     * @param content The new content for the assistant message
     * @param promptSuggestions Optional prompt suggestions to include with the message
     * @param sources Optional sources to include with the message
     * @param interactionId Optional interaction ID from the backend to use as a turnId for feedback
     * @param sseComplete True when SSE stream has completed for this message
     */
    private fun updateAssistantMessageContent(
        content: MessageContent,
        promptSuggestions: List<String> = emptyList(),
        sources: List<Citation> = emptyList(),
        interactionId: String? = null,
        sseComplete: Boolean? = null,
        feedbackEligible: Boolean? = null,
        linkHints: List<LinkHint> = emptyList()
    ) {
        // Pre-compute unique citations once to avoid redundant processing
        val uniqueSources = if (sources.isNotEmpty()) {
            CitationUtils.createUniqueSources(sources)
        } else {
            null
        }

        _messages.update { existingMessages ->
            val lastIndex = existingMessages.lastIndex
            if (lastIndex >= 0 && !existingMessages[lastIndex].isFromUser) {
                val updatedMessages = existingMessages.toMutableList()
                val lastAssistantMessage = existingMessages[lastIndex]
                updatedMessages[lastIndex] = lastAssistantMessage.copy(
                    content = content,
                    promptSuggestions = promptSuggestions,
                    citations = sources,
                    uniqueCitations = uniqueSources,
                    interactionId = interactionId,
                    sseComplete = sseComplete ?: lastAssistantMessage.sseComplete,
                    feedbackEligible = feedbackEligible ?: lastAssistantMessage.feedbackEligible,
                    linkHints = linkHints
                )
                updatedMessages
            } else {
                existingMessages
            }
        }
    }

    /** Removes the trailing assistant placeholder after an ordered-elements-only response. */
    private fun removeLastAssistantPlaceholder() {
        _messages.update { existingMessages ->
            val lastIndex = existingMessages.lastIndex
            if (lastIndex >= 0 && !existingMessages[lastIndex].isFromUser) {
                existingMessages.dropLast(1)
            } else {
                existingMessages
            }
        }
    }

    private fun setLastAssistantMessageSseComplete(feedbackEligible: Boolean = false) {
        _messages.update { existing ->
            val lastIdx = existing.lastIndex
            if (lastIdx >= 0 && !existing[lastIdx].isFromUser) {
                existing.toMutableList().apply {
                    set(lastIdx, this[lastIdx].copy(sseComplete = true, feedbackEligible = feedbackEligible))
                }
            } else existing
        }
    }

    /**
     * Handles errors during conversation
     * @param errorMessage The error message to display
     * @param promptSuggestions suggestions the response supplied, shown under the error copy.
     */
    private fun handleConversationError(
        errorMessage: String,
        renderInTranscript: Boolean = true,
        promptSuggestions: List<String> = emptyList()
    ) {
        // Keep the raw technical detail for diagnostics (logs + telemetry only)...
        Log.error(ConciergeConstants.EXTENSION_NAME, TAG, "Conversation error: $errorMessage")
        dispatchTrackingEvent(ConciergeTrackingEvent.ErrorOccurred(errorMessage))
        if (renderInTranscript) {
            // Never surface the raw exception to the user. Show generic copy instead.
            renderTurnMessage(DEFAULT_CONVERSATION_ERROR_MESSAGE, promptSuggestions)
        } else {
            resetProcessingStateToIdle()
        }
    }

    /**
     * Replaces this turn's assistant placeholder with [message] and returns the chat to Idle.
     *
     * Split out from [handleConversationError] so rendering and state reset stay atomic.
     */
    private fun renderTurnMessage(message: String, promptSuggestions: List<String> = emptyList()) {
        replaceAssistantMessageContent(
            ParsedConversationMessage(
                messageContent = message,
                state = ConversationState.COMPLETED,
                promptSuggestions = promptSuggestions,
            )
        )
        resetProcessingStateToIdle()
    }

    private fun resetProcessingStateToIdle() {
        // Always carry the current feedback forward - regardless of which state this is called
        // from - rather than only when the current state happens to be Processing, which used to
        // silently close a dialog opened (or still open) on any other state.
        updateChatState { currentState -> ChatScreenState.Idle(feedback = currentState.feedback) }
    }

    /**
     * Publishes the chat state: a turn in flight is [ChatScreenState.Processing], otherwise a
     * running voice conversation is [ChatScreenState.VoiceSession], otherwise the turn's own
     * state. Every chat state change goes through here.
     */
    private fun updateChatState(transform: (ChatScreenState) -> ChatScreenState = { it }) {
        _state.update { currentState -> deriveChatState(transform(currentState), activeVoice != null) }
    }

    private fun isVoiceEnabled(
        conciergeState: ConciergeState,
        chatState: ChatScreenState,
        inputState: UserInputState,
        isVoiceActive: Boolean,
        canStartVoice: Boolean
    ): Boolean {
        if (!isIdentityReady(conciergeState)) return false
        if (isVoiceActive) return true
        if (!canStartVoice) return false
        val isIdle = chatState is ChatScreenState.Idle || chatState is ChatScreenState.Error
        return isIdle && inputState !is UserInputState.Recording
    }

    private fun isIdentityReady(conciergeState: ConciergeState): Boolean =
        !conciergeState.resetInProgress && conciergeState.configurationReady

    /** Starts a voice conversation, or stops the running one. */
    internal fun toggleVoiceSession() {
        if (activeVoice != null) {
            stopVoiceSession()
        } else {
            startVoiceSession()
        }
    }

    /**
     * Starts a voice conversation: requests credentials from the conversation service, then
     * connects the app's voice transport with them. Ignored unless the identity is ready, a
     * transport is registered, the chat is idle and not dictating, microphone permission has been
     * granted, and no other chat's voice conversation is running.
     */
    internal fun startVoiceSession() {
        val transport = voiceTransport.value ?: run {
            Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "Voice ignored: no voice transport is registered.")
            return
        }
        if (activeVoice != null) return
        val conciergeState = stateRepository.state.value
        if (!isIdentityReady(conciergeState)) {
            Log.warning(ConciergeConstants.EXTENSION_NAME, TAG, "Voice ignored until the identity is ready.")
            return
        }
        val chatState = _state.value
        if (chatState !is ChatScreenState.Idle && chatState !is ChatScreenState.Error ||
            _inputState.value is UserInputState.Recording
        ) {
            Log.warning(ConciergeConstants.EXTENSION_NAME, TAG, "Voice ignored while the chat is busy.")
            return
        }
        val hasPermission = checkAudioPermission()
        _hasAudioPermission.value = hasPermission
        if (!hasPermission) {
            Log.warning(ConciergeConstants.EXTENSION_NAME, TAG, "Voice ignored without microphone permission.")
            return
        }
        // Takes the same exclusive slot a data handoff needs, so neither can start during the other.
        if (!pendingConversationRequests.compareAndSet(0, 1)) {
            Log.warning(ConciergeConstants.EXTENSION_NAME, TAG, "Voice ignored while a conversation request is pending.")
            return
        }
        val claim = voiceOwnership.claim() ?: run {
            pendingConversationRequests.decrementAndGet()
            Log.warning(ConciergeConstants.EXTENSION_NAME, TAG, "Voice ignored while another chat's voice conversation is running.")
            return
        }

        val run = VoiceRun(transport, claim)
        _isVoiceConnecting.value = true
        activeVoice = run
        val generation = conciergeState.resetGeneration
        // The service replays the bootstrap's context on every voice turn, so this snapshot is the
        // context for the whole conversation. Later updates apply from the next conversation or typed turn.
        val contextSnapshot = stateRepository.captureXDMContext()
        run.bootstrapJob = viewModelScope.launch {
            // Debug log only: the error can carry the service URL or a server response.
            val detail = try {
                val sessionId = withContext(sessionDispatcher) {
                    stateRepository.withConversation(generation) { sessionManager.getSessionId() }
                }
                run.xdmFields = stateRepository.resolveXDMContext(contextSnapshot, sessionId)
                chatService.bootstrapVoiceSession(run.xdmFields, sessionId).collect { bootstrap ->
                    if (activeVoice === run && run.session == null) {
                        connectVoiceSession(run, bootstrap)
                    }
                }
                "no voice session in the response"
            } catch (e: CancellationException) {
                if (!isActive) throw e
                // The conversation was invalidated by an identity reset, which ends voice too.
                finishVoiceSession(run)
                return@launch
            } catch (e: Exception) {
                e.message
            }
            if (activeVoice === run && run.session == null) {
                Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "Voice bootstrap ended without credentials: $detail")
                failVoiceSession(run, VoiceSessionFailure.BootstrapFailed)
            }
        }
    }

    /**
     * Ends the running voice conversation, if any, and returns the chat to idle immediately. A
     * bootstrap still waiting on credentials is cancelled.
     */
    internal fun stopVoiceSession() {
        activeVoice?.let(::finishVoiceSession)
    }

    private fun connectVoiceSession(run: VoiceRun, bootstrap: VoiceSessionBootstrap) {
        val session = voiceSessionFactory(run.transport, voiceSessionListener)
        run.session = session
        session.start(bootstrap.url, bootstrap.token)
    }

    private fun onVoiceCallback(block: () -> Unit) {
        viewModelScope.launch(voiceCallbackDispatcher) { block() }
    }

    /** Returns the active run when [session] belongs to it. */
    private fun voiceRun(session: VoiceSession): VoiceRun? {
        val run = activeVoice ?: return null
        if (stateRepository.state.value.resetInProgress) return null
        return run.takeIf { it.session === session }
    }

    private fun handleVoiceSessionState(session: VoiceSession, state: VoiceSessionState) {
        val run = voiceRun(session) ?: return
        when (state) {
            is VoiceSessionState.Connecting -> Unit
            is VoiceSessionState.Listening -> _isVoiceConnecting.value = false
            is VoiceSessionState.Reconnecting -> _isVoiceConnecting.value = true
            is VoiceSessionState.Ended -> finishVoiceSession(run)
            is VoiceSessionState.Failed -> failVoiceSession(run, state.failure)
        }
    }

    /**
     * Applies a transcript update. [text] is the whole turn so far, so the role's open bubble is
     * rewritten in place; with none open, non-empty text starts a new one. [isFinal] closes it.
     * A final update with no text removes the open bubble: the recognizer withdrew what it showed.
     */
    private fun handleVoiceTranscript(
        session: VoiceSession,
        text: String,
        role: VoiceTranscriptRole,
        isFinal: Boolean
    ) {
        val run = voiceRun(session) ?: return
        val isFromUser = role == VoiceTranscriptRole.USER
        val openIndex = run.openMessageIndices[role]
        val openMessage = openIndex?.let { _messages.value.getOrNull(it) }
        if (openIndex != null && openMessage?.isFromUser == isFromUser) {
            if (isFinal && text.isEmpty()) {
                removeVoiceBubble(run, openIndex)
            } else {
                _messages.update { currentMessages ->
                    currentMessages.toMutableList().apply {
                        val open = this[openIndex]
                        set(
                            openIndex,
                            open.copy(
                                content = MessageContent.Text(text),
                                // The reply's first text replaces the thinking indicator.
                                sseComplete = open.sseComplete || (!isFromUser && text.isNotEmpty())
                            )
                        )
                    }
                }
            }
        } else if (text.isNotEmpty()) {
            var newIndex = 0
            _messages.update { currentMessages ->
                newIndex = currentMessages.size
                currentMessages + ChatMessage(
                    content = MessageContent.Text(text),
                    isFromUser = isFromUser,
                    timestamp = System.currentTimeMillis(),
                    sseComplete = !isFromUser
                )
            }
            run.openMessageIndices[role] = newIndex
            run.replyIndex = if (isFromUser) null else newIndex
            if (isFromUser || _voiceScrollAnchorIndex.value == null) {
                _voiceScrollAnchorIndex.value = newIndex
            }
        }
        if (isFinal) {
            run.openMessageIndices.remove(role)
        }
    }

    /**
     * Renders the end of a voice turn the way a typed turn ends: the reply bubble gets the final
     * text (or the failure copy) and the sources, then the cards and CTAs follow, with the
     * suggestions on the card message, else on the last CTA, or, with no cards or CTAs, on the
     * reply. Voice replies have no interaction id, so no feedback controls are shown.
     */
    private fun handleVoiceTurnFinished(session: VoiceSession, result: VoiceTurnResult) {
        val run = voiceRun(session) ?: return
        val text = when (val outcome = result.outcome) {
            is VoiceTurnResult.Outcome.Completed -> outcome.text
            is VoiceTurnResult.Outcome.Failed -> when (outcome.failure) {
                VoiceTurnFailure.TURN_FAILED -> voiceTurnFailedMessage
                VoiceTurnFailure.MESSAGE_SEND_FAILED -> voiceMessageSendFailedMessage
            }
        }
        val payload = result.uiPayload
        val sources = payload?.sources.orEmpty()
        val orderedElements = payload?.orderedElements.orEmpty()
        val suggestions = payload?.promptSuggestions.orEmpty()
        val replySuggestions = if (orderedElements.isEmpty()) suggestions else emptyList()
        val citations = sources.takeIf { it.isNotEmpty() }
        val uniqueCitations = citations?.let(CitationUtils::createUniqueSources)

        val replyIndex = run.replyIndex?.takeIf { _messages.value.getOrNull(it)?.isFromUser == false }
        if (replyIndex != null) {
            _messages.update { currentMessages ->
                currentMessages.toMutableList().apply {
                    set(
                        replyIndex,
                        this[replyIndex].copy(
                            content = MessageContent.Text(text),
                            citations = citations,
                            uniqueCitations = uniqueCitations,
                            promptSuggestions = replySuggestions,
                            sseComplete = true
                        )
                    )
                }
            }
        } else {
            var newIndex = 0
            _messages.update { currentMessages ->
                newIndex = currentMessages.size
                currentMessages + ChatMessage(
                    content = MessageContent.Text(text),
                    isFromUser = false,
                    timestamp = System.currentTimeMillis(),
                    citations = citations,
                    uniqueCitations = uniqueCitations,
                    sseComplete = true,
                    promptSuggestions = replySuggestions
                )
            }
            if (_voiceScrollAnchorIndex.value == null) {
                _voiceScrollAnchorIndex.value = newIndex
            }
        }
        run.openMessageIndices.remove(VoiceTranscriptRole.ASSISTANT)
        run.replyIndex = null

        if (orderedElements.isNotEmpty()) {
            appendOrderedElementMessages(orderedElements.map(::toBuiltInRenderTarget), suggestions)
        }
    }

    /**
     * Shows the thinking indicator the way a typed turn does: an empty reply bubble, which the
     * reply's first text or the turn's end then fills. When the wait ends with the bubble still
     * empty, for example because a newer turn replaced this one, the bubble is removed.
     */
    private fun handleVoiceAwaitingReply(session: VoiceSession, awaitingReply: Boolean) {
        val run = voiceRun(session) ?: return
        if (!awaitingReply) {
            removeVoiceThinkingIndicator(run)
            return
        }
        if (run.thinkingIndex != null) return
        var newIndex = 0
        _messages.update { currentMessages ->
            newIndex = currentMessages.size
            currentMessages + ChatMessage(
                content = MessageContent.Text(""),
                isFromUser = false,
                timestamp = System.currentTimeMillis(),
                // Still open, so the empty bubble shows as the thinking indicator.
                sseComplete = false
            )
        }
        run.thinkingIndex = newIndex
        run.openMessageIndices[VoiceTranscriptRole.ASSISTANT] = newIndex
        run.replyIndex = newIndex
    }

    private fun removeVoiceThinkingIndicator(run: VoiceRun) {
        val index = run.thinkingIndex ?: return
        run.thinkingIndex = null
        if (_messages.value.getOrNull(index)?.isThinking != true) return
        removeVoiceBubble(run, index)
        if (run.openMessageIndices[VoiceTranscriptRole.ASSISTANT] == index) {
            run.openMessageIndices.remove(VoiceTranscriptRole.ASSISTANT)
        }
    }

    /**
     * Removes the bubble at [index] and moves the indices that point past it. When it was the
     * scroll anchor, the next bubble becomes the anchor.
     */
    private fun removeVoiceBubble(run: VoiceRun, index: Int) {
        _messages.update { currentMessages -> currentMessages.filterIndexed { i, _ -> i != index } }
        run.openMessageIndices.entries.forEach { entry ->
            if (entry.value > index) entry.setValue(entry.value - 1)
        }
        run.thinkingIndex = run.thinkingIndex?.let { thinking ->
            when {
                thinking == index -> null
                thinking > index -> thinking - 1
                else -> thinking
            }
        }
        run.replyIndex = run.replyIndex?.let { reply ->
            when {
                reply == index -> null
                reply > index -> reply - 1
                else -> reply
            }
        }
        _voiceScrollAnchorIndex.value = _voiceScrollAnchorIndex.value?.let { anchor ->
            when {
                anchor == index -> null
                anchor > index -> anchor - 1
                else -> anchor
            }
        }
    }

    private fun finishVoiceSession(run: VoiceRun) {
        if (activeVoice !== run) return
        run.releaseReservation { pendingConversationRequests.decrementAndGet() }
        _isVoiceConnecting.value = false
        _voiceScrollAnchorIndex.value = null
        removeVoiceThinkingIndicator(run)
        activeVoice = null
        run.session?.stop()
        run.bootstrapJob?.cancel()
        // After the session has disconnected, so the next chat finds the transport free.
        run.claim.release()
    }

    private fun failVoiceSession(run: VoiceRun, failure: VoiceSessionFailure) {
        if (activeVoice !== run) return
        Log.error(ConciergeConstants.EXTENSION_NAME, TAG, "Voice session failed: ${failure.message}")
        dispatchTrackingEvent(ConciergeTrackingEvent.ErrorOccurred(failure.message))
        finishVoiceSession(run)
        appendAgentMessage(DEFAULT_CONVERSATION_ERROR_MESSAGE)
    }

    /**
     * Starts speech recognition if permission is granted
     */
    private fun startSpeechRecognition() {
        if (_hasAudioPermission.value) {
            speechCapturing.startCapture()
        } else {
            _inputState.update {
                UserInputState.Error("Microphone permission required")
            }
        }
    }


    /**
     * Handles stopping speech recognition
     */
    private fun handleStopRecording() {
        speechCapturing.endCapture()

        Log.debug(
            ConciergeConstants.EXTENSION_NAME,
            TAG,
            "Stopped speech recognition, current input state: ${_inputState.value}"
        )
        // Immediately transition UI state based on current partial text
        val currentState = _inputState.value
        if (currentState is UserInputState.Recording) {
            if (currentState.transcription.isNotBlank()) {
                // If we have partial text, transition to Editing state and keep accepting late partials
                _inputState.update { UserInputState.Editing(currentState.transcription, isPendingTranscription = true) }
            } else {
                // If no partial text, go back to Empty
                _inputState.update { UserInputState.Empty }
            }
        }
        Log.debug(
            ConciergeConstants.EXTENSION_NAME,
            TAG,
            "Input state after stopping recording: ${_inputState.value}"
        )
    }

    /**
     * Handles partial transcription results during recording
     * @param partialText The partial transcribed text
     */
    private fun handlePartialTranscription(partialText: String) {
        Log.debug(
            ConciergeConstants.EXTENSION_NAME,
            TAG,
            "handlePartialTranscription: partialText='$partialText'"
        )
        val current = _inputState.value
        when (current) {
            is UserInputState.Recording -> {
                // Normal streaming while recording (preserve the live audio level)
                _inputState.update { current.copy(transcription = partialText) }
            }
            is UserInputState.Editing -> {
                if (current.isPendingTranscription) {
                    // After stop: continue showing latest partials while staying in Editing
                    _inputState.update { UserInputState.Editing(partialText, isPendingTranscription = true) }
                } else {
                    // Stay in current state
                    _inputState.update { current }
                }
            }
            else -> {
                Log.trace(
                    ConciergeConstants.EXTENSION_NAME,
                    TAG,
                    "Ignoring partial transcription in state: $current"
                )
            }
        }
    }

    /**
     * Handles the result of speech transcription
     * @param transcription The transcribed text
     */
    private fun handleTranscriptionResult(transcription: String) {
        val currentState = _inputState.value
        Log.debug(
            ConciergeConstants.EXTENSION_NAME,
            TAG,
            "handleTranscriptionResult: transcription='$transcription', currentState=$currentState"
        )

        if (transcription.isNotBlank()) {
            Log.debug(
                ConciergeConstants.EXTENSION_NAME,
                TAG,
                "Transitioning to Editing state with transcription: '$transcription'"
            )
            _inputState.update { UserInputState.Editing(transcription, isPendingTranscription = false) }
        } else {
            Log.debug(
                ConciergeConstants.EXTENSION_NAME,
                TAG,
                "Transitioning to Empty state (blank transcription)"
            )
            _inputState.update { UserInputState.Empty }
        }
    }

    /**
     * Handles speech recognition errors
     * @param errorCode The error code from the speech recognizer
     */
    private fun handleSpeechError(error: SpeechCaptureError) {
        val message = when (error) {
            is SpeechCaptureError.NoMatch -> "No speech recognized"
            is SpeechCaptureError.Client -> "Speech client error"
            is SpeechCaptureError.Permission -> "Microphone permission required"
            is SpeechCaptureError.Network -> "Network error during speech recognition"
            is SpeechCaptureError.Unknown -> "Speech recognition error: ${error.code}"
        }
        _inputState.update { UserInputState.Error(message) }
    }


    private fun checkAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            getApplication(),
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun refreshPermissionStatus() {
        _hasAudioPermission.update { checkAudioPermission() }
    }

    /**
     * Opens the Concierge chat interface (dialog mode).
     * ChatOpened tracking is handled by the [DisposableEffect] in the [ConciergeChat] composable,
     * which fires when the chat composable enters composition.
     */
    fun openConcierge() {
        if (stateRepository.state.value.resetInProgress) {
            Log.warning(
                ConciergeConstants.EXTENSION_NAME, TAG,
                "Ignoring chat open while identity reset is in progress."
            )
            return
        }
        _isConciergeActive.value = true
    }

    /**
     * Closes the Concierge chat interface (dialog mode).
     * ChatClosed tracking is handled by the [DisposableEffect] onDispose in the [ConciergeChat]
     * composable, which fires when the chat composable leaves composition.
     *
     * The data handoff session is deliberately *not* torn down here. Its lifetime belongs to that
     * same [DisposableEffect], which is the only signal that works in every integration mode: in
     * dialog mode closing removes the chat from composition, so onDispose deactivates anyway,
     * while in direct-Compose and [ConciergeChatView] embedding the chat stays composed and
     * still owns a live transcript. Deactivating here would leave those modes permanently
     * rejecting handoffs with [ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION], because
     * [openConcierge] has no matching re-activation and the effect never re-runs.
     */
    fun closeConcierge() {
        _isConciergeActive.value = false
    }

    internal fun activateDataHandoffSession() {
        isDataHandoffSessionActive = true
        ActiveConciergeDataHandoffForwarder.register(dataHandoffForwarder)
    }

    internal fun deactivateDataHandoffSession() {
        isDataHandoffSessionActive = false
        ActiveConciergeDataHandoffForwarder.unregister(dataHandoffForwarder)
        currentDataHandoff?.let { request ->
            request.completeAfterReleasingReservation(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION)
            )
            request.requestJob?.cancel()
        }
    }

    private fun isSpeechGenerationAdmitted(generation: Long): Boolean =
        stateRepository.state.value.let { !it.resetInProgress && it.resetGeneration == generation }

    private fun endConversationForIdentityReset(generation: Long) {
        val hadActiveTurn = currentChatJob?.isActive == true || currentDataHandoff != null
        val hadConversation = _messages.value.isNotEmpty() || hadActiveTurn
        val conversationId = currentConversationId
        stopVoiceSession()
        currentChatJob?.cancel()
        feedbackJobs.toList().forEach { it.cancel() }
        currentDataHandoff?.let { request ->
            request.completeAfterReleasingReservation(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION)
            )
            request.requestJob?.cancel()
        }
        while (true) {
            when (val request = conversationRequests.tryReceive().getOrNull() ?: break) {
                is ConversationRequest.Chat -> pendingConversationRequests.decrementAndGet()
                is ConversationRequest.DataHandoff -> {
                    request.completeAfterReleasingReservation(
                        DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION)
                    )
                }
            }
        }
        speechCapturing.setListener(null)
        speechCapturing.endCapture()
        captureListener = createCaptureListener(generation)
        speechCapturing.setListener(captureListener)
        _inputState.value = UserInputState.Empty
        _messages.value = emptyList()
        nativeCards.disposeAll()
        imageProvider.clear()
        currentConversationId = null
        responseStartedDispatched = false
        updateChatState { ChatScreenState.Idle() }
        _webviewOverlay.value = null
        _showWelcomeCard.value = welcomeConfig.value.showWelcomeCard
        stateRepository.acknowledgeIdentityReset(
            resetParticipant, generation, hadConversation, conversationId, hadActiveTurn
        )
    }

    /**
     * Dispatches a ChatOpened tracking event.
     * Called from the [DisposableEffect] in the [ConciergeChat] composable when it enters
     * composition. This covers all integration modes: Compose direct, dialog, and XML.
     */
    internal fun trackChatOpened() {
        val now = System.currentTimeMillis()
        lastChatOpen = now
        dispatchTrackingEvent(ConciergeTrackingEvent.ChatOpened(now))
    }

    /**
     * Dispatches a ChatClosed tracking event.
     * Called from the [DisposableEffect] onDispose in the [ConciergeChat] composable when it
     * leaves composition. This covers the close button, back-press dismissal, and XML view
     * detachment — exactly once per open, with no double-tracking.
     */
    internal fun trackChatClosed() {
        val currentTime = System.currentTimeMillis()
        // If trackChatClosed somehow runs before trackChatOpened, report a 0 duration rather
        // than a ~50-year value derived from an uninitialized epoch.
        val duration = lastChatOpen?.let { currentTime - it } ?: 0L
        dispatchTrackingEvent(ConciergeTrackingEvent.ChatClosed(currentTime, duration))
        lastChatOpen = null
    }

    override fun onCleared() {
        val hadActiveTurn = currentChatJob?.isActive == true || currentDataHandoff != null
        val hadConversation = _messages.value.isNotEmpty() || hadActiveTurn
        val conversationId = currentConversationId
        appLifecycle?.removeObserver(appLifecycleObserver)
        stopVoiceSession()
        deactivateDataHandoffSession()
        nativeCards.disposeAll()
        conversationRequests.close()
        currentChatJob?.cancel()
        feedbackJobs.toList().forEach { it.cancel() }
        imageProvider.clear()
        speechCapturing.setListener(null)
        speechCapturing.release()
        chatService.cleanup()
        stateRepository.acknowledgeIdentityReset(
            resetParticipant, stateRepository.state.value.resetGeneration,
            hadConversation, conversationId, hadActiveTurn
        )
        stateRepository.unregisterResetParticipant(resetParticipant)
        super.onCleared()
    }
}

/**
 * Count of conversation requests queued or processing. Updates are atomic:
 * [compareAndSet] is the single-occupant gate used by data handoffs and programmatic messages.
 */
internal class PendingRequestCounter {
    private val value = MutableStateFlow(0)

    val count: StateFlow<Int> = value.asStateFlow()

    fun incrementAndGet(): Int = value.updateAndGet { it + 1 }

    fun decrementAndGet(): Int = value.updateAndGet { it - 1 }

    fun compareAndSet(expect: Int, update: Int): Boolean = value.compareAndSet(expect, update)
}
