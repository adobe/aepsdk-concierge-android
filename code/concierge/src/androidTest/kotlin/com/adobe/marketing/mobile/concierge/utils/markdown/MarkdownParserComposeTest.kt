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

package com.adobe.marketing.mobile.concierge.utils.markdown

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDecoration
import com.adobe.marketing.mobile.concierge.ui.components.messages.ConciergeResponseList
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeMessageColors
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeTheme
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeThemeColors
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeThemeConfig
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeThemeData
import com.adobe.marketing.mobile.concierge.ui.theme.ThemeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Recomposition tests for [MarkdownParser.parse].
 *
 * These guard the performance fix where the expensive [MarkdownRenderer.render] call was wrapped in
 * `remember`. Without that, the full [AnnotatedString] is rebuilt on every recomposition for every
 * visible message, which during streaming scales as O(messages x chunks) and drives the app into
 * ANR/OOM. We assert behavior via referential identity of the returned [AnnotatedString]:
 * memoized renders return the same instance across recompositions, and a changed input produces a
 * new instance.
 */
class MarkdownParserComposeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun parse_reusesParagraphStyles_whenThemeAndTextAreUnchanged() {
        val results = mutableListOf<AnnotatedString>()
        val trigger = mutableStateOf(0)
        val json = """{"theme":{"--message-font-size":"16px","--line-height-body":"24px"}}"""
        composeTestRule.setContent {
            ConciergeTheme(
                theme = ConciergeThemeData(ConciergeThemeConfig(), ThemeParser.parseThemeTokens(json))
            ) {
                val tick = trigger.value
                val rendered = MarkdownParser.parse("First\nSecond")
                SideEffect {
                    @Suppress("UNUSED_EXPRESSION") tick
                    results.add(rendered)
                }
            }
        }
        for (value in 1..3) composeTestRule.runOnIdle { trigger.value = value }
        composeTestRule.runOnIdle {
            assertTrue(results.size > 1)
            assertTrue(results.first().paragraphStyles.isNotEmpty())
            results.forEach { assertSame(results.first(), it) }
        }
    }

    @Test
    fun parse_reusesRenderedResult_acrossRecompositions_whenTextUnchanged() {
        val results = mutableListOf<AnnotatedString>()
        val trigger = mutableStateOf(0)
        val text = "Here are some **men's marathon running shoes** that fit what you're after."

        composeTestRule.setContent {
            ConciergeTheme {
                // Read the trigger so bumping it forces this scope to recompose.
                val tick = trigger.value
                val rendered = MarkdownParser.parse(text)
                SideEffect {
                    // Capture the result of each successful (re)composition.
                    @Suppress("UNUSED_EXPRESSION") tick
                    results.add(rendered)
                }
            }
        }

        composeTestRule.waitForIdle()
        val firstRender = results.first()

        // Force two extra recompositions without changing the markdown input.
        composeTestRule.runOnIdle { trigger.value = 1 }
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle { trigger.value = 2 }
        composeTestRule.waitForIdle()

        composeTestRule.runOnIdle {
            // Recompositions actually happened...
            assertTrue(
                "Expected multiple compositions, captured ${results.size}",
                results.size >= 2
            )
            // ...yet every render returned the same memoized instance (render not re-run).
            results.forEach { assertSame(firstRender, it) }
        }
    }

    @Test
    fun parse_producesNewRenderedResult_whenTextChanges() {
        val results = mutableListOf<AnnotatedString>()
        val textState = mutableStateOf("First **bold** response")

        composeTestRule.setContent {
            ConciergeTheme {
                val rendered = MarkdownParser.parse(textState.value)
                SideEffect { results.add(rendered) }
            }
        }

        composeTestRule.waitForIdle()
        val firstRender = results.first()

        // Changing the markdown must invalidate the memoized render (key includes the text).
        composeTestRule.runOnIdle { textState.value = "Second, completely *different* response" }
        composeTestRule.waitForIdle()

        composeTestRule.runOnIdle {
            val latestRender = results.last()
            assertNotSame(firstRender, latestRender)
            assertNotEquals(firstRender.text, latestRender.text)
        }
    }

    @Test
    fun parse_recolorsLinks_whenThemeLinkColorChanges() {
        val results = mutableListOf<AnnotatedString>()
        val text = "Visit [the store](https://store.example.com)"
        val themeState = mutableStateOf(themeWithLinkColor("#FF0000"))

        composeTestRule.setContent {
            ConciergeTheme(theme = themeState.value) {
                val rendered = MarkdownParser.parse(text)
                SideEffect { results.add(rendered) }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle {
            assertEquals(Color(0xFFFF0000), linkColorOf(results.last()))
        }

        composeTestRule.runOnIdle { themeState.value = themeWithLinkColor("#00FF00") }
        composeTestRule.waitForIdle()

        composeTestRule.runOnIdle {
            assertEquals(Color(0xFF00FF00), linkColorOf(results.last()))
        }
    }

    @Test
    fun parse_fallsBackToTextColor_whenThemeOmitsLinkColor() {
        val results = mutableListOf<AnnotatedString>()
        val theme = ConciergeThemeData(
            config = ConciergeThemeConfig(
                colors = ConciergeThemeColors(primary = "#FF0000", onSurface = "#123456")
            ),
            tokens = null
        )

        composeTestRule.setContent {
            ConciergeTheme(theme = theme) {
                val rendered = MarkdownParser.parse("Visit [the store](https://store.example.com)")
                SideEffect { results.add(rendered) }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle {
            assertEquals(Color(0xFF123456), linkColorOf(results.last()))
        }
    }

    @Test
    fun parse_usesConfiguredHeadingColor_andRecomputesWhenThemeChanges() {
        val renderedResults = mutableListOf<AnnotatedString>()
        val themeState = mutableStateOf(themeWithHeadingColor("#FF0000"))

        composeTestRule.setContent {
            ConciergeTheme(theme = themeState.value) {
                val rendered = MarkdownParser.parse("### Parking options")
                SideEffect { renderedResults.add(rendered) }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle {
            assertEquals(Color(0xFFFF0000), renderedResults.last().spanStyles.single().item.color)
        }

        composeTestRule.runOnIdle { themeState.value = themeWithHeadingColor("#00FF00") }
        composeTestRule.waitForIdle()

        composeTestRule.runOnIdle {
            assertEquals(Color(0xFF00FF00), renderedResults.last().spanStyles.single().item.color)
        }
    }

    @Test
    fun responseList_usesConfiguredHeadingColor_andRecomputesWhenThemeChanges() {
        val listTokens = MarkdownTokenizer.tokenize("- ### Parking options")
            .filter { it.type == TokenType.LIST }
        val themeState = mutableStateOf(themeWithHeadingColor("#FF0000"))

        composeTestRule.setContent {
            ConciergeTheme(theme = themeState.value) {
                ConciergeResponseList(
                    listTokens = listTokens,
                    handleLink = { _, _ -> }
                )
            }
        }

        for ((hex, expectedColor) in listOf(
            "#FF0000" to Color(0xFFFF0000),
            "#00FF00" to Color(0xFF00FF00)
        )) {
            composeTestRule.runOnIdle { themeState.value = themeWithHeadingColor(hex) }

            val layouts = mutableListOf<TextLayoutResult>()
            composeTestRule.onNodeWithText("Parking options")
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }

            val rendered = layouts.single().layoutInput.text
            assertEquals("Parking options", rendered.text)
            val headingSpan = rendered.spanStyles.single()
            assertEquals(0, headingSpan.start)
            assertEquals(rendered.length, headingSpan.end)
            assertEquals(expectedColor, headingSpan.item.color)
        }
    }

    private fun themeWithLinkColor(hex: String) = ConciergeThemeData(
        config = ConciergeThemeConfig(
            colors = ConciergeThemeColors(message = ConciergeMessageColors(conciergeLink = hex))
        ),
        tokens = null
    )

    private fun themeWithHeadingColor(hex: String) = ConciergeThemeData(
        config = ConciergeThemeConfig(),
        tokens = ThemeParser.parseThemeTokens("""{"theme":{"--message-concierge-heading-color":"$hex"}}""")
    )

    private fun linkColorOf(rendered: AnnotatedString): Color =
        rendered.spanStyles.single { it.item.textDecoration == TextDecoration.Underline }.item.color
}
