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

import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.adobe.marketing.mobile.Event
import com.adobe.marketing.mobile.EventSource
import com.adobe.marketing.mobile.EventType
import com.adobe.marketing.mobile.MobileCore
import com.adobe.marketing.mobile.concierge.ConciergeConstants
import com.adobe.marketing.mobile.concierge.ConciergeAuthTokenHolder
import com.adobe.marketing.mobile.concierge.ConciergeAuthTokenProvider
import com.adobe.marketing.mobile.concierge.ConciergeDataHandoffEvent
import com.adobe.marketing.mobile.concierge.ConciergeDataHandoffEventHandler
import com.adobe.marketing.mobile.concierge.ConciergeDataHandoffRejectReason
import com.adobe.marketing.mobile.concierge.ConciergeSessionManager
import com.adobe.marketing.mobile.concierge.ConciergeStateRepository
import com.adobe.marketing.mobile.concierge.DataHandoffDeliveryResult
import com.adobe.marketing.mobile.concierge.network.Citation
import com.adobe.marketing.mobile.concierge.network.ConciergeConversationServiceClient
import com.adobe.marketing.mobile.concierge.network.ConciergeHttpStatusException
import com.adobe.marketing.mobile.concierge.network.ConversationState
import com.adobe.marketing.mobile.concierge.network.MultimodalElement
import com.adobe.marketing.mobile.concierge.network.CtaButton as NetworkCtaButton
import com.adobe.marketing.mobile.concierge.network.ParsedConversationMessage
import com.adobe.marketing.mobile.concierge.network.ParsedMultimodalItem
import com.adobe.marketing.mobile.concierge.network.RequestStartedFlow
import com.adobe.marketing.mobile.concierge.ui.components.card.ProductActionButton
import com.adobe.marketing.mobile.concierge.ui.components.footer.FeedbackState
import com.adobe.marketing.mobile.concierge.ui.state.ChatEvent
import com.adobe.marketing.mobile.concierge.ui.state.ChatScreenState
import com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent
import com.adobe.marketing.mobile.concierge.ui.state.FeedbackType
import com.adobe.marketing.mobile.concierge.ui.state.MessageContent
import com.adobe.marketing.mobile.concierge.ui.state.MessageInteractionEvent
import com.adobe.marketing.mobile.concierge.ui.state.MicEvent
import com.adobe.marketing.mobile.concierge.ui.state.UserInputState
import com.adobe.marketing.mobile.concierge.ui.stt.SpeechCaptureError
import com.adobe.marketing.mobile.concierge.ui.stt.SpeechCaptureListener
import com.adobe.marketing.mobile.concierge.ui.stt.SpeechCapturing
import com.adobe.marketing.mobile.services.ServiceProvider
import com.adobe.marketing.mobile.concierge.utils.tryOpenAsAppLink
import com.adobe.marketing.mobile.concierge.utils.tryOpenInNativeApp
import com.adobe.marketing.mobile.concierge.utils.tryOpenWithSystemHandler
import com.adobe.marketing.mobile.concierge.utils.image.DefaultImageProvider
import com.adobe.marketing.mobile.concierge.utils.image.ImageProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.Runs
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.unmockkObject
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.time.ExperimentalTime
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import com.adobe.marketing.mobile.ExtensionApi
import com.adobe.marketing.mobile.SharedStateResult
import com.adobe.marketing.mobile.SharedStateStatus
import com.adobe.marketing.mobile.concierge.ConciergeState

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTime::class)
class ConciergeChatViewModelTest {
    private val resetRequest = Event.Builder(
        "Reset", EventType.GENERIC_IDENTITY, EventSource.REQUEST_RESET
    ).build()

    private fun readyResetRepository() = ConciergeStateRepository(
        ConciergeState(
            experienceCloudId = "old-ecid", configurationReady = true,
            conciergeServer = "https://example.com", conciergeConfigId = "config"
        )
    )

    private fun completeReset(repository: ConciergeStateRepository) {
        val api = mockk<ExtensionApi>()
        every { api.getXDMSharedState(any(), any(), any(), any()) } returns SharedStateResult(
            SharedStateStatus.SET, mapOf("identityMap" to mapOf("ECID" to listOf(mapOf("id" to "new-ecid"))))
        )
        repository.completeIdentityReset(api, Event.Builder(
            "Complete", EventType.EDGE_IDENTITY, EventSource.RESET_COMPLETE
        ).inResponseToEvent(resetRequest).build())
    }

    @Test
    fun `reset cancels feedback paused before IO and fresh feedback still sends`() = runTest {
        val repository = readyResetRepository()
        val ioScheduler = TestCoroutineScheduler()
        val service = ConciergeConversationServiceClient(
            stateRepository = repository, feedbackDispatcher = StandardTestDispatcher(ioScheduler)
        )
        val network = mockk<com.adobe.marketing.mobile.services.Networking>()
        every { mockServiceProvider.networkService } returns network
        val vm = ConciergeChatViewModel(
            app, FakeSpeechCapturing(), DefaultImageProvider(), service,
            stateRepository = repository, sessionDispatcher = testDispatcher
        )
        val store = ViewModelStore().apply { put("chat", vm) }
        val feedback = com.adobe.marketing.mobile.concierge.ui.state.Feedback(
            "old-turn", com.adobe.marketing.mobile.concierge.ui.state.FeedbackType.POSITIVE
        )
        try {
            vm.processEvent(com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent.SubmitFeedback(feedback))
            runCurrent()
            repository.beginIdentityReset(resetRequest) { }
            runCurrent()
            completeReset(repository)
            runCurrent()
            ioScheduler.runCurrent()
            runCurrent()
            verify(exactly = 0) { network.connectAsync(any(), any()) }

            val requestSlot = slot<com.adobe.marketing.mobile.services.NetworkRequest>()
            val connection = mockk<com.adobe.marketing.mobile.services.HttpConnecting>(relaxed = true)
            every { connection.responseCode } returns 200
            every { network.connectAsync(capture(requestSlot), any()) } answers {
                secondArg<com.adobe.marketing.mobile.services.NetworkCallback>().call(connection)
            }
            vm.processEvent(com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent.SubmitFeedback(
                feedback.copy(interactionId = "new-turn")
            ))
            runCurrent()
            ioScheduler.runCurrent()
            runCurrent()
            verify(exactly = 1) { network.connectAsync(any(), any()) }
            val body = String(requestSlot.captured.body, Charsets.UTF_8)
            assertTrue(body.contains("new-turn"))
            assertTrue(body.contains("new-ecid"))
            assertTrue(!body.contains("old-turn"))
        } finally {
            store.clear()
            ioScheduler.runCurrent()
            runCurrent()
        }
    }

    @Test
    fun `reset cancels all auth pending feedback jobs without waiting for provider timeout`() = runTest {
        val repository = readyResetRepository()
        val started = CountDownLatch(2)
        val interrupted = CountDownLatch(2)
        val release = CountDownLatch(1)
        ConciergeAuthTokenHolder.setProvider(ConciergeAuthTokenProvider {
            started.countDown()
            try {
                release.await()
                "old-token"
            } catch (e: InterruptedException) {
                interrupted.countDown()
                throw e
            }
        }, 600_000)
        val network = mockk<com.adobe.marketing.mobile.services.Networking>()
        every { mockServiceProvider.networkService } returns network
        val service = ConciergeConversationServiceClient(stateRepository = repository)
        val vm = ConciergeChatViewModel(
            app, FakeSpeechCapturing(), DefaultImageProvider(), service,
            stateRepository = repository, sessionDispatcher = testDispatcher
        )
        val store = ViewModelStore().apply { put("chat", vm) }
        try {
            repeat(2) {
                vm.processEvent(com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent.SubmitFeedback(
                    com.adobe.marketing.mobile.concierge.ui.state.Feedback(
                        "old-turn-$it", com.adobe.marketing.mobile.concierge.ui.state.FeedbackType.POSITIVE
                    )
                ))
            }
            runCurrent()
            assertTrue("Feedback auth did not start", started.await(5, TimeUnit.SECONDS))
            repository.beginIdentityReset(resetRequest) { }
            runCurrent()
            completeReset(repository)
            runCurrent()
            assertTrue(!repository.state.value.resetInProgress)
            assertTrue("Reset did not interrupt both auth waits", interrupted.await(5, TimeUnit.SECONDS))
            runCurrent()
            verify(exactly = 0) { network.connectAsync(any(), any()) }
        } finally {
            release.countDown()
            store.clear()
            runCurrent()
            ConciergeAuthTokenHolder.setProvider(null)
        }
    }

    @Test
    fun `cold open request is retained before configuration and identity readiness`() = runTest {
        val repository = ConciergeStateRepository()
        val vm = ConciergeChatViewModel(
            app, FakeSpeechCapturing(), DefaultImageProvider(),
            mockk<ConciergeConversationServiceClient>(relaxed = true),
            stateRepository = repository, sessionDispatcher = testDispatcher
        )
        val store = ViewModelStore().apply { put("chat", vm) }
        try {
            vm.openConcierge()
            assertTrue(vm.isConciergeActive.value)
            assertTrue(!repository.state.value.configurationReady)
            assertNull(repository.state.value.experienceCloudId)
        } finally {
            store.clear()
        }
    }

    @Test
    fun `direct open during reset cannot activate hidden chat or defer opening after readiness`() = runTest {
        val repository = readyResetRepository()
        val vm = ConciergeChatViewModel(
            app, FakeSpeechCapturing(), DefaultImageProvider(),
            mockk<ConciergeConversationServiceClient>(relaxed = true),
            stateRepository = repository, sessionDispatcher = testDispatcher
        )
        val store = ViewModelStore().apply { put("chat", vm) }
        try {
            repository.beginIdentityReset(resetRequest) { }
            runCurrent()
            vm.openConcierge()
            assertTrue(!vm.isConciergeActive.value)
            completeReset(repository)
            runCurrent()
            assertTrue(!vm.isConciergeActive.value)
            vm.openConcierge()
            assertTrue(vm.isConciergeActive.value)
        } finally {
            store.clear()
        }
    }

