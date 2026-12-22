# Release notes

## Unreleased

### Chat link app handoff

**Behavior change:** On Android 11 (API 30) and later, an https chat link that an
installed non-browser app handles (for example, a maps, video, or shopping app)
now opens in that app instead of the in-app WebView overlay. This handoff does not
require domain verification, and Android may show a chooser when several apps
handle the link. Plain `http` links still open in the overlay. To route these
links differently, handle them in the `handleLink` callback (for example, by
opening them in a Custom Tab). Host App Links now open only when Android's resolver chooses
the host app for the full URL, so Dynamic App Links path exclusions apply.

### WebView app routing

Inside the in-app WebView, HTTP/HTTPS links never open apps other than the host
app; the host's own App Links still open on user-initiated main-frame navigations.
**Behavior change:** a non-web link (for example `tel:` or a custom scheme) now
asks "Open another app?" before it opens, and is dropped without a main-frame
user gesture. On Android 7.0 and later, main-frame server redirects of a tapped
link, or of the URL that opened the overlay, are treated as user-initiated.
Android 6.0 and lower treat every navigation as user-initiated because WebView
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

### Disclaimer alignment

Added `--disclaimer-text-align` to configure disclaimer alignment. Unknown values
log a warning and fall back to center, matching iOS.

**Binary compatibility:** `disclaimerTextAlign` is appended to the public
`ConciergeLayout` data class to preserve the position of existing destructured
components, but adding the parameter changes its constructor and generated
`copy` signatures. Applications and libraries compiled against the previous
class must be recompiled when upgrading.
