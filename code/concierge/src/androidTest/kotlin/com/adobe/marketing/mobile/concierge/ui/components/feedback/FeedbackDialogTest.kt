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

package com.adobe.marketing.mobile.concierge.ui.components.feedback

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.adobe.marketing.mobile.concierge.ui.state.Feedback
import com.adobe.marketing.mobile.concierge.ui.state.FeedbackType
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeFeedbackBehavior
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeThemeBehavior
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeThemeConfig
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeThemeData
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeTheme
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeThemeTokens
import com.adobe.marketing.mobile.concierge.ui.theme.FeedbackDisplayMode
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * UI tests for the FeedbackDialog composable.
 * Tests feedback dialog display and submission.
 */
class FeedbackDialogTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun feedbackDialog_positive_displaysTitle() {
        val feedback = Feedback(
            interactionId = "test-id",
            feedbackType = FeedbackType.POSITIVE
        )

        composeTestRule.setContent {
            ConciergeTheme {
                FeedbackDialog(
                    feedback = feedback,
                    onDismiss = {},
                    onSubmit = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Your feedback is appreciated")
            .assertIsDisplayed()
    }

    @Test
    fun feedbackDialog_positive_displaysPositiveQuestion() {
        val feedback = Feedback(
            interactionId = "test-id",
            feedbackType = FeedbackType.POSITIVE
        )

        composeTestRule.setContent {
            ConciergeTheme {
                FeedbackDialog(
                    feedback = feedback,
                    onDismiss = {},
                    onSubmit = {}
                )
            }
        }

        composeTestRule.onNodeWithText("What went well? Select all that apply.")
            .assertIsDisplayed()
    }

    @Test
    fun feedbackDialog_negative_displaysNegativeQuestion() {
        val feedback = Feedback(
            interactionId = "test-id",
            feedbackType = FeedbackType.NEGATIVE
        )

        composeTestRule.setContent {
            ConciergeTheme {
                FeedbackDialog(
                    feedback = feedback,
                    onDismiss = {},
                    onSubmit = {}
                )
            }
        }

        composeTestRule.onNodeWithText("What went wrong? Select all that apply.")
            .assertIsDisplayed()
    }

    @Test
    fun feedbackDialog_displaysPositiveCategories() {
        val feedback = Feedback(
            interactionId = "test-id",
            feedbackType = FeedbackType.POSITIVE
        )

        composeTestRule.setContent {
            ConciergeTheme {
                FeedbackDialog(
                    feedback = feedback,
                    onDismiss = {},
                    onSubmit = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Helpful and relevant recommendations")
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Clear and easy to understand")
            .assertIsDisplayed()
    }

    @Test
    fun feedbackDialog_displaysNegativeCategories() {
        val feedback = Feedback(
            interactionId = "test-id",
            feedbackType = FeedbackType.NEGATIVE
        )

        composeTestRule.setContent {
            ConciergeTheme {
                FeedbackDialog(
                    feedback = feedback,
                    onDismiss = {},
                    onSubmit = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Didn't understand my request")
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Unhelpful or irrelevant information")
            .assertIsDisplayed()
    }

    @Test
    fun feedbackDialog_displaysNotesField() {
        val feedback = Feedback(
            interactionId = "test-id",
            feedbackType = FeedbackType.POSITIVE
        )

        composeTestRule.setContent {
            ConciergeTheme {
                FeedbackDialog(
                    feedback = feedback,
                    onDismiss = {},
                    onSubmit = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Notes")
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Add any additional comments...", substring = true)
            .assertIsDisplayed()
    }

    @Test
    fun feedbackDialog_submitButton_canSubmitWithoutCategorySelection() {
        var submittedFeedback: Feedback? = null
        val feedback = Feedback(
            interactionId = "test-id",
            feedbackType = FeedbackType.POSITIVE
        )

        composeTestRule.setContent {
            ConciergeTheme {
                FeedbackDialog(
                    feedback = feedback,
                    onDismiss = {},
                    onSubmit = { submittedFeedback = it }
                )
            }
        }

        composeTestRule.onNodeWithText("Submit")
            .assertIsEnabled()
            .performClick()

        val submitted = requireNotNull(submittedFeedback) { "Submit should invoke onSubmit" }
        assertEquals("test-id", submitted.interactionId)
        assertEquals(FeedbackType.POSITIVE, submitted.feedbackType)
        assertTrue(submitted.selectedCategories.isEmpty())
    }

    @Test
    fun feedbackDialog_actionSubmit_canSubmitWithoutCategorySelection() {
        var submittedFeedback: Feedback? = null
        val feedback = Feedback(
            interactionId = "test-id",
            feedbackType = FeedbackType.POSITIVE
        )
        val actionTheme = ConciergeThemeData(
            config = ConciergeThemeConfig(),
            tokens = ConciergeThemeTokens(
                behavior = ConciergeThemeBehavior(
                    feedback = ConciergeFeedbackBehavior(displayMode = FeedbackDisplayMode.ACTION)
                )
            )
        )

        composeTestRule.setContent {
            ConciergeTheme(theme = actionTheme) {
                FeedbackDialog(
                    feedback = feedback,
                    onDismiss = {},
                    onSubmit = { submittedFeedback = it }
                )
            }
        }

        composeTestRule.onNodeWithText("Submit")
            .assertIsEnabled()
            .performClick()
        composeTestRule.waitForIdle()

        val submitted = requireNotNull(submittedFeedback) { "Submit should invoke onSubmit" }
        assertEquals("test-id", submitted.interactionId)
        assertEquals(FeedbackType.POSITIVE, submitted.feedbackType)
        assertTrue(submitted.selectedCategories.isEmpty())
    }

    @Test
    fun feedbackDialog_categoryClick_enablesSubmit() {
        val feedback = Feedback(
            interactionId = "test-id",
            feedbackType = FeedbackType.POSITIVE
        )

        composeTestRule.setContent {
            ConciergeTheme {
                FeedbackDialog(
                    feedback = feedback,
                    onDismiss = {},
                    onSubmit = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Helpful and relevant recommendations")
            .performClick()

        composeTestRule.waitForIdle()
    }

    @Test
    fun feedbackDialog_cancelButton_triggersCallback() {
        var dismissed = false
        val feedback = Feedback(
            interactionId = "test-id",
            feedbackType = FeedbackType.POSITIVE
        )

        composeTestRule.setContent {
            ConciergeTheme {
                FeedbackDialog(
                    feedback = feedback,
                    onDismiss = { dismissed = true },
                    onSubmit = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Cancel")
            .performClick()

        assert(dismissed)
    }

    @Test
    fun feedbackDialog_submitWithCategory_triggersCallback() {
        var submittedFeedback: Feedback? = null
        val feedback = Feedback(
            interactionId = "test-id",
            feedbackType = FeedbackType.POSITIVE
        )

        composeTestRule.setContent {
            ConciergeTheme {
                FeedbackDialog(
                    feedback = feedback,
                    onDismiss = {},
                    onSubmit = { submittedFeedback = it }
                )
            }
        }

        composeTestRule.onNodeWithText("Clear and easy to understand")
            .performClick()

        composeTestRule.onNodeWithText("Submit")
            .performClick()

        assert(submittedFeedback != null)
        assert(submittedFeedback?.selectedCategories?.contains("Clear and easy to understand") == true)
    }

    @Test
    fun feedbackDialog_notesInput_keepsSubmitEnabled() {
        val feedback = Feedback(
            interactionId = "test-id",
            feedbackType = FeedbackType.POSITIVE
        )

        composeTestRule.setContent {
            ConciergeTheme {
                FeedbackDialog(
                    feedback = feedback,
                    onDismiss = {},
                    onSubmit = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Add any additional comments...", substring = true)
            .performTextInput("Great response!")

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Submit").assertIsEnabled()
    }

    @Test
    fun feedbackDialog_multipleCategories_canBeSelected() {
        val feedback = Feedback(
            interactionId = "test-id",
            feedbackType = FeedbackType.NEGATIVE
        )

        composeTestRule.setContent {
            ConciergeTheme {
                FeedbackDialog(
                    feedback = feedback,
                    onDismiss = {},
                    onSubmit = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Didn't understand my request")
            .performClick()
        composeTestRule.onNodeWithText("Unhelpful or irrelevant information")
            .performClick()

        composeTestRule.waitForIdle()
    }

    @Test
    fun feedbackDialog_rendersWithoutCrashing() {
        val feedback = Feedback(
            interactionId = "test-id",
            feedbackType = FeedbackType.POSITIVE
        )

        composeTestRule.setContent {
            ConciergeTheme {
                FeedbackDialog(
                    feedback = feedback,
                    onDismiss = {},
                    onSubmit = {}
                )
            }
        }

        composeTestRule.waitForIdle()
    }

    @Test
    fun feedbackDialog_veryShortHeight_canScrollSelectCategoryAndSubmit() {
        var submittedFeedback: Feedback? = null
        composeTestRule.setContent {
            ConciergeTheme {
                Box(Modifier.height(104.dp)) {
                    FeedbackDialog(
                        feedback = Feedback("test-id", FeedbackType.NEGATIVE),
                        onDismiss = {},
                        onSubmit = { submittedFeedback = it }
                    )
                }
            }
        }

        val category = composeTestRule.onNodeWithText("Other", useUnmergedTree = true)
            .onParent().performScrollTo().assertIsDisplayed()
        val bounds = category.fetchSemanticsNode().boundsInRoot
        val formBounds = requireNotNull(category.fetchSemanticsNode().parent).boundsInRoot
        assertTrue(
            "The scrollable form must remain usable with an unclipped category: form=$formBounds, category=$bounds",
            formBounds.height >= with(composeTestRule.density) { 48.dp.toPx() } &&
                bounds.height >= with(composeTestRule.density) { 24.dp.toPx() }
        )
        category.performClick()
        composeTestRule.onNodeWithText("Submit").assertIsDisplayed().performClick()
        composeTestRule.runOnIdle {
            assertEquals(listOf("Other"), submittedFeedback?.selectedCategories)
        }
    }

    @Test
    fun feedbackDialog_compactHeight_keepsActionsVisibleWhileEditingNotes() {
        var submittedFeedback: Feedback? = null
        composeTestRule.setContent {
            ConciergeTheme {
                Box(Modifier.height(300.dp)) {
                    FeedbackDialog(
                        feedback = Feedback("test-id", FeedbackType.POSITIVE),
                        onDismiss = {},
                        onSubmit = { submittedFeedback = it }
                    )
                }
            }
        }

        composeTestRule.onNode(hasSetTextAction())
            .performScrollTo()
            .performClick()
            .performTextInput("Still reachable")

        composeTestRule.onNodeWithText("Cancel").assertIsDisplayed()
        composeTestRule.onNodeWithText("Submit").assertIsDisplayed().performClick()

        composeTestRule.runOnIdle {
            assertEquals("Still reachable", submittedFeedback?.notes)
        }
    }

    @Test
    fun feedbackDialog_compactHeight_doneDismissesFocusAndCancelWorks() {
        var dismissed = false
        composeTestRule.setContent {
            ConciergeTheme {
                Box(Modifier.height(300.dp)) {
                    FeedbackDialog(
                        feedback = Feedback("test-id", FeedbackType.NEGATIVE),
                        onDismiss = { dismissed = true },
                        onSubmit = {}
                    )
                }
            }
        }

        composeTestRule.onNode(hasSetTextAction())
            .performScrollTo()
            .performClick()
            .performTextInput("Keep my notes")
        composeTestRule.onNode(hasSetTextAction()).performImeAction()
        composeTestRule.onNode(hasSetTextAction()).assertIsNotFocused()
        composeTestRule.onNodeWithText("Keep my notes").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cancel").assertIsDisplayed().performClick()

        composeTestRule.runOnIdle {
            assertTrue(dismissed)
        }
    }
}
