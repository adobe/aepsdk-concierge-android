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

package com.adobe.marketing.mobile.concierge.ui.components.input

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.adobe.marketing.mobile.concierge.ui.components.image.LocalAssetImage
import com.adobe.marketing.mobile.concierge.ui.components.image.rememberIsIconConfigured
import com.adobe.marketing.mobile.concierge.ui.state.UserInputState
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeStyles
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeGradient
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeTheme
import com.adobe.marketing.mobile.concierge.ui.theme.conciergeBoxShadow
import com.adobe.marketing.mobile.concierge.ui.theme.conciergeGradientBorder

/**
 * Chat input panel with text field, microphone button, and send button.
 * Used when not in voice recording mode.
 *
 * @param modifier Modifier for the composable
 * @param text The current text input value
 * @param onTextChange Callback when the text input changes
 * @param placeholder Placeholder text for the input field
 * @param enable Whether the input field and buttons are enabled. The text field is additionally
 * disabled while [inputState] is [UserInputState.Recording]
 * @param inputState The current state of user input (e.g. Empty, Editing)
 * @param onMicPressed Callback when the microphone button is pressed
 * @param onSend Callback when a send button is pressed with non-empty text
 * @param borderColors List of colors for the animated border gradient
 * @param voiceControl What to show for voice conversations. The text field is disabled while one
 * is running
 * @param onVoicePressed Callback when the voice conversation button is pressed
 */
@Composable
internal fun ChatInputPanel(
    modifier: Modifier = Modifier,
    text: String,
    onTextChange: (String) -> Unit,
    placeholder: String = "How can I help",
    enable: Boolean = true,
    isProcessing: Boolean = false,
    inputState: UserInputState = UserInputState.Empty,
    onMicPressed: () -> Unit,
    onSend: (String) -> Unit,
    onVoiceCancel: (() -> Unit)? = null,
    onClear: (() -> Unit)? = null,
    borderColors: List<Color> = emptyList(),
    isFocused: Boolean = false,
    voiceControl: VoiceControlState = VoiceControlState(),
    onVoicePressed: () -> Unit = {}
) {
    val style = ConciergeStyles.inputPanelStyle
    val enableVoiceInput = ConciergeTheme.behavior?.enableVoiceInput ?: true

    val borderModifier = resolveInputBorder(isFocused, style).toModifier()

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .conciergeBoxShadow(style.boxShadow, style.innerShape)
            .then(borderModifier),
        shape = style.innerShape,
        color = style.backgroundColor
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(style.innerPadding),
            // Spec `align-items: center` -- the text and action icons share a common vertical center
            // so the placeholder/input text lines up with the leading icon and the send/mic buttons.
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Reserve layout space only once the icon is actually resolvable -- same rule
            // ChatMessageItem applies to company icons -- so a typo'd/missing local asset name
            // hides the icon entirely instead of leaving a permanent blank gap before the text field.
            val leadingIconPath = ConciergeTheme.behavior?.showAiChatIcon
                ?.takeIf { rememberIsIconConfigured(it) }
            if (leadingIconPath != null) {
                // The leading icon is decorative (not a tap target), so it renders at the bare glyph
                // size with no padded container -- the spec's 4px gap to the text field is provided
                // explicitly below rather than by container padding, which previously left a wide
                // blank gap between the glyph and the text.
                Box(
                    modifier = Modifier
                        .size(ConciergeStyles.inputRowIconSize)
                        .testTag("ChatInputLeadingIcon"),
                    contentAlignment = Alignment.Center
                ) {
                    LocalAssetImage(
                        source = leadingIconPath,
                        contentDescription = ConciergeTheme.text?.inputAiChatIconTooltip ?: "Ask AI",
                        modifier = Modifier
                            .size(ConciergeStyles.inputRowIconSize)
                            .testTag("ChatInputLeadingIconGlyph")
                    )
                }
                Spacer(modifier = Modifier.width(style.leadingIconSpacing))
            }

            ChatTextField(
                modifier = Modifier.weight(1f),
                value = text,
                onValueChange = onTextChange,
                // The text field is locked while recording, but the action buttons stay enabled so
                // the recording waveform isn't rendered with the disabled (dimmed) tint.
                isEnabled = enable && inputState !is UserInputState.Recording && !voiceControl.isActive,
                placeholder = if (inputState is UserInputState.Recording) style.listeningPlaceholderText else placeholder
            )

            // InputActionButtons renders nothing when voice input is off and the field is empty
            // (no clear button, and the send button's AnimatedVisibility is fully hidden) -- skip
            // the gap in that case so the pill's trailing edge doesn't show an extra blank space.
            if (enableVoiceInput || voiceControl.isAvailable || text.isNotBlank()) {
                Spacer(modifier = Modifier.width(style.buttonSpacing))
            }

            // Input action buttons (clear, mic, and send) with state-aware animations
            InputActionButtons(
                inputState = inputState,
                text = text,
                isProcessing = isProcessing,
                isEnabled = enable,
                onMicPressed = onMicPressed,
                onVoiceCancel = { onVoiceCancel?.invoke() },
                onSend = onSend,
                onClear = { onClear?.invoke() },
                buttonSpacing = style.buttonSpacing,
                voiceControl = voiceControl,
                onVoicePressed = onVoicePressed
            )
        }
    }
}

internal sealed interface InputBorderStyle {
    val width: Dp
    val shape: Shape

    data class Gradient(
        override val width: Dp,
        val gradient: ConciergeGradient,
        override val shape: Shape
    ) : InputBorderStyle

    data class Solid(
        override val width: Dp,
        val color: Color,
        override val shape: Shape
    ) : InputBorderStyle
}

internal fun resolveInputBorder(
    isFocused: Boolean,
    style: ConciergeStyles.InputPanelStyle
): InputBorderStyle? = when {
    isFocused && style.focusBorderWidth > 0.dp && style.borderGradient?.isRenderable == true ->
        InputBorderStyle.Gradient(style.focusBorderWidth, style.borderGradient, style.innerShape)
    isFocused && style.focusBorderWidth > 0.dp && style.focusBorderColor != null ->
        InputBorderStyle.Solid(style.focusBorderWidth, style.focusBorderColor, style.innerShape)
    !isFocused && style.borderWidth > 0.dp && style.borderGradient?.isRenderable == true ->
        InputBorderStyle.Gradient(style.borderWidth, style.borderGradient, style.innerShape)
    !isFocused && style.borderWidth > 0.dp && style.borderColor != null ->
        InputBorderStyle.Solid(style.borderWidth, style.borderColor, style.innerShape)
    else -> null
}

internal fun InputBorderStyle?.toModifier(): Modifier = when (this) {
    is InputBorderStyle.Gradient ->
        Modifier.conciergeGradientBorder(width = width, gradient = gradient, shape = shape)
    is InputBorderStyle.Solid ->
        Modifier.border(width = width, color = color, shape = shape)
    null -> Modifier
}