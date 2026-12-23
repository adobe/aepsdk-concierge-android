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

package com.adobe.marketing.mobile.concierge.ui.theme

/**
 * Enhanced theme configuration.
 * Includes metadata, behavior, assets, and content configuration.
 */
data class ConciergeThemeTokens(
    val metadata: ConciergeThemeMetadata = ConciergeThemeMetadata(),
    val behavior: ConciergeThemeBehavior = ConciergeThemeBehavior(),
    val colors: ConciergeThemeColors? = null,
    val assets: ConciergeThemeAssets = ConciergeThemeAssets(),
    val content: ConciergeThemeContent = ConciergeThemeContent(),
    val layout: ConciergeThemeLayout = ConciergeThemeLayout(),
    val cssLayout: ConciergeLayout? = null,
    val typography: ConciergeTypography? = null,
    val components: ConciergeComponentsConfig? = null,
    /**
     * Theme-block keys (e.g. `--my-card-background-color`) the SDK has no typed mapping for,
     * keyed with their `--` prefix. Lets custom renderers read their own theme values.
     */
    val cssVariables: Map<String, String> = emptyMap()
)

/**
 * Typography configuration for fonts and text styling
 */
data class ConciergeTypography(
    val fontFamily: String? = null,
    val lineHeight: Double? = null,
    /** Positive finite message body size in sp. Invalid values are ignored by [ConciergeTheme]. */
    val fontSize: Double? = null,
    /** Message body font weight (1-1000). Null or invalid values use the text style default. */
    val fontWeight: Int? = null,
    /** Inline link weight (1-1000). Null or invalid values inherit body weight; Markdown bold stays at least 700. */
    val linkFontWeight: Int? = null,
    /** Whether inline hyperlinks in message text are underlined. Defaults to true (WCAG 1.4.1). */
    val linkUnderline: Boolean = true,
    /** Absolute body line height in sp; takes precedence over the unitless [lineHeight] multiplier. */
    val lineHeightPx: Double? = null
)

/**
 * Layout configuration matching CSS theme structure
 */
