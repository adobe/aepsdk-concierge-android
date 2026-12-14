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

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adobe.marketing.mobile.concierge.ui.webview.WebviewOverlayDialog
import com.adobe.marketing.mobile.concierge.ui.components.feedback.FeedbackDialog
import com.adobe.marketing.mobile.concierge.ui.theme.FeedbackDisplayMode
import com.adobe.marketing.mobile.concierge.ConciergeStateRepository
import com.adobe.marketing.mobile.concierge.ui.components.header.ChatHeader
import com.adobe.marketing.mobile.concierge.ui.components.disclaimer.ConciergeDisclaimer
import com.adobe.marketing.mobile.concierge.ui.components.input.UserInput
import com.adobe.marketing.mobile.concierge.ui.components.input.VoiceControlState
import com.adobe.marketing.mobile.concierge.ui.components.messages.LocalNativeCardController
import com.adobe.marketing.mobile.concierge.ui.components.messages.MessageList
import kotlinx.coroutines.flow.StateFlow
import com.adobe.marketing.mobile.concierge.ui.components.welcome.WelcomeCard
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeTheme
import com.adobe.marketing.mobile.concierge.ui.config.WelcomeConfig
import com.adobe.marketing.mobile.concierge.ui.state.ChatEvent
import com.adobe.marketing.mobile.concierge.ui.state.ChatMessage
import com.adobe.marketing.mobile.concierge.ui.state.ChatScreenState
import com.adobe.marketing.mobile.concierge.ui.state.Feedback
import com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent
import com.adobe.marketing.mobile.concierge.ui.state.MessageInteractionEvent
import com.adobe.marketing.mobile.concierge.ui.state.MessageInteractionEvent.ProductActionClick
import com.adobe.marketing.mobile.concierge.ui.state.MessageInteractionEvent.ProductImageClick
import com.adobe.marketing.mobile.concierge.ui.state.MessageInteractionEvent.PromptSuggestionClick
import com.adobe.marketing.mobile.concierge.ui.state.MessageInteractionEvent.CtaButtonClick
import com.adobe.marketing.mobile.concierge.ui.state.UserInputState
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeStyles
import com.adobe.marketing.mobile.concierge.utils.image.LocalImageProvider

/**
 * Wrapper composable that manages the display of the Concierge Chat in a dialog.
 *
 * This composable provides a convenient way to integrate Concierge Chat by:
 * - Managing the show/hide state of the chat dialog internally
 * - Rendering your content composable
 * - Providing a callback to trigger the chat dialog from anywhere in your content
 * - Displaying the chat in a properly configured full-screen dialog
 *
 * @param viewModel The ConciergeChatViewModel to use for the chat session
 * @param surfaces List of surface URLs for the chat experience.
 * @param modifier Modifier to be applied to the chat content when displayed
 * @param handleLink Optional callback to intercept link clicks. Return true if handled; false for default WebView.
 * @param content The content composable that will be displayed. This composable receives
 *                a `showChat` callback function that can be invoked to show the chat dialog.
 *
 * Example usage:
 * ```
 * @Composable
 * fun MyScreen() {
 *     val viewModel = viewModel<ConciergeChatViewModel>()
 *
 *     ConciergeChat(
 *         viewModel = viewModel,
 *         surfaces = listOf("web://example.com/surface.html")
 *     ) { showChat ->
 *         Button(onClick = { showChat() }) {
 *             Text("Start Chat")
 *         }
 *     }
 * }
 * ```
 */
