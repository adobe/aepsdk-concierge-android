# Brand Concierge Implementation Guide

## Overview

The Brand Concierge extension provides an in-app conversational UI (a chat surface) that can be embedded into a host app with minimal UI wiring. The UI is connected to the Adobe Experience Platform by using AEP SDK shared state (Configuration + Edge Identity) to derive the service configuration needed to run a session and enable brand controlled experiences through configuration and theming.

The Brand Concierge UI is presented through two integration approaches:

- **Managed Integration**: Provide a drop-in entry point to the chat interface and let the Brand Concierge extension automatically manage it.
- **Custom Integration**: Embed and manage the chat UI directly into your app's view hierarchy for dedicated chat screens or custom layouts.

Both approaches are available for Compose and XML/Views-based apps.

---

## Prerequisites

### Required SDK modules
Your app needs these AEP SDK's available and registered:

- [Mobile Core](https://github.com/adobe/aepsdk-core-android)
- [Edge Identity](https://github.com/adobe/aepsdk-edgeidentity-android)
- [Brand Concierge](https://github.com/adobe/aepsdk-concierge-android)

### Android version
- Minimum Android API level 24 (Android 7.0) or higher

### Permissions (for speech input)
Speech to text uses Android Speech Recognition API + microphone API's for voice input functionality. Add this permission to your app `AndroidManifest.xml`:

```xml
<uses-permission android:name="android.permission.RECORD_AUDIO" />
```

The SDK handles permission requests internally when users interact with the microphone button.

---

## Installation

Add the dependencies to your app module's `build.gradle.kts`:

```kotlin
dependencies {
    implementation("com.adobe.marketing.mobile:concierge:3.+")
    implementation("com.adobe.marketing.mobile:core:3.5.0")
    implementation("com.adobe.marketing.mobile:edgeidentity:3.0.0")
}
```

Then sync your project with the Gradle files.

---

## Configuration

### Step 1: Register the Brand Concierge extension

Import and register the extensions in your `Application` class `onCreate()`:

```kotlin
import com.adobe.marketing.mobile.MobileCore
import com.adobe.marketing.mobile.concierge.Concierge
import com.adobe.marketing.mobile.edge.identity.Identity as EdgeIdentity
import android.app.Application

class MainApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MobileCore.setApplication(this)
        MobileCore.initialize(this, "YOUR_APP_ID")
    }
}
```

Replace `YOUR_APP_ID` with your mobile property App ID from Adobe Data Collection. For full setup instructions see the [Adobe Experience Platform Mobile SDK getting started guide](https://developer.adobe.com/client-sdks/home/getting-started/).

### Step 2: Validate the Brand Concierge configuration keys
If you set the Mobile SDK log level to trace:

```kotlin
MobileCore.setLogLevel(LoggingMode.VERBOSE)
```

you can then inspect the app logs to confirm that extension shared states are being set with the expected values.

Brand Concierge expects the following keys to be present in the Configuration shared state:

- **`concierge.server`**: String (server host or base domain used by Brand Concierge requests)
- **`concierge.configId`**: String (datastream ID)
- **`concierge.region`**: String, optional (region identifier, e.g. `va6`, inserted into the Brand Concierge request path; omit to use the default unqualified endpoint)

The full Edge Identity `identityMap` (including the ECID) is read from Edge Identity shared state and forwarded to Brand Concierge requests.

Another option for validation is to use Adobe Assurance. Refer to the [Mobile SDK validation guide](https://developer.adobe.com/client-sdks/home/getting-started/validate/).

---

## Identities

Brand Concierge forwards the full Edge Identity `identityMap` on every chat and feedback request. The ECID is always included automatically. To send additional identities (e.g. a hashed email, `CRMID`, or a custom namespace), set them via the Edge Identity extension's [`updateIdentities`](https://developer.adobe.com/client-sdks/edge/identity-for-edge-network/api-reference/#updateidentities) API — they are forwarded verbatim, so lowercasing/hashing is the app's responsibility.

Namespace priority and identity-graph rules are configured server-side in Adobe Experience Platform; the SDK does not interpret or relabel namespaces.

### Resetting identities

Call the following Core API when the host app changes users or signs out:

```kotlin
MobileCore.resetIdentities()
```

Concierge then ends the current conversation locally:

- **Cleared:** backend session, transcript, unsent draft, pending XDM context, image cache and in-flight work (chat, data handoff, feedback and speech capture). Nothing is retried under the new identity.
- **Retained:** token-provider registration, configuration, consent, surfaces and server-side conversation history. The host remains responsible for sign-out and clearing its auth token.
- **UI:** a visible chat stays open with input disabled until Concierge is ready again; a hidden chat stays hidden. Open calls made during reset are ignored, and data handoffs during reset complete with `NO_ACTIVE_SESSION`.

Sending resumes, with a new `sessionId`, once Edge Identity reports reset complete and refreshed identity and configuration are available. This requires **Edge Identity 3.0.0 or later**. If reset is still pending after five seconds, Concierge logs an error describing what it is waiting on.

**Custom components:**
- Custom image providers should ensure `clear()` also prevents in-progress downloads from repopulating the cache.
- Custom `SpeechCapturing` engines should drop old recognition results and queued callbacks when `setListener(null)` is called.

After reset, if a conversation was in progress, Concierge dispatches a **Brand Concierge Conversation Ended** event (`com.adobe.eventType.concierge` / `com.adobe.eventSource.notification`, `conciergeEventType: concierge:conversation:ended`) for Event Hub/Assurance diagnostics. It includes `reason: identity_reset`, `epochTime` (Unix ms), `hadActiveTurn`, and the previous `sessionId`/`conversationId` when available. It contains no transcript, XDM, identity or token data, and is not sent to Edge.

## XDM context

Use `Concierge.updateXDMContext(...)` to hold app-provided XDM data. The SDK sends it with every
later chat message (typed, spoken, or a tapped prompt suggestion) and every data handoff. Feedback
requests don't include it.

```kotlin
Concierge.updateXDMContext(
    mapOf(
        "loyalty" to mapOf("tier" to "gold"),
        "commerce" to mapOf("currencyCode" to "USD")
    )
)

// Remove a key
Concierge.updateXDMContext(mapOf("loyalty" to mapOf("tier" to null)))
```

- **Merging:** Each update is applied as an RFC 7396 JSON Merge Patch. Maps merge recursively,
  lists and scalar values replace the existing value, and a `null` map value removes that key.
  There is no reset API. To remove context, send `null` values.
- **Request timestamps:** The SDK sets `timestamp`, `placeContext.localTime`, and
  `placeContext.localTimezoneOffset` from one fresh instant for every chat, handoff, and feedback
  request. The offset is minutes west of UTC, matching the Web SDK (UTC+05:30 is -330). These fields
  are SDK-owned and override matching caller values; other `placeContext` fields, such as `geo`,
  are preserved.
- **Allowed values:** strings, booleans, finite `Byte`, `Short`, `Int`, `Long`, `Float`, or
  `Double` values, maps with string keys, and lists of these values. A `null` inside a list is
  sent as JSON null. Nesting is limited to 20 levels below each top-level value. The top-level
  `identityMap` key is reserved for the SDK. `placeContext` must be a map, or `null` to remove it.
  Invalid input, including cyclic input, throws `IllegalArgumentException`.
- **Lifetime:** Context is held in memory for the current Concierge session (30 minutes of
  inactivity). Updating it doesn't start or extend a session. If no session exists yet, the next
  request adopts the context. When a session expires, its context is not sent with later requests,
  and the next update starts from an empty context. `MobileCore.resetIdentities()` also clears it.
- **Timing:** A chat message or handoff captures the context when it's submitted. Updates made
  after that don't change requests that are already queued.
- **Data handoffs:** The handoff's `xdmFields` are deep-merged over the held context using the same
  rules, and the handoff values win. SDK-owned request timestamp fields override both. The held
  context itself isn't changed.
- **Visibility:** The context is included in the **Brand Concierge Query Submitted** Event Hub
  event, so Assurance and other listening extensions can read it. The SDK doesn't forward it to
  Edge tracking and doesn't write it to the SDK log.

---

## Authentication

If your backend requires proof of the user's identity, register a `ConciergeAuthTokenProvider` to supply an app-minted authentication token. Brand Concierge attaches it to every chat and feedback request until the provider is cleared.

```kotlin
import com.adobe.marketing.mobile.concierge.Concierge
import com.adobe.marketing.mobile.concierge.ConciergeAuthTokenProvider

Concierge.setAuthTokenProvider(ConciergeAuthTokenProvider {
    // Return the current token, or null to send the turn without one
    myAuthTokenCache.getCurrentToken()
})
```

Register the provider once, typically alongside extension registration in your `Application.onCreate()`. Pass `null` to `setAuthTokenProvider` to clear a previously registered provider.

- `provideToken()` is called once per turn (chat and feedback) on a background thread — the token is never cached, so refreshed or rotated tokens are picked up on the next turn. It may block briefly to refresh the token; the SDK bounds the wait (3 seconds by default) and sends the turn without a token if `provideToken()` doesn't return in time.
- Returning `null` or a blank value, or throwing, sends the turn without a token rather than failing it — the token is never merged into the identity payload or sent as a request header.
- To use a different wait budget than the 3-second default (for example if your token mint is consistently slower or faster), pass `timeoutMillis` to `setAuthTokenProvider`:

```kotlin
Concierge.setAuthTokenProvider(
    ConciergeAuthTokenProvider { myAuthTokenCache.getCurrentToken() },
    timeoutMillis = 5000L
)
```

---

## Data handoff

Use `Concierge.sendDataHandoff(...)` when your app needs to hand the SDK data that did not
originate in the chat UI—for example, the result of a native checkout flow that completed outside
of chat. The SDK forwards the data to the Brand Concierge agent pipeline and renders its response
through the active chat transcript without requiring the user to type or say a chat message.

> **Prerequisite:** Keep a configured `ConciergeChat` or `ConciergeChatView` rendered with a
> non-empty `surfaces` list while calling this API. The active chat session provides both the
> routing surfaces and the transcript that receives the service response. A handoff made without
> an active chat session fails with `NO_ACTIVE_SESSION`.

```kotlin
import com.adobe.marketing.mobile.concierge.Concierge

Concierge.sendDataHandoff(
    routingHint = "successful-checkout",
    xdmFields = mapOf(
        "commerce" to mapOf(
            "order" to mapOf(
                "purchaseID" to orderId,
                "priceTotal" to 129.99,
                "currencyCode" to "USD"
            )
        )
    ),
    localMessage = "Your order is confirmed!"
) { accepted, rejectReason ->
    // accepted == true  -> Brand Concierge completed and rendered the response.
    // accepted == false -> validation or delivery failed; inspect rejectReason before retrying.
}
```

### `Concierge.sendDataHandoff(routingHint, xdmFields, localMessage, completion)`

- **`routingHint`**: A string consumed only by Brand Concierge's current phrase-based
  router (for example, `"successful-checkout"`). The end user never sees it, and it is not
  conversational content. Defaults to an empty string; pass an empty or blank string when the XDM
  fields alone determine routing, and the SDK forwards it as an empty service query. Because it is
  the first parameter, `@JvmOverloads` generates no Java overload that omits it — Java callers pass
  `""` explicitly, Kotlin callers use named arguments.
- **`xdmFields`** *(required)*: Arbitrary XDM-shaped data merged into the root of the outbound XDM
  object alongside the SDK-owned identity map. Use nested Kotlin maps and lists, for example
  `mapOf("commerce" to mapOf("order" to mapOf("purchaseID" to "123")))`. The map must be non-empty;
  every key must be a `String`; and values follow the [XDM context](#xdm-context) value rules,
  except that `null` is allowed only inside lists. Do not use `identityMap` as a top-level key
  because the SDK owns and populates it. If supplied, `placeContext` must be a map. These fields
  are deep-merged over any held XDM context; the SDK-owned request timestamp fields take precedence.
- **`localMessage`**: Optional text for a local, non-networked chat message distinct from the data
  forwarded to Brand Concierge. The SDK renders it immediately before an accepted handoff starts,
  as an agent-attributed message rather than a user message.
- **`completion`**: Optional `ConciergeDataHandoffCallback`, called exactly once on a background
  thread. `accepted` is `true` only after Brand Concierge completes a response stream with
  renderable content. When `accepted` is `false`, `rejectReason` is a typed
  `ConciergeDataHandoffRejectReason`:

  | Reject reason | Meaning |
  | --- | --- |
  | `MISSING_EVENT_DATA` | No payload reached the extension. This indicates an internal wiring issue and is not normally caller-triggered. |
  | `INVALID_ROUTING_HINT_TYPE` | `routingHint` was not a string in the underlying event payload. A missing or blank `routingHint` is accepted, not rejected (see above). |
  | `MISSING_XDM_FIELDS` | `xdmFields` was missing from the underlying event payload. |
  | `INVALID_XDM_FIELDS_TYPE` | `xdmFields` was not a map in the underlying event payload. |
  | `EMPTY_XDM_FIELDS` | `xdmFields` was empty. |
  | `INVALID_XDM_FIELD_KEY` | `xdmFields` contained a key that was not a string. |
  | `RESERVED_KEY_COLLISION` | `xdmFields` used an SDK-reserved top-level key such as `identityMap`. |
  | `INVALID_XDM_FIELD_VALUE` | `xdmFields` contained a value that cannot be serialized as JSON or an invalid `placeContext`. |
  | `NO_ACTIVE_SESSION` | No rendered Concierge chat session was available to receive the handoff. |
  | `CHAT_IN_PROGRESS` | A chat turn or another handoff is active or waiting. Retry after it completes. |
  | `DELIVERY_FAILED` | Brand Concierge returned an error or the service request could not complete. |
  | `EMPTY_RESPONSE` | Brand Concierge completed without any text, cards, or CTAs to render. |
  | `DELIVERY_TIMEOUT` | Brand Concierge did not complete within the handoff delivery timeout. |
  | `NO_RESPONSE` | The extension did not respond, for example because the request timed out. |

Chat messages use a finite FIFO queue. Data handoffs never join that queue: if a chat message or
another handoff is active or waiting, the SDK immediately reports `CHAT_IN_PROGRESS` and does not
render `localMessage` or call the service. Retry the handoff after the active request completes.
After an accepted handoff starts, delivery failures, empty responses, and timeouts do not add an
error message to the transcript. An already-rendered `localMessage` remains visible, and the host
app owns any failure UI based on the completion result.

---

## Native card renderers (preview)

Register a Compose renderer for a `rendererId`. Brand Concierge marks custom UX elements with
`"type": "custom"` and names the client renderer in `rendererId`. When an element in
`multimodalElements.elements` is `custom` and its `rendererId` is registered, the chat renders your
card inline in the transcript, after its assistant turn completes.

```json
{
  "id": "1364190",
  "type": "custom",
  "rendererId": "catalogRenderer",
  "rendererContext": { "eventId": "event-12345" },
  "entity_info": { "productName": "Veggie Nachos" }
}
```

Only `custom` elements are matched; other element types always keep their built-in rendering, even
if their `type` equals a registered id. Custom `entity_info` is opaque to the SDK and is never
parsed as a built-in card. A custom element is omitted with a warning if its `rendererId` is
missing, blank, or unregistered, or if native activation rejects it. If that leaves a typed chat
response with no text and nothing else to show, the chat shows its standard error message with the
response's prompt suggestions; a data handoff reports `EMPTY_RESPONSE` instead and adds nothing to
the transcript. `ctaButton` elements use CTA
parsing; other non-custom types use the existing card parser.
`rendererId` matching is exact and case-sensitive.
Within one response, the same element ID may be used by different renderers, but repeated IDs for
the same renderer are rejected for native rendering.
Replacing a registration affects subsequently activated cards; existing cards retain their renderer.
Native cards and CTAs have separate transcript rows; built-in cards are grouped into a carousel
at the first built-in card's position, so mixed responses do not preserve every element's interleaving.
Prompt suggestions are shown under the built-in card carousel, else the last native card, else the
last CTA, else the response text.
Native cards do not emit the SDK's `CardsRendered` analytics event; tracking native-card impressions
and other app-specific interactions is the host app's responsibility. The SDK does not send native
card payloads through product-oriented card analytics.

```kotlin
// Once at app start, after MobileCore setup. The last registration for a rendererId wins.
Concierge.registerCardRenderer("catalogRenderer") { element, context, saveState ->
    CatalogCard(element, context, saveState)
}
```

- **`element`**: the complete, deeply read-only element dictionary, including null values.
  `entity_info` (the renderer-owned entity data) and `rendererContext` (optional metadata such as
  an `eventId` for later interactions) are passed through unchanged. Their schemas are not
  validated: either may be null or absent, and the renderer must handle that safely. Elements are copied with depth-64 and 100,000-node limits;
  invalid or over-limit elements are rejected and logged before rendering.
- **`context`**: the SDK's card context, not the element's `rendererContext`. Updated when card state or the busy/latest flags change. `cardId`; `sessionId`, `conversationId`,
  `interactionId` (each may be absent); `sequence` (Int, this card's activation order in the chat);
  `isBusy` (a chat or handoff turn is queued or in progress, or identity reset is in progress);
  `isStale` (currently always `false`; reserved for possible future session-expiry handling); `isLatest`
  (this is the most recently activated card of its `rendererId` in the chat); `state` (this card's last
  saved state, if any).
- **`saveState(map)`**: replaces this card's private, in-memory state while its chat ViewModel
  survives (including scrolling, hiding the chat, and configuration changes that retain that
  ViewModel). It is not persisted across process death or a new ViewModel. Callable from any
  thread; applied on the main thread and never sent to Brand Concierge. Values must be JSON data
  within the same depth/node limits; invalid saves are logged and ignored.

Cards are disposed when their rows are rolled back, on identity reset, and on
ViewModel teardown. Identity reset removes cards from the transcript. Disposal discards the card's
saved state, and saves after disposal are ignored. Session expiry or replacement does not mark cards stale.

Cards talk back with the existing APIs: `Concierge.sendDataHandoff` to start a turn with data, and
`Concierge.updateXDMContext` for committed facts later turns need.
The `sendDataHandoff` completion runs on a background thread, and the SDK doesn't deduplicate calls.
`Delivered` means the response supplied nonblank text or accepted render targets, not that a
custom renderer's business payload is valid or its UI shows useful content. A renderer that
shows its own unavailable placeholder does not change that result.

Each card gates its own controls: disable handoff controls while `isBusy` or `isStale`, and on tap,
since `isBusy` can lag it. `isStale` is always `false` today; checking it prepares for possible
future staleness support but does not currently cancel asynchronous actions. Manage cancellation in
the app when needed. Read both from the current `context` rather than copying them into `remember`.
The SDK keeps older cards active when newer ones arrive; keep workflow flags such as `submitted` in
`saveState`. Put only business facts Brand Concierge needs in `updateXDMContext`.

Card order comes from the SDK, never from composition: Compose doesn't compose transcript rows in
transcript order (lazy rows, recomposition), so "the last card my effect saw" is not the newest card.
- `isLatest` covers the common rule "only the newest card of a renderer is actionable": gate controls on
  `isLatest && !isStale && !isBusy`. It reports order, not availability, so a future stale card could
  still be latest. Activating a newer card with the same `rendererId` flips the older one to `false`. If the newest card
  is rolled back, the newest remaining card of that `rendererId` becomes latest again.
- `sequence` supports other cross-card rules (for example, newest per location): it strictly increases in
  transcript order (including element order within one response), is fixed for the card's lifetime,
  and is never reused in the chat. Rejected elements don't use a number. Compare it only between cards of
  the same chat; it is not meaningful across chats or app launches.

The SDK draws no card surface: cards
render at their natural height, full width.
Renderers must not throw, must not start work during composition, and, since they are held for
the life of the process, must not capture an `Activity` or a `View`.

---

## Integration

### Managed Integration

Use this when you want to provide a drop-in entry point to the chat interface and let the Brand Concierge extension automatically manage it.

This mode:
- Shows the configured trigger when the Brand Concierge extension is ready (ECID + concierge configuration available)
- Opens chat as a full-screen dialog when the trigger is invoked
- Handles dismissal (back press, close button, gestures) automatically

#### Jetpack Compose

The `ConciergeChat` composable can be configured with a UI element (button, floating action button, or any custom element) of your choice to act as a trigger to launch the chat interface. Pass the list of surface URLs via **`surfaces`**.

```kotlin
@Composable
fun MyScreen() {
    val viewModel = viewModel<ConciergeChatViewModel>()
    val surfaces = listOf("web://example.com/your-surface.html")
    
    // Your app content
    // ... other views ...
    
    ConciergeChat(
        viewModel = viewModel,
        surfaces = surfaces
    ) { showChat ->
        // Your trigger button/view that launches ConciergeChat
        MyTriggerButton(onClick = { showChat() }) 
    }
}
```

#### XML/Views
For non-Compose apps, the SDK provides `ConciergeChatView` that wraps the Compose chat UI and can be included in XML layouts.

> **Note:** The activity hosting `ConciergeChatView` must have `android:windowSoftInputMode="adjustResize"` added in the app's `AndroidManifest.xml` to ensure the chat input field remains visible when the keyboard is shown:
> ```xml
> <activity
>     android:name=".YourActivity"
>     android:windowSoftInputMode="adjustResize" />
> ```

**Step 1: Add the view to your XML layout**

```xml
<com.adobe.marketing.mobile.concierge.ui.chat.ConciergeChatView
    android:id="@+id/concierge_chat"
    android:layout_width="match_parent"
    android:layout_height="wrap_content" />
```

**Step 2: Bind with a trigger view in your Activity/Fragment**

```kotlin
class XmlActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        
        // Load optional theme
        val theme = ConciergeThemeLoader.load(this, "myTheme.json")
        
        // Create a trigger button of your choice
        val triggerButton = Button(this).apply {
            text = "Start Chat"
            textSize = 18f
            setPadding(32, 16, 32, 16)
        }
        
        // Obtain the ConciergeChatView and bind the triggerButton
        val chatView = findViewById<ConciergeChatView>(R.id.concierge_chat)
        val surfaces = listOf("web://example.com/your-surface.html")
        chatView.bind(
            lifecycleOwner = this,
            viewModelStoreOwner = this,
            surfaces = surfaces,
            theme = theme,  // Optional: apply custom theme
            triggerView = triggerButton
        )
    }
}
```

---

### Custom Integration

Use this when you want to embed the chat interface directly into your app's view hierarchy for more flexibility. This is useful for dedicated chat screens or custom layouts.

In this mode, you should:
- Ensure that the necessary components (ECID, Configuration) are ready before making this visible. You can check readiness by observing `ConciergeStateRepository.instance.state`.
- Manage the logic to control what happens when the chat interface is dismissed when notified via `onClose`.

#### Jetpack Compose

Set surfaces via **`surfaces`** and ensure the extension is ready (configuration, ECID, and surfaces) before showing the chat.

```kotlin
@Composable
fun YourChatScreen() {
    val viewModel = viewModel<ConciergeChatViewModel>()
    val conciergeState by ConciergeStateRepository.instance.state.collectAsStateWithLifecycle()
    val surfaces = listOf("web://example.com/your-surface.html")
    // Set surfaces so they are available for the chat session
    ConciergeStateRepository.instance.setSessionSurfaces(surfaces)
    val ready = conciergeState.configurationReady &&
        conciergeState.experienceCloudId != null &&
        conciergeState.surfaces.isNotEmpty()
    
    if (ready) {
        ConciergeChat(
            viewModel = viewModel,
            onClose = {
                // your logic on close or back press
            }
        )
    } else {
        // Show your intermediate loading state or wait for SDK to be ready
    }
}
```

#### XML/Views

> **Note:** The activity hosting `ConciergeChatView` must have `android:windowSoftInputMode="adjustResize"` added in the app's `AndroidManifest.xml` to ensure the chat input field remains visible when the keyboard is shown:
> ```xml
> <activity
>     android:name=".YourActivity"
>     android:windowSoftInputMode="adjustResize" />
> ```

**Step 1: Add the view to your XML layout**

```xml
<com.adobe.marketing.mobile.concierge.ui.chat.ConciergeChatView
    android:id="@+id/concierge_chat"
    android:layout_width="match_parent"
    android:layout_height="match_parent" />
```

**Step 2: Bind in your Activity/Fragment**

```kotlin
class XmlActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        
        // Load optional theme
        val theme = ConciergeThemeLoader.load(this, "myTheme.json")
        
        // Obtain the chat view and bind
        val chatView = findViewById<ConciergeChatView>(R.id.concierge_chat)
        val surfaces = listOf("web://example.com/your-surface.html")
        chatView.bind(
            lifecycleOwner = this,
            viewModelStoreOwner = this,
            surfaces = surfaces,
            theme = theme,  // Optional: apply custom theme
            onClose = { finish() }
        )
    }
}
```

### Theme Customization

The Brand Concierge chat interface can be customized by loading the theme file from the `assets` directory of your app using `ConciergeThemeLoader`.

```kotlin
@Composable
fun MyScreen() {
    val context = LocalContext.current

    val theme = remember {
        ConciergeThemeLoader.load(context, "myTheme.json")
            ?: ConciergeThemeLoader.default()
    }
    
    ConciergeTheme(theme = theme) {
        ConciergeChat(/* ... */)
    }
}
```

More information regarding theme customization can be found in the [style-guide](./style-guide.md).

### Deep Links and App Links

#### Required manifest entries

**1. Register your app as an App Link handler (all API levels)**

Add an `<intent-filter>` with `android:autoVerify="true"` to the activity in your `AndroidManifest.xml` that should handle your domain's URLs. This triggers Android's domain verification against your domain's `assetlinks.json` file, which is what makes your app the verified handler. Without this, the Concierge extension's App Link check will always fall back to the in-app WebView.

```xml
<activity android:name=".YourActivity" ...>
    <intent-filter android:autoVerify="true" android:exported="true">
        <action android:name="android.intent.action.VIEW" />
        <category android:name="android.intent.category.DEFAULT" />
        <category android:name="android.intent.category.BROWSABLE" />
        <data android:scheme="https" android:host="yourdomain.com" />
    </intent-filter>
</activity>
```

**2. Package visibility for Android 11 or higher**

No action is needed. The Concierge extension declares the following `<queries>` block in its own manifest, which merges into your app. On Android 11 (API 30), the extension uses `PackageManager.resolveActivity()` to check whether your app is the default handler for a URL; this block lets it see browsers, so a domain your app has not verified does not resolve to your app alone. Android 12 (API 31) and higher use domain verification instead.

```xml
<queries>
    <intent>
        <action android:name="android.intent.action.VIEW" />
        <data android:scheme="https" />
    </intent>
    <intent>
        <action android:name="android.intent.action.VIEW" />
        <data android:scheme="http" />
    </intent>
</queries>
```

#### Chat message link handling

The Concierge extension opens an http/https link in your app when your app is the approved App Link handler for it. Your app must declare an activity whose intent filter matches the full URL, including its path. On Android 12 (API 31) and higher, the domain (or a matching wildcard domain such as `*.example.com`) must also be verified (e.g., listed in the domain's assetlinks.json) or selected by the user, and the user must not have turned off "Open supported links" for your app. In every case, Android's resolver must choose your app for the full URL, so path rules such as Dynamic App Links exclusions on Android 15 and higher are respected. The launch then targets only your app's package.

Otherwise, on Android 11 (API 30) and higher, an https link opens in an installed non-browser app that handles it, using `FLAG_ACTIVITY_REQUIRE_NON_BROWSER`. Android may show a chooser when several non-browser apps handle the link. Plain `http` links are never handed to another app. If no such app exists, or on Android 10 and lower, the link opens in the in-app WebView overlay. This handoff does not require domain verification: any installed non-browser app that declares an intent filter for the link's host can receive it, as when a user taps the link in Chrome. iOS universal links, by contrast, open only apps verified for the domain. To route these links differently, handle them in your `handleLink` callback (for example, by opening them in a Custom Tab).

Your `handleLink` callback receives every link first, including links with blocked schemes (`javascript:`, `file:`, `content:`, `intent:`, `data:`). If the callback does not handle a blocked link, the SDK drops it without opening anything.

**Default link handling flow:** host `handleLink` callback (if provided) → blocked-scheme check → App Link check → system handler for non-web schemes (e.g., `tel:`, `geo:`) → non-browser app for https (API 30+) → WebView overlay.

To customize this behavior, provide a `handleLink` callback. Return `true` if your app handled the link; return `false` to have the Brand Concierge extension handle the link with its default behavior (trying an App Link, then a native app, then the WebView overlay).

**Compose (ConciergeChat):**
```kotlin
val context = LocalContext.current
ConciergeChat(
    viewModel = viewModel,
    onClose = { finish() },
    handleLink = { url ->
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            context.startActivity(intent)
            true  // Handled
        } catch (e: ActivityNotFoundException) {
            false  // Fall back to WebView overlay
        }
    }
)
```

**XML (ConciergeChatView):**
```kotlin
chatView.bind(
    lifecycleOwner = this,
    viewModelStoreOwner = this,
    surfaces = surfaces,
    theme = theme,
    handleLink = { url ->
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
    },
    onClose = { finish() }
)
```

When `handleLink` returns `true`, the SDK does not open the WebView overlay. When it returns `false` or is null, the SDK uses the default flow (trying an App Link, then a native app, then the WebView overlay).

To close the chat when a deeplink is clicked, call `viewModel.closeConcierge()` inside your `handleLink` callback before returning `true`:

```kotlin
ConciergeChat(
    viewModel = viewModel,
    handleLink = { url ->
        if (url.startsWith("myapp://")) {
            viewModel.closeConcierge()
            // navigate to the deeplink destination
            true
        } else {
            false
        }
    }
) { showChat -> ... }
```

#### CTA summary

A standalone CTA button (`entity_info.primary`) carries `text` (the label), `url` (the destination), and an optional `summary` (for example, a conversation summary for a support handoff). The summary is never displayed. When the user taps the button, the SDK appends it to the destination URL as a percent-encoded `summary` query parameter:

```json
"primary": {
  "text": "Chat now",
  "url": "https://www.example.com/support",
  "summary": "The customer asked about a refund for order 12345."
}
```

opens `https://www.example.com/support?summary=The%20customer%20asked%20about%20a%20refund%20for%20order%2012345.`

- The summary is trimmed and appended only when it is a non-blank string.
- Only `http` and `https` URLs are modified; any other URL (for example `tel:` or `myapp://`) opens unchanged. The summary is added to any existing query and placed before any `#fragment`.
- If adding the summary would make the URL longer than 2,048 characters (measured after percent-encoding), the summary is left out and the original URL opens unchanged. The summary is never cut.
- If the URL already has a `summary` query parameter (in any letter case, including percent-encoded names such as `%73ummary`), the existing value is kept and the URL opens unchanged.
- CTA buttons without a summary, and product card actions, open exactly the URL the backend sent, as before.
- Your `handleLink` callback receives the URL **with** the summary appended.
- The `CTA Button Clicked` and `Link Clicked` tracking events report the original URL, without the summary.

> **Privacy:** Query parameters can appear in browser history, server logs, and referrer headers. Keep sensitive personal data out of summaries, and only use them with brand-owned destination pages.

#### In-app WebView overlay link handling

Links clicked inside the in-app WebView overlay (e.g., links on a product page) follow their own routing rules, independent of the `handleLink` callback:

Only user-initiated navigations leave the WebView. A navigation is user-initiated when the user tapped a link, or when it is a server redirect of a tapped link or of the link that opened the overlay. Scripted navigations without a tap are not.

- **http/https URLs**: A user-initiated top-level navigation opens your app when it is the approved App Link handler (same rules as chat links). Everything else loads in the WebView, including iframe navigations. Other apps are never opened for http/https links inside the WebView.
- **Non-web schemes** (e.g., `mailto:`, `tel:`, `sms:`, `myapp://`): A user-initiated top-level navigation is cancelled and the user is asked "Open another app?", with the link shown. **Open** forwards the link to the system via `Intent.ACTION_VIEW`; **Cancel** keeps the user in the WebView. Navigations without a user gesture, and iframe navigations, are dropped.
- **Dangerous schemes** (`javascript:`, `file:`, `content:`, `intent:`, `data:`): Always blocked.

On Android 6.0 (API 23) and lower, the WebView reports no gesture or redirect information, so every navigation there is treated as a user-initiated top-level navigation.

No additional configuration is required for this behavior.
