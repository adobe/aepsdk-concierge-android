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

package com.adobe.marketing.mobile.concierge.ui.components.messages

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import com.adobe.marketing.mobile.concierge.network.CtaButton
import com.adobe.marketing.mobile.concierge.network.MultimodalElement
import com.adobe.marketing.mobile.concierge.ui.components.card.ProductActionButton
import com.adobe.marketing.mobile.concierge.ui.state.ChatMessage
import com.adobe.marketing.mobile.concierge.ui.state.FeedbackEvent
import com.adobe.marketing.mobile.concierge.ui.state.MessageContent
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeStyles
import com.adobe.marketing.mobile.concierge.ui.theme.ConciergeTheme
import com.adobe.marketing.mobile.concierge.ui.theme.PrivacyNoticeConfig
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

private fun turnKey(message: ChatMessage): String = message.turnId ?: message.localId

/** Start of the turn ending before [end]; rows without a turn ID fall back to the last user row. */
private fun turnStartBefore(messages: List<ChatMessage>, end: Int): Int {
    val turnId = messages.getOrNull(end - 1)?.turnId
        ?: return messages.subList(0, end.coerceIn(0, messages.size)).indexOfLast { it.isFromUser }
    for (index in end - 1 downTo 0) {
        if (messages[index].turnId != turnId) return index + 1
    }
    return 0
}

internal fun privacyNoticeIndex(
    messages: List<ChatMessage>,
    privacyNotice: PrivacyNoticeConfig?
): Int {
    if (privacyNotice?.hasContent != true) return -1
    return messages.indexOfFirst { it.isFromUser && it.content is MessageContent.Text }
}

/**
 * Component that displays a list of chat messages.
 */
