# Release notes

## Unreleased

### WebView app routing

On Android 7.0 and later, WebView app handoffs for HTTP/HTTPS links are limited
to eligible main-frame navigations. Other non-web schemes require a user gesture,
including in subframes. Initial main-frame server redirects may also be treated
as user-initiated. Android 6.0 and lower retain legacy routing because WebView
does not expose gesture metadata. The library manifest also declares HTTP/HTTPS
package-visibility queries so Android can discover eligible App Link handlers
in the host app.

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
