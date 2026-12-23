# Release notes

## Unreleased

### Markdown heading color

Added the optional `--message-concierge-heading-color` theme token for Markdown
headings in concierge responses. When omitted, headings keep their existing
per-level colors. The override applies to top-level headings; headings nested
inside block quotes or list items can keep their per-level colors.

**Binary compatibility:** Adding `messageConciergeHeading` to the public
`ConciergeColors` data class and `conciergeHeading` to the public
`ConciergeMessageColors` data class changes their constructor and generated
`copy` signatures. Default parameter values preserve ordinary source calls, but
applications and libraries compiled against the previous classes must be
recompiled when upgrading.

### Message typography

Added optional message body size/weight and inline link weight/underline theme
overrides. Defaults preserve existing behavior. Invalid CSS sizes and weights
are ignored with a warning, including programmatic typography supplied to
`ConciergeTheme`. Link overrides also apply in lists and blockquotes;
Markdown-bold links retain at least bold weight. Explicit body line height is
preserved through response paragraph rendering; omitted line height retains
existing response spacing. When `--message-font-size` is set without an explicit
line height, inherited `sp` message bubble line heights scale proportionally;
inherited `em` line heights remain unchanged because they already scale with font
size. Pixel line heights (for example `"24px"` or `"24PX"`) are absolute
scaled sizes rather than multipliers, and the `px` suffix is case-insensitive.
Body paragraph line height no longer
overrides headings or fenced code, including nested blocks.
Response paragraphs and list items also supply their resolved body font size to
Compose so explicit line heights scale consistently at accessibility font sizes.

**Binary compatibility:** Adding parameters to the public `ConciergeTypography`
Kotlin data class, including `lineHeightPx` for absolute line height, changes its
constructor and generated `copy` signatures.
Default parameter values preserve ordinary source calls that omit the new
parameters, but do not preserve binary compatibility. Applications and libraries
compiled against the previous class must be recompiled when upgrading.

### Disclaimer alignment

Added `--disclaimer-text-align` to configure disclaimer alignment. Unknown values
log a warning and fall back to center, matching iOS.

**Binary compatibility:** `disclaimerTextAlign` is appended to the public
`ConciergeLayout` data class to preserve the position of existing destructured
components, but adding the parameter changes its constructor and generated
`copy` signatures. Applications and libraries compiled against the previous
class must be recompiled when upgrading.