data class ConciergeLayout(
    // Input layout
    val inputHeight: Double? = null,
    val inputBorderRadius: Double? = null,
    val inputOutlineWidth: Double? = null,
    val inputFocusOutlineWidth: Double? = null,
    val inputFontSize: Double? = null,
    val inputButtonHeight: Double? = null,
    val inputButtonWidth: Double? = null,
    val inputButtonBorderRadius: Double? = null,
    val inputBoxShadow: Map<String, Any>? = null,
    
    // Message layout
    val messageBorderRadius: Double? = null,
    val messagePadding: List<Double>? = null,
    val messageMaxWidth: Double? = null,
    val agentIconSize: Double? = null,
    val agentIconSpacing: Double? = null,
    
    // Chat layout
    val chatInterfaceMaxWidth: Double? = null,
    val chatHistoryPadding: Double? = null,
    val chatHistoryPaddingTopExpanded: Double? = null,
    val chatHistoryBottomPadding: Double? = null,
    val messageBlockerHeight: Double? = null,
    
    // Card layout
    val borderRadiusCard: Double? = null,
    val multimodalCardBoxShadow: Map<String, Any>? = null,
    
    // Button layout
    val buttonHeightSmall: Double? = null,
    
    // Feedback layout
    val feedbackContainerGap: Double? = null,
    val feedbackSubmitButtonBorderRadius: Double? = null,
    val feedbackCancelButtonBorderRadius: Double? = null,
    val feedbackCancelButtonBorderWidth: Double? = null,
    val feedbackSubmitButtonFontWeight: Int? = null,
    val feedbackCancelButtonFontWeight: Int? = null,
    val feedbackCheckboxBorderRadius: Double? = null,
    /** Title text alignment. `null` falls back to `START` (leading). */
    val feedbackTitleTextAlign: ConciergeTextAlignment? = null,
    /** Dialog title font size in points. `null` falls back to Material `titleMedium`. */
    val feedbackTitleFontSize: Double? = null,

    // Citations layout
    val citationsTextFontWeight: Int? = null,
    val citationsDesktopButtonFontSize: Double? = null,
    
    // Disclaimer layout
    val disclaimerFontSize: Double? = null,
    val disclaimerFontWeight: Int? = null,
    
    // Welcome layout
    val welcomeInputOrder: Int? = null,
    val welcomeCardsOrder: Int? = null,
    val welcomeTitleFontSize: Double? = null,
    val welcomeTextAlign: String? = null,
    val welcomeContentPadding: Double? = null,
    val welcomePromptImageSize: Double? = null,
    val welcomePromptSpacing: Double? = null,
    val welcomeTitleBottomSpacing: Double? = null,
    val welcomePromptsTopSpacing: Double? = null,
    val welcomePromptPadding: Double? = null,
    val welcomePromptCornerRadius: Double? = null,
    val headerTitleFontSize: Double? = null,
    val suggestionItemBorderRadius: Double? = null,

    // Extended product cards
    val productCardTitleFontWeight: Int? = null,
    val productCardTitleFontSize: Double? = null,
    val productCardSubtitleFontWeight: Int? = null,
    val productCardSubtitleFontSize: Double? = null,
    /** Maximum description lines; values below 1 use the default of two lines. */
    val productCardDescriptionMaxLines: Int = 2,
    val productCardPriceFontWeight: Int? = null,
    val productCardPriceFontSize: Double? = null,
    val productCardBadgeFontSize: Double? = null,
    val productCardBadgeFontWeight: Int? = null,
    val productCardBadgeTextColor: String? = null,
    val productCardBadgeBackgroundColor: String? = null,
    val productCardBackgroundColor: String? = null,
    val productCardTitleColor: String? = null,
    val productCardSubtitleColor: String? = null,
    val productCardPriceColor: String? = null,
    val productCardOutlineColor: String? = null,
    val productCardWidth: Double? = null,
    val productCardMinHeight: Double? = null,
    val productCardMaxHeight: Double? = null,
    val productImageWidth: Double? = null,
    val productImageHeight: Double? = null,
    val productImageScale: String? = null,
    val productCardBorderRadius: Double? = null,
    val productCardWasPriceColor: String? = null,
    val productCardWasPriceFontSize: Double? = null,
    val productCardWasPriceFontWeight: Int? = null,
    val productCardWasPriceTextPrefix: String? = null,
    val productCardTextSpacing: Double? = null,
    val productCardTitleSubtitleSpacing: Double? = null,
    val productCardSectionSpacing: Double? = null,
    val productCardPriceSpacing: Double? = null,
    val productCardTextTopPadding: Double? = null,
    val productCardTextBottomPadding: Double? = null,
    val productCardTextHorizontalPadding: Double? = null,
    val productCardCarouselHorizontalPadding: Double? = null,
    val productCardCarouselSpacing: Double? = null,

    // CTA button layout
    val ctaButtonBorderRadius: Double? = null,
    val ctaButtonHorizontalPadding: Double? = null,
    val ctaButtonVerticalPadding: Double? = null,
    val ctaButtonFontSize: Double? = null,
    val ctaButtonFontWeight: Int? = null,
    val ctaButtonIconSize: Double? = null,

    // Product card CTA button layout
    val productCardCtaButtonBorderRadius: Double? = null,
    val productCardCtaButtonHorizontalPadding: Double? = null,
    val productCardCtaButtonVerticalPadding: Double? = null,
    val productCardCtaButtonFontSize: Double? = null,
    val productCardCtaButtonFontWeight: Int? = null,
    // Secondary CTA border width only -- radius/padding/font are shared with the primary button.
    val productCardSecondaryCtaButtonBorderWidth: Double? = null,

    // Thinking animation layout
    val thinkingDotSize: Double? = null,
    val thinkingDotSpacing: Double? = null,
    val thinkingBubbleBorderRadius: Double? = null,
    val thinkingBubblePaddingHorizontal: Double? = null,
    val thinkingBubblePaddingVertical: Double? = null,
    val thinkingDotVerticalAlignment: String? = null,

    // Nested layout for hierarchical themes
    val spacing: ConciergeSpacingLayout? = null,
    val sizing: ConciergeSizingLayout? = null,
    val positioning: ConciergePositioningLayout? = null,

    // Disclaimer (appended to preserve existing componentN positions)
    val disclaimerTextAlign: ConciergeTextAlignment? = null
)