@Composable
fun ConciergeChat(
    modifier: Modifier = Modifier,
    viewModel: ConciergeChatViewModel,
    surfaces: List<String>? = null,
    handleLink: LinkHandler? = null,
    content: @Composable (showChat: () -> Unit) -> Unit
) {
    val showChatDialog by viewModel.isConciergeActive.collectAsStateWithLifecycle()
    val conciergeState by ConciergeStateRepository.instance.state.collectAsStateWithLifecycle()
    val repository = ConciergeStateRepository.instance
    var hasPresentedDialog by remember(viewModel) { mutableStateOf(false) }

    // Set surfaces in state when provided
    if (surfaces != null) {
        repository.setSurfaces(surfaces)
    }

    // Use passed-in surfaces for ready check when present (state may not have emitted yet this frame)
    val surfacesForReady = surfaces?.takeIf { it.isNotEmpty() } ?: conciergeState.surfaces
    val ready = !conciergeState.resetInProgress && conciergeState.configurationReady &&
        conciergeState.experienceCloudId != null &&
        surfacesForReady.isNotEmpty()

    val retainMountedDialog = showChatDialog && hasPresentedDialog && conciergeState.resetInProgress
    if (ready || retainMountedDialog) {
        // Capture the current theme to update welcome card config
        val currentTheme = ConciergeTheme.config
        LaunchedEffect(ConciergeTheme.config) {
            viewModel.updateWelcomeConfigFromTheme(currentTheme)
            viewModel.updateVoiceCopyFromTheme(currentTheme)
        }

        // Render the content composable with the callback
        content { if (ready) viewModel.openConcierge() }

        // Show the chat dialog when requested
        if (showChatDialog) {
            DisposableEffect(viewModel) {
                hasPresentedDialog = true
                onDispose { hasPresentedDialog = false }
            }
            Dialog(
                onDismissRequest = { viewModel.closeConcierge() },
                properties = DialogProperties(
                    dismissOnBackPress = true,
                    dismissOnClickOutside = false,
                    decorFitsSystemWindows = false
                )
            ) {
                val parentView = LocalView.current.parent as View
                val window = (parentView as DialogWindowProvider).window
                window.setDimAmount(0f)
                window.setWindowAnimations(-1)

                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                window.setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    window.attributes.fitInsetsTypes = 0
                    window.attributes.fitInsetsSides = 0
                }

                // Resize the dialog when the keyboard appears so the
                // header stays fixed and the weight(1f) messages area shrinks.
                @Suppress("DEPRECATION")
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

                // Match status bar / nav bar icon contrast to the chat background so icons stay visible.
                val isLightChatBg = ConciergeTheme.colors.background.luminance() > 0.5f
                WindowInsetsControllerCompat(window, window.decorView).apply {
                    isAppearanceLightStatusBars = isLightChatBg
                    isAppearanceLightNavigationBars = isLightChatBg
                }

                ConciergeChat(
                    viewModel = viewModel,
                    onClose = { viewModel.closeConcierge() },
                    modifier = modifier,
                    handleLink = handleLink
                )
            }
        }

    }
}

/**
 * Optional callback for intercepting link clicks (e.g., product cards, in-message links, citations).
 * Return `true` if the link was handled (e.g., opened as a deep link); return `false` to use
 * default behavior (in-app WebView overlay). When null, all links use the default WebView overlay.
 */
typealias LinkHandler = (url: String) -> Boolean

/**
 * Concierge chat composable (direct mode).
 *
 * @param viewModel The ConciergeChatViewModel for the chat session
 * @param onClose Callback when the close button is pressed
 * @param modifier Optional modifier for the chat content
 * @param handleLink Optional callback to intercept link clicks (product cards, in-message links, citations).
 *        Return true if the link was handled (e.g., opened as a deep link); return false to use
 *        default behavior (in-app WebView overlay). When null, all links use the WebView overlay.
 */