@Composable
internal fun MessageList(
    modifier: Modifier = Modifier,
    messages: List<ChatMessage>,
    onFeedback: (FeedbackEvent) -> Unit = {},
    onActionClick: (ProductActionButton) -> Unit = {},
    onImageClick: (MultimodalElement) -> Unit = {},
    onSuggestionClick: (String) -> Unit = {},
    handleLink: (String, String) -> Unit = { _, _ -> },
    onCtaButtonClick: (CtaButton) -> Unit = {},
    privacyNotice: PrivacyNoticeConfig? = null,
    listState: LazyListState = rememberLazyListState(),
    enableAutoScroll: Boolean = ConciergeTheme.behavior?.chat?.enableAutoScroll == true
) {
    val style = ConciergeStyles.messageListStyle
    val lastUserIndex = remember(messages) { messages.indexOfLast { it.isFromUser } }
    val privacyNoticeIndex = remember(messages, privacyNotice) { privacyNoticeIndex(messages, privacyNotice) }

    if (!enableAutoScroll) {
        var lastScrolledUserMessageIndex by remember { mutableStateOf<Int?>(null) }
        LaunchedEffect(lastUserIndex, listState) {
            if (lastUserIndex >= 0 && lastUserIndex != lastScrolledUserMessageIndex) {
                listState.animateScrollToItem(lastUserIndex)
                lastScrolledUserMessageIndex = lastUserIndex
            }
        }
    }

    BoxWithConstraints(modifier = modifier) {
        val viewportHeight = maxHeight
        val spacing = with(LocalDensity.current) { style.verticalSpacing.roundToPx() }
        val trailingSpace = if (enableAutoScroll) {
            TurnScrollPadding(messages, listState, constraints.maxHeight, spacing)
        } else 0
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(style.verticalSpacing),
            contentPadding = PaddingValues(bottom = with(LocalDensity.current) { trailingSpace.toDp() })
        ) {
            itemsIndexed(
                items = messages,
                key = { _, message -> message.localId }
            ) { index, message ->
                val fillReply = !enableAutoScroll && index == messages.lastIndex &&
                    !message.isFromUser && lastUserIndex == index - 1
                Box(
                    modifier = if (fillReply) {
                        Modifier.heightIn(min = viewportHeight).animateContentSize()
                    } else Modifier
                ) {
                    if (index == privacyNoticeIndex && privacyNotice != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(style.verticalSpacing)) {
                            PrivacyNoticeView(config = privacyNotice, handleLink = handleLink)
                            ChatMessageItem(
                                message = message,
                                onFeedback = onFeedback,
                                onActionClick = onActionClick,
                                onImageClick = onImageClick,
                                onSuggestionClick = onSuggestionClick,
                                handleLink = handleLink,
                                feedbackState = message.feedbackState,
                                onCtaButtonClick = onCtaButtonClick
                            )
                        }
                    } else {
                        ChatMessageItem(
                            message = message,
                            onFeedback = onFeedback,
                            onActionClick = onActionClick,
                            onImageClick = onImageClick,
                            onSuggestionClick = onSuggestionClick,
                            handleLink = handleLink,
                            feedbackState = message.feedbackState,
                            onCtaButtonClick = onCtaButtonClick
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TurnScrollPadding(
    messages: List<ChatMessage>,
    listState: LazyListState,
    viewportHeight: Int,
    spacing: Int
): Int {
    val turnStartIndex = remember(messages) { turnStartBefore(messages, messages.size) }
    val turnStart = messages.getOrNull(turnStartIndex)
    val turnId = turnStart?.let(::turnKey)
    val previousTurnId = remember(messages, turnStartIndex) {
        if (turnStartIndex > 0) messages.getOrNull(turnStartBefore(messages, turnStartIndex))?.let(::turnKey) else null
    }
    val currentMessages = rememberUpdatedState(messages)
    val currentTurn = rememberUpdatedState(turnId to previousTurnId)
    // Bounded: turns are appended, and a rollback only exposes the turn before the handled one.
    var handledTurnId by rememberSaveable { mutableStateOf<String?>(null) }
    var handledPreviousTurnId by rememberSaveable { mutableStateOf<String?>(null) }
    var pinnedTurnId by rememberSaveable { mutableStateOf<String?>(null) }
    var sdkScrollOwner by remember(listState) { mutableStateOf<Any?>(null) }

    fun releaseToUser() {
        pinnedTurnId = null
        val (turn, previous) = currentTurn.value
        if (turn != null && turn != handledPreviousTurnId) {
            handledTurnId = turn
            handledPreviousTurnId = previous
        }
    }
    suspend fun sdkScroll(scroll: suspend () -> Unit): Boolean {
        val owner = Any()
        sdkScrollOwner = owner
        try {
            coroutineScope { scroll() }
            return true
        } catch (e: CancellationException) {
            // Disposal leaves navigation pending; an external scroll takes ownership.
            if (!coroutineContext.isActive) throw e
            releaseToUser()
            return false
        } finally {
            if (sdkScrollOwner === owner) sdkScrollOwner = null
        }
    }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) releaseToUser()
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress && sdkScrollOwner == null }.collect { externalScroll ->
            if (externalScroll) releaseToUser()
        }
    }

    val rowHeights = remember(turnId, listState) { mutableStateMapOf<String, Int>() }
    val rowKeys = remember(messages, turnStartIndex) {
        if (turnStartIndex < 0) emptyList() else messages.subList(turnStartIndex, messages.size).map { it.localId }
    }
    val currentRowKeys = rememberUpdatedState(rowKeys)
    LaunchedEffect(turnId, turnStartIndex, listState) {
        var clamped = false
        snapshotFlow {
            val keys = currentRowKeys.value
            val layout = listState.layoutInfo
            val position = if (turnId != null && pinnedTurnId == turnId && sdkScrollOwner == null &&
                !listState.isScrollInProgress && layout.totalItemsCount == currentMessages.value.size
            ) {
                when {
                    listState.firstVisibleItemIndex == turnStartIndex &&
                        listState.firstVisibleItemScrollOffset == 0 -> AnchorPosition.AT_START
                    listState.firstVisibleItemIndex < turnStartIndex &&
                        !listState.canScrollForward -> AnchorPosition.CLAMPED
                    listState.firstVisibleItemIndex < turnStartIndex -> AnchorPosition.BEFORE_START
                    else -> AnchorPosition.AFTER_START
                }
            } else null
            TurnLayout(
                rows = layout.visibleItemsInfo.mapNotNull { item ->
                    (item.key as? String)?.takeIf { it in keys }?.let { it to item.size }
                },
                position = position
            )
        }.collect { layout ->
            rowHeights.keys.retainAll(currentRowKeys.value.toSet())
            layout.rows.forEach { (key, height) -> rowHeights[key] = height }
            when (layout.position) {
                AnchorPosition.CLAMPED -> clamped = true
                AnchorPosition.BEFORE_START -> if (!clamped) pinnedTurnId = null
                AnchorPosition.AFTER_START -> pinnedTurnId = null
                else -> clamped = false
            }
            // Repair only a bottom clamp, and only after the new padding has been laid out.
            if (clamped && layout.position == AnchorPosition.BEFORE_START &&
                pinnedTurnId == turnId && !listState.isScrollInProgress
            ) {
                clamped = false
                sdkScroll { listState.scrollToItem(turnStartIndex) }
            }
        }
    }
    val trailingSpace by remember(rowHeights, rowKeys, viewportHeight, spacing) {
        derivedStateOf {
            if (rowKeys.isEmpty()) 0 else {
                val turnHeight = rowKeys.sumOf { rowHeights[it] ?: 0 } + spacing * (rowKeys.size - 1)
                (viewportHeight - turnHeight).coerceAtLeast(0)
            }
        }
    }
    LaunchedEffect(turnId, listState) {
        if (currentMessages.value.isEmpty()) {
            handledTurnId = null
            handledPreviousTurnId = null
            pinnedTurnId = null
        }
        // A rollback must not navigate back to the turn before the handled one.
        if (turnId == null || turnId == handledTurnId || turnId == handledPreviousTurnId) return@LaunchedEffect
        if (listState.isScrollInProgress && sdkScrollOwner == null) {
            releaseToUser()
            return@LaunchedEffect
        }
        val anchorIndex = snapshotFlow {
            val latest = currentMessages.value
            latest.indexOfFirst { turnKey(it) == turnId }.takeIf {
                it >= 0 && listState.layoutInfo.totalItemsCount == latest.size &&
                    listState.layoutInfo.viewportSize.height > 0
            }
        }.first { it != null } ?: return@LaunchedEffect
        if (turnId == handledTurnId) return@LaunchedEffect
        if (listState.isScrollInProgress && sdkScrollOwner == null) {
            releaseToUser()
            return@LaunchedEffect
        }
        val arrived = sdkScroll { listState.animateScrollToItem(anchorIndex) }
        if (arrived && turnId != handledTurnId) pinnedTurnId = turnId
        handledTurnId = turnId
        handledPreviousTurnId = currentTurn.value.second
    }

    return trailingSpace
}

private enum class AnchorPosition { AT_START, CLAMPED, BEFORE_START, AFTER_START }

private data class TurnLayout(
    val rows: List<Pair<String, Int>>,
    val position: AnchorPosition?
)