/**
 * Components configuration
 */
data class ConciergeComponentsConfig(
    val feedback: ConciergeFeedbackComponent? = null
)

data class ConciergeFeedbackComponent(
    val iconButtonSizeDesktop: Double? = null,
    /** Whether the notes field is shown for positive feedback. Default `true`. */
    val positiveNotesEnabled: Boolean = true,
    /** Whether the notes field is shown for negative feedback. Default `true`. */
    val negativeNotesEnabled: Boolean = true
)

/**
 * Theme metadata - version, name, description
 */
data class ConciergeThemeMetadata(
    val version: String = "1.0.0",
    val name: String = "Default Theme",
    val description: String? = null,
    val author: String? = null,
    val lastModified: String? = null
)

/**
 * Theme behavior configuration - feature flags and settings
 */
data class ConciergeThemeBehavior(
    val enableDarkMode: Boolean = true,
    val enableAnimations: Boolean = true,
    val enableHaptics: Boolean = true,
    val enableSoundEffects: Boolean = false,
    /** Retained for compatibility; does not control transcript scrolling. */
    val autoScrollToBottom: Boolean = true,
    val showTimestamps: Boolean = false,
    val enableMarkdown: Boolean = true,
    val enableCitations: Boolean = true,
    val welcomeCard: ConciergeWelcomeCardBehavior? = null,
    val enableVoiceInput: Boolean = true,
    val disableMultiline: Boolean = true,
    val sendButtonStyle: String = "default",
    /** Basename (no extension) of the stop-recording icon under `assets/icons/`. Falls back to Material `Icons.Filled.StopCircle` when null/blank or unresolved. */
    val stopRecordingIcon: String? = null,
    /** Basename (no extension) of the leading icon shown before the text field in the input bar, under `assets/icons/`, or an absolute http(s) URL. Null/blank hides it. From `behavior.input.showAiChatIcon.icon`. */
    val showAiChatIcon: String? = null,
    /** Shows a pulsing colored disc behind the mic/waveform icon while recording. When false, the waveform renders directly on the input background with no disc. */
    val enableMicPulseBackground: Boolean = true,
    val maxMessageLength: Int = 2000,
    val typingIndicatorDelay: Int = 500,
    val feedback: ConciergeFeedbackBehavior? = null,
    val citations: ConciergeCitationsBehavior? = null,
    val productCard: ConciergeProductCardBehavior? = null,
    val multimodalCarousel: ConciergeMultimodalCarouselBehavior? = null,
    val chat: ConciergeChatBehavior? = null,
    val promptSuggestions: ConciergePromptSuggestionsBehavior? = null,
    val privacyNotice: PrivacyNoticeConfig = PrivacyNoticeConfig()
)

data class ConciergePromptSuggestionsBehavior(
    val itemMaxLines: Int = 1,
    val showHeader: Boolean = false
)

/**
 * Chat behavior configuration from `behavior.chat` in theme JSON.
 */
data class ConciergeChatBehavior(
    val messageAlignment: ConciergeTextAlignment = ConciergeTextAlignment.START,
    val messageWidth: String? = null,
    val userMessageBubbleStyle: UserMessageBubbleStyle = UserMessageBubbleStyle.DEFAULT
) {
    // Kept out of the primary constructor to preserve the released constructor/copy JVM signatures.
    /** Parsed only from `behavior.chat.enableAutoScroll`; [copy] resets it to `false`. */
    internal var enableAutoScroll: Boolean = false
        private set

    internal constructor(
        messageAlignment: ConciergeTextAlignment,
        messageWidth: String?,
        userMessageBubbleStyle: UserMessageBubbleStyle,
        enableAutoScroll: Boolean
    ) : this(messageAlignment, messageWidth, userMessageBubbleStyle) {
        this.enableAutoScroll = enableAutoScroll
    }

    override fun equals(other: Any?): Boolean =
        other is ConciergeChatBehavior &&
            messageAlignment == other.messageAlignment &&
            messageWidth == other.messageWidth &&
            userMessageBubbleStyle == other.userMessageBubbleStyle &&
            enableAutoScroll == other.enableAutoScroll

    override fun hashCode(): Int {
        var result = messageAlignment.hashCode()
        result = 31 * result + (messageWidth?.hashCode() ?: 0)
        result = 31 * result + userMessageBubbleStyle.hashCode()
        return 31 * result + enableAutoScroll.hashCode()
    }
}

