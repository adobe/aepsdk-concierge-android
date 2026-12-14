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

package com.adobe.marketing.mobile.concierge.ui.state

import androidx.compose.runtime.Immutable
import com.adobe.marketing.mobile.concierge.network.Citation
import com.adobe.marketing.mobile.concierge.network.LinkHint
import com.adobe.marketing.mobile.concierge.network.MultimodalElement
import com.adobe.marketing.mobile.concierge.network.CtaButton as NetworkCtaButton
import com.adobe.marketing.mobile.concierge.ui.components.card.ProductActionButton
import com.adobe.marketing.mobile.concierge.ui.components.footer.FeedbackState
import java.util.UUID

/**
 * Enum representing feedback sentiment type
 */
internal enum class FeedbackType {
    POSITIVE,
    NEGATIVE
}

/**
 * Data class for feedback - used both for showing the dialog and submitting feedback
 */
internal data class Feedback(
    val interactionId: String,
    val feedbackType: FeedbackType,
    val selectedCategories: List<String> = emptyList(),
    val notes: String = "",
    val conversationId: String? = null
)

/**
 * Represents the overall state of the chat screen.
 */
internal sealed class ChatScreenState {
    abstract val feedback: Feedback?

    /**
     * Chat is in idle state, waiting for user interaction.
     */
    data class Idle(
        override val feedback: Feedback? = null
    ) : ChatScreenState()

    /**
     * Chat is actively processing a user message.
     */
    data class Processing(
        override val feedback: Feedback? = null
    ) : ChatScreenState()

    /**
     * A voice conversation owns the chat. Typed sends, dictation, and data handoffs are held off
     * until it ends.
     */
    data class VoiceSession(
        override val feedback: Feedback? = null
    ) : ChatScreenState()

    /**
     * Chat is in an error state.
     */
    data class Error(
        val error: String,
        override val feedback: Feedback? = null
    ) : ChatScreenState()
}

/**
 * Represents UI events that can be processed by the ViewModel.
 */
internal sealed class ChatEvent {
    /**
     * User wants to send a message.
     */
    data class SendMessage(val message: String) : ChatEvent()

    /**
     * An error occurred while processing the input.
     */
    data class Error(val message: String) : ChatEvent()

    /**
     * User dismissed the error, returning to idle state.
     */
    object Reset : ChatEvent()

}


internal sealed class MicEvent : ChatEvent() {
    object StartRecording : MicEvent()
    data class StopRecording(val isCancelled: Boolean, val isError: Boolean) : MicEvent()
}

internal class DisclaimerClickedEvent(val url: String) : ChatEvent()

/**
 * Represents feedback events that can be processed by the ViewModel.
 */
internal sealed class FeedbackEvent : ChatEvent() {
    /**
     * User provided positive feedback for a response.
     */
    data class ThumbsUp(val interactionId: String) : FeedbackEvent()

    /**
     * User provided negative feedback for a response.
     */
    data class ThumbsDown(val interactionId: String) : FeedbackEvent()
    
    /**
     * User submitted feedback through the dialog.
     */
    data class SubmitFeedback(val feedback: Feedback) : FeedbackEvent()
    
    /**
     * User dismissed the feedback dialog.
     */
    object DismissFeedbackDialog : FeedbackEvent()
}

/**
 * Represents message interaction events that can be processed by the ViewModel.
 */
internal sealed class MessageInteractionEvent : ChatEvent() {
    /**
     * User clicked on a product action button.
     */
    data class ProductActionClick(val button: ProductActionButton) : MessageInteractionEvent()

    /**
     * User clicked on a product image.
     */
    data class ProductImageClick(val element: MultimodalElement) : MessageInteractionEvent()

    /**
     * User clicked on a prompt suggestion.
     */
    data class PromptSuggestionClick(val suggestion: String) : MessageInteractionEvent()

    /**
     * User clicked on a welcome prompt suggestion.
     */
    data class WelcomePromptSuggestionClick(val suggestion: String) : MessageInteractionEvent()

    /*
     * User clicked on a ctaButton in the message.
     */
    data class CtaButtonClick(val ctaButton: NetworkCtaButton) : MessageInteractionEvent()
}

/**
 * Represents different types of content in a chat message
 */
// TODO: Find a better place for this, e.g. ChatMessage.MessageContent
@Immutable
internal sealed class MessageContent {
    data class Text(val text: String) : MessageContent()
    data class Mixed(
        val text: String,
        val multimodalElements: List<MultimodalElement>? = null
    ) : MessageContent()
    data class CtaButton(val button: NetworkCtaButton) : MessageContent()

    /** A native response element occurrence, rendered by its registered app renderer. */
    data class NativeCard(val cardId: String) : MessageContent()
}

/**
 * A chat message data class that supports different content types.
 *
 * Marked [Immutable] so Compose can skip recomposition of unchanged message rows. The plain
 * `List` properties below are otherwise inferred as unstable, which makes every message item
 * recompose (and re-render its markdown) on every streaming update. Instances are only ever
 * replaced via `copy(...)`, never mutated in place, so the immutability promise holds.
 */
@Immutable
internal data class ChatMessage(
    val content: MessageContent,
    val isFromUser: Boolean,
    val timestamp: Long,
    val citations: List<Citation>? = null,
    val uniqueCitations: List<Citation>? = null,
    val interactionId: String? = null,
    val sseComplete: Boolean = false,
    val promptSuggestions: List<String> = emptyList(),
    val feedbackState: FeedbackState = FeedbackState.None,
    val ctaButton: NetworkCtaButton? = null,
    val feedbackEligible: Boolean = false,
    val linkHints: List<LinkHint> = emptyList(),
    /**
     * Stable local identity used as the transcript list key. A message keeps it across copies,
     * so a voice transcript bubble whose text changes keeps its list item.
     */
    val localId: String = UUID.randomUUID().toString(),
) {
    val text: String
        get() = when (content) {
            is MessageContent.Text -> content.text
            is MessageContent.Mixed -> content.text
            is MessageContent.CtaButton -> content.button.label
            is MessageContent.NativeCard -> ""
        }

    /**
     * True when this message is an agent thinking indicator: a non-user text message whose
     * stream is still open ([sseComplete] is false) and has produced no text yet. The thinking
     * animation composable is shown in place of message content and the footer
     * (citations/feedback) is suppressed until a real response arrives. A completed message is
     * never a thinking indicator, even if it is empty.
     */
    val isThinking: Boolean
        get() = !isFromUser && !sseComplete && content is MessageContent.Text && text.isEmpty()

    val hasFooterContent: Boolean
        get() = !isFromUser && (citations != null || interactionId != null || feedbackEligible)
}