@Composable
fun ConciergeChat(
    viewModel: ConciergeChatViewModel,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    handleLink: LinkHandler? = null
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isInputEmpty by viewModel.isInputEmpty.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val webviewOverlay by viewModel.webviewOverlay.collectAsStateWithLifecycle(initialValue = null)
    val hasAudioPermission by viewModel.hasAudioPermission.collectAsStateWithLifecycle()
    val showWelcomeCard by viewModel.showWelcomeCard.collectAsStateWithLifecycle()
    val welcomeConfig by viewModel.welcomeConfig.collectAsStateWithLifecycle()
    val isVoiceSessionActive by viewModel.isVoiceSessionActive.collectAsStateWithLifecycle()
    val isVoiceConnecting by viewModel.isVoiceConnecting.collectAsStateWithLifecycle()
    val voiceEnabled by viewModel.voiceEnabled.collectAsStateWithLifecycle()
    val isVoiceAvailable by viewModel.isVoiceAvailable.collectAsStateWithLifecycle()
    val voiceScrollAnchorIndex by viewModel.voiceScrollAnchorIndex.collectAsStateWithLifecycle()
    val voiceControl = VoiceControlState(
        isAvailable = isVoiceAvailable,
        isActive = isVoiceSessionActive,
        isConnecting = isVoiceConnecting,
        isEnabled = voiceEnabled
    )
    
    val isReturningUser = remember { viewModel.isReturningUser() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = LocalContext.current.findActivity()

    // Capture the current theme to update welcome card config
    val currentTheme = ConciergeTheme.config
    LaunchedEffect(currentTheme) {
        viewModel.updateWelcomeConfigFromTheme(currentTheme)
        viewModel.updateVoiceCopyFromTheme(currentTheme)
    }

    // Refresh permission status when app resumes (e.g., returning from settings)
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissionStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Track chat open/close lifecycle across all integration modes (Compose direct, dialog, XML).
    // ChatOpened fires once when this composable enters composition.
    // ChatClosed fires when this composable leaves composition — which covers the close button,
    // back-press dialog dismissal, and XML view detachment — with no double-tracking.
    // Leaving the chat also ends a voice conversation, except when the activity is recreated for a
    // configuration change (for example, rotation): the ViewModel survives and the chat is shown
    // again, so the conversation keeps running.
    DisposableEffect(Unit) {
        viewModel.activateDataHandoffSession()
        viewModel.trackChatOpened()
        onDispose {
            if (activity?.isChangingConfigurations != true) {
                viewModel.stopVoiceSession()
            }
            viewModel.deactivateDataHandoffSession()
            viewModel.trackChatClosed()
        }
    }

    val resolvedLinkClick: (String, String) -> Unit = remember(handleLink) {
        { url, origin -> viewModel.handleLinkClick(url, origin, handleLink) }
    }

    val resolvedEvent: (ChatEvent) -> Unit = remember(handleLink) {
        { event -> viewModel.processEvent(event, handleLink) }
    }

    CompositionLocalProvider(
        LocalImageProvider provides viewModel.imageProvider,
        LocalNativeCardController provides viewModel.nativeCards
    ) {
        ConciergeChat(
            messages = messages,
            chatState = state,
            isInputEmpty = isInputEmpty,
            identityResetInProgress = viewModel.identityResetInProgress.collectAsStateWithLifecycle().value,
            inputStateFlow = viewModel.inputState,
            hasAudioPermission = hasAudioPermission,
            showWelcomeCard = showWelcomeCard,
            welcomeConfig = welcomeConfig,
            isReturningUser = isReturningUser,
            onTextChanged = viewModel::onTextStateChanged,
            onEvent = resolvedEvent,
            handleLink = resolvedLinkClick,
            onPermissionResult = { viewModel.refreshPermissionStatus() },
            onClose = onClose,
            modifier = modifier,
            voiceControl = voiceControl,
            voiceScrollAnchorIndex = voiceScrollAnchorIndex,
            onVoiceToggle = viewModel::toggleVoiceSession
        )
    }

    // Feedback as bottom sheet (`displayMode` "action") — outside Dialog for full-screen sheet
    ModalFeedbackOverlay(
        feedback = state.feedback,
        onDismiss = { resolvedEvent(FeedbackEvent.DismissFeedbackDialog) },
        onSubmit = { resolvedEvent(FeedbackEvent.SubmitFeedback(it)) }
    )

    // WebView overlay dialog used for handling link clicks that require a browser.
    webviewOverlay?.let { url ->
        WebviewOverlayDialog(
            url = url,
            onDismiss = viewModel::dismissWebviewOverlay
        )
    }
}

@Composable
@OptIn(ExperimentalComposeUiApi::class)
internal fun ConciergeChat(
    modifier: Modifier = Modifier,
    messages: List<ChatMessage>,
    chatState: ChatScreenState,
    isInputEmpty: Boolean,
    inputStateFlow: StateFlow<UserInputState>,
    hasAudioPermission: Boolean,
    showWelcomeCard: Boolean,
    welcomeConfig: WelcomeConfig,
    isReturningUser: Boolean,
    onTextChanged: (String) -> Unit,
    onEvent: (ChatEvent) -> Unit,
    handleLink: (String, String) -> Unit = { _, _ -> },
    onPermissionResult: (Boolean) -> Unit,
    onClose: () -> Unit,
    identityResetInProgress: Boolean = false,
    voiceControl: VoiceControlState = VoiceControlState(),
    voiceScrollAnchorIndex: Int? = null,
    onVoiceToggle: () -> Unit = {},
) {
    val style = ConciergeStyles.chatScreenStyle
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val modalFocusRequester = remember { FocusRequester() }
    val inputModeManager = LocalInputModeManager.current
    val modalFeedback = chatState.feedback.takeUnless {
        ConciergeTheme.behavior?.feedback?.displayMode == FeedbackDisplayMode.ACTION
    }
    var modalHasFocus by remember(modalFeedback != null) { mutableStateOf(false) }
    DisposableEffect(modalFeedback != null) {
        if (modalFeedback != null) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
        onDispose {}
    }
    LaunchedEffect(modalFeedback != null, inputModeManager.inputMode) {
        if (modalFeedback != null && inputModeManager.inputMode == InputMode.Keyboard && !modalHasFocus) {
            modalFocusRequester.requestFocus()
        }
    }
    if (LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler(enabled = modalFeedback != null) {
            focusManager.clearFocus(force = true)
            onEvent(FeedbackEvent.DismissFeedbackDialog)
        }
    }
    
    // Derive UI state from ChatScreenState
    val isProcessing = identityResetInProgress || chatState is ChatScreenState.Processing

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(style.backgroundColor)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .pointerInput(focusManager) {
                detectTapGestures { focusManager.clearFocus() }
            }
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                // Keep the boundary stable and redirect nested lazy-list focus into the modal.
                .focusProperties {
                    enter = {
                        if (modalFeedback != null) modalFocusRequester else FocusRequester.Default
                    }
                }
                .focusGroup()
                .then(
                    if (modalFeedback != null) {
                        Modifier
                            .blur(16.dp)
                            .clearAndSetSemantics {}
                    } else {
                        Modifier
                    }
                )
        ) {
            ChatHeader(
                onClose = onClose
            )

            // Messages list
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                val messageListStyle = ConciergeStyles.messageListStyle
                MessageList(
                    messages = messages,
                    onFeedback = { feedbackEvent -> onEvent(feedbackEvent) },
                    onActionClick = { button -> onEvent(ProductActionClick(button)) },
                    onImageClick = { element -> onEvent(ProductImageClick(element)) },
                    onSuggestionClick = { suggestion -> onEvent(PromptSuggestionClick(suggestion)) },
                    handleLink = handleLink,
                    privacyNotice = ConciergeTheme.behavior?.privacyNotice,
                    voiceScrollAnchorIndex = voiceScrollAnchorIndex,
                    // The ViewModel tracks the click and opens the CTA's click url.
                    onCtaButtonClick = { cta -> onEvent(CtaButtonClick(cta)) },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = messageListStyle.horizontalPadding)
                )
                
                // Welcome card, shown when no chat messages have been sent and text input is empty
                val shouldShowWelcome = showWelcomeCard && messages.isEmpty() && isInputEmpty

                androidx.compose.animation.AnimatedVisibility(
                    visible = shouldShowWelcome,
                    modifier = Modifier.fillMaxSize(),
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    val welcomeAlignment = when (
                        ConciergeTheme.behavior?.welcomeCard?.contentAlignment
                    ) {
                        "center" -> Alignment.Center
                        else -> Alignment.TopCenter
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(style.backgroundColor),
                        contentAlignment = welcomeAlignment
                    ) {
                        WelcomeCard(
                            config = welcomeConfig,
                            isReturningUser = isReturningUser,
                            onPromptClick = { prompt -> onEvent(MessageInteractionEvent.WelcomePromptSuggestionClick(prompt)) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                        )
                    }
                }
            }

            // User input — collects inputState internally so only this subtree recomposes per keystroke
            UserInputSection(
                inputStateFlow = inputStateFlow,
                onTextChange = onTextChanged,
                isProcessing = isProcessing,
                isEnabled = !identityResetInProgress,
                hasAudioPermission = hasAudioPermission,
                placeholder = ConciergeTheme.text?.inputPlaceholder,
                onSend = { text -> onEvent(ChatEvent.SendMessage(text)) },
                onMicEvent = onEvent,
                onPermissionResult = onPermissionResult,
                voiceControl = voiceControl,
                onVoiceToggle = onVoiceToggle,
                modifier = Modifier.fillMaxWidth()
            )

            // Disclaimer
            ConciergeDisclaimer(
                disclaimerConfig = ConciergeTheme.disclaimer,
                handleLink = handleLink,
                onEvent = onEvent,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Feedback dialog overlay (modal mode; bottom sheet is rendered at outer composable level)
        modalFeedback?.let { feedback ->
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            style.backgroundColor.copy(alpha = 0.35f)
                        } else {
                            Color.Black.copy(alpha = 0.32f)
                        }
                    )
                    .clearAndSetSemantics {}
                    .pointerInput(focusManager, keyboardController) {
                        detectTapGestures {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                        }
                    }
            )
            FeedbackDialog(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.Center)
                    .focusRequester(modalFocusRequester)
                    .onFocusChanged { modalHasFocus = it.hasFocus }
                    .focusGroup(),
                feedback = feedback,
                onDismiss = {
                    onEvent(FeedbackEvent.DismissFeedbackDialog)
                },
                onSubmit = { submittedFeedback ->
                    onEvent(FeedbackEvent.SubmitFeedback(submittedFeedback))
                }
            )
        }
    }
}

