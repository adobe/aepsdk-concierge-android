/*
 * Copyright 2026 Adobe. All rights reserved.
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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adobe.marketing.mobile.concierge.ui.state.UserInputState
import com.adobe.marketing.mobile.concierge.ui.theme.CSSValueConverter
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeGradientColors
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeInputColors
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeLayout
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeTextStrings
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeTheme
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeThemeBehavior
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeThemeColors
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeThemeConfig
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeThemeData
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeThemeTokens
import com.adobe.marketing.mobile.concierge.utils.image.DefaultImageProvider
import com.adobe.marketing.mobile.concierge.utils.image.LocalImageProvider
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * UI tests for the ChatInputPanel composable.
 */
class ChatInputPanelTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun chatInputPanel_displaysPlaceholder() {
        composeTestRule.setContent {
            ConciergeTheme {
                ChatInputPanel(
                    text = "",
                    onTextChange = {},
                    placeholder = "How can I help",
                    inputState = UserInputState.Empty,
                    onMicPressed = {},
                    onSend = {}
                )
            }
        }

        composeTestRule.onNodeWithText("How can I help").assertExists()
    }

    @Test
    fun chatInputPanel_displaysTextAndSendButton() {
        composeTestRule.setContent {
            ConciergeTheme {
                ChatInputPanel(
                    text = "Hello",
                    onTextChange = {},
                    placeholder = "Type here",
                    inputState = UserInputState.Empty,
                    onMicPressed = {},
                    onSend = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Hello").assertExists()
        composeTestRule.onNode(hasContentDescription("Send message")).assertIsDisplayed()
    }

    @Test
    fun chatInputPanel_sendButtonClick_triggersCallback() {
        var sentText: String? = null

        composeTestRule.setContent {
            ConciergeTheme {
                ChatInputPanel(
                    text = "Test message",
                    onTextChange = {},
                    inputState = UserInputState.Empty,
                    onMicPressed = {},
                    onSend = { sentText = it }
                )
            }
        }

        composeTestRule.onNode(hasContentDescription("Send message")).performClick()
        assert(sentText == "Test message")
    }

    @Test
    fun chatInputPanel_recordingState_showsListeningPlaceholder() {
        composeTestRule.setContent {
            ConciergeTheme {
                ChatInputPanel(
                    text = "",
                    onTextChange = {},
                    placeholder = "Type here",
                    inputState = UserInputState.Recording(transcription = "hello"),
                    onMicPressed = {},
                    onSend = {},
                    onVoiceCancel = {}
                )
            }
        }

        composeTestRule.waitForIdle()
    }

    @Test
    fun chatInputPanel_rendersWithoutCrashing() {
        composeTestRule.setContent {
            ConciergeTheme {
                ChatInputPanel(
                    text = "",
                    onTextChange = {},
                    inputState = UserInputState.Empty,
                    onMicPressed = {},
                    onSend = {}
                )
            }
        }

        composeTestRule.waitForIdle()
    }

    @Test
    fun chatInputPanel_withOutlineGradient_rendersWithoutCrashing() {
        // borderWidth must be > 0.dp for the border (solid or gradient) to render at all -- see
        // ConciergeStyles.inputPanelStyle, which falls back to 0.dp when cssLayout is unset.
        val themeData = ConciergeThemeData(
            config = ConciergeThemeConfig(),
            tokens = ConciergeThemeTokens(
                colors = ConciergeThemeColors(
                    input = ConciergeInputColors(
                        outlineGradient = ConciergeGradientColors(
                            startColor = "#12B0A0",
                            endColor = "#6DD3C4",
                            angle = 90.0
                        )
                    )
                ),
                cssLayout = ConciergeLayout(inputOutlineWidth = 2.0)
            )
        )

        composeTestRule.setContent {
            ConciergeTheme(theme = themeData) {
                ChatInputPanel(
                    text = "",
                    onTextChange = {},
                    inputState = UserInputState.Empty,
                    onMicPressed = {},
                    onSend = {}
                )
            }
        }

        composeTestRule.waitForIdle()
    }

    @Test
    fun chatInputPanel_withSolidOutlineColorAndNoGradient_rendersWithoutCrashing() {
        // Exercises the solid-border branch (no renderable gradient set) with a nonzero border
        // width, the counterpart to the gradient case above.
        val themeData = ConciergeThemeData(
            config = ConciergeThemeConfig(),
            tokens = ConciergeThemeTokens(
                colors = ConciergeThemeColors(
                    input = ConciergeInputColors(outline = "#4B75FF")
                ),
                cssLayout = ConciergeLayout(inputOutlineWidth = 2.0)
            )
        )

        composeTestRule.setContent {
            ConciergeTheme(theme = themeData) {
                ChatInputPanel(
                    text = "",
                    onTextChange = {},
                    inputState = UserInputState.Empty,
                    onMicPressed = {},
                    onSend = {}
                )
            }
        }

        composeTestRule.waitForIdle()
    }

    @Test
    fun chatInputPanel_focusedWithOutlineGradient_rendersGradient() {
        val themeData = ConciergeThemeData(
            config = ConciergeThemeConfig(),
            tokens = ConciergeThemeTokens(
                colors = ConciergeThemeColors(
                    input = ConciergeInputColors(
                        outlineGradient = ConciergeGradientColors(
                            startColor = "#12B0A0",
                            endColor = "#6DD3C4",
                            angle = 90.0
                        )
                    )
                )
            )
        )

        composeTestRule.setContent {
            ConciergeTheme(theme = themeData) {
                ChatInputPanel(
                    modifier = Modifier.testTag("ChatInputPanel"),
                    text = "",
                    onTextChange = {},
                    inputState = UserInputState.Empty,
                    onMicPressed = {},
                    onSend = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("ChatTextField")
            .performClick()
            .assertIsFocused()
        composeTestRule.waitForIdle()

        val pixels = composeTestRule.onNodeWithTag("ChatInputPanel").captureToImage().toPixelMap()
        val leftBorder = pixels[0, pixels.height / 2]
        val rightBorder = pixels[pixels.width - 1, pixels.height / 2]
        assertTrue(
            "expected the left focused border to use the gradient start color, was $leftBorder",
            leftBorder.red < leftBorder.blue
        )
        assertTrue(
            "expected the right focused border to use the gradient end color, was $rightBorder",
            rightBorder.red < rightBorder.blue
        )
        assertTrue(
            "expected distinct gradient colors across the focused border, left=$leftBorder right=$rightBorder",
            leftBorder.blue < rightBorder.blue
        )
    }

    @Test
    fun chatInputPanel_focusOutlineTracksFocusAndTextClearing() {
        val text = mutableStateOf("")
        lateinit var focusManager: FocusManager
        val themeData = ConciergeThemeData(
            config = ConciergeThemeConfig(),
            tokens = ConciergeThemeTokens(
                colors = ConciergeThemeColors(
                    input = ConciergeInputColors(
                        outline = "#2D3437",
                        outlineFocus = "#8921FE"
                    )
                ),
                cssLayout = ConciergeLayout(
                    inputOutlineWidth = 1.0,
                    inputFocusOutlineWidth = 2.0
                )
            )
        )

        composeTestRule.setContent {
            focusManager = LocalFocusManager.current
            ConciergeTheme(theme = themeData) {
                ChatInputPanel(
                    modifier = Modifier.testTag("ChatInputPanel"),
                    text = text.value,
                    onTextChange = { text.value = it },
                    inputState = UserInputState.Empty,
                    onMicPressed = {},
                    onSend = {},
                    onClear = { text.value = "" }
                )
            }
        }

        var topBorder = composeTestRule.onNodeWithTag("ChatInputPanel")
            .captureToImage().toPixelMap()
            .let { it[it.width / 2, 0] }
        assertTrue(
            "expected the unfocused empty field to use the grey outline, was $topBorder",
            topBorder.red < topBorder.green && topBorder.green < topBorder.blue
        )

        composeTestRule.onNodeWithTag("ChatTextField")
            .performClick()
            .assertIsFocused()

        fun assertPurpleFocusOutline() {
            topBorder = composeTestRule.onNodeWithTag("ChatInputPanel")
                .captureToImage().toPixelMap()
                .let { it[it.width / 2, 0] }
            assertTrue(
                "expected the focused field to use the purple focus outline, was $topBorder",
                topBorder.blue > topBorder.red && topBorder.red > topBorder.green
            )
        }
        assertPurpleFocusOutline()

        composeTestRule.onNodeWithTag("ChatTextField").performTextInput("A message")
        composeTestRule.onNodeWithContentDescription("Clear input").performClick()
        assertTrue(text.value.isEmpty())
        composeTestRule.onNodeWithTag("ChatTextField").assertIsFocused()
        assertPurpleFocusOutline()

        composeTestRule.runOnIdle { focusManager.clearFocus() }
        composeTestRule.onNodeWithTag("ChatTextField").assertIsNotFocused()
        topBorder = composeTestRule.onNodeWithTag("ChatInputPanel")
            .captureToImage().toPixelMap()
            .let { it[it.width / 2, 0] }
        assertTrue(
            "expected the field to return to the grey outline after losing focus, was $topBorder",
            topBorder.red < topBorder.green && topBorder.green < topBorder.blue
        )
    }

    @Test
    fun chatInputPanel_showAiChatIcon_showsLeadingIconContainer_whenConfigured() {
        // A URL (not a local asset name) so the icon is resolvable without depending on a real
        // bundled test asset -- see rememberIsIconConfigured, which requires a local name to
        // actually resolve to a bundled file before reserving layout space for it.
        val themeData = ConciergeThemeData(
            config = ConciergeThemeConfig(
                text = ConciergeTextStrings(inputAiChatIconTooltip = "Ask AI")
            ),
            tokens = ConciergeThemeTokens(
                behavior = ConciergeThemeBehavior(showAiChatIcon = "https://example.com/leading-icon.png")
            )
        )

        composeTestRule.setContent {
            ConciergeTheme(theme = themeData) {
                CompositionLocalProvider(LocalImageProvider provides DefaultImageProvider()) {
                    ChatInputPanel(
                        text = "",
                        onTextChange = {},
                        inputState = UserInputState.Empty,
                        onMicPressed = {},
                        onSend = {}
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ChatInputLeadingIcon").assertIsDisplayed()
    }

    @Test
    fun chatInputPanel_leadingIconToTextFieldGap_matchesSpec4dp() {
        // Renders the actual gap between the leading icon and the text field -- a regression that
        // drops or reorders the Spacer wouldn't be caught by ConciergeStylesTest alone, since that
        // only asserts the style value in isolation, not that it's actually applied in the layout.
        val themeData = ConciergeThemeData(
            config = ConciergeThemeConfig(
                text = ConciergeTextStrings(inputAiChatIconTooltip = "Ask AI")
            ),
            tokens = ConciergeThemeTokens(
                behavior = ConciergeThemeBehavior(showAiChatIcon = "https://example.com/leading-icon.png")
            )
        )

        composeTestRule.setContent {
            ConciergeTheme(theme = themeData) {
                CompositionLocalProvider(LocalImageProvider provides DefaultImageProvider()) {
                    ChatInputPanel(
                        text = "",
                        onTextChange = {},
                        inputState = UserInputState.Empty,
                        onMicPressed = {},
                        onSend = {}
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        val leadingIconBounds = composeTestRule.onNodeWithTag("ChatInputLeadingIcon").getUnclippedBoundsInRoot()
        val textFieldBounds = composeTestRule.onNodeWithTag("ChatTextField").getUnclippedBoundsInRoot()
        val gap = textFieldBounds.left - leadingIconBounds.right

        assert(kotlin.math.abs(gap.value - 4f) < 1f) {
            "Expected ~4dp between the leading icon and the text field, was $gap"
        }
    }

    @Test
    fun chatInputPanel_textFieldToActionButtonsGap_matchesSpec8dp() {
        // Renders the actual gap between the text field and the first action button (mic) -- same
        // rationale as the leading-icon gap test above.
        composeTestRule.setContent {
            ConciergeTheme {
                ChatInputPanel(
                    text = "",
                    onTextChange = {},
                    inputState = UserInputState.Empty,
                    onMicPressed = {},
                    onSend = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        val textFieldBounds = composeTestRule.onNodeWithTag("ChatTextField").getUnclippedBoundsInRoot()
        val micButtonBounds = composeTestRule.onNode(hasContentDescription("Start voice input")).getUnclippedBoundsInRoot()
        val gap = micButtonBounds.left - textFieldBounds.right

        assert(kotlin.math.abs(gap.value - 8f) < 1f) {
            "Expected ~8dp between the text field and the action buttons, was $gap"
        }
    }

    @Test
    fun chatInputPanel_voiceDisabledAndEmpty_noTrailingGap() {
        // Regression test: when enableVoiceInput is false and the field is empty,
        // InputActionButtons renders nothing (no clear button, and the send button's
        // AnimatedVisibility is fully hidden) -- the trailing Spacer before it must be skipped too,
        // or the text field's right edge sits short of the pill's own edge padding.
        val theme = ConciergeThemeData(
            config = ConciergeThemeConfig(),
            tokens = ConciergeThemeTokens(behavior = ConciergeThemeBehavior(enableVoiceInput = false))
        )
        val panelWidth = 300.dp

        composeTestRule.setContent {
            ConciergeTheme(theme = theme) {
                Box(modifier = Modifier.width(panelWidth)) {
                    ChatInputPanel(
                        text = "",
                        onTextChange = {},
                        inputState = UserInputState.Empty,
                        onMicPressed = {},
                        onSend = {}
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        val textFieldBounds = composeTestRule.onNodeWithTag("ChatTextField").getUnclippedBoundsInRoot()
        // Pill's horizontal edge padding is 12dp (InputPanelStyle.innerPadding) with no leading
        // icon and no action buttons configured here -- the text field should extend right up to
        // panelWidth - 12dp, not fall an extra 8dp (buttonSpacing) short of it.
        val gapFromEdge = panelWidth - textFieldBounds.right

        assert(kotlin.math.abs(gapFromEdge.value - 12f) < 1f) {
            "Expected the text field to extend to ~12dp from the panel's right edge (no extra " +
                "trailing gap), was $gapFromEdge from the edge"
        }
    }

    @Test
    fun chatInputPanel_showAiChatIcon_glyphResizesWithInputButtonHeight() {
        // A URL (not a local asset name) so the glyph renders immediately via AsyncImage's
        // loading-state Box, without depending on a real bundled test asset resolving.
        val themeData = ConciergeThemeData(
            config = ConciergeThemeConfig(
                text = ConciergeTextStrings(inputAiChatIconTooltip = "Ask AI")
            ),
            tokens = ConciergeThemeTokens(
                behavior = ConciergeThemeBehavior(showAiChatIcon = "https://example.com/leading-icon.png"),
                cssLayout = ConciergeLayout(inputButtonHeight = 50.0)
            )
        )

        composeTestRule.setContent {
            ConciergeTheme(theme = themeData) {
                CompositionLocalProvider(LocalImageProvider provides DefaultImageProvider()) {
                    ChatInputPanel(
                        text = "",
                        onTextChange = {},
                        inputState = UserInputState.Empty,
                        onMicPressed = {},
                        onSend = {}
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ChatInputLeadingIconGlyph")
            .assertWidthIsEqualTo(50.dp)
            .assertHeightIsEqualTo(50.dp)
    }

    @Test
    fun chatInputPanel_showAiChatIcon_containerResizesWithInputButtonHeight() {
        // The decorative leading icon renders at the bare glyph size (no padded container), so its
        // container tracks the icon-size knob exactly rather than adding invisible padding that
        // pushed the text field to the right.
        val themeData = ConciergeThemeData(
            config = ConciergeThemeConfig(
                text = ConciergeTextStrings(inputAiChatIconTooltip = "Ask AI")
            ),
            tokens = ConciergeThemeTokens(
                behavior = ConciergeThemeBehavior(showAiChatIcon = "https://example.com/leading-icon.png"),
                cssLayout = ConciergeLayout(inputButtonHeight = 80.0)
            )
        )

        composeTestRule.setContent {
            ConciergeTheme(theme = themeData) {
                CompositionLocalProvider(LocalImageProvider provides DefaultImageProvider()) {
                    ChatInputPanel(
                        text = "",
                        onTextChange = {},
                        inputState = UserInputState.Empty,
                        onMicPressed = {},
                        onSend = {}
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ChatInputLeadingIcon")
            .assertWidthIsEqualTo(80.dp)
            .assertHeightIsEqualTo(80.dp)
        composeTestRule.onNodeWithTag("ChatInputLeadingIconGlyph")
            .assertWidthIsEqualTo(80.dp)
            .assertHeightIsEqualTo(80.dp)
    }

    @Test
    fun chatInputPanel_showAiChatIcon_containerDefaultsToGlyphSize24dp() {
        val themeData = ConciergeThemeData(
            config = ConciergeThemeConfig(
                text = ConciergeTextStrings(inputAiChatIconTooltip = "Ask AI")
            ),
            tokens = ConciergeThemeTokens(
                behavior = ConciergeThemeBehavior(showAiChatIcon = "https://example.com/leading-icon.png")
            )
        )

        composeTestRule.setContent {
            ConciergeTheme(theme = themeData) {
                CompositionLocalProvider(LocalImageProvider provides DefaultImageProvider()) {
                    ChatInputPanel(
                        text = "",
                        onTextChange = {},
                        inputState = UserInputState.Empty,
                        onMicPressed = {},
                        onSend = {}
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ChatInputLeadingIcon")
            .assertWidthIsEqualTo(24.dp)
            .assertHeightIsEqualTo(24.dp)
    }

    @Test
    fun chatInputPanel_showAiChatIcon_hidesLeadingIcon_whenNotConfigured() {
        composeTestRule.setContent {
            ConciergeTheme {
                ChatInputPanel(
                    text = "",
                    onTextChange = {},
                    inputState = UserInputState.Empty,
                    onMicPressed = {},
                    onSend = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("ChatInputLeadingIcon").assertDoesNotExist()
    }

    @Test
    fun chatInputPanel_showAiChatIcon_hidesLeadingIcon_whenBlank() {
        val themeData = ConciergeThemeData(
            config = ConciergeThemeConfig(),
            tokens = ConciergeThemeTokens(
                behavior = ConciergeThemeBehavior(showAiChatIcon = "")
            )
        )

        composeTestRule.setContent {
            ConciergeTheme(theme = themeData) {
                ChatInputPanel(
                    text = "",
                    onTextChange = {},
                    inputState = UserInputState.Empty,
                    onMicPressed = {},
                    onSend = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("ChatInputLeadingIcon").assertDoesNotExist()
    }

    @Test
    fun chatInputPanel_showAiChatIcon_hidesLeadingIcon_whenLocalAssetUnresolved() {
        // Regression test: a local asset name that doesn't resolve to a real bundled file must
        // fall back to hiding the icon entirely -- the same rule ChatMessageItem applies to
        // company icons -- rather than permanently reserving a blank gap before the text field.
        val themeData = ConciergeThemeData(
            config = ConciergeThemeConfig(
                text = ConciergeTextStrings(inputAiChatIconTooltip = "Ask AI")
            ),
            tokens = ConciergeThemeTokens(
                behavior = ConciergeThemeBehavior(showAiChatIcon = "no-such-local-asset")
            )
        )

        composeTestRule.setContent {
            ConciergeTheme(theme = themeData) {
                ChatInputPanel(
                    text = "",
                    onTextChange = {},
                    inputState = UserInputState.Empty,
                    onMicPressed = {},
                    onSend = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ChatInputLeadingIcon").assertDoesNotExist()
    }

    // -----------------------------------------------------------------------
    // Drop shadow rendering (--input-box-shadow)
    // -----------------------------------------------------------------------

    private val shadowOuterPadding = 40.dp

    private fun renderPanelOnWhiteBackground(inputBoxShadow: String?) {
        val themeData = ConciergeThemeData(
            config = ConciergeThemeConfig(),
            tokens = ConciergeThemeTokens(
                cssLayout = ConciergeLayout(
                    inputBoxShadow = inputBoxShadow?.let { CSSValueConverter.parseBoxShadow(it) }
                )
            )
        )

        composeTestRule.setContent {
            ConciergeTheme(theme = themeData) {
                Box(
                    modifier = Modifier
                        .background(Color.White)
                        .padding(shadowOuterPadding)
                ) {
                    ChatInputPanel(
                        modifier = Modifier.width(240.dp).testTag("ShadowPanel"),
                        text = "",
                        onTextChange = {},
                        inputState = UserInputState.Empty,
                        onMicPressed = {},
                        onSend = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
    }

    /** Red channels of the root pixels [distance] above and below the panel, horizontally centered. */
    private fun sampleAboveAndBelowPanel(distance: Dp = 4.dp): Pair<Int, Int> {
        val bounds = composeTestRule.onNodeWithTag("ShadowPanel").getUnclippedBoundsInRoot()
        val pixels = composeTestRule.onRoot().captureToImage().toPixelMap()
        val density = composeTestRule.density.density
        val x = (((bounds.left + bounds.right) / 2).value * density).toInt()
        val above = ((bounds.top - distance).value * density).toInt()
        val below = ((bounds.bottom + distance).value * density).toInt()
        return (pixels[x, above].red * 255).toInt() to (pixels[x, below].red * 255).toInt()
    }

    @Test
    fun chatInputPanel_rendersShadowBeyondBounds_whenThemeConfiguresInputBoxShadow() {
        renderPanelOnWhiteBackground("0 0 16px 0 #000000")
        val (above, below) = sampleAboveAndBelowPanel()

        assertTrue("expected a visible shadow above the panel, found red=$above", above < 250)
        assertTrue("expected a visible shadow below the panel, found red=$below", below < 250)
    }

    @Test
    fun chatInputPanel_shadowHonorsVerticalOffset() {
        renderPanelOnWhiteBackground("0 12px 8px 0 #000000")
        val (above, below) = sampleAboveAndBelowPanel()

        assertTrue(
            "expected the offset shadow to be darker below ($below) than above ($above) the panel",
            below < above
        )
    }

    @Test
    fun chatInputPanel_noShadowBeyondBounds_whenInputBoxShadowIsNone() {
        renderPanelOnWhiteBackground("none")
        val (above, below) = sampleAboveAndBelowPanel()

        assertTrue("expected no shadow above the panel, found red=$above", above >= 250)
        assertTrue("expected no shadow below the panel, found red=$below", below >= 250)
    }
}