/**
 * Horizontal text/content alignment with Compose-idiomatic case names (Start/End vs Leading/Trailing).
 * Accepts (case-insensitive): `"left"` / `"leading"` / `"start"` -> START,
 * `"center"` / `"justify"` -> CENTER, `"right"` / `"trailing"` / `"end"` -> END.
 * Unknown or `null` falls back to `START`.
 */
enum class ConciergeTextAlignment(val value: String) {
    START("start"),
    CENTER("center"),
    END("end");

    companion object {
        fun fromString(value: String?): ConciergeTextAlignment = fromStringOrNull(value) ?: START

        internal fun fromStringOrNull(value: String?): ConciergeTextAlignment? =
            when (value?.trim()?.lowercase()) {
                "left", "leading", "start" -> START
                "right", "trailing", "end" -> END
                "center", "justify" -> CENTER
                else -> null
            }
    }
}

/**
 * User message bubble shape from `behavior.chat.userMessageBubbleStyle` in theme JSON.
 *
 * - `"default"` — all corners rounded.
 * - `"balloon"` — rounded except bottom-right corner is square (speech balloon style).
 */
enum class UserMessageBubbleStyle(val value: String) {
    DEFAULT("default"),
    BALLOON("balloon");

    companion object {
        fun fromString(value: String): UserMessageBubbleStyle =
            values().firstOrNull { it.value.equals(value, ignoreCase = true) } ?: DEFAULT
    }
}

/**
 * Display mode for the feedback dialog from `behavior.feedback.displayMode` in theme JSON.
 *
 * - `"modal"` — centered card overlay ([Modal] in Compose).
 * - `"action"` — [ModalBottomSheet].
 */
enum class FeedbackDisplayMode(val value: String) {
    MODAL("modal"),
    ACTION("action");

    companion object {
        fun fromString(value: String): FeedbackDisplayMode {
            val normalized = value.trim().lowercase()
            return when (normalized) {
                MODAL.value -> MODAL
                ACTION.value -> ACTION
                else -> MODAL
            }
        }
    }
}

/**
 * Dot vertical alignment within the thinking bubble from `--thinking-dot-vertical-alignment` CSS variable.
 *
 * - `"top"` — dots aligned to the top.
 * - `"center"` — dots centered vertically (default).
 * - `"bottom"` — dots aligned to the bottom.
 */
enum class ThinkingDotVerticalAlignment(val value: String) {
    TOP("top"),
    CENTER("center"),
    BOTTOM("bottom");

    companion object {
        fun fromString(value: String): ThinkingDotVerticalAlignment =
            values().firstOrNull { it.value.equals(value, ignoreCase = true) } ?: CENTER
    }
}

/**
 * Product card behavior: ACTION_BUTTON = image overlay with action buttons,
 * PRODUCT_DETAIL = structured layout (image, badge, title, subtitle, price).
 */
enum class ProductCardStyle(val value: String) {
    ACTION_BUTTON("actionButton"),
    PRODUCT_DETAIL("productDetail");

    companion object {
        fun fromString(value: String): ProductCardStyle =
            values().find { it.value == value } ?: ACTION_BUTTON
    }
}

/**
 * Multimodal carousel behavior: PAGED = snap to item with prev/next and dots,
 * SCROLL = continuous horizontal scroll with no paging controls.
 */
enum class CarouselStyle(val value: String) {
    PAGED("paged"),
    SCROLL("scroll");

    companion object {
        fun fromString(value: String): CarouselStyle =
            values().find { it.value == value } ?: PAGED
    }
}