    @Test
    fun `reset cancels active chat drops queued chat and processes new chat`() = runTest {
        val repository = readyResetRepository()
        val speech = FakeSpeechCapturing()
        val service = mockk<ConciergeConversationServiceClient>()
        var cancelled = false
        every { service.chat("old", any(), any()) } returns flow {
            try {
                emit(ParsedConversationMessage("partial old reply", ConversationState.IN_PROGRESS))
                awaitCancellation()
            } finally {
                cancelled = true
            }
        }
        every { service.chat("new", any(), any()) } returns flow {
            emit(ParsedConversationMessage("new reply", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(
            app, speech, DefaultImageProvider(), service,
            stateRepository = repository, sessionDispatcher = testDispatcher
        )
        vm.processEvent(ChatEvent.SendMessage("old"))
        runCurrent()
        vm.processEvent(ChatEvent.SendMessage("queued old user"))
        val started = System.nanoTime()
        repository.beginIdentityReset(resetRequest) { }
        runCurrent()
        assertTrue(cancelled)
        assertTrue(vm.messages.value.isEmpty())
        assertEquals(UserInputState.Empty, vm.inputState.value)
        assertTrue(vm.identityResetInProgress.value)
        vm.processEvent(ChatEvent.SendMessage("must not queue across reset"))
        completeReset(repository)
        runCurrent()
        vm.processEvent(ChatEvent.SendMessage("new"))
        runCurrent()
        assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
        assertTrue(vm.messages.value.any { (it.content as? MessageContent.Text)?.text == "new reply" })
        verify(exactly = 0) { service.chat("queued old user", any(), any()) }
        verify(exactly = 0) { service.chat("must not queue across reset", any(), any()) }
    }

    @Test
    fun `reset while a background-interrupted turn awaits foreground cancels the resend`() = runTest {
        val repository = readyResetRepository()
        val speech = FakeSpeechCapturing()
        val service = mockk<ConciergeConversationServiceClient>()
        every { service.chat("old", any(), any()) } returns flow { throw IOException("Read timed out") }
        every { service.chat("new", any(), any()) } returns flow {
            emit(ParsedConversationMessage("new reply", ConversationState.COMPLETED))
        }
        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, speech, DefaultImageProvider(), service,
            stateRepository = repository, sessionDispatcher = testDispatcher,
            appLifecycle = appLifecycle.lifecycle
        )
        appLifecycle.moveToBackground()
        vm.processEvent(ChatEvent.SendMessage("old"))
        runCurrent()
        assertEquals(listOf("old"), vm.messages.value.map { it.text })

        repository.beginIdentityReset(resetRequest) { }
        runCurrent()
        completeReset(repository)
        runCurrent()
        appLifecycle.moveToForeground()
        runCurrent()

        assertTrue(vm.messages.value.isEmpty())
        verify(exactly = 1) { service.chat("old", any(), any()) }

        vm.processEvent(ChatEvent.SendMessage("new"))
        runCurrent()
        assertEquals(listOf("new", "new reply"), vm.messages.value.map { it.text })
        verify(exactly = 1) { service.chat("old", any(), any()) }
    }

    @Test
    fun `reset retained ViewModel still expires sessions for later chat and handoff turns`() = runTest {
        var now = 1_000_000L
        var storedId: String? = null
        var timestamp = 0L
        val namedCollection = mockk<com.adobe.marketing.mobile.services.NamedCollection>(relaxed = true)
        every { namedCollection.getString(ConciergeConstants.DataStoreKeys.KEY_SESSION_ID, null) } answers { storedId }
        every { namedCollection.getLong(ConciergeConstants.DataStoreKeys.KEY_SESSION_TIMESTAMP, 0L) } answers { timestamp }
        every { namedCollection.setString(ConciergeConstants.DataStoreKeys.KEY_SESSION_ID, any()) } answers { storedId = secondArg() }
        every { namedCollection.setLong(ConciergeConstants.DataStoreKeys.KEY_SESSION_TIMESTAMP, any()) } answers { timestamp = secondArg() }
        every { namedCollection.remove(ConciergeConstants.DataStoreKeys.KEY_SESSION_ID) } answers { storedId = null }
        every { namedCollection.remove(ConciergeConstants.DataStoreKeys.KEY_SESSION_TIMESTAMP) } answers { timestamp = 0 }
        val manager = ConciergeSessionManager(namedCollection) { now }
        val repository = ConciergeStateRepository(
            ConciergeState(experienceCloudId = "old-ecid", configurationReady = true,
                conciergeServer = "example.com", conciergeConfigId = "config"),
            manager, backgroundScope
        )
        val service = mockk<ConciergeConversationServiceClient>(relaxed = true)
        every { service.chat(any(), any(), any()) } returns flow {
            emit(ParsedConversationMessage("reply", ConversationState.COMPLETED))
        }
        every { service.sendDataHandoff(any(), any(), any()) } returns flow {
            emit(ParsedConversationMessage("handoff reply", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(
            app, FakeSpeechCapturing(), DefaultImageProvider(), service,
            stateRepository = repository, sessionManager = manager, sessionDispatcher = testDispatcher
        )
        val store = ViewModelStore().apply { put("chat", vm) }
        try {
            val oldID = manager.getSessionId()
            repository.beginIdentityReset(resetRequest) { }
            runCurrent()
            completeReset(repository)
            runCurrent()
            vm.processEvent(ChatEvent.SendMessage("fresh"))
            runCurrent()
            val freshID = requireNotNull(storedId)
            assertTrue(freshID != oldID)
            verify(exactly = 1) { service.chat("fresh", emptyMap(), freshID) }
            repository.updateXDMContext(mapOf("expired" to true))
            now += ConciergeSessionManager.SESSION_TIMEOUT_MS + 1
            vm.processEvent(ChatEvent.SendMessage("after expiry"))
            runCurrent()
            val expiredChatID = requireNotNull(storedId)
            assertTrue(expiredChatID != freshID)
            verify(exactly = 1) { service.chat("after expiry", emptyMap(), expiredChatID) }
            repository.updateXDMContext(mapOf("expired" to true))
            now += ConciergeSessionManager.SESSION_TIMEOUT_MS + 1
            vm.activateDataHandoffSession()
            val results = mutableListOf<DataHandoffDeliveryResult>()
            vm.enqueueDataHandoff(ConciergeDataHandoffEvent("handoff", mapOf("fresh" to true)), results::add)
            runCurrent()
            val expiredHandoffID = requireNotNull(storedId)
            assertTrue(expiredHandoffID != expiredChatID)
            verify(exactly = 1) { service.sendDataHandoff("handoff", mapOf("fresh" to true), expiredHandoffID) }
            assertEquals(listOf(DataHandoffDeliveryResult.Delivered), results)
        } finally {
            store.clear()
            repository.clear()
        }
    }

    @Test
    fun `reset clears retained image cache without destroying hidden ViewModel`() = runTest {
        val repository = readyResetRepository()
        val bitmap = mockk<android.graphics.Bitmap>()
        val url = "https://example.com/old-image.png"
        val cache = mutableMapOf(url to bitmap)
        val images = mockk<ImageProvider>()
        every { images.getCached(any()) } answers { cache[firstArg<String>()] }
        every { images.clear() } answers { cache.clear() }
        val service = mockk<ConciergeConversationServiceClient>(relaxed = true)
        val vm = ConciergeChatViewModel(
            app, FakeSpeechCapturing(), images, service,
            stateRepository = repository, sessionDispatcher = testDispatcher
        )
        val store = ViewModelStore().apply { put("chat", vm) }
        try {
            runCurrent()
            assertNotNull(images.getCached(url))
            repository.beginIdentityReset(resetRequest) { }
            runCurrent()
            assertNull(images.getCached(url))
            verify(exactly = 1) { images.clear() }
            completeReset(repository)
            runCurrent()
            assertTrue(!vm.identityResetInProgress.value)
            assertTrue(!vm.isConciergeActive.value)
            verify(exactly = 0) { service.cleanup() }
        } finally {
            store.clear()
            repository.clear()
        }
    }

    @Test
    fun `reset clears hidden draft stops capture and ignores old speech after readiness`() = runTest {
        val repository = readyResetRepository()
        val speech = FakeSpeechCapturing()
        val service = mockk<ConciergeConversationServiceClient>(relaxed = true)
        val vm = ConciergeChatViewModel(
            app, speech, DefaultImageProvider(), service,
            stateRepository = repository, sessionDispatcher = testDispatcher
        )
        runCurrent()
        vm.processEvent(MicEvent.StartRecording)
        val oldListener = requireNotNull(speech.snapshotListener())
        speech.emitPartialTranscription("private draft")
        vm.closeConcierge()
        repository.beginIdentityReset(resetRequest) { }
        runCurrent()
        completeReset(repository)
        runCurrent()
        assertTrue(speech.endCalled)
        assertEquals(UserInputState.Empty, vm.inputState.value)
        oldListener.onTranscriptionResult("late old transcript")
        oldListener.onSpeechStarted()
        assertEquals(UserInputState.Empty, vm.inputState.value)
        assertTrue(vm.messages.value.isEmpty())
    }

    @Test
    fun `reset interrupts ten minute auth wait so fresh turn starts within five seconds`() = runTest {
        val repository = readyResetRepository()
        repository.setSurfaces(listOf("web://example.com"))
        val oldStarted = CountDownLatch(1)
        val oldInterrupted = CountDownLatch(1)
        val freshStarted = CountDownLatch(1)
        val providerCalls = AtomicInteger()
        ConciergeAuthTokenHolder.setProvider(
            ConciergeAuthTokenProvider {
                if (providerCalls.incrementAndGet() == 1) {
                    oldStarted.countDown()
                    try {
                        CountDownLatch(1).await()
                        null
                    } catch (e: InterruptedException) {
                        oldInterrupted.countDown()
                        throw e
                    }
                } else {
                    freshStarted.countDown()
                    "fresh-token"
                }
            }, 600_000
        )
        val service = ConciergeConversationServiceClient(stateRepository = repository)
        val vm = ConciergeChatViewModel(
            app, FakeSpeechCapturing(), DefaultImageProvider(), service,
            stateRepository = repository, sessionDispatcher = testDispatcher
        )
        val store = ViewModelStore().apply { put("chat", vm) }
        try {
            vm.processEvent(ChatEvent.SendMessage("old"))
            runCurrent()
            assertTrue(oldStarted.await(5, TimeUnit.SECONDS))
            repository.beginIdentityReset(resetRequest) { }
            runCurrent()
            completeReset(repository)
            runCurrent()
            assertTrue(!repository.state.value.resetInProgress)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            vm.processEvent(ChatEvent.SendMessage("fresh"))
            while (freshStarted.count != 0L && System.nanoTime() < deadline) {
                runCurrent()
                Thread.sleep(10)
            }
            assertEquals(0L, freshStarted.count)
            assertEquals(0L, oldInterrupted.count)
            assertEquals(2, providerCalls.get())
        } finally {
            store.clear()
            runCurrent()
            ConciergeAuthTokenHolder.setProvider(null)
        }
    }

    @Test
    fun `destroyed participant settles handoff and speech before reset diagnostic`() = runTest {
        val repository = readyResetRepository()
        val speech = FakeSpeechCapturing()
        val service = mockk<ConciergeConversationServiceClient>(relaxed = true)
        every { service.sendDataHandoff(any(), any(), any()) } returns flow { awaitCancellation() }
        val vm = ConciergeChatViewModel(
            app, speech, DefaultImageProvider(), service,
            stateRepository = repository, sessionDispatcher = testDispatcher
        )
        val store = ViewModelStore().apply { put("chat", vm) }
        vm.activateDataHandoffSession()
        val results = mutableListOf<DataHandoffDeliveryResult>()
        vm.enqueueDataHandoff(ConciergeDataHandoffEvent("old", emptyMap()), results::add)
        runCurrent()
        var diagnostics = 0
        repository.beginIdentityReset(resetRequest) {
            assertEquals(listOf(DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION)), results)
            assertTrue(speech.released)
            assertNull(speech.snapshotListener())
            diagnostics++
        }
        store.clear()
        runCurrent()
        assertEquals(1, diagnostics)
        assertEquals(1, results.size)
        completeReset(repository)
        assertTrue(!repository.state.value.resetInProgress)
    }

    @Test
    fun `reset settles active handoff exactly once before ended event and permits new handoff`() = runTest {
        val repository = readyResetRepository()
        val service = mockk<ConciergeConversationServiceClient>()
        every { service.sendDataHandoff("old", any(), any()) } returns flow { awaitCancellation() }
        every { service.sendDataHandoff("new", any(), any()) } returns flow {
            emit(ParsedConversationMessage("accepted new user", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(
            app, FakeSpeechCapturing(), DefaultImageProvider(), service,
            stateRepository = repository, sessionDispatcher = testDispatcher
        )
        vm.activateDataHandoffSession()
        val results = mutableListOf<DataHandoffDeliveryResult>()
        vm.enqueueDataHandoff(ConciergeDataHandoffEvent("old", mapOf("old" to true)), results::add)
        runCurrent()
        val events = mutableListOf<Event>()
        repository.beginIdentityReset(resetRequest) {
            assertEquals(1, results.size)
            assertTrue(vm.messages.value.isEmpty())
            events.add(it)
        }
        runCurrent()
        assertEquals(listOf(DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION)), results)
        assertEquals(1, events.size)
        completeReset(repository)
        runCurrent()
        vm.enqueueDataHandoff(ConciergeDataHandoffEvent("new", mapOf("new" to true)), results::add)
        runCurrent()
        assertEquals(listOf(
            DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION),
            DataHandoffDeliveryResult.Delivered
        ), results)
        vm.deactivateDataHandoffSession()
    }

    // The public constructor registers with ProcessLifecycleOwner, whose registry enforces the main thread.
    @get:Rule
    val mainThreadRule = InstantMainThreadRule()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var app: Application
    private lateinit var mockServiceProvider: ServiceProvider

    @Before
    fun setUp() {
        ConciergeStateRepository.instance.clear()
        Dispatchers.setMain(testDispatcher)
        mockkObject(ConciergeSessionManager.instance)
        every { ConciergeSessionManager.instance.getSessionId() } returns "session-1"
        every { ConciergeSessionManager.instance.currentSessionIdOrNull() } returns "session-1"
        app = mockk(relaxed = true)
        // Default: grant audio permission
        mockkStatic(ContextCompat::class)
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_GRANTED

        // Mock ServiceProvider and UriService
        mockkStatic(ServiceProvider::class)
        mockServiceProvider = mockk<ServiceProvider>(relaxed = true)
        every { ServiceProvider.getInstance() } returns mockServiceProvider
        every { mockServiceProvider.uriService } returns mockk(relaxed = true)
        every { mockServiceProvider.uriService.openUri(any()) } returns true

        // Scheme mocks for handleLinkClick tests
        mockkStatic(Uri::class)
        mockkStatic(::tryOpenAsAppLink)
        mockkStatic(::tryOpenWithSystemHandler)
        every { Uri.parse(any()) } answers {
            val url = firstArg<String>()
            val scheme = url.substringBefore(':', "").lowercase().ifEmpty { null }
            mockk { every { this@mockk.scheme } returns scheme }
        }
        every { tryOpenAsAppLink(any(), any()) } returns false
        every { tryOpenInNativeApp(any(), any()) } returns false
        every { tryOpenWithSystemHandler(any(), any()) } just Runs
    }

    @After
    fun tearDown() {
        ConciergeStateRepository.instance.clear()
        unmockkObject(ConciergeSessionManager.instance)
        unmockkStatic(ContextCompat::class)
        unmockkStatic(ServiceProvider::class)
        unmockkStatic(Uri::class)
        unmockkStatic(::tryOpenAsAppLink)
        unmockkStatic(::tryOpenWithSystemHandler)
        Dispatchers.resetMain()
    }

    @Test
    fun `mic start with permission starts capture and sets Recording state`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.processEvent(MicEvent.StartRecording)

        assertTrue(fakeSpeech.startCalled)
        assertTrue(vm.inputState.value is UserInputState.Recording)
    }

    @Test
    fun `mic start without permission sets Error and does not start capture`() = runTest {
        // Deny permission before creating VM, so initial state reflects it
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_DENIED

        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.processEvent(MicEvent.StartRecording)

        assertTrue(vm.inputState.value is UserInputState.Error)
        assertTrue(!fakeSpeech.startCalled)
    }

    @Test
    fun `speech listener updates input state for partial and final results`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        // Simulate callbacks from the speech engine
        fakeSpeech.emitSpeechStarted()
        assertTrue(vm.inputState.value is UserInputState.Recording)

        fakeSpeech.emitPartialTranscription("hello wor")
        val recordingState = vm.inputState.value
        assertTrue(recordingState is UserInputState.Recording)
        val rec = recordingState as UserInputState.Recording
        assertEquals("hello wor", rec.transcription)

        fakeSpeech.emitTranscriptionResult("hello world")
        val editingState = vm.inputState.value
        assertTrue(editingState is UserInputState.Editing)
        val editing = editingState as UserInputState.Editing
        assertEquals("hello world", editing.content)

        // Blank result transitions to Empty
        fakeSpeech.emitTranscriptionResult("")
        assertTrue(vm.inputState.value is UserInputState.Empty)

        // Error maps to Error state
        fakeSpeech.emitError(SpeechCaptureError.Permission("denied"))
        val errorState = vm.inputState.value
        assertTrue(errorState is UserInputState.Error)
        val err = errorState as UserInputState.Error
        assertTrue(err.message.contains("Microphone permission"))
    }

    @Test
    fun `audio level updates flow into Recording state and survive partial transcription updates`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        fakeSpeech.emitSpeechStarted()
        val started = vm.inputState.value
        assertTrue(started is UserInputState.Recording)
        assertEquals(0f, (started as UserInputState.Recording).audioLevel)

        fakeSpeech.emitAudioLevel(0.6f)
        val afterLevel = vm.inputState.value
        assertTrue(afterLevel is UserInputState.Recording)
        assertEquals(0.6f, (afterLevel as UserInputState.Recording).audioLevel)

        // A subsequent partial transcription should not reset the audio level back to 0
        fakeSpeech.emitPartialTranscription("hello")
        val afterPartial = vm.inputState.value
        assertTrue(afterPartial is UserInputState.Recording)
        val rec = afterPartial as UserInputState.Recording
        assertEquals("hello", rec.transcription)
        assertEquals(0.6f, rec.audioLevel)
    }

    @Test
    fun `audio level updates are ignored when not recording`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        // No recording session started; a stray/late level update should have no effect.
        fakeSpeech.emitAudioLevel(0.9f)

        assertTrue(vm.inputState.value is UserInputState.Empty)
    }

    @Test
    fun `stop recording transitions to Editing when transcription exists`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        fakeSpeech.emitSpeechStarted()
        fakeSpeech.emitPartialTranscription("draft text")
        vm.processEvent(MicEvent.StopRecording(isCancelled = false, isError = false))

        val stateAfterStop = vm.inputState.value
        assertTrue(stateAfterStop is UserInputState.Editing)
        val editing = stateAfterStop as UserInputState.Editing
        assertEquals("draft text", editing.content)
    }

    @Test
    fun `stop recording transitions to Empty when no transcription`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        fakeSpeech.emitSpeechStarted()
        fakeSpeech.emitPartialTranscription("")
        vm.processEvent(MicEvent.StopRecording(isCancelled = false, isError = false))