/**
 * Leaf composable that self-collects [inputStateFlow] so only the input row recomposes
 * per keystroke, keeping [MessageList] and other siblings fully skipped while typing.
 */
@Composable
private fun UserInputSection(
    inputStateFlow: StateFlow<UserInputState>,
    onTextChange: (String) -> Unit,
    isProcessing: Boolean,
    isEnabled: Boolean,
    hasAudioPermission: Boolean,
    placeholder: String?,
    onSend: (String) -> Unit,
    onMicEvent: (ChatEvent) -> Unit,
    onPermissionResult: (Boolean) -> Unit,
    voiceControl: VoiceControlState,
    onVoiceToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val inputState by inputStateFlow.collectAsStateWithLifecycle()
    UserInput(
        inputState = inputState,
        onTextChange = onTextChange,
        isProcessing = isProcessing,
        isEnabled = isEnabled,
        hasAudioPermission = hasAudioPermission,
        placeholder = placeholder,
        onSend = onSend,
        onMicEvent = onMicEvent,
        onPermissionResult = onPermissionResult,
        voiceControl = voiceControl,
        onVoiceToggle = onVoiceToggle,
        modifier = modifier
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Renders the feedback bottom sheet when displayMode is "action".
 *
 * The underlying [FeedbackDialog] in `ACTION` mode is implemented as its own [Dialog] with
 * `usePlatformDefaultWidth = false` and `Gravity.BOTTOM`, so it spawns a separate window and
 * occupies the full screen even when this composable is hosted inside another `Dialog` (e.g.,
 * the chat-host dialog integration). No outer-scope hoisting required.
 */
@Composable
private fun ModalFeedbackOverlay(
    feedback: Feedback?,
    onDismiss: () -> Unit,
    onSubmit: (Feedback) -> Unit
) {
    val displayMode = ConciergeTheme.behavior?.feedback?.displayMode
    if (displayMode == FeedbackDisplayMode.ACTION) {
        feedback?.let {
            FeedbackDialog(
                feedback = it,
                onDismiss = onDismiss,
                onSubmit = onSubmit
            )
        }
    }
}