data class ConciergeFeedbackBehavior(
    val displayMode: FeedbackDisplayMode = FeedbackDisplayMode.MODAL,
    val thumbsPlacement: FeedbackThumbsPlacement = FeedbackThumbsPlacement.INLINE,
    /** Overrides the close (X) button visibility. `null` defaults to `true` for `"action"`, `false` for `"modal"`. */
    val showCloseButton: Boolean? = null,
    /** Overrides the Cancel button visibility. `null` defaults to `true` for `"modal"`, `false` for `"action"`. */
    val showCancelButton: Boolean? = null,
    /** When `true`, feedback thumbs are shown on every message regardless of server eligibility. */
    val alwaysDisplay: Boolean = false
) {
    /** Effective close button visibility: `showCloseButton` when set, otherwise `displayMode == ACTION`. */
    fun resolvedShowCloseButton(): Boolean = showCloseButton ?: (displayMode == FeedbackDisplayMode.ACTION)

    /** Effective Cancel button visibility: `showCancelButton` when set, otherwise `displayMode == MODAL`. */
    fun resolvedShowCancelButton(): Boolean = showCancelButton ?: (displayMode == FeedbackDisplayMode.MODAL)
}

/**
 * Placement of the feedback thumbs relative to the sources accordion.
 * - INLINE: Thumbs sit in the sources header row (default). Falls back to standalone when there are no sources.
 * - BELOW: Thumbs appear below the expanded sources list with a helpful label. Falls back to standalone without sources.
 * - STANDALONE: Always a separate block below the bubble, regardless of whether sources are present.
 */
enum class FeedbackThumbsPlacement(val value: String) {
    INLINE("inline"),
    BELOW("below"),
    STANDALONE("standalone");

    companion object {
        fun fromString(value: String): FeedbackThumbsPlacement =
            values().firstOrNull { it.value.equals(value, ignoreCase = true) } ?: INLINE
    }
}

data class ConciergeLinkIconStyle(
    val size: Float? = null,      // icon size in dp; null → 16 dp
    val spacing: Float? = null,   // gap between link text and icon in dp; null → 2 dp
    val color: String? = null     // hex color string; null → falls back to link color
)

data class ConciergeCitationsBehavior(
    val showLinkIcon: Boolean = false,
    val phoneIcon: String? = null,
    val storeIcon: String? = null,
    val defaultLinkIcon: String? = null,
    val linkIconStyle: ConciergeLinkIconStyle? = null,
    /** Whether inline citation number badges are rendered in the message text. The "Sources" footer is unaffected. */
    val showCitationNumbers: Boolean = true
)

/**
 * Horizontal alignment of product cards within their display area.
 *
 * - `"start"` — left-aligned.
 * - `"center"` — centered (default).
 * - `"end"` — right-aligned.
 */
enum class CardsAlignment(val value: String) {
    START("start"),
    CENTER("center"),
    END("end");

    companion object {
        fun fromString(value: String): CardsAlignment =
            values().firstOrNull { it.value.equals(value, ignoreCase = true) } ?: CENTER
    }
}

data class ConciergeProductCardBehavior(
    val cardStyle: ProductCardStyle = ProductCardStyle.ACTION_BUTTON,
    val cardsAlignment: CardsAlignment = CardsAlignment.CENTER
)

data class ConciergeMultimodalCarouselBehavior(
    val carouselStyle: CarouselStyle = CarouselStyle.PAGED
)

data class ConciergeWelcomeCardBehavior(
    val closeButtonAlignment: String = "end",
    val promptFullWidth: Boolean = true,
    val promptMaxLines: Int = Int.MAX_VALUE,
    val contentAlignment: String = "top"
)

/**
 * Asset configuration - icons, images, fonts
 */
data class ConciergeThemeAssets(
    val icons: ConciergeIconAssets = ConciergeIconAssets(),
    val images: ConciergeImageAssets = ConciergeImageAssets(),
    val fonts: ConciergeThemeFonts = ConciergeThemeFonts()
)

data class ConciergeIconAssets(
    val company: String? = null,
    val send: String? = null,
    val microphone: String? = null,
    val close: String? = null,
    val thumbsUp: String? = null,
    val thumbsDown: String? = null,
    val chevronDown: String? = null,
    val chevronRight: String? = null
)

data class ConciergeImageAssets(
    val welcomeBanner: String? = null,
    val errorPlaceholder: String? = null,
    val avatarBot: String? = null,
    val avatarUser: String? = null
)

data class ConciergeThemeFonts(
    val regular: String? = null,
    val medium: String? = null,
    val bold: String? = null,
    val light: String? = null
)

/**
 * Content configuration - text strings and localization
 */