        assertTrue(vm.inputState.value is UserInputState.Empty)
    }

    @Test
    fun `send message adds user and streams assistant updates to completion`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()

        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("Hel", ConversationState.IN_PROGRESS))
            emit(ParsedConversationMessage("lo", ConversationState.IN_PROGRESS))
            // the "completed" message contains the full text
            emit(ParsedConversationMessage("Hello", ConversationState.COMPLETED))
        }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.processEvent(ChatEvent.SendMessage("Hi"))

        // Run coroutines launched on viewModelScope(Main)
        advanceUntilIdle()

        val messages = vm.messages.value
        // Expect user + assistant
        assertEquals(2, messages.size)
        assertTrue(messages[0].isFromUser)
        assertEquals("Hi", messages[0].text)
        assertTrue(!messages[1].isFromUser)
        assertEquals("Hello", messages[1].text)

        assertTrue(vm.state.value is ChatScreenState.Idle)
    }

    @Test
    fun `data handoff renders local message and streamed response before reporting delivery`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("", mapOf("orderId" to "abc-123"), "Order placed")
        val card = MultimodalElement(id = "product-1", content = mapOf("productName" to "Widget"))
        every { chatClient.sendDataHandoff("", handoff.xdmFields, any()) } returns flow {
            emit(
                ParsedConversationMessage(
                    messageContent = "You may also like this.",
                    state = ConversationState.COMPLETED,
                    orderedElements = listOf(
                        ParsedMultimodalItem.Card(card),
                        ParsedMultimodalItem.Cta(NetworkCtaButton("Shop now", "https://example.com"))
                    )
                )
            )
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        var deliveryResult: DataHandoffDeliveryResult? = null

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            advanceUntilIdle()

            val messages = vm.messages.value
            assertEquals(4, messages.size)
            // The local message is agent-attributed: the user never typed it, so it must not
            // render on the user side and make the recommendations below read as a user request.
            assertTrue(!messages[0].isFromUser)
            assertTrue(messages[0].sseComplete)
            assertEquals("Order placed", messages[0].text)
            assertEquals("You may also like this.", messages[1].text)
            assertTrue(messages[2].content is MessageContent.Mixed)
            assertTrue(messages[3].content is MessageContent.CtaButton)
            assertEquals(DataHandoffDeliveryResult.Delivered, deliveryResult)
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff event flows through the handler and active session to a correlated accepted response`() = runTest {
        // Exercises the full production chain end-to-end, not each link in isolation:
        // ConciergeDataHandoffEventHandler.handle -> ActiveConciergeDataHandoffForwarder singleton
        // -> this VM's registered forwarder -> enqueueDataHandoff -> streamed delivery -> response.
        mockkStatic(MobileCore::class)
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoffXdm = mapOf("orderId" to "abc-123")
        every { chatClient.sendDataHandoff("buy_now", handoffXdm, any()) } returns flow {
            emit(ParsedConversationMessage("Thanks for your order!", ConversationState.COMPLETED))
        }
        val dispatchedResponses = mutableListOf<Event>()
        every { MobileCore.dispatchEvent(capture(dispatchedResponses)) } returns Unit

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.activateDataHandoffSession()
        try {
            val requestEvent = Event.Builder(
                ConciergeConstants.DataHandoff.EventName.REQUEST,
                ConciergeConstants.EventType.CONCIERGE,
                EventSource.REQUEST_CONTENT
            ).setEventData(
                mapOf(
                    ConciergeConstants.DataHandoff.EventData.Key.ROUTING_HINT to "buy_now",
                    ConciergeConstants.DataHandoff.EventData.Key.XDM_FIELDS to handoffXdm
                )
            ).build()

            // Default constructor wires the real ActiveConciergeDataHandoffForwarder singleton.
            ConciergeDataHandoffEventHandler().handle(requestEvent)
            advanceUntilIdle()

            verify(exactly = 1) { chatClient.sendDataHandoff("buy_now", handoffXdm, any()) }
            val response = dispatchedResponses.single()
            assertEquals(true, response.eventData?.get(ConciergeConstants.DataHandoff.ResponseKey.ACCEPTED))
            // The response must correlate back to the request, or the caller's
            // dispatchEventWithResponseCallback never fires.
            assertEquals(requestEvent.uniqueIdentifier, response.responseID)
        } finally {
            vm.deactivateDataHandoffSession()
            unmockkStatic(MobileCore::class)
        }
    }

    @Test
    fun `data handoff completion can immediately retry after delivery`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val firstHandoff = ConciergeDataHandoffEvent("first", mapOf("orderId" to "1"))
        val secondHandoff = ConciergeDataHandoffEvent("second", mapOf("orderId" to "2"))
        every { chatClient.sendDataHandoff("first", firstHandoff.xdmFields, any()) } returns flow {
            emit(ParsedConversationMessage("First response", ConversationState.COMPLETED))
        }
        every { chatClient.sendDataHandoff("second", secondHandoff.xdmFields, any()) } returns flow {
            emit(ParsedConversationMessage("Second response", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        var firstResult: DataHandoffDeliveryResult? = null
        var secondResult: DataHandoffDeliveryResult? = null

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(firstHandoff) { result ->
                firstResult = result
                vm.enqueueDataHandoff(secondHandoff) { secondResult = it }
            }
            advanceUntilIdle()

            assertEquals(DataHandoffDeliveryResult.Delivered, firstResult)
            assertEquals(DataHandoffDeliveryResult.Delivered, secondResult)
            verify(exactly = 1) { chatClient.sendDataHandoff("first", firstHandoff.xdmFields, any()) }
            verify(exactly = 1) { chatClient.sendDataHandoff("second", secondHandoff.xdmFields, any()) }
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff reports chat in progress while a chat turn is active`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val firstTurnCanFinish = CompletableDeferred<Unit>()
        val callOrder = mutableListOf<String>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"), "Order placed")
        every { chatClient.chat("First", emptyMap(), any()) } returns flow {
            callOrder += "chat"
            emit(ParsedConversationMessage("First response", ConversationState.IN_PROGRESS))
            firstTurnCanFinish.await()
            emit(ParsedConversationMessage("", ConversationState.COMPLETED))
        }
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            callOrder += "handoff"
            emit(ParsedConversationMessage("Handoff response", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.activateDataHandoffSession()
        try {
            vm.processEvent(ChatEvent.SendMessage("First"))
            var deliveryResult: DataHandoffDeliveryResult? = null
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            runCurrent()

            assertEquals(listOf("chat"), callOrder)
            assertEquals(listOf("First", "First response"), vm.messages.value.map { it.text })
            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.CHAT_IN_PROGRESS),
                deliveryResult
            )
            verify(exactly = 0) { chatClient.sendDataHandoff(any(), any(), any()) }

            firstTurnCanFinish.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf("chat"), callOrder)
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff deep merges held XDM context with its own fields winning on collision`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        ConciergeStateRepository.instance.updateXDMContext(
            mapOf(
                "loyalty" to mapOf("tier" to "gold"),
                "commerce" to mapOf(
                    "order" to mapOf("purchaseID" to "held-should-lose"),
                    "cart" to mapOf("cartID" to "preserved-by-deep-merge")
                )
            )
        )
        val handoff = ConciergeDataHandoffEvent(
            "checkout",
            mapOf("commerce" to mapOf("order" to mapOf("purchaseID" to "abc-123")))
        )
        // Handoff fields are deep-merged on top of the held context using the same RFC 7396
        // semantics as updateXDMContext, so a colliding leaf is replaced while sibling keys
        // under the same subtree survive.
        val expected = mapOf(
            "loyalty" to mapOf("tier" to "gold"),
            "commerce" to mapOf(
                "order" to mapOf("purchaseID" to "abc-123"),
                "cart" to mapOf("cartID" to "preserved-by-deep-merge")
            )
        )
        every { chatClient.sendDataHandoff("checkout", expected, any()) } returns flow {
            emit(ParsedConversationMessage("Done", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(handoff) { }
            advanceUntilIdle()

            verify(exactly = 1) { chatClient.sendDataHandoff("checkout", expected, any()) }
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff snapshots held XDM context when enqueued not when processed`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { ConciergeSessionManager.instance.currentSessionIdOrNull() } returns null
        ConciergeStateRepository.instance.updateXDMContext(mapOf("fan" to mapOf("tier" to "silver")))
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("routing" to "checkout"))
        val expected = mapOf(
            "fan" to mapOf("tier" to "silver"),
            "routing" to "checkout"
        )
        every { chatClient.sendDataHandoff("checkout", expected, any()) } returns flow {
            emit(ParsedConversationMessage("Done", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(handoff) { }
            // Mutating the held context after the handoff is enqueued must not affect the
            // already-captured snapshot, matching how a typed chat turn captures at submit time.
            ConciergeStateRepository.instance.updateXDMContext(mapOf("fan" to mapOf("tier" to "gold")))
            advanceUntilIdle()

            verify(exactly = 1) { chatClient.sendDataHandoff("checkout", expected, any()) }
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff drops expired held context but keeps per-request fields`() = runTest {
        val chatClient = mockk<ConciergeConversationServiceClient>()
        ConciergeStateRepository.instance.updateXDMContext(mapOf("expired" to true))
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "123"))
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, "session-2") } returns flow {
            emit(ParsedConversationMessage("Done", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(app, FakeSpeechCapturing(), chatClient, sessionDispatcher = testDispatcher)
        var result: DataHandoffDeliveryResult? = null
        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(handoff) { result = it }
            every { ConciergeSessionManager.instance.getSessionId() } returns "session-2"
            advanceUntilIdle()

            assertEquals(DataHandoffDeliveryResult.Delivered, result)
            verify(exactly = 1) { chatClient.sendDataHandoff("checkout", handoff.xdmFields, "session-2") }
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `handoff session resolution failure releases the reservation for a retry`() = runTest {
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "123"))
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, "session-1") } returns flow {
            emit(ParsedConversationMessage("Done", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(app, FakeSpeechCapturing(), chatClient, sessionDispatcher = testDispatcher)
        val results = mutableListOf<DataHandoffDeliveryResult>()
        vm.activateDataHandoffSession()
        try {
            every { ConciergeSessionManager.instance.getSessionId() } throws IllegalStateException("Datastore unavailable")
            vm.enqueueDataHandoff(handoff) { results.add(it) }
            advanceUntilIdle()
            assertEquals(
                ConciergeDataHandoffRejectReason.DELIVERY_FAILED,
                (results.single() as DataHandoffDeliveryResult.Failed).reason
            )

            every { ConciergeSessionManager.instance.getSessionId() } returns "session-1"
            vm.enqueueDataHandoff(handoff) { results.add(it) }
            advanceUntilIdle()
            assertEquals(DataHandoffDeliveryResult.Delivered, results.last())
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `default handoff session resolution runs off the submitting thread`() = runBlocking {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { mainDispatcher ->
            Dispatchers.setMain(mainDispatcher)
            val submittingThread = withContext(mainDispatcher) { Thread.currentThread() }
            val chatClient = mockk<ConciergeConversationServiceClient>()
            val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "123"))
            val completion = CompletableDeferred<DataHandoffDeliveryResult>()
            every { ConciergeSessionManager.instance.getSessionId() } answers {
                assertTrue(Thread.currentThread() !== submittingThread)
                "session-1"
            }
            every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, "session-1") } returns flow {
                emit(ParsedConversationMessage("Done", ConversationState.COMPLETED))
            }
            val vm = withContext(mainDispatcher) {
                ConciergeChatViewModel(app, FakeSpeechCapturing(), chatClient).also {
                    it.activateDataHandoffSession()
                    it.enqueueDataHandoff(handoff) { result -> completion.complete(result) }
                }
            }
            try {
                assertEquals(DataHandoffDeliveryResult.Delivered, withTimeout(5_000) { completion.await() })
            } finally {
                withContext(mainDispatcher) { vm.deactivateDataHandoffSession() }
            }
        }
    }

    @Test
    fun `data handoff reports delivery timeout when its active stream does not finish`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            awaitCancellation()
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        var deliveryResult: DataHandoffDeliveryResult? = null

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            runCurrent()
            advanceTimeBy(ConciergeConstants.DataHandoff.DELIVERY_TIMEOUT_MS)
            runCurrent()

            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_TIMEOUT),
                deliveryResult
            )
            advanceUntilIdle()
            verify(exactly = 1) { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) }
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff slot is free again immediately after a delivery timeout`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val firstHandoff = ConciergeDataHandoffEvent("first", mapOf("orderId" to "1"))
        val secondHandoff = ConciergeDataHandoffEvent("second", mapOf("orderId" to "2"))
        every { chatClient.sendDataHandoff("first", firstHandoff.xdmFields, any()) } returns flow {
            awaitCancellation()
        }
        every { chatClient.sendDataHandoff("second", secondHandoff.xdmFields, any()) } returns flow {
            emit(ParsedConversationMessage("Second response", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.activateDataHandoffSession()
        try {
            var firstResult: DataHandoffDeliveryResult? = null
            vm.enqueueDataHandoff(firstHandoff) { firstResult = it }
            runCurrent()
            advanceTimeBy(ConciergeConstants.DataHandoff.DELIVERY_TIMEOUT_MS)
            runCurrent()

            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_TIMEOUT),
                firstResult
            )

            // A retry issued right after the timeout completion must not be spuriously
            // rejected with CHAT_IN_PROGRESS - the reservation must already be released.
            var secondResult: DataHandoffDeliveryResult? = null
            vm.enqueueDataHandoff(secondHandoff) { secondResult = it }
            advanceUntilIdle()

            assertEquals(DataHandoffDeliveryResult.Delivered, secondResult)
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff reports chat in progress when a chat message is waiting`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        every { chatClient.chat("First", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("First response", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        var deliveryResult: DataHandoffDeliveryResult? = null

        vm.activateDataHandoffSession()
        try {
            vm.processEvent(ChatEvent.SendMessage("First"))
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }

            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.CHAT_IN_PROGRESS),
                deliveryResult
            )
            verify(exactly = 0) { chatClient.sendDataHandoff(any(), any(), any()) }

            advanceUntilIdle()
            verify(exactly = 0) { chatClient.sendDataHandoff(any(), any(), any()) }
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff cancels its stream when its session deactivates`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val streamStarted = CompletableDeferred<Unit>()
        var streamCancelled = false
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            streamStarted.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                streamCancelled = true
            }
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        var deliveryResult: DataHandoffDeliveryResult? = null

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            runCurrent()
            assertTrue(streamStarted.isCompleted)

            vm.deactivateDataHandoffSession()
            advanceUntilIdle()

            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION),
                deliveryResult
            )
            assertTrue(streamCancelled)
            assertEquals(ChatScreenState.Idle(), vm.state.value)
            assertTrue(vm.messages.value.isEmpty())
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff deactivated before the processor picks it up returns the chat to idle`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            awaitCancellation()
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        var deliveryResult: DataHandoffDeliveryResult? = null

        vm.activateDataHandoffSession()
        // Enqueue marks the chat busy synchronously, then the session is torn down before the
        // processor coroutine ever runs, so the request is already completed when it is dequeued.
        // Whoever set Processing has to clear it, or the composer stays disabled for the rest of
        // the ViewModel's life and the user cannot type again after reopening the chat.
        vm.enqueueDataHandoff(handoff) { deliveryResult = it }
        vm.deactivateDataHandoffSession()
        advanceUntilIdle()

        assertEquals(
            DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION),
            deliveryResult
        )
        assertEquals(ChatScreenState.Idle(), vm.state.value)
        assertTrue(vm.messages.value.isEmpty())
        verify(exactly = 0) { chatClient.sendDataHandoff(any(), any(), any()) }
    }

    @Test
    fun `chat is marked busy the moment a data handoff reserves the queue`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            awaitCancellation()
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(handoff) { }

            // Reported busy synchronously, before the processor coroutine has run. Otherwise a
            // user could send a chat message into the gap and watch it sit invisible behind the
            // handoff for up to the delivery timeout.
            assertTrue(vm.state.value is ChatScreenState.Processing)
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff completion callback that throws does not break later requests`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            emit(ParsedConversationMessage("Handled", ConversationState.COMPLETED))
        }
        every { chatClient.chat("hello", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("hi", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.activateDataHandoffSession()
        try {
            // A host-supplied callback is arbitrary app code; if it throws it must not take the
            // single shared processor coroutine down with it and strand the queue forever.
            vm.enqueueDataHandoff(handoff) { throw IllegalStateException("callback boom") }
            advanceUntilIdle()

            assertEquals(ChatScreenState.Idle(), vm.state.value)

            vm.processEvent(ChatEvent.SendMessage("hello"))
            advanceUntilIdle()

            assertEquals(listOf("Handled", "hello", "hi"), vm.messages.value.map { it.text })
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff slot is free again immediately after a deactivated handoff is cancelled`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val streamStarted = CompletableDeferred<Unit>()
        val firstHandoff = ConciergeDataHandoffEvent("first", mapOf("orderId" to "1"))
        val secondHandoff = ConciergeDataHandoffEvent("second", mapOf("orderId" to "2"))
        every { chatClient.sendDataHandoff("first", firstHandoff.xdmFields, any()) } returns flow {
            streamStarted.complete(Unit)
            awaitCancellation()
        }
        every { chatClient.sendDataHandoff("second", secondHandoff.xdmFields, any()) } returns flow {
            emit(ParsedConversationMessage("Second response", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.activateDataHandoffSession()
        try {
            var firstResult: DataHandoffDeliveryResult? = null
            vm.enqueueDataHandoff(firstHandoff) { firstResult = it }
            runCurrent()
            assertTrue(streamStarted.isCompleted)

            // Deactivating force-completes the still-in-flight first handoff; the reservation it
            // held must be released immediately, not only once the stale request later drains.
            vm.deactivateDataHandoffSession()
            vm.activateDataHandoffSession()

            var secondResult: DataHandoffDeliveryResult? = null
            vm.enqueueDataHandoff(secondHandoff) { secondResult = it }
            advanceUntilIdle()

            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION),
                firstResult
            )
            assertEquals(DataHandoffDeliveryResult.Delivered, secondResult)
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff whose service call throws completes with DELIVERY_FAILED and does not break later requests`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } throws
            IllegalStateException("boom")
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.activateDataHandoffSession()
        try {
            var deliveryResult: DataHandoffDeliveryResult? = null
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            advanceUntilIdle()

            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_FAILED, "boom"),
                deliveryResult
            )
            assertEquals(ChatScreenState.Idle(), vm.state.value)
            assertTrue(vm.messages.value.isEmpty())

            // The shared processor coroutine must still be alive for a later request.
            every { chatClient.chat("hello", emptyMap(), any()) } returns flow {
                emit(ParsedConversationMessage("hi", ConversationState.COMPLETED))
            }
            vm.processEvent(ChatEvent.SendMessage("hello"))
            advanceUntilIdle()

            assertEquals(
                listOf("hello", "hi"),
                vm.messages.value.map { it.text }
            )
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `chat message that throws does not break later requests`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("boom", emptyMap(), any()) } throws IllegalStateException("network unavailable")
        every { chatClient.chat("hello", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("hi", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.processEvent(ChatEvent.SendMessage("boom"))
        advanceUntilIdle()

        assertEquals(ChatScreenState.Idle(), vm.state.value)

        vm.processEvent(ChatEvent.SendMessage("hello"))
        advanceUntilIdle()

        assertEquals(listOf("boom", "hello", "hi"), vm.messages.value.map { it.text })
    }

    @Test
    fun `data handoff reports chat in progress while another handoff is active`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val firstHandoffCanFinish = CompletableDeferred<Unit>()
        val firstHandoff = ConciergeDataHandoffEvent("first", mapOf("orderId" to "1"))
        val secondHandoff = ConciergeDataHandoffEvent("second", mapOf("orderId" to "2"))
        every { chatClient.sendDataHandoff("first", firstHandoff.xdmFields, any()) } returns flow {
            firstHandoffCanFinish.await()
            emit(ParsedConversationMessage("First response", ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        val deliveryResults = mutableListOf<DataHandoffDeliveryResult>()

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(firstHandoff) { deliveryResults += it }
            runCurrent()
            vm.enqueueDataHandoff(secondHandoff) { deliveryResults += it }

            assertEquals(
                listOf(DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.CHAT_IN_PROGRESS)),
                deliveryResults
            )
            verify(exactly = 0) { chatClient.sendDataHandoff("second", secondHandoff.xdmFields, any()) }

            firstHandoffCanFinish.complete(Unit)
            advanceUntilIdle()
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `chat message is not tracked or cleared when the conversation queue is full`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val firstTurnCanFinish = CompletableDeferred<Unit>()
        val dispatchedEvents = mutableListOf<Event>()
        every { chatClient.chat(any(), emptyMap(), any()) } answers {
            val message = invocation.args[0] as String
            flow {
                if (message == "First") {
                    firstTurnCanFinish.await()
                }
                emit(ParsedConversationMessage("$message response", ConversationState.COMPLETED))
            }
        }
        val vm = ConciergeChatViewModel(
            app,
            fakeSpeech,
            DefaultImageProvider(),
            chatClient,
            sessionDispatcher = testDispatcher
        ) { dispatchedEvents += it }

        vm.processEvent(ChatEvent.SendMessage("First"))
        runCurrent()
        repeat(64) { index ->
            vm.processEvent(ChatEvent.SendMessage("Queued $index"))
        }
        val eventsBeforeRejectedMessage = dispatchedEvents.size
        vm.onTextStateChanged("Dropped")

        vm.processEvent(ChatEvent.SendMessage("Dropped"))

        assertEquals(eventsBeforeRejectedMessage, dispatchedEvents.size)
        assertEquals(UserInputState.Editing("Dropped"), vm.inputState.value)
        assertTrue(vm.state.value is ChatScreenState.Error)
        assertEquals(listOf("First", ""), vm.messages.value.map { it.text })

        firstTurnCanFinish.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun `data handoff reports no active session without enqueueing a request`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        var deliveryResult: DataHandoffDeliveryResult? = null

        vm.enqueueDataHandoff(ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))) {
            deliveryResult = it
        }

        assertEquals(
            DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION),
            deliveryResult
        )
        verify(exactly = 0) { chatClient.sendDataHandoff(any(), any(), any()) }
    }

    @Test
    fun `closing the chat dialog leaves the data handoff session active for embedded hosts`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            emit(ParsedConversationMessage(messageContent = "Thanks!", state = ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.activateDataHandoffSession()

        // Direct-Compose and ConciergeChatView hosts keep the chat composed across this call, so
        // the DisposableEffect that owns the handoff session never re-runs. Deactivating here
        // would strand them rejecting every later handoff with NO_ACTIVE_SESSION.
        vm.closeConcierge()

        var deliveryResult: DataHandoffDeliveryResult? = null
        vm.enqueueDataHandoff(handoff) { deliveryResult = it }
        advanceUntilIdle()

        assertEquals(DataHandoffDeliveryResult.Delivered, deliveryResult)

        // Leaving composition still tears the session down.
        vm.deactivateDataHandoffSession()
        var afterDispose: DataHandoffDeliveryResult? = null
        vm.enqueueDataHandoff(handoff) { afterDispose = it }
        assertEquals(
            DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.NO_ACTIVE_SESSION),
            afterDispose
        )
    }

    @Test
    fun `data handoff reports empty response without rendering failure UI`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"), "Order placed")
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow { }
        val dispatchedEvents = mutableListOf<Event>()
        val vm = ConciergeChatViewModel(
            app,
            fakeSpeech,
            DefaultImageProvider(),
            chatClient,
            sessionDispatcher = testDispatcher
        ) { dispatchedEvents += it }
        var deliveryResult: DataHandoffDeliveryResult? = null

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            advanceUntilIdle()

            // Handoff failures are silent. The already-rendered local message remains and the host
            // app owns any EMPTY_RESPONSE UI.
            assertEquals(listOf("Order placed"), vm.messages.value.map { it.text })
            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.EMPTY_RESPONSE),
                deliveryResult
            )
            assertEquals(ChatScreenState.Idle(), vm.state.value)
            // Nothing errored, so no ErrorOccurred telemetry - matching iOS, which only tracks
            // the stream-error branch.
            assertTrue(
                dispatchedEvents.none {
                    it.name == ConciergeConstants.TrackingEvent.Name.ERROR_OCCURRED
                }
            )
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff reports service and timeout failures`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val serviceFailure = ConciergeDataHandoffEvent("service-failure", mapOf("orderId" to "1"))
        val timeout = ConciergeDataHandoffEvent("timeout", mapOf("orderId" to "2"))
        every { chatClient.sendDataHandoff("service-failure", serviceFailure.xdmFields, any()) } returns flow {
            throw IllegalStateException("service failure")
        }
        every { chatClient.sendDataHandoff("timeout", timeout.xdmFields, any()) } returns flow {
            awaitCancellation()
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        val deliveryResults = mutableListOf<DataHandoffDeliveryResult>()

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(serviceFailure) { deliveryResults += it }
            advanceUntilIdle()
            vm.enqueueDataHandoff(timeout) { deliveryResults += it }
            runCurrent()
            advanceTimeBy(ConciergeConstants.DataHandoff.DELIVERY_TIMEOUT_MS)
            advanceUntilIdle()

            assertEquals(
                listOf(
                    DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_FAILED, "service failure"),
                    DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_TIMEOUT)
                ),
                deliveryResults
            )
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff failure preserves local message without rendering failure UI`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        // localMessage renders immediately; the forward then fails mid-stream.
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"), "Order placed")
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            throw IllegalStateException("service failure")
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        var deliveryResult: DataHandoffDeliveryResult? = null

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            advanceUntilIdle()

            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_FAILED, "service failure"),
                deliveryResult
            )
            // The local message stays, while failure UX remains the host app's responsibility.
            val messages = vm.messages.value
            assertEquals(listOf("Order placed"), messages.map { it.text })
            assertTrue(!messages[0].isFromUser)
            assertEquals(ChatScreenState.Idle(), vm.state.value)
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff timeout does not render failure UI`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            awaitCancellation()
        }
        val dispatchedEvents = mutableListOf<Event>()
        val vm = ConciergeChatViewModel(
            app,
            fakeSpeech,
            DefaultImageProvider(),
            chatClient,
            sessionDispatcher = testDispatcher
        ) { dispatchedEvents += it }
        var deliveryResult: DataHandoffDeliveryResult? = null

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            runCurrent()
            advanceTimeBy(ConciergeConstants.DataHandoff.DELIVERY_TIMEOUT_MS)
            advanceUntilIdle()

            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_TIMEOUT),
                deliveryResult
            )
            assertTrue(vm.messages.value.isEmpty())
            assertEquals(ChatScreenState.Idle(), vm.state.value)
            assertTrue(
                dispatchedEvents.any {
                    it.name == ConciergeConstants.TrackingEvent.Name.ERROR_OCCURRED
                }
            )
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff that streams nothing fails at the first-chunk cap, not the turn ceiling`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            awaitCancellation()
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        var deliveryResult: DataHandoffDeliveryResult? = null

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            runCurrent()

            // Just short of the first-chunk cap the handoff is still in flight.
            advanceTimeBy(ConciergeConstants.DataHandoff.FIRST_CHUNK_TIMEOUT_MS - 1)
            runCurrent()
            assertNull(deliveryResult)

            // A service that accepts the request and streams nothing must fail here rather than
            // holding the chat busy for the whole turn budget.
            advanceTimeBy(1)
            advanceUntilIdle()

            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_TIMEOUT),
                deliveryResult
            )
            assertEquals(ChatScreenState.Idle(), vm.state.value)
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff first-chunk cap starts after request preparation`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        val preparationDelay = ConciergeConstants.DataHandoff.FIRST_CHUNK_TIMEOUT_MS + 1
        val requestFlow = object :
            RequestStartedFlow<ParsedConversationMessage>,
            Flow<ParsedConversationMessage> by flow({}) {
            override fun onRequestStarted(callback: () -> Unit): Flow<ParsedConversationMessage> = flow {
                delay(preparationDelay)
                callback()
                awaitCancellation()
            }
        }
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns requestFlow
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        var deliveryResult: DataHandoffDeliveryResult? = null

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            runCurrent()

            // Request preparation (including auth resolution in production) does not consume the
            // service-silence budget.
            advanceTimeBy(preparationDelay)
            runCurrent()
            assertNull(deliveryResult)

            advanceTimeBy(ConciergeConstants.DataHandoff.FIRST_CHUNK_TIMEOUT_MS - 1)
            runCurrent()
            assertNull(deliveryResult)

            advanceTimeBy(1)
            advanceUntilIdle()
            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_TIMEOUT),
                deliveryResult
            )
            assertEquals(ChatScreenState.Idle(), vm.state.value)
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff that starts streaming survives past the first-chunk cap`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        // Streams promptly, then takes longer than the first-chunk cap to finish. Only the turn
        // ceiling should apply once the service has proven it isn't wedged.
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            emit(ParsedConversationMessage(messageContent = "Working on it", state = ConversationState.IN_PROGRESS))
            delay(ConciergeConstants.DataHandoff.FIRST_CHUNK_TIMEOUT_MS * 3)
            emit(ParsedConversationMessage(messageContent = "All done", state = ConversationState.COMPLETED))
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        var deliveryResult: DataHandoffDeliveryResult? = null

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            advanceUntilIdle()

            assertEquals(DataHandoffDeliveryResult.Delivered, deliveryResult)
            assertEquals(listOf("All done"), vm.messages.value.map { it.text })
            assertEquals(ChatScreenState.Idle(), vm.state.value)
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff that streams an error frame preserves local message without failure UI`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"), "Order placed")
        // A mid-stream ERROR frame (not a thrown exception) - the distinct hasError branch.
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            emit(ParsedConversationMessage("raw-server-detail", ConversationState.ERROR))
            awaitCancellation()
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        var deliveryResult: DataHandoffDeliveryResult? = null

        vm.activateDataHandoffSession()
        try {
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            advanceUntilIdle()

            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_FAILED, "raw-server-detail"),
                deliveryResult
            )
            // The local message stays and the ERROR frame's raw detail is never shown.
            val messages = vm.messages.value
            assertEquals(listOf("Order placed"), messages.map { it.text })
            assertEquals(ChatScreenState.Idle(), vm.state.value)
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff failure does not remove a prior turn's assistant message`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("Previous answer", ConversationState.COMPLETED))
        }
        // No localMessage; the service call throws synchronously, so streamConversation never runs
        // and no placeholder is created for this turn.
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } throws
            IllegalStateException("boom")
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.activateDataHandoffSession()
        try {
            vm.processEvent(ChatEvent.SendMessage("Hi"))
            advanceUntilIdle()
            assertEquals(listOf("Hi", "Previous answer"), vm.messages.value.map { it.text })

            var deliveryResult: DataHandoffDeliveryResult? = null
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            advanceUntilIdle()

            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_FAILED, "boom"),
                deliveryResult
            )
            // The failed handoff must not alter the previous turn.
            assertEquals(listOf("Hi", "Previous answer"), vm.messages.value.map { it.text })
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff timeout removes only its own partial bubble, not a prior turn`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("Previous answer", ConversationState.COMPLETED))
        }
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        // Streams partial content, then stalls until the delivery timeout cancels it.
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            emit(ParsedConversationMessage("Working on it", ConversationState.IN_PROGRESS))
            awaitCancellation()
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.activateDataHandoffSession()
        try {
            vm.processEvent(ChatEvent.SendMessage("Hi"))
            advanceUntilIdle()

            var deliveryResult: DataHandoffDeliveryResult? = null
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            runCurrent()
            // The partial handoff bubble is present mid-stream, on top of the prior turn.
            assertEquals(listOf("Hi", "Previous answer", "Working on it"), vm.messages.value.map { it.text })

            advanceTimeBy(ConciergeConstants.DataHandoff.DELIVERY_TIMEOUT_MS)
            advanceUntilIdle()

            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_TIMEOUT),
                deliveryResult
            )
            // Only the handoff's own partial bubble is removed; the prior turn survives untouched.
            assertEquals(listOf("Hi", "Previous answer"), vm.messages.value.map { it.text })
            assertEquals(ChatScreenState.Idle(), vm.state.value)
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff timeout truncates every message the turn appended, not just the last one`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("Previous answer", ConversationState.COMPLETED))
        }
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        val card = MultimodalElement(id = "product-1", content = mapOf("productName" to "Widget"))
        // Streams a completed response with a card and a CTA - appendOrderedElementMessages
        // appends two trailing messages for this one turn - then the connection stalls until
        // the delivery timeout cancels it.
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            emit(
                ParsedConversationMessage(
                    messageContent = "",
                    state = ConversationState.COMPLETED,
                    orderedElements = listOf(
                        ParsedMultimodalItem.Card(card),
                        ParsedMultimodalItem.Cta(NetworkCtaButton("Shop now", "https://example.com"))
                    )
                )
            )
            awaitCancellation()
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.activateDataHandoffSession()
        try {
            vm.processEvent(ChatEvent.SendMessage("Hi"))
            advanceUntilIdle()

            var deliveryResult: DataHandoffDeliveryResult? = null
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            runCurrent()
            // The card carousel and the CTA button are both on screen mid-stream, on top of the
            // prior turn: "Hi", "Previous answer", the card message, the CTA message.
            assertEquals(4, vm.messages.value.size)

            advanceTimeBy(ConciergeConstants.DataHandoff.DELIVERY_TIMEOUT_MS)
            advanceUntilIdle()

            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_TIMEOUT),
                deliveryResult
            )
            // The whole turn is rolled back - card and CTA both gone, not just the last message.
            assertEquals(listOf("Hi", "Previous answer"), vm.messages.value.map { it.text })
            assertEquals(ChatScreenState.Idle(), vm.state.value)
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `data handoff error frame after ordered elements truncates the whole turn`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("Previous answer", ConversationState.COMPLETED))
        }
        val handoff = ConciergeDataHandoffEvent("checkout", mapOf("orderId" to "abc-123"))
        val card = MultimodalElement(id = "product-1", content = mapOf("productName" to "Widget"))
        // Streams a completed response with a card and a CTA - appendOrderedElementMessages
        // appends two trailing messages for this one turn - then, still on the same stream, the
        // service reports a downstream error rather than timing out or being cancelled.
        every { chatClient.sendDataHandoff("checkout", handoff.xdmFields, any()) } returns flow {
            emit(
                ParsedConversationMessage(
                    messageContent = "",
                    state = ConversationState.COMPLETED,
                    orderedElements = listOf(
                        ParsedMultimodalItem.Card(card),
                        ParsedMultimodalItem.Cta(NetworkCtaButton("Shop now", "https://example.com"))
                    )
                )
            )
            emit(ParsedConversationMessage("raw-server-detail", ConversationState.ERROR))
        }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.activateDataHandoffSession()
        try {
            vm.processEvent(ChatEvent.SendMessage("Hi"))
            advanceUntilIdle()

            var deliveryResult: DataHandoffDeliveryResult? = null
            vm.enqueueDataHandoff(handoff) { deliveryResult = it }
            advanceUntilIdle()

            assertEquals(
                DataHandoffDeliveryResult.Failed(ConciergeDataHandoffRejectReason.DELIVERY_FAILED, "raw-server-detail"),
                deliveryResult
            )
            // The card and CTA from the partial response are both gone and the prior turn remains.
            assertEquals(listOf("Hi", "Previous answer"), vm.messages.value.map { it.text })
            assertEquals(ChatScreenState.Idle(), vm.state.value)
        } finally {
            vm.deactivateDataHandoffSession()
        }
    }

    @Test
    fun `blank COMPLETED does not overwrite assistant and transitions to Idle`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()

        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("You're welcome!", ConversationState.IN_PROGRESS))
            // final completed with empty message
            emit(ParsedConversationMessage("", ConversationState.COMPLETED))
        }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()

        val messages = vm.messages.value
        assertEquals(2, messages.size)
        assertTrue(!messages[1].isFromUser)
        // Expect the last non-blank content to remain
        assertEquals("You're welcome!", messages[1].text)
        assertTrue(vm.state.value is ChatScreenState.Idle)
    }

    @Test
    fun `mic stop calls endCapture`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.processEvent(MicEvent.StopRecording(isCancelled = false, isError = false))
        assertTrue(fakeSpeech.endCalled)
    }

    @Test
    fun `stop recording when not recording keeps input state unchanged`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        // Initial state is Empty
        assertTrue(vm.inputState.value is UserInputState.Empty)
        vm.processEvent(MicEvent.StopRecording(isCancelled = false, isError = false))
        // Still Empty (no forced transition)
        assertTrue(vm.inputState.value is UserInputState.Empty)
    }

    @Test
    fun `hasAudioPermission initial and refresh reflects permission changes`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        // Granted from setup
        assertTrue(vm.hasAudioPermission.value)

        // Deny and refresh
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_DENIED
        vm.refreshPermissionStatus()
        assertTrue(!vm.hasAudioPermission.value)

        // Grant back and refresh
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_GRANTED
        vm.refreshPermissionStatus()
        assertTrue(vm.hasAudioPermission.value)
    }

    @Test
    fun `ChatEvent Error and Reset update chat state`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.processEvent(ChatEvent.Error("bad"))
        val err = vm.state.value as ChatScreenState.Error
        assertEquals("Sorry, I encountered an error. Please try again.", err.error)

        vm.processEvent(ChatEvent.Reset)
        assertTrue(vm.state.value is ChatScreenState.Idle)
        assertTrue(vm.inputState.value is UserInputState.Empty)
    }

    @Test
    fun `an open feedback dialog survives a processing error`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.processEvent(FeedbackEvent.ThumbsUp("interaction-1"))
        val openFeedback = vm.state.value.feedback
        assertEquals("interaction-1", openFeedback?.interactionId)

        // A ChatEvent.Error routes through handleProcessingError, which used to construct a
        // fresh ChatScreenState.Error with no feedback, silently closing whatever dialog the
        // user had open on an earlier, unrelated turn.
        vm.processEvent(ChatEvent.Error("bad"))

        assertEquals(openFeedback, vm.state.value.feedback)
    }

    @Test
    fun `an open feedback dialog survives transitioning to Processing for a new message`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow { awaitCancellation() }
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.processEvent(FeedbackEvent.ThumbsUp("interaction-1"))
        val openFeedback = vm.state.value.feedback
        assertEquals("interaction-1", openFeedback?.interactionId)

        // handleSendMessage synchronously transitions to ChatScreenState.Processing() before the
        // request is even dequeued - that transition used to drop any dialog left open on an
        // earlier turn.
        vm.processEvent(ChatEvent.SendMessage("Hi"))

        assertEquals(openFeedback, vm.state.value.feedback)
    }

    @Test
    fun `blank sendMessage is ignored`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.processEvent(ChatEvent.SendMessage(""))

        assertEquals(0, vm.messages.value.size)
        assertTrue(vm.state.value is ChatScreenState.Idle)
        assertTrue(vm.inputState.value is UserInputState.Empty)
    }

    @Test
    fun `send non-blank sets Processing and clears input`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        // Return a flow that never emits, so state remains Processing until we advance time
        every { chatClient.chat("Hello", emptyMap(), any()) } returns flow { }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        // Put some text state before sending to ensure it clears
        vm.onTextStateChanged("temp")

        vm.processEvent(ChatEvent.SendMessage("Hello"))

        // Immediately after send: Processing and input cleared
        assertTrue(vm.state.value is ChatScreenState.Processing)
        assertTrue(vm.inputState.value is UserInputState.Empty)
    }

    @Test
    fun `stream ERROR state shows generic copy and returns Idle`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("oops-raw-server-detail", ConversationState.ERROR))
        }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()

        val last = vm.messages.value.last()
        assertTrue(!last.isFromUser)
        // User sees the generic, themeable message.
        assertEquals("Sorry, I encountered an error. Please try again.", last.text)
        assertTrue(!last.text.contains("oops-raw-server-detail"))
        assertTrue(vm.state.value is ChatScreenState.Idle)
    }

    @Test
    fun `chat error frame after ordered elements truncates the whole turn, not just the last message`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val card = MultimodalElement(id = "product-1", content = mapOf("productName" to "Widget"))
        // Streams a completed response with a card and a CTA - appendOrderedElementMessages
        // appends two trailing messages for this one turn - then, still on the same stream, an
        // error arrives. A plain chat turn should roll back exactly like a data handoff does.
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            emit(
                ParsedConversationMessage(
                    messageContent = "",
                    state = ConversationState.COMPLETED,
                    orderedElements = listOf(
                        ParsedMultimodalItem.Card(card),
                        ParsedMultimodalItem.Cta(NetworkCtaButton("Shop now", "https://example.com"))
                    )
                )
            )
            emit(ParsedConversationMessage("raw-server-detail", ConversationState.ERROR))
        }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()

        // Only the user's message and a single generic error bubble remain - the card and CTA
        // from the partial response are gone, not left on screen alongside the error.
        assertEquals(
            listOf("Hi", "Sorry, I encountered an error. Please try again."),
            vm.messages.value.map { it.text }
        )
        assertTrue(vm.state.value is ChatScreenState.Idle)
    }

    @Test
    fun `stream ERROR state reports an ErrorOccurred tracking event exactly once, not double-wrapped`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("oops-raw-server-detail", ConversationState.ERROR))
        }
        val dispatchedEvents = mutableListOf<Event>()

        val vm = ConciergeChatViewModel(
            app,
            fakeSpeech,
            DefaultImageProvider(),
            chatClient,
            sessionDispatcher = testDispatcher
        ) { dispatchedEvents += it }
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()

        val errorEvents = dispatchedEvents.filter {
            it.name == ConciergeConstants.TrackingEvent.Name.ERROR_OCCURRED
        }
        assertEquals(1, errorEvents.size)
        val errorMessage = errorEvents.single().eventData?.get("errorMessage") as? String
        // The stream's ERROR state is reported by onParsedMessage directly - not re-wrapped by
        // streamConversation's own generic-exception catch on top of that.
        assertEquals("Conversation error: oops-raw-server-detail", errorMessage)
    }

    @Test
    fun `exception from chat flow shows generic copy`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            throw RuntimeException("HTTP error: -1 null")
        }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()

        val last = vm.messages.value.last()
        // The raw exception text is not shown.
        assertEquals("Sorry, I encountered an error. Please try again.", last.text)
        assertTrue(!last.text.contains("HTTP error"))
        assertTrue(vm.state.value is ChatScreenState.Idle)
    }

    @Test
    fun `stream dropped while backgrounded is resent on foreground without showing an error`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returnsMany listOf(
            flow { throw IOException("Read timed out") },
            flow { emit(ParsedConversationMessage("Answer", ConversationState.COMPLETED)) }
        )

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        appLifecycle.moveToBackground()
        advanceUntilIdle()

        // While still backgrounded: no error bubble, the turn stays in progress.
        assertEquals(listOf("Hi"), vm.messages.value.map { it.text })
        assertTrue(vm.state.value is ChatScreenState.Processing)
        verify(exactly = 1) { chatClient.chat("Hi", emptyMap(), any()) }

        appLifecycle.moveToForeground()
        advanceUntilIdle()

        assertEquals(listOf("Hi", "Answer"), vm.messages.value.map { it.text })
        assertTrue(vm.state.value is ChatScreenState.Idle)
        verify(exactly = 2) { chatClient.chat("Hi", emptyMap(), any()) }
    }

    @Test
    fun `stream backgrounded mid-response that fails after returning is resent immediately`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val dropConnection = CompletableDeferred<Unit>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returnsMany listOf(
            flow {
                emit(ParsedConversationMessage("Partial", ConversationState.IN_PROGRESS))
                dropConnection.await()
                throw IOException("Connection reset")
            },
            flow { emit(ParsedConversationMessage("Answer", ConversationState.COMPLETED)) }
        )

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        runCurrent()
        appLifecycle.moveToBackground()
        appLifecycle.moveToForeground()
        dropConnection.complete(Unit)
        advanceUntilIdle()

        // The partial response is replaced by the resent turn's answer, not an error.
        assertEquals(listOf("Hi", "Answer"), vm.messages.value.map { it.text })
        assertTrue(vm.state.value is ChatScreenState.Idle)
        verify(exactly = 2) { chatClient.chat("Hi", emptyMap(), any()) }
    }

    @Test
    fun `background resend is attempted only once before showing generic copy`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val dropResend = CompletableDeferred<Unit>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returnsMany listOf(
            flow { throw IOException("Read timed out") },
            flow {
                dropResend.await()
                throw IOException("Read timed out")
            }
        )

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        appLifecycle.moveToBackground()
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()
        appLifecycle.moveToForeground()
        runCurrent()
        // The resend is also interrupted by a trip to the background; it must not wait for
        // another resend.
        appLifecycle.moveToBackground()
        dropResend.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            listOf("Hi", "Sorry, I encountered an error. Please try again."),
            vm.messages.value.map { it.text }
        )
        assertTrue(vm.state.value is ChatScreenState.Idle)
        verify(exactly = 2) { chatClient.chat("Hi", emptyMap(), any()) }
    }

    @Test
    fun `resend that completes before its connection drops keeps the answer`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returnsMany listOf(
            flow { throw IOException("Read timed out") },
            flow {
                emit(ParsedConversationMessage("Answer", ConversationState.COMPLETED))
                throw IOException("Connection reset")
            }
        )

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        appLifecycle.moveToBackground()
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()
        appLifecycle.moveToForeground()
        advanceUntilIdle()

        assertEquals(listOf("Hi", "Answer"), vm.messages.value.map { it.text })
        assertTrue(vm.state.value is ChatScreenState.Idle)
        verify(exactly = 2) { chatClient.chat("Hi", emptyMap(), any()) }
    }

    @Test
    fun `resend ending without COMPLETED after backgrounding again shows generic copy`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val closeResend = CompletableDeferred<Unit>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returnsMany listOf(
            flow { throw IOException("Read timed out") },
            flow {
                emit(ParsedConversationMessage("Partial", ConversationState.IN_PROGRESS))
                // The connection closes cleanly (EOF) before the COMPLETED frame arrives.
                closeResend.await()
            }
        )

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        appLifecycle.moveToBackground()
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()
        appLifecycle.moveToForeground()
        runCurrent()
        appLifecycle.moveToBackground()
        closeResend.complete(Unit)
        advanceUntilIdle()
        appLifecycle.moveToForeground()
        advanceUntilIdle()

        assertEquals(
            listOf("Hi", "Sorry, I encountered an error. Please try again."),
            vm.messages.value.map { it.text }
        )
        assertTrue(vm.state.value is ChatScreenState.Idle)
        verify(exactly = 2) { chatClient.chat("Hi", emptyMap(), any()) }
    }

    @Test
    fun `resend uses the original XDM context even if it changed while waiting`() = runTest {
        val chatClient = mockk<ConciergeConversationServiceClient>()
        ConciergeStateRepository.instance.updateXDMContext(mapOf("held" to true))
        every { chatClient.chat("Hi", mapOf("held" to true), "session-1") } returnsMany listOf(
            flow { throw IOException("Read timed out") },
            flow { emit(ParsedConversationMessage("Answer", ConversationState.COMPLETED)) }
        )

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, FakeSpeechCapturing(), chatClient, sessionDispatcher = testDispatcher,
            appLifecycle = appLifecycle.lifecycle
        )
        appLifecycle.moveToBackground()
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()
        ConciergeStateRepository.instance.updateXDMContext(mapOf("held" to false))
        appLifecycle.moveToForeground()
        advanceUntilIdle()

        assertEquals(listOf("Hi", "Answer"), vm.messages.value.map { it.text })
        verify(exactly = 2) { chatClient.chat("Hi", mapOf("held" to true), "session-1") }
        verify(exactly = 0) { chatClient.chat("Hi", mapOf("held" to false), any()) }
    }

    @Test
    fun `stream dropped after the response completed in the foreground keeps the answer`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("Answer", ConversationState.COMPLETED))
            throw IOException("Connection reset")
        }

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()

        assertEquals(listOf("Hi", "Answer"), vm.messages.value.map { it.text })
        assertTrue(vm.state.value is ChatScreenState.Idle)
        verify(exactly = 1) { chatClient.chat("Hi", emptyMap(), any()) }
    }

    @Test
    fun `transport failure in the foreground shows generic copy without resending`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow { throw IOException("Read timed out") }

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()

        assertEquals(
            listOf("Hi", "Sorry, I encountered an error. Please try again."),
            vm.messages.value.map { it.text }
        )
        assertTrue(vm.state.value is ChatScreenState.Idle)
        verify(exactly = 1) { chatClient.chat("Hi", emptyMap(), any()) }
    }

    @Test
    fun `stream dropped after the response completed while backgrounded keeps the answer`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("Answer", ConversationState.COMPLETED))
            throw IOException("Connection reset")
        }

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        appLifecycle.moveToBackground()
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()

        // Nothing is rolled back or awaiting a resend, even before the app returns.
        assertEquals(listOf("Hi", "Answer"), vm.messages.value.map { it.text })
        assertTrue(vm.state.value is ChatScreenState.Idle)

        appLifecycle.moveToForeground()
        advanceUntilIdle()

        assertEquals(listOf("Hi", "Answer"), vm.messages.value.map { it.text })
        verify(exactly = 1) { chatClient.chat("Hi", emptyMap(), any()) }
    }

    @Test
    fun `empty completed response whose stream drops while backgrounded shows generic copy without resending`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("", ConversationState.COMPLETED, promptSuggestions = listOf("Try again")))
            throw IOException("Connection reset")
        }

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        appLifecycle.moveToBackground()
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()
        appLifecycle.moveToForeground()
        advanceUntilIdle()

        assertEquals(
            listOf("Hi", "Sorry, I encountered an error. Please try again."),
            vm.messages.value.map { it.text }
        )
        assertEquals(listOf("Try again"), vm.messages.value.last().promptSuggestions)
        assertTrue(vm.state.value is ChatScreenState.Idle)
        verify(exactly = 1) { chatClient.chat("Hi", emptyMap(), any()) }
    }

    @Test
    fun `HTTP status failure while backgrounded shows generic copy without resending`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            throw ConciergeHttpStatusException(401, "HTTP error: 401 Unauthorized")
        }

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        appLifecycle.moveToBackground()
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()
        appLifecycle.moveToForeground()
        advanceUntilIdle()

        assertEquals(
            listOf("Hi", "Sorry, I encountered an error. Please try again."),
            vm.messages.value.map { it.text }
        )
        assertTrue(vm.state.value is ChatScreenState.Idle)
        verify(exactly = 1) { chatClient.chat("Hi", emptyMap(), any()) }
    }

    @Test
    fun `non-transport failure while backgrounded shows generic copy without resending`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow { throw IllegalStateException("bad payload") }

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        appLifecycle.moveToBackground()
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()

        assertEquals(
            listOf("Hi", "Sorry, I encountered an error. Please try again."),
            vm.messages.value.map { it.text }
        )
        verify(exactly = 1) { chatClient.chat("Hi", emptyMap(), any()) }
    }

    @Test
    fun `partial response dropped while still backgrounded is rolled back and resent on foreground`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val dropConnection = CompletableDeferred<Unit>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returnsMany listOf(
            flow {
                emit(ParsedConversationMessage("Partial", ConversationState.IN_PROGRESS))
                dropConnection.await()
                throw IOException("Connection reset")
            },
            flow { emit(ParsedConversationMessage("Answer", ConversationState.COMPLETED)) }
        )

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        runCurrent()
        assertEquals(listOf("Hi", "Partial"), vm.messages.value.map { it.text })

        appLifecycle.moveToBackground()
        dropConnection.complete(Unit)
        advanceUntilIdle()

        // The partial answer is removed and nothing is resent while the app is backgrounded.
        assertEquals(listOf("Hi"), vm.messages.value.map { it.text })
        assertTrue(vm.state.value is ChatScreenState.Processing)
        verify(exactly = 1) { chatClient.chat("Hi", emptyMap(), any()) }

        appLifecycle.moveToForeground()
        advanceUntilIdle()

        assertEquals(listOf("Hi", "Answer"), vm.messages.value.map { it.text })
        assertTrue(vm.state.value is ChatScreenState.Idle)
        verify(exactly = 2) { chatClient.chat("Hi", emptyMap(), any()) }
    }

    @Test
    fun `stream ending without COMPLETED while backgrounded is rolled back and resent on foreground`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val closeConnection = CompletableDeferred<Unit>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returnsMany listOf(
            flow {
                emit(ParsedConversationMessage("Partial", ConversationState.IN_PROGRESS))
                // The connection closes cleanly (EOF) before the COMPLETED frame arrives.
                closeConnection.await()
            },
            flow { emit(ParsedConversationMessage("Answer", ConversationState.COMPLETED)) }
        )

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        runCurrent()
        appLifecycle.moveToBackground()
        closeConnection.complete(Unit)
        advanceUntilIdle()

        // The partial answer isn't presented as complete, and nothing is resent yet.
        assertEquals(listOf("Hi"), vm.messages.value.map { it.text })
        assertTrue(vm.state.value is ChatScreenState.Processing)
        verify(exactly = 1) { chatClient.chat("Hi", emptyMap(), any()) }

        appLifecycle.moveToForeground()
        advanceUntilIdle()

        assertEquals(listOf("Hi", "Answer"), vm.messages.value.map { it.text })
        assertTrue(vm.state.value is ChatScreenState.Idle)
        verify(exactly = 2) { chatClient.chat("Hi", emptyMap(), any()) }
    }

    @Test
    fun `resend after the session expired in the background uses a new session and its XDM context`() = runTest {
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val dropConnection = CompletableDeferred<Unit>()
        ConciergeStateRepository.instance.updateXDMContext(mapOf("held" to true))
        every { chatClient.chat("Hi", mapOf("held" to true), "session-1") } returns flow {
            dropConnection.await()
            throw IOException("Connection reset")
        }
        every { chatClient.chat("Hi", emptyMap(), "session-2") } returns flow {
            emit(ParsedConversationMessage("Answer", ConversationState.COMPLETED))
        }

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, FakeSpeechCapturing(), chatClient, sessionDispatcher = testDispatcher,
            appLifecycle = appLifecycle.lifecycle
        )
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        runCurrent()
        appLifecycle.moveToBackground()
        dropConnection.complete(Unit)
        advanceUntilIdle()

        // The session times out while the app is away.
        every { ConciergeSessionManager.instance.currentSessionIdOrNull() } returns null
        every { ConciergeSessionManager.instance.getSessionId() } returns "session-2"
        appLifecycle.moveToForeground()
        advanceUntilIdle()

        assertEquals(listOf("Hi", "Answer"), vm.messages.value.map { it.text })
        verify(exactly = 1) { chatClient.chat("Hi", mapOf("held" to true), "session-1") }
        verify(exactly = 1) { chatClient.chat("Hi", emptyMap(), "session-2") }
    }

    @Test
    fun `resend while the session is still active reuses the session and its XDM context`() = runTest {
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val dropConnection = CompletableDeferred<Unit>()
        ConciergeStateRepository.instance.updateXDMContext(mapOf("held" to true))
        every { chatClient.chat("Hi", mapOf("held" to true), "session-1") } returnsMany listOf(
            flow {
                dropConnection.await()
                throw IOException("Connection reset")
            },
            flow { emit(ParsedConversationMessage("Answer", ConversationState.COMPLETED)) }
        )

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, FakeSpeechCapturing(), chatClient, sessionDispatcher = testDispatcher,
            appLifecycle = appLifecycle.lifecycle
        )
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        runCurrent()
        appLifecycle.moveToBackground()
        dropConnection.complete(Unit)
        advanceUntilIdle()
        appLifecycle.moveToForeground()
        advanceUntilIdle()

        assertEquals(listOf("Hi", "Answer"), vm.messages.value.map { it.text })
        verify(exactly = 2) { chatClient.chat("Hi", mapOf("held" to true), "session-1") }
        verify(exactly = 1) { ConciergeSessionManager.instance.getSessionId() }
    }

    @Test
    fun `stream ending without COMPLETED in the foreground keeps the partial answer`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("Partial", ConversationState.IN_PROGRESS))
        }

        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        vm.processEvent(ChatEvent.SendMessage("Hi"))
        advanceUntilIdle()

        assertEquals(listOf("Hi", "Partial"), vm.messages.value.map { it.text })
        assertTrue(vm.state.value is ChatScreenState.Idle)
        verify(exactly = 1) { chatClient.chat("Hi", emptyMap(), any()) }
    }

    @Test
    fun `app lifecycle observer is removed when the ViewModel is cleared`() = runTest {
        val appLifecycle = TestAppLifecycleOwner()
        val vm = ConciergeChatViewModel(
            app, FakeSpeechCapturing(), mockk<ConciergeConversationServiceClient>(relaxed = true),
            sessionDispatcher = testDispatcher, appLifecycle = appLifecycle.lifecycle
        )
        assertEquals(1, appLifecycle.lifecycle.observerCount)

        val store = ViewModelStore()
        ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = vm as T
            }
        )[ConciergeChatViewModel::class.java]
        store.clear()

        assertEquals(0, appLifecycle.lifecycle.observerCount)
    }

    @Test
    fun `initial assistant message is created before any stream chunk`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        // Flow that stays open with no emissions; the assistant message should already exist
        val streamOpen = CompletableDeferred<Unit>()
        every { chatClient.chat("Hi", emptyMap(), any()) } returns flow { streamOpen.await() }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Hi"))

        // Process initial tasks so the coroutine runs to the point of creating assistant message
        runCurrent()

        val messages = vm.messages.value
        // User + initial assistant (empty text)
        assertEquals(2, messages.size)
        assertTrue(!messages[1].isFromUser)
        assertEquals("", messages[1].text)
        assertTrue(messages[1].isThinking)

        streamOpen.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun `productActionClick with valid URL opens URL in overlay`() = runTest {
        val vm = ConciergeChatViewModel(app)
        
        val button = ProductActionButton(
            id = "test_button",
            text = "Buy Now",
            url = "https://example.com/product"
        )
        
        vm.processEvent(MessageInteractionEvent.ProductActionClick(button))
        
        // Wait for all coroutines to complete
        advanceUntilIdle()
        
        // Verify that URL is set for in-app overlay
        assertEquals("https://example.com/product", vm.webviewOverlay.value)
    }

    @Test
    fun `productActionClick with null URL does not call openUri`() = runTest {
        val vm = ConciergeChatViewModel(app)
        
        val button = ProductActionButton(
            id = "test_button",
            text = "Buy Now",
            url = null
        )
        
        vm.processEvent(MessageInteractionEvent.ProductActionClick(button))
        
        // Wait for all coroutines to complete
        advanceUntilIdle()
        
        // Verify that openUri was not called
        verify(exactly = 0) { mockServiceProvider.uriService.openUri(any()) }
    }

    @Test
    fun `productActionClick with empty URL does not call openUri`() = runTest {
        val vm = ConciergeChatViewModel(app)
        
        val button = ProductActionButton(
            id = "test_button",
            text = "Buy Now",
            url = ""
        )
        
        vm.processEvent(MessageInteractionEvent.ProductActionClick(button))
        
        // Wait for all coroutines to complete
        advanceUntilIdle()
        
        // Verify that openUri was not called
        verify(exactly = 0) { mockServiceProvider.uriService.openUri(any()) }
    }

    @Test
    fun `productImageClick with valid productPageURL opens URL in overlay`() = runTest {
        val vm = ConciergeChatViewModel(app)
        
        val element = MultimodalElement(
            id = "test_element",
            content = mapOf(
                "productPageURL" to "https://example.com/product-page",
                "productName" to "Test Product"
            )
        )
        
        vm.processEvent(MessageInteractionEvent.ProductImageClick(element))
        
        // Wait for all coroutines to complete
        advanceUntilIdle()
        
        // Verify that URL is set for in-app overlay
        assertEquals("https://example.com/product-page", vm.webviewOverlay.value)
    }

    @Test
    fun `productImageClick with null productPageURL does not call openUri`() = runTest {
        val vm = ConciergeChatViewModel(app)
        
        val element = MultimodalElement(
            id = "test_element",
            content = mapOf(
                "productName" to "Test Product"
                // productPageURL is missing
            )
        )
        
        vm.processEvent(MessageInteractionEvent.ProductImageClick(element))
        
        // Wait for all coroutines to complete
        advanceUntilIdle()
        
        // Verify that openUri was not called
        verify(exactly = 0) { mockServiceProvider.uriService.openUri(any()) }
    }

    @Test
    fun `productImageClick with empty productPageURL does not call openUri`() = runTest {
        val vm = ConciergeChatViewModel(app)
        
        val element = MultimodalElement(
            id = "test_element",
            content = mapOf(
                "productPageURL" to "",
                "productName" to "Test Product"
            )
        )
        
        vm.processEvent(MessageInteractionEvent.ProductImageClick(element))
        
        // Wait for all coroutines to complete
        advanceUntilIdle()
        
        // Verify that openUri was not called
        verify(exactly = 0) { mockServiceProvider.uriService.openUri(any()) }
    }

    @Test
    fun `productImageClick with invalid productPageURL does not call openUri`() = runTest {
        val vm = ConciergeChatViewModel(app)
        
        val element = MultimodalElement(
            id = "test_element",
            content = mapOf(
                "productPageURL" to 1234,
                "productName" to "Test Product"
            )
        )
        
        vm.processEvent(MessageInteractionEvent.ProductImageClick(element))
        
        // Wait for all coroutines to complete
        advanceUntilIdle()
        
        // Verify that openUri was not called
        verify(exactly = 0) { mockServiceProvider.uriService.openUri(any()) }
    }

    @Test
    fun `webviewOverlay is null initially`() = runTest {
        val vm = ConciergeChatViewModel(app)
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `dismissWebviewOverlay clears webviewOverlay`() = runTest {
        val vm = ConciergeChatViewModel(app)
        vm.openWebviewOverlay("https://example.com/page")
        advanceUntilIdle()
        assertEquals("https://example.com/page", vm.webviewOverlay.value)

        vm.dismissWebviewOverlay()
        advanceUntilIdle()
        assertNull(vm.webviewOverlay.value)
    }

    /**
     * Simple controllable fake for SpeechCapturing.
     */
    private class FakeSpeechCapturing : SpeechCapturing {
        private var listener: SpeechCaptureListener? = null
        fun snapshotListener(): SpeechCaptureListener? = listener
        var startCalled: Boolean = false
            private set
        var endCalled: Boolean = false
            private set
        var released: Boolean = false
            private set

        override fun isAvailable(): Boolean = true

        override fun setListener(listener: SpeechCaptureListener?) {
            this.listener = listener
        }

        override fun startCapture() {
            startCalled = true
            listener?.onSpeechStarted()
        }

        override fun endCapture() {
            endCalled = true
            listener?.onSpeechEnded()
        }

        override fun release() {
            released = true
        }

        fun emitSpeechStarted() { listener?.onSpeechStarted() }
        fun emitPartialTranscription(text: String) { listener?.onPartialTranscription(text) }
        fun emitTranscriptionResult(text: String) { listener?.onTranscriptionResult(text) }
        fun emitError(error: SpeechCaptureError) { listener?.onError(error) }
        fun emitAudioLevel(level: Float) { listener?.onAudioLevelChanged(level) }
    }

    @Test
    fun `sources are parsed and included in chat messages`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        
        val testSources = listOf(
            Citation(
                title = "Adobe Firefly - Free Generative AI for creatives",
                url = "https://www.adobe.com/products/firefly.html",
                citationNumber = 1,
                startIndex = 66,
                endIndex = 78  // "Adobe Firefly" - corrected to actual text length
            ),
            Citation(
                title = "AI painting Generator - Adobe Firefly",
                url = "https://www.adobe.com/products/firefly/features/ai-painting-generator.html",
                citationNumber = 2,
                startIndex = 90,  // "AI painting" - corrected position
                endIndex = 101    // corrected to actual text length
            )
        )
        
        val parsedMessage = ParsedConversationMessage(
            messageContent = "Here are some popular types to look for: Adobe Firefly is a great tool for AI painting generation.",
            state = ConversationState.COMPLETED,
            sources = testSources
        )
        
        every { chatClient.chat("test", emptyMap(), any()) } returns flow { emit(parsedMessage) }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("test"))

        // Wait for all coroutines to complete
        advanceUntilIdle()

        val messages = vm.messages.value
        assertEquals(2, messages.size) // User message + assistant message
        
        val assistantMessage = messages[1]
        assertTrue(!assistantMessage.isFromUser)
        assertNotNull(assistantMessage.citations)
        assertEquals(2, assistantMessage.citations?.size)
        
        val citations = assistantMessage.citations!!
        assertEquals("Adobe Firefly - Free Generative AI for creatives", citations[0].title)
        assertEquals("AI painting Generator - Adobe Firefly", citations[1].title)
        assertEquals(1, citations[0].citationNumber)
        assertEquals(2, citations[1].citationNumber)
    }

    // ========== Welcome Card Tests ==========

    @Test
    fun `welcome card is shown initially when config allows`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        
        assertTrue(vm.showWelcomeCard.value)
        assertTrue(vm.welcomeConfig.value.showWelcomeCard)
    }

    @Test
    fun `dismissWelcomeCard hides the welcome card`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        
        assertTrue(vm.showWelcomeCard.value)
        vm.dismissWelcomeCard()
        assertTrue(!vm.showWelcomeCard.value)
    }

    @Test
    fun `sending first message dismisses welcome card`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        every { chatClient.chat("First message", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage("Response", ConversationState.COMPLETED))
        }
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        assertTrue(vm.showWelcomeCard.value)
        
        vm.processEvent(ChatEvent.SendMessage("First message"))
        advanceUntilIdle()
        
        assertTrue(!vm.showWelcomeCard.value)
    }

    // ========== Feedback Tests ==========

    @Test
    fun `thumbsUp event shows positive feedback dialog`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        
        vm.processEvent(com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent.ThumbsUp("test-interaction-id"))
        
        val state = vm.state.value as ChatScreenState.Idle
        assertNotNull(state.feedback)
        assertEquals("test-interaction-id", state.feedback?.interactionId)
        assertEquals(com.adobe.marketing.mobile.concierge.ui.state.FeedbackType.POSITIVE, state.feedback?.feedbackType)
    }

    @Test
    fun `thumbsDown event shows negative feedback dialog`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        
        vm.processEvent(com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent.ThumbsDown("test-interaction-id"))
        
        val state = vm.state.value as ChatScreenState.Idle
        assertNotNull(state.feedback)
        assertEquals("test-interaction-id", state.feedback?.interactionId)
        assertEquals(com.adobe.marketing.mobile.concierge.ui.state.FeedbackType.NEGATIVE, state.feedback?.feedbackType)
    }

    @Test
    fun `dismissFeedbackDialog clears feedback state`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        
        vm.processEvent(com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent.ThumbsUp("test-id"))
        val stateWithFeedback = vm.state.value as ChatScreenState.Idle
        assertNotNull(stateWithFeedback.feedback)
        
        vm.processEvent(com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent.DismissFeedbackDialog)
        
        val stateAfterDismiss = vm.state.value as ChatScreenState.Idle
        assertNull(stateAfterDismiss.feedback)
    }

    @Test
    fun `submitFeedback sends feedback and updates message state`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        coEvery { chatClient.sendFeedback(any(), any()) } returns true
        
        // Create a message flow with an interactionId
        every { chatClient.chat("Hello", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage(
                messageContent = "Response",
                state = ConversationState.COMPLETED,
                interactionId = "interaction-123"
            ))
        }
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        
        // Send a message to create an assistant message with an interactionId
        vm.processEvent(ChatEvent.SendMessage("Hello"))
        advanceUntilIdle()
        
        val feedback = com.adobe.marketing.mobile.concierge.ui.state.Feedback(
            interactionId = "interaction-123",
            feedbackType = com.adobe.marketing.mobile.concierge.ui.state.FeedbackType.POSITIVE,
            selectedCategories = listOf("Helpful", "Accurate"),
            notes = "Great response!"
        )
        
        vm.processEvent(com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent.SubmitFeedback(feedback))
        advanceUntilIdle()
        
        // Verify feedback was sent
        coVerify { chatClient.sendFeedback(any(), any()) }
        
        // Verify feedback dialog is dismissed
        val state = vm.state.value as ChatScreenState.Idle
        assertNull(state.feedback)
        
        // Verify message was updated with feedback state
        val messages = vm.messages.value
        val assistantMessage = messages.last()
        assertEquals(FeedbackState.Positive, assistantMessage.feedbackState)
    }

    @Test
    fun `submitFeedback with negative feedback updates message state`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        coEvery { chatClient.sendFeedback(any(), any()) } returns true
        
        every { chatClient.chat("Hello", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage(
                messageContent = "Response",
                state = ConversationState.COMPLETED,
                interactionId = "interaction-456"
            ))
        }
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Hello"))
        advanceUntilIdle()
        
        val feedback = com.adobe.marketing.mobile.concierge.ui.state.Feedback(
            interactionId = "interaction-456",
            feedbackType = com.adobe.marketing.mobile.concierge.ui.state.FeedbackType.NEGATIVE,
            selectedCategories = listOf("Unhelpful"),
            notes = "Not relevant"
        )
        
        vm.processEvent(com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent.SubmitFeedback(feedback))
        advanceUntilIdle()
        
        val messages = vm.messages.value
        val assistantMessage = messages.last()
        assertEquals(FeedbackState.Negative, assistantMessage.feedbackState)
    }

    // ========== Prompt Suggestion Tests ==========

    @Test
    fun `promptSuggestionClick auto-sends message`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        vm.processEvent(MessageInteractionEvent.PromptSuggestionClick("What can you do?"))
        runCurrent()

        // Prompt suggestion should auto-send, so input should be empty and message added
        assertEquals(UserInputState.Empty, vm.inputState.value)
        val messages = vm.messages.value
        assertTrue(messages.isNotEmpty())
        val userMessage = messages.first()
        assertTrue(userMessage.isFromUser)
    }

    // ========== Text Input State Tests ==========

    @Test
    fun `onTextStateChanged with empty text sets Empty state`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        
        vm.onTextStateChanged("")
        
        assertTrue(vm.inputState.value is UserInputState.Empty)
    }

    @Test
    fun `onTextStateChanged with non-empty text sets Editing state`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        
        vm.onTextStateChanged("Hello")
        
        val state = vm.inputState.value as UserInputState.Editing
        assertEquals("Hello", state.content)
    }

    // ========== Open/Close Concierge Tests ==========

    @Test
    fun `openConcierge sets isConciergeActive to true`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        
        assertTrue(!vm.isConciergeActive.value)
        
        vm.openConcierge()
        
        assertTrue(vm.isConciergeActive.value)
    }

    @Test
    fun `closeConcierge sets isConciergeActive to false`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        
        vm.openConcierge()
        assertTrue(vm.isConciergeActive.value)
        
        vm.closeConcierge()
        
        assertTrue(!vm.isConciergeActive.value)
    }

    // ========== Multimodal Content Tests ==========

    @Test
    fun `message with multimodal elements uses Mixed content type`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        
        val multimodalElements = listOf(
            MultimodalElement(
                id = "element-1",
                url = "https://example.com/image.jpg",
                content = mapOf("type" to "image")
            )
        )
        
        every { chatClient.chat("Show me products", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage(
                messageContent = "Here are some products",
                state = ConversationState.COMPLETED,
                multimodalElements = multimodalElements
            ))
        }
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Show me products"))
        advanceUntilIdle()
        
        val messages = vm.messages.value
        val assistantMessage = messages.last()
        
        assertTrue(assistantMessage.content is com.adobe.marketing.mobile.concierge.ui.state.MessageContent.Mixed)
        val mixedContent = assistantMessage.content as com.adobe.marketing.mobile.concierge.ui.state.MessageContent.Mixed
        assertEquals("Here are some products", mixedContent.text)
        assertEquals(1, mixedContent.multimodalElements?.size)
    }

    @Test
    fun `message without multimodal elements uses Text content type`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        
        every { chatClient.chat("Hello", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage(
                messageContent = "Hi there",
                state = ConversationState.COMPLETED,
                multimodalElements = emptyList()
            ))
        }
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Hello"))
        advanceUntilIdle()
        
        val messages = vm.messages.value
        val assistantMessage = messages.last()
        
        assertTrue(assistantMessage.content is com.adobe.marketing.mobile.concierge.ui.state.MessageContent.Text)
        val textContent = assistantMessage.content as com.adobe.marketing.mobile.concierge.ui.state.MessageContent.Text
        assertEquals("Hi there", textContent.text)
    }

    // ========== Prompt Suggestions in Messages Tests ==========

    @Test
    fun `message includes prompt suggestions when provided`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        
        val suggestions = listOf("Tell me more", "Show examples", "Explain further")
        
        every { chatClient.chat("Hello", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage(
                messageContent = "Hi! How can I help?",
                state = ConversationState.COMPLETED,
                promptSuggestions = suggestions
            ))
        }
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Hello"))
        advanceUntilIdle()
        
        val messages = vm.messages.value
        val assistantMessage = messages.last()
        
        assertEquals(3, assistantMessage.promptSuggestions.size)
        assertEquals("Tell me more", assistantMessage.promptSuggestions[0])
        assertEquals("Show examples", assistantMessage.promptSuggestions[1])
        assertEquals("Explain further", assistantMessage.promptSuggestions[2])
    }

    // ========== Conversation ID Tests ==========

    @Test
    fun `conversationId is captured and used in feedback`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        
        // Capture the feedback argument
        val feedbackSlot = slot<com.adobe.marketing.mobile.concierge.ui.state.Feedback>()
        coEvery { chatClient.sendFeedback(capture(feedbackSlot), any()) } returns true
        
        every { chatClient.chat("Hello", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage(
                messageContent = "Response",
                state = ConversationState.COMPLETED,
                conversationId = "conv-123",
                interactionId = "interaction-456"
            ))
        }
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Hello"))
        advanceUntilIdle()
        
        val feedback = com.adobe.marketing.mobile.concierge.ui.state.Feedback(
            interactionId = "interaction-456",
            feedbackType = com.adobe.marketing.mobile.concierge.ui.state.FeedbackType.POSITIVE
        )
        
        vm.processEvent(com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent.SubmitFeedback(feedback))
        advanceUntilIdle()
        
        // Verify the captured feedback includes the conversationId
        assertEquals("conv-123", feedbackSlot.captured.conversationId)
    }

    @Test
    fun `conversationId follows the backend across turns rather than pinning to the first value seen`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)

        val feedbackSlot = slot<com.adobe.marketing.mobile.concierge.ui.state.Feedback>()
        coEvery { chatClient.sendFeedback(capture(feedbackSlot), any()) } returns true

        every { chatClient.chat("Hello", emptyMap(), any()) } returns flow {
            emit(
                ParsedConversationMessage(
                    messageContent = "Response",
                    state = ConversationState.COMPLETED,
                    conversationId = "conv-1",
                    interactionId = "interaction-1"
                )
            )
        }
        // The backend rolls the session (e.g. after 30 idle minutes) and reports a new
        // conversationId on the very next turn.
        every { chatClient.chat("Hello again", emptyMap(), any()) } returns flow {
            emit(
                ParsedConversationMessage(
                    messageContent = "Response again",
                    state = ConversationState.COMPLETED,
                    conversationId = "conv-2",
                    interactionId = "interaction-2"
                )
            )
        }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Hello"))
        advanceUntilIdle()
        vm.processEvent(ChatEvent.SendMessage("Hello again"))
        advanceUntilIdle()

        val feedback = com.adobe.marketing.mobile.concierge.ui.state.Feedback(
            interactionId = "interaction-2",
            feedbackType = com.adobe.marketing.mobile.concierge.ui.state.FeedbackType.POSITIVE
        )
        vm.processEvent(com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent.SubmitFeedback(feedback))
        advanceUntilIdle()

        // Feedback on the second turn must be tagged with the conversation the backend is
        // currently on, not the one pinned from the very first response.
        assertEquals("conv-2", feedbackSlot.captured.conversationId)
    }

    // ========== Ordered Elements Tests ==========

    @Test
    fun `orderedElements with CTA appends standalone CtaButton message`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()

        every { chatClient.chat("Go", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage(
                messageContent = "Tap below",
                state = ConversationState.COMPLETED,
                orderedElements = listOf(
                    ParsedMultimodalItem.Cta(NetworkCtaButton(label = "Shop All", url = "https://example.com/shop"))
                )
            ))
        }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Go"))
        advanceUntilIdle()

        val messages = vm.messages.value
        // user + text + CTA = 3
        assertEquals(3, messages.size)
        assertTrue(messages[1].content is com.adobe.marketing.mobile.concierge.ui.state.MessageContent.Text)
        assertTrue(messages[2].content is com.adobe.marketing.mobile.concierge.ui.state.MessageContent.CtaButton)
        val ctaContent = messages[2].content as com.adobe.marketing.mobile.concierge.ui.state.MessageContent.CtaButton
        assertEquals("Shop All", ctaContent.button.label)
    }

    @Test
    fun `orderedElements with cards appends separate Mixed card message`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val card = MultimodalElement(id = "card-1")

        every { chatClient.chat("Products", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage(
                messageContent = "Here they are",
                state = ConversationState.COMPLETED,
                orderedElements = listOf(ParsedMultimodalItem.Card(card))
            ))
        }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Products"))
        advanceUntilIdle()

        val messages = vm.messages.value
        // user + text + carousel = 3
        assertEquals(3, messages.size)
        assertTrue(messages[1].content is com.adobe.marketing.mobile.concierge.ui.state.MessageContent.Text)
        val mixed = messages[2].content as com.adobe.marketing.mobile.concierge.ui.state.MessageContent.Mixed
        assertEquals(1, mixed.multimodalElements?.size)
    }

    @Test
    fun `orderedElements interleaves CTA before cards preserving array order`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val card = MultimodalElement(id = "card-1")

        every { chatClient.chat("Mix", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage(
                messageContent = "Here you go",
                state = ConversationState.COMPLETED,
                orderedElements = listOf(
                    ParsedMultimodalItem.Cta(NetworkCtaButton(label = "Shop", url = "https://example.com")),
                    ParsedMultimodalItem.Card(card)
                )
            ))
        }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Mix"))
        advanceUntilIdle()

        val messages = vm.messages.value
        // user + text + CTA + carousel = 4
        assertEquals(4, messages.size)
        assertTrue(messages[2].content is com.adobe.marketing.mobile.concierge.ui.state.MessageContent.CtaButton)
        assertTrue(messages[3].content is com.adobe.marketing.mobile.concierge.ui.state.MessageContent.Mixed)
    }

    @Test
    fun `multiple CTAs each produce a separate CtaButton message`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()

        every { chatClient.chat("Options", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage(
                messageContent = "Choose one",
                state = ConversationState.COMPLETED,
                orderedElements = listOf(
                    ParsedMultimodalItem.Cta(NetworkCtaButton(label = "A", url = "https://example.com/a")),
                    ParsedMultimodalItem.Cta(NetworkCtaButton(label = "B", url = "https://example.com/b"))
                )
            ))
        }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Options"))
        advanceUntilIdle()

        val messages = vm.messages.value
        // user + text + CTA1 + CTA2 = 4
        assertEquals(4, messages.size)
        val cta1 = messages[2].content as com.adobe.marketing.mobile.concierge.ui.state.MessageContent.CtaButton
        val cta2 = messages[3].content as com.adobe.marketing.mobile.concierge.ui.state.MessageContent.CtaButton
        assertEquals("A", cta1.button.label)
        assertEquals("B", cta2.button.label)
    }

    @Test
    fun `empty orderedElements falls back to legacy Mixed behavior`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()
        val elements = listOf(MultimodalElement(id = "card-1"))

        every { chatClient.chat("Hello", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage(
                messageContent = "Here are products",
                state = ConversationState.COMPLETED,
                multimodalElements = elements,
                orderedElements = emptyList()
            ))
        }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Hello"))
        advanceUntilIdle()

        val messages = vm.messages.value
        // user + Mixed = 2 (legacy path)
        assertEquals(2, messages.size)
        assertTrue(messages[1].content is com.adobe.marketing.mobile.concierge.ui.state.MessageContent.Mixed)
    }

    @Test
    fun `text message has no interactionId when orderedElements contains a CTA`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()

        every { chatClient.chat("Connect", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage(
                messageContent = "I'll connect you with an agent.",
                state = ConversationState.COMPLETED,
                interactionId = "interaction-123",
                orderedElements = listOf(
                    ParsedMultimodalItem.Cta(NetworkCtaButton(label = "Chat now", url = "https://example.com/chat"))
                )
            ))
        }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Connect"))
        advanceUntilIdle()

        val messages = vm.messages.value
        // user + text + CTA = 3
        assertEquals(3, messages.size)
        // text message must NOT have interactionId so feedback controls are suppressed
        assertNull(messages[1].interactionId)
        assertTrue(messages[2].content is com.adobe.marketing.mobile.concierge.ui.state.MessageContent.CtaButton)
    }

    @Test
    fun `text message retains interactionId when orderedElements contains only cards`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()

        every { chatClient.chat("Products", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage(
                messageContent = "Here are some products.",
                state = ConversationState.COMPLETED,
                interactionId = "interaction-456",
                orderedElements = listOf(ParsedMultimodalItem.Card(MultimodalElement(id = "card-1")))
            ))
        }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Products"))
        advanceUntilIdle()

        val messages = vm.messages.value
        // user + text + carousel = 3; text message retains interactionId for feedback
        assertEquals(3, messages.size)
        assertEquals("interaction-456", messages[1].interactionId)
    }

    @Test
    fun `orderedElements with empty text removes placeholder and shows only CTA`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>()

        every { chatClient.chat("Chat", emptyMap(), any()) } returns flow {
            emit(ParsedConversationMessage(
                messageContent = "",
                state = ConversationState.COMPLETED,
                orderedElements = listOf(
                    ParsedMultimodalItem.Cta(NetworkCtaButton(label = "Chat now", url = "https://example.com/chat"))
                )
            ))
        }

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        vm.processEvent(ChatEvent.SendMessage("Chat"))
        advanceUntilIdle()

        val messages = vm.messages.value
        // user + CTA only — no empty text bubble
        assertEquals(2, messages.size)
        assertTrue(messages[1].content is MessageContent.CtaButton)
        val cta = messages[1].content as MessageContent.CtaButton
        assertEquals("Chat now", cta.button.label)
    }

    // ========== Theme Config Tests ==========

    @Test
    fun `updateWelcomeConfigFromTheme updates welcome config`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)
        
        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)
        
        val themeConfig = com.adobe.marketing.mobile.concierge.ui.theme.ConciergeThemeConfig(
            name = "Test Brand",
            text = com.adobe.marketing.mobile.concierge.ui.theme.ConciergeTextStrings(
                welcomeHeading = "Custom Welcome Header",
                welcomeSubheading = "Custom Subheader"
            )
        )
        
        vm.updateWelcomeConfigFromTheme(themeConfig)
        
        assertEquals("Custom Welcome Header", vm.welcomeConfig.value.welcomeHeader)
        assertEquals("Custom Subheader", vm.welcomeConfig.value.subHeader)
    }

    @Test
    fun `updateWelcomeConfigFromTheme with null does not change config`() = runTest {
        val fakeSpeech = FakeSpeechCapturing()
        val chatClient = mockk<ConciergeConversationServiceClient>(relaxed = true)

        val vm = ConciergeChatViewModel(app, fakeSpeech, chatClient, sessionDispatcher = testDispatcher)

        val originalConfig = vm.welcomeConfig.value

        vm.updateWelcomeConfigFromTheme(null)

        // Config should remain unchanged
        assertEquals(originalConfig, vm.welcomeConfig.value)
    }

    // ========== handleLinkClick Tests ==========

    @Test
    fun `handleLinkClick with blank URL does nothing`() = runTest {
        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick("   ", ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, null)

        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        verify(exactly = 0) { tryOpenAsAppLink(any(), any()) }
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `handleLinkClick host callback returning true prevents any further handling`() = runTest {
        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick("tel:+15555550100", ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, handleLink = { true })

        verify(exactly = 0) { tryOpenAsAppLink(any(), any()) }
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `handleLinkClick with tel scheme calls tryOpenWithSystemHandler and does not open overlay`() = runTest {
        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick("tel:+15555550100", ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, null)

        verify { tryOpenWithSystemHandler(app, "tel:+15555550100") }
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `handleLinkClick with geo scheme calls tryOpenWithSystemHandler`() = runTest {
        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick("geo:0,0?q=1+Apple+Park+Way", ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, null)

        verify { tryOpenWithSystemHandler(app, "geo:0,0?q=1+Apple+Park+Way") }
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `handleLinkClick with percent-encoded store-locator geo URL calls tryOpenWithSystemHandler`() = runTest {
        val geoUrl = "geo:0,0?q=The%20Mall%20At%20Robinson%2C%20Pittsburgh%2C%20PA%2015205-4834"
        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick(geoUrl, ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, null)

        verify { tryOpenWithSystemHandler(app, geoUrl) }
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `handleLinkClick with mailto scheme calls tryOpenWithSystemHandler`() = runTest {
        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick("mailto:user@example.com", ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, null)

        verify { tryOpenWithSystemHandler(app, "mailto:user@example.com") }
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `handleLinkClick with https URL opens overlay when not an App Link`() = runTest {
        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick("https://example.com", ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, null)

        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertEquals("https://example.com", vm.webviewOverlay.value)
    }

    @Test
    fun `handleLinkClick with https URL handled as App Link does not open overlay`() = runTest {
        every { tryOpenAsAppLink(any(), any()) } returns true

        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick("https://example.com", ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, null)

        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `handleLinkClick with https URL opens native app when one handles it`() = runTest {
        every { tryOpenInNativeApp(any(), any()) } returns true
        val url = "https://www.google.com/maps/dir/?api=1&destination=Golden1Center"

        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick(url, ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, null)

        verifyOrder {
            tryOpenAsAppLink(app, url)
            tryOpenInNativeApp(app, url)
        }
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `handleLinkClick falls back to overlay when no native app handles https URL`() = runTest {
        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick("https://example.com", ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, null)

        verify { tryOpenInNativeApp(app, "https://example.com") }
        assertEquals("https://example.com", vm.webviewOverlay.value)
    }

    @Test
    fun `handleLinkClick host callback takes precedence over native app`() = runTest {
        every { tryOpenInNativeApp(any(), any()) } returns true

        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick("https://example.com", ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, handleLink = { true })

        verify(exactly = 0) { tryOpenAsAppLink(any(), any()) }
        verify(exactly = 0) { tryOpenInNativeApp(any(), any()) }
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `handleLinkClick host App Link takes precedence over native app`() = runTest {
        every { tryOpenAsAppLink(any(), any()) } returns true
        every { tryOpenInNativeApp(any(), any()) } returns true

        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick("https://example.com", ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, null)

        verify(exactly = 0) { tryOpenInNativeApp(any(), any()) }
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `handleLinkClick blocks intent links before any app launch`() = runTest {
        every { tryOpenAsAppLink(any(), any()) } returns true
        every { tryOpenInNativeApp(any(), any()) } returns true
        val url = "intent://maps.google.com/maps#Intent;scheme=https;package=com.google.android.apps.maps;end"

        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick(url, ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, null)

        verify(exactly = 0) { tryOpenAsAppLink(any(), any()) }
        verify(exactly = 0) { tryOpenInNativeApp(any(), any()) }
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `handleLinkClick does not try native app for non-web schemes`() = runTest {
        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick("tel:+15555550100", ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, null)

        verify(exactly = 0) { tryOpenInNativeApp(any(), any()) }
        verify { tryOpenWithSystemHandler(app, "tel:+15555550100") }
    }

    @Test
    fun `handleLinkClick with blocked scheme is silently dropped`() = runTest {
        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick("javascript:alert(1)", ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, null)

        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `handleLinkClick from privacy notice tracks its origin and drops blocked schemes`() = runTest {
        val dispatchedEvents = mutableListOf<Event>()
        val vm = ConciergeChatViewModel(
            app,
            FakeSpeechCapturing(),
            DefaultImageProvider(),
            mockk<ConciergeConversationServiceClient>(relaxed = true),
            sessionDispatcher = testDispatcher
        ) { dispatchedEvents += it }
        val origin = ConciergeConstants.TrackingEvent.LinkClickOrigin.PRIVACY_NOTICE

        listOf("javascript:alert(1)", "file:///sdcard/privacy.html", "intent://privacy#Intent;end")
            .forEach { vm.handleLinkClick(it, origin, null) }
        vm.handleLinkClick("https://example.com/privacy", origin, null)

        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertEquals("https://example.com/privacy", vm.webviewOverlay.value)
        assertEquals(
            List(4) { "privacyNotice" },
            dispatchedEvents
                .filter { it.name == ConciergeConstants.TrackingEvent.Name.LINK_CLICKED }
                .map { it.eventData?.get(ConciergeConstants.TrackingEvent.EventData.Key.ORIGIN) }
        )
    }

    @Test
    fun `handleLinkClick host callback returning false falls through to normal routing`() = runTest {
        val vm = ConciergeChatViewModel(app)
        vm.handleLinkClick("tel:+15555550100", ConciergeConstants.TrackingEvent.LinkClickOrigin.INLINE, handleLink = { false })

        verify { tryOpenWithSystemHandler(app, "tel:+15555550100") }
        assertNull(vm.webviewOverlay.value)
    }

    // ========== CTA Button Click Tests ==========

    private fun createVmCapturingEvents(dispatchedEvents: MutableList<Event>): ConciergeChatViewModel =
        ConciergeChatViewModel(
            app,
            FakeSpeechCapturing(),
            DefaultImageProvider(),
            mockk<ConciergeConversationServiceClient>(relaxed = true),
            sessionDispatcher = testDispatcher
        ) { dispatchedEvents += it }

    private val linkEventKeys = with(ConciergeConstants.TrackingEvent.EventData.Key) { setOf(URL, LABEL, ORIGIN) }

    /** The CTA and link click tracking events, as (event name, url/label/origin data) pairs. */
    private fun trackedClicks(events: List<Event>): List<Pair<String, Map<String, Any?>>> {
        val names = with(ConciergeConstants.TrackingEvent.Name) { setOf(CTA_BUTTON_CLICKED, LINK_CLICKED) }
        return events.filter { it.name in names }.map { it.name to it.eventData.filterKeys { key -> key in linkEventKeys } }
    }

    /** The tracking events expected for a CTA click: CTA Button Clicked, then Link Clicked with origin `cta`. */
    private fun ctaClicks(label: String, url: String): List<Pair<String, Map<String, Any?>>> {
        val key = ConciergeConstants.TrackingEvent.EventData.Key
        val name = ConciergeConstants.TrackingEvent.Name
        return listOf(
            name.CTA_BUTTON_CLICKED to mapOf(key.URL to url, key.LABEL to label),
            name.LINK_CLICKED to mapOf(key.URL to url, key.ORIGIN to ConciergeConstants.TrackingEvent.LinkClickOrigin.CTA)
        )
    }

    @Test
    fun `CtaButtonClick opens url with summary appended and tracks raw url`() = runTest {
        val dispatchedEvents = mutableListOf<Event>()
        val vm = createVmCapturingEvents(dispatchedEvents)
        val cta = NetworkCtaButton(
            label = "Chat now",
            url = "https://example.com/chat",
            summary = "refund for order 12345"
        )

        vm.processEvent(MessageInteractionEvent.CtaButtonClick(cta))

        assertEquals("https://example.com/chat?summary=refund%20for%20order%2012345", vm.webviewOverlay.value)
        assertEquals(ctaClicks("Chat now", "https://example.com/chat"), trackedClicks(dispatchedEvents))
    }

    @Test
    fun `CtaButtonClick passes url with summary to host link handler`() = runTest {
        val vm = ConciergeChatViewModel(app)
        var receivedUrl: String? = null
        val cta = NetworkCtaButton(
            label = "Chat now",
            url = "https://example.com/chat",
            summary = "abc123"
        )

        vm.processEvent(MessageInteractionEvent.CtaButtonClick(cta)) { url ->
            receivedUrl = url
            true
        }

        assertEquals("https://example.com/chat?summary=abc123", receivedUrl)
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `CtaButtonClick without summary opens and tracks raw url`() = runTest {
        val dispatchedEvents = mutableListOf<Event>()
        val vm = createVmCapturingEvents(dispatchedEvents)

        vm.processEvent(MessageInteractionEvent.CtaButtonClick(NetworkCtaButton("Shop", "https://example.com/shop")))

        assertEquals("https://example.com/shop", vm.webviewOverlay.value)
        assertEquals(ctaClicks("Shop", "https://example.com/shop"), trackedClicks(dispatchedEvents))
    }

    @Test
    fun `CtaButtonClick without summary passes raw url to host link handler`() = runTest {
        val vm = ConciergeChatViewModel(app)
        var receivedUrl: String? = null

        vm.processEvent(MessageInteractionEvent.CtaButtonClick(NetworkCtaButton("Shop", "https://example.com/shop?a=1"))) {
            receivedUrl = it
            true
        }

        assertEquals("https://example.com/shop?a=1", receivedUrl)
    }

    @Test
    fun `CtaButtonClick with summary falls back to overlay with appended url when host declines`() = runTest {
        val dispatchedEvents = mutableListOf<Event>()
        val vm = createVmCapturingEvents(dispatchedEvents)
        var receivedUrl: String? = null
        val cta = NetworkCtaButton("Chat", "https://example.com/chat", summary = "hi")

        vm.processEvent(MessageInteractionEvent.CtaButtonClick(cta)) {
            receivedUrl = it
            false
        }
        advanceUntilIdle()

        assertEquals("https://example.com/chat?summary=hi", receivedUrl)
        assertEquals("https://example.com/chat?summary=hi", vm.webviewOverlay.value)
        assertEquals(ctaClicks("Chat", "https://example.com/chat"), trackedClicks(dispatchedEvents))
    }

    @Test
    fun `CtaButtonClick with summary passes opaque url unchanged to host link handler`() = runTest {
        val vm = createVmCapturingEvents(mutableListOf())
        var receivedUrl: String? = null
        val cta = NetworkCtaButton("Call us", "tel:+15555550100", summary = "hi")

        vm.processEvent(MessageInteractionEvent.CtaButtonClick(cta)) {
            receivedUrl = it
            true
        }
        advanceUntilIdle()

        assertEquals("tel:+15555550100", receivedUrl)
        assertNull(vm.webviewOverlay.value)
    }

    @Test
    fun `CtaButtonClick with summary on blocked scheme does not modify or open the url`() = runTest {
        val vm = createVmCapturingEvents(mutableListOf())
        var receivedUrl: String? = null
        val url = "javascript://comment%0Aalert(1)"
        val cta = NetworkCtaButton("Open", url, summary = "hi")

        vm.processEvent(MessageInteractionEvent.CtaButtonClick(cta)) {
            receivedUrl = it
            false
        }
        advanceUntilIdle()

        assertEquals(url, receivedUrl)
        assertNull(vm.webviewOverlay.value)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
    }

    @Test
    fun `CtaButtonClick with summary on blank url does not navigate`() = runTest {
        val dispatchedEvents = mutableListOf<Event>()
        val vm = createVmCapturingEvents(dispatchedEvents)
        var handlerCalled = false
        val cta = NetworkCtaButton("Chat", "   ", summary = "hi")

        vm.processEvent(MessageInteractionEvent.CtaButtonClick(cta)) {
            handlerCalled = true
            true
        }
        advanceUntilIdle()

        assertFalse(handlerCalled)
        assertNull(vm.webviewOverlay.value)
        assertEquals(ctaClicks("Chat", "   ").take(1), trackedClicks(dispatchedEvents))
    }

    @Test
    fun `CtaButtonClick keeps a url that already has a summary parameter`() = runTest {
        val dispatchedEvents = mutableListOf<Event>()
        val vm = createVmCapturingEvents(dispatchedEvents)
        var receivedUrl: String? = null
        val url = "https://example.com/chat?summary=existing"

        vm.processEvent(MessageInteractionEvent.CtaButtonClick(NetworkCtaButton("Chat", url, summary = "hi"))) {
            receivedUrl = it
            true
        }

        assertEquals(url, receivedUrl)
        assertEquals(ctaClicks("Chat", url), trackedClicks(dispatchedEvents))
    }
}
