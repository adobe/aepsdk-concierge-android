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

package com.adobe.marketing.mobile.concierge.ui.webview

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import com.adobe.marketing.mobile.concierge.utils.tryOpenAsAppLink
import com.adobe.marketing.mobile.concierge.utils.tryOpenInNativeApp
import com.adobe.marketing.mobile.concierge.utils.tryOpenWithSystemHandler
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.Runs
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WebViewSheetContentClientTest {

    private lateinit var context: Context
    private lateinit var view: WebView
    private val externalOpens = mutableListOf<String>()

    @Before
    fun setUp() {
        context = mockk(relaxed = true)
        view = mockk(relaxed = true)

        mockkStatic(Uri::class)
        mockkStatic(::tryOpenAsAppLink)
        mockkStatic(::tryOpenWithSystemHandler)

        every { Uri.parse(any()) } answers {
            val url = firstArg<String>()
            val scheme = url.substringBefore(':', "").lowercase().ifEmpty { null }
            mockk { every { this@mockk.scheme } returns scheme }
        }
        every { tryOpenAsAppLink(any(), any()) } returns false
        every { tryOpenInNativeApp(any(), any()) } returns false
        every { tryOpenWithSystemHandler(any(), any()) } just Runs
    }

    @After
    fun tearDown() {
        unmockkStatic(Uri::class)
        unmockkStatic(::tryOpenAsAppLink)
        unmockkStatic(::tryOpenWithSystemHandler)
    }

    // ---- shouldOverrideUrlLoading (String overload) ----

    @Test
    fun `input URL tracker ignores internal navigations and detects source URL changes`() {
        val tracker = InputUrlChangeTracker()

        assertTrue(tracker.didChange("https://example.com/start"))
        assertFalse(tracker.didChange("https://example.com/start"))
        assertTrue(tracker.didChange("https://example.com/next"))
        assertTrue(tracker.didChange("https://example.com/start"))
    }

    @Test
    fun `URL with no scheme requests confirmation`() {
        // Note: the Uri.parse mock in setUp extracts the scheme via substringBefore(':', "").
        // When no colon is present (no scheme delimiter), substringBefore returns the
        // missingDelimiterValue "" which then becomes null via ifEmpty — correctly matching
        // real Android where Uri.parse("example.com/page").scheme == null.
        val client = SecureSheetWebViewClient(context, externalOpens::add)
        @Suppress("DEPRECATION")
        val result = client.shouldOverrideUrlLoading(view, "example.com/page")

        assertTrue(result)
        assertEquals(listOf("example.com/page"), externalOpens)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
    }

    @Test
    fun `blocked javascript scheme returns true and takes no action`() {
        val client = SecureSheetWebViewClient(context, externalOpens::add)
        @Suppress("DEPRECATION")
        val result = client.shouldOverrideUrlLoading(view, "javascript:alert(1)")

        assertTrue(result)
        verify(exactly = 0) { tryOpenAsAppLink(any(), any()) }
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertTrue(externalOpens.isEmpty())
    }

    @Test
    fun `blocked file scheme returns true and takes no action`() {
        val client = SecureSheetWebViewClient(context, externalOpens::add)
        @Suppress("DEPRECATION")
        val result = client.shouldOverrideUrlLoading(view, "file:///data/local/tmp/file.html")

        assertTrue(result)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertTrue(externalOpens.isEmpty())
    }

    @Test
    fun `http URL that is an App Link returns true`() {
        every { tryOpenAsAppLink(any(), any()) } returns true

        val client = SecureSheetWebViewClient(context, externalOpens::add)
        @Suppress("DEPRECATION")
        val result = client.shouldOverrideUrlLoading(view, "http://example.com/page")

        assertTrue(result)
        verify { tryOpenAsAppLink(context, "http://example.com/page") }
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertTrue(externalOpens.isEmpty())
    }

    @Test
    fun `http URL that is not an App Link returns false to load in WebView`() {
        every { tryOpenAsAppLink(any(), any()) } returns false

        val client = SecureSheetWebViewClient(context, externalOpens::add)
        @Suppress("DEPRECATION")
        val result = client.shouldOverrideUrlLoading(view, "http://example.com/page")

        assertFalse(result)
        verify { tryOpenAsAppLink(context, "http://example.com/page") }
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertTrue(externalOpens.isEmpty())
    }

    @Test
    fun `https URL that is not an App Link returns false to load in WebView`() {
        val client = SecureSheetWebViewClient(context, externalOpens::add)
        @Suppress("DEPRECATION")
        val result = client.shouldOverrideUrlLoading(view, "https://example.com/page")

        assertFalse(result)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertTrue(externalOpens.isEmpty())
    }

    @Test
    fun `tel scheme requests confirmation and returns true`() {
        val client = SecureSheetWebViewClient(context, externalOpens::add)
        @Suppress("DEPRECATION")
        val result = client.shouldOverrideUrlLoading(view, "tel:+15555550100")

        assertTrue(result)
        assertEquals(listOf("tel:+15555550100"), externalOpens)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        verify(exactly = 0) { tryOpenAsAppLink(any(), any()) }
    }

    @Test
    fun `geo scheme requests confirmation and returns true`() {
        val client = SecureSheetWebViewClient(context, externalOpens::add)
        @Suppress("DEPRECATION")
        val result = client.shouldOverrideUrlLoading(view, "geo:0,0?q=1+Apple+Park+Way")

        assertTrue(result)
        assertEquals(listOf("geo:0,0?q=1+Apple+Park+Way"), externalOpens)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
    }

    @Test
    fun `mailto scheme requests confirmation and returns true`() {
        val client = SecureSheetWebViewClient(context, externalOpens::add)
        @Suppress("DEPRECATION")
        val result = client.shouldOverrideUrlLoading(view, "mailto:user@example.com")

        assertTrue(result)
        assertEquals(listOf("mailto:user@example.com"), externalOpens)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
    }

    @Test
    fun `custom app scheme requests confirmation and returns true`() {
        val client = SecureSheetWebViewClient(context, externalOpens::add)
        @Suppress("DEPRECATION")
        val result = client.shouldOverrideUrlLoading(view, "myapp://screen/detail")

        assertTrue(result)
        assertEquals(listOf("myapp://screen/detail"), externalOpens)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
    }

    // ---- shouldOverrideUrlLoading (WebResourceRequest overload) ----

    @Test
    fun `WebResourceRequest with tel URL requests confirmation`() {
        // Uri.parse returns a mock from setUp's any() stub (scheme = "tel" already set).
        // Stub toString() separately to avoid MockK's internal use of toString() during mock construction.
        val telUri = Uri.parse("tel:+15555550100")
        every { telUri.toString() } returns "tel:+15555550100"
        val request = mockk<WebResourceRequest> {
            every { url } returns telUri
            every { isForMainFrame } returns true
            every { hasGesture() } returns true
            every { isRedirect } returns false
        }

        val client = SecureSheetWebViewClient(context, externalOpens::add)
        val result = client.shouldOverrideUrlLoading(view, request)

        assertTrue(result)
        assertEquals(listOf("tel:+15555550100"), externalOpens)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
    }

    private fun request(
        url: String,
        hasGesture: Boolean,
        isForMainFrame: Boolean = true,
        isRedirect: Boolean = false
    ): WebResourceRequest {
        val uri = Uri.parse(url)
        every { uri.toString() } returns url
        return mockk {
            every { this@mockk.url } returns uri
            every { hasGesture() } returns hasGesture
            every { this@mockk.isForMainFrame } returns isForMainFrame
            every { this@mockk.isRedirect } returns isRedirect
        }
    }

    /** A client whose initial sheet load has committed, so later redirects are not user-initiated. */
    private fun clientAfterInitialLoad() = SecureSheetWebViewClient(context, externalOpens::add).also {
        it.onPageStarted(view, "https://example.com", null)
    }

    @Test
    fun `tapped https navigation never opens a third-party app`() {
        every { tryOpenInNativeApp(any(), any()) } returns true
        val url = "https://www.google.com/maps/dir/?api=1"

        val client = SecureSheetWebViewClient(context, externalOpens::add)
        val result = client.shouldOverrideUrlLoading(view, request(url, hasGesture = true))

        assertFalse(result)
        verify { tryOpenAsAppLink(context, url) }
        verify(exactly = 0) { tryOpenInNativeApp(any(), any()) }
        assertTrue(externalOpens.isEmpty())
    }

    @Test
    fun `https navigation without a gesture stays in the WebView`() {
        every { tryOpenAsAppLink(any(), any()) } returns true
        every { tryOpenInNativeApp(any(), any()) } returns true

        val result = clientAfterInitialLoad().shouldOverrideUrlLoading(view, request("https://example.com", hasGesture = false))

        assertFalse(result)
        verify(exactly = 0) { tryOpenAsAppLink(any(), any()) }
        verify(exactly = 0) { tryOpenInNativeApp(any(), any()) }
    }

    @Test
    fun `scripted redirect after the page loads stays in the WebView`() {
        every { tryOpenAsAppLink(any(), any()) } returns true

        val result = clientAfterInitialLoad().shouldOverrideUrlLoading(
            view,
            request("https://example.com/next", hasGesture = false, isRedirect = true)
        )

        assertFalse(result)
        verify(exactly = 0) { tryOpenAsAppLink(any(), any()) }
    }

    @Test
    fun `redirect of a tapped navigation may open the host App Link but no other app`() {
        val url = "https://example.com/callback"
        val client = clientAfterInitialLoad()
        client.shouldOverrideUrlLoading(view, request("https://example.com/go", hasGesture = true))
        every { tryOpenInNativeApp(any(), any()) } returns true

        // WebView reports no gesture on the server redirect that follows a tap.
        val result = client.shouldOverrideUrlLoading(view, request(url, hasGesture = false, isRedirect = true))

        assertFalse(result)
        verify { tryOpenAsAppLink(context, url) }
        verify(exactly = 0) { tryOpenInNativeApp(any(), url) }
    }

    @Test
    fun `redirect of a tapped navigation to a custom scheme requests confirmation`() {
        val client = clientAfterInitialLoad()
        client.shouldOverrideUrlLoading(view, request("https://example.com/go", hasGesture = true))

        val result = client.shouldOverrideUrlLoading(view, request("myapp://return", hasGesture = false, isRedirect = true))

        assertTrue(result)
        assertEquals(listOf("myapp://return"), externalOpens)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
    }

    @Test
    fun `a scripted navigation after a tap ends the tap's redirects`() {
        val client = clientAfterInitialLoad()
        client.shouldOverrideUrlLoading(view, request("https://example.com/go", hasGesture = true))
        client.shouldOverrideUrlLoading(view, request("https://example.com/scripted", hasGesture = false))

        val result = client.shouldOverrideUrlLoading(view, request("myapp://return", hasGesture = false, isRedirect = true))

        assertTrue(result)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertTrue(externalOpens.isEmpty())
    }

    @Test
    fun `a tapped navigation's redirects end when its page starts`() {
        val client = clientAfterInitialLoad()
        client.shouldOverrideUrlLoading(view, request("https://example.com/go", hasGesture = true))
        client.onPageStarted(view, "https://example.com/go", null)

        client.shouldOverrideUrlLoading(view, request("myapp://return", hasGesture = false, isRedirect = true))

        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertTrue(externalOpens.isEmpty())
    }

    @Test
    fun `a tap in an iframe does not make later main-frame redirects user-initiated`() {
        val client = clientAfterInitialLoad()
        client.shouldOverrideUrlLoading(view, request("https://example.com/frame", hasGesture = true, isForMainFrame = false))

        client.shouldOverrideUrlLoading(view, request("myapp://return", hasGesture = false, isRedirect = true))

        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertTrue(externalOpens.isEmpty())
    }

    @Test
    fun `server redirect of the URL opened in the sheet is treated as user-initiated`() {
        val result = SecureSheetWebViewClient(context, externalOpens::add).shouldOverrideUrlLoading(
            view,
            request("myapp://return", hasGesture = false, isRedirect = true)
        )

        assertTrue(result)
        assertEquals(listOf("myapp://return"), externalOpens)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
    }

    @Test
    fun `loading a new URL makes its server redirects user-initiated again`() {
        val client = clientAfterInitialLoad()
        client.onInitialLoad()

        client.shouldOverrideUrlLoading(view, request("myapp://return", hasGesture = false, isRedirect = true))

        assertEquals(listOf("myapp://return"), externalOpens)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
    }

    @Test
    fun `a blocked data page start ends the initial load`() {
        every { view.canGoBack() } returns false
        val client = SecureSheetWebViewClient(context, externalOpens::add)
        client.onPageStarted(view, "data:text/html,blocked", null)

        val result = client.shouldOverrideUrlLoading(view, request("myapp://return", hasGesture = false, isRedirect = true))

        assertTrue(result)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertTrue(externalOpens.isEmpty())
    }

    @Test
    fun `non-web scheme without a gesture is dropped`() {
        val result = clientAfterInitialLoad().shouldOverrideUrlLoading(view, request("myapp://screen", hasGesture = false))

        assertTrue(result)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertTrue(externalOpens.isEmpty())
    }

    @Test
    fun `tapped non-web scheme in a subframe is dropped`() {
        val result = clientAfterInitialLoad().shouldOverrideUrlLoading(
            view,
            request("tel:+15555550100", hasGesture = true, isForMainFrame = false)
        )

        assertTrue(result)
        assertTrue(externalOpens.isEmpty())
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
    }

    @Test
    fun `tapped subframe navigation stays in the WebView`() {
        every { tryOpenAsAppLink(any(), any()) } returns true
        every { tryOpenInNativeApp(any(), any()) } returns true

        val client = SecureSheetWebViewClient(context, externalOpens::add)
        val result = client.shouldOverrideUrlLoading(
            view,
            request("https://example.com", hasGesture = true, isForMainFrame = false)
        )

        assertFalse(result)
        verify(exactly = 0) { tryOpenAsAppLink(any(), any()) }
        verify(exactly = 0) { tryOpenInNativeApp(any(), any()) }
    }

    @Test
    fun `deprecated String overload never tries a third-party app`() {
        every { tryOpenInNativeApp(any(), any()) } returns true

        val client = SecureSheetWebViewClient(context, externalOpens::add)
        @Suppress("DEPRECATION")
        val result = client.shouldOverrideUrlLoading(view, "https://example.com")

        assertFalse(result)
        verify(exactly = 0) { tryOpenInNativeApp(any(), any()) }
    }

    @Test
    fun `tapped intent navigation stays blocked`() {
        every { tryOpenInNativeApp(any(), any()) } returns true
        val url = "intent://maps.google.com#Intent;package=com.google.android.apps.maps;end"

        val client = SecureSheetWebViewClient(context, externalOpens::add)
        val result = client.shouldOverrideUrlLoading(view, request(url, hasGesture = true))

        assertTrue(result)
        verify(exactly = 0) { tryOpenAsAppLink(any(), any()) }
        verify(exactly = 0) { tryOpenInNativeApp(any(), any()) }
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertTrue(externalOpens.isEmpty())
    }

    @Test
    fun `WebResourceRequest with null URL returns true`() {
        val request = mockk<WebResourceRequest>(relaxed = true)
        every { request.url } returns null

        val client = SecureSheetWebViewClient(context, externalOpens::add)
        val result = client.shouldOverrideUrlLoading(view, request)

        assertTrue(result)
        verify(exactly = 0) { tryOpenWithSystemHandler(any(), any()) }
        assertTrue(externalOpens.isEmpty())
    }

    // ---- onPageStarted ----

    @Test
    fun `onPageStarted with data URL stops loading`() {
        every { view.canGoBack() } returns false

        val client = SecureSheetWebViewClient(context, externalOpens::add)
        client.onPageStarted(view, "data:text/html,<script>alert(1)</script>", null)

        verify { view.stopLoading() }
        verify { view.loadUrl("about:blank") }
    }

    @Test
    fun `onPageStarted with data URL navigates back when history exists`() {
        every { view.canGoBack() } returns true

        val client = SecureSheetWebViewClient(context, externalOpens::add)
        client.onPageStarted(view, "data:text/html,test", null)

        verify { view.stopLoading() }
        verify { view.goBack() }
        verify(exactly = 0) { view.loadUrl(any()) }
    }

    @Test
    fun `onPageStarted with data URL is case-insensitive`() {
        every { view.canGoBack() } returns false

        val client = SecureSheetWebViewClient(context, externalOpens::add)
        client.onPageStarted(view, "DATA:text/html,test", null)

        verify { view.stopLoading() }
    }

    @Test
    fun `onPageStarted with normal URL does not stop loading`() {
        val client = SecureSheetWebViewClient(context, externalOpens::add)
        client.onPageStarted(view, "https://example.com", null)

        verify(exactly = 0) { view.stopLoading() }
    }

    @Test
    fun `onPageStarted with null URL does not stop loading`() {
        val client = SecureSheetWebViewClient(context, externalOpens::add)
        client.onPageStarted(view, null, null)

        verify(exactly = 0) { view.stopLoading() }
    }
}