data class ConciergeThemeContent(
    val text: ConciergeTextContent = ConciergeTextContent(),
    val placeholders: ConciergePlaceholderContent = ConciergePlaceholderContent(),
    val accessibility: ConciergeAccessibilityContent = ConciergeAccessibilityContent()
)

data class ConciergeTextContent(
    val welcomeTitle: String = "How can I help you?",
    val welcomeSubtitle: String? = null,
    val disclaimerText: String? = null,
    val errorTitle: String = "Something went wrong",
    val errorRetry: String = "Try again",
    val feedbackTitle: String = "Provide feedback",
    val feedbackSubmit: String = "Submit",
    val feedbackCancel: String = "Cancel",
    val thinkingLabel: String = "Thinking",
    val listeningLabel: String = "Listening"
)

data class ConciergePlaceholderContent(
    val inputPlaceholder: String = "How can I help",
    val listeningPlaceholder: String = "Listening...",
    val emptyStateMessage: String? = null
)

data class ConciergeAccessibilityContent(
    val sendButtonLabel: String = "Send message",
    val micButtonLabel: String = "Voice input",
    val closeButtonLabel: String = "Close",
    val thumbsUpLabel: String = "Like this response",
    val thumbsDownLabel: String = "Dislike this response"
)

/**
 * Layout configuration - spacing, sizing, positioning for hierarchical themes
 */
data class ConciergeThemeLayout(
    val spacing: ConciergeSpacingLayout = ConciergeSpacingLayout(),
    val sizing: ConciergeSizingLayout = ConciergeSizingLayout(),
    val positioning: ConciergePositioningLayout = ConciergePositioningLayout()
)

data class ConciergeSpacingLayout(
    val xs: Double = 4.0,
    val sm: Double = 8.0,
    val md: Double = 16.0,
    val lg: Double = 24.0,
    val xl: Double = 32.0,
    val xxl: Double = 48.0
)

data class ConciergeSizingLayout(
    val iconSm: Double = 16.0,
    val iconMd: Double = 24.0,
    val iconLg: Double = 32.0,
    val avatarSm: Double = 32.0,
    val avatarMd: Double = 40.0,
    val avatarLg: Double = 48.0,
    val buttonHeightSm: Double = 32.0,
    val buttonHeightMd: Double = 40.0,
    val buttonHeightLg: Double = 48.0
)

data class ConciergePositioningLayout(
    val headerHeight: Double = 56.0,
    val footerHeight: Double = 72.0,
    val maxContentWidth: Double = 800.0,
    val minContentWidth: Double = 280.0
)


/**
 * CSS variable mapping for backwards compatibility with web-based themes
 */
internal object CSSVariableMapper {
    private val colorMappings = mapOf(
        "--color-primary" to "primary",
        "--color-on-primary" to "onPrimary",
        "--color-secondary" to "secondary",
        "--color-surface" to "surface",
        "--color-on-surface" to "onSurface",
        "--color-background" to "background",
        "--color-container" to "container",
        "--color-outline" to "outline",
        "--color-error" to "error",
        "--color-on-error" to "onError"
    )

    private val spacingMappings = mapOf(
        "--spacing-xs" to "xs",
        "--spacing-sm" to "sm",
        "--spacing-md" to "md",
        "--spacing-lg" to "lg",
        "--spacing-xl" to "xl",
        "--spacing-xxl" to "xxl"
    )

    /**
     * Convert CSS variable name to theme property name
     */
    fun mapCSSVariable(cssVar: String): String? {
        return colorMappings[cssVar] 
            ?: spacingMappings[cssVar]
            ?: cssVar.removePrefix("--").replace("-", "_")
    }

    /**
     * Parse CSS variable value (handles calc(), var(), etc.)
     */
    fun parseCSSValue(cssValue: String): String {
        // Remove CSS functions like calc(), var()
        var value = cssValue.trim()
        
        // Handle var(--variable-name)
        if (value.startsWith("var(")) {
            value = value.removePrefix("var(").removeSuffix(")").trim()
        }
        
        // Handle calc() - simple implementation
        if (value.startsWith("calc(")) {
            // For now, just remove calc() wrapper
            // A full implementation would evaluate the expression
            value = value.removePrefix("calc(").removeSuffix(")").trim()
        }
        
        return value
    }
}
