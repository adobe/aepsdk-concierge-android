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

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.Build
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import com.adobe.marketing.mobile.concierge.ConciergeConstants
import com.adobe.marketing.mobile.concierge.R
import com.adobe.marketing.mobile.concierge.utils.isAllowedUrlScheme
import com.adobe.marketing.mobile.concierge.utils.isBlockedUrlScheme
import com.adobe.marketing.mobile.concierge.utils.tryOpenAsAppLink
import com.adobe.marketing.mobile.concierge.utils.tryOpenWithSystemHandler
import com.adobe.marketing.mobile.services.Log
import java.nio.charset.StandardCharsets

private const val TAG = "SecureSheetWebViewClient"

/**
 * WebView sheet content shown inside [WebviewOverlayDialog].
 *
 * @param url The URL to load (http/https only)
 * @param onDismiss Callback when the sheet is dismissed
 * @param modifier Optional [Modifier] for the container
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun WebViewSheetContent(
    url: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var pendingExternalUrl by rememberSaveable { mutableStateOf<String?>(null) }
    val client = remember(context) {
        SecureSheetWebViewClient(context) { requestedUrl ->
            if (pendingExternalUrl == null) {
                pendingExternalUrl = requestedUrl
            } else {
                Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "Ignored an external link while confirmation is pending")
            }
        }
    }
    val inputUrlTracker = remember(context) { InputUrlChangeTracker() }

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            factory = {
                WebView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(AndroidColor.TRANSPARENT)
                    isScrollbarFadingEnabled = true
                    scrollBarStyle = WebView.SCROLLBARS_INSIDE_OVERLAY
                    webViewClient = client
                    applySecureSettings(settings)
                    setOnTouchListener { _, event ->
                        when (event.action) {
                            MotionEvent.ACTION_DOWN,
                            MotionEvent.ACTION_UP -> parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        false
                    }
                }
            },
            update = { webView ->
                webView.setBackgroundColor(AndroidColor.TRANSPARENT)
                // Keep the attached client in sync if the context, and so the client, changes.
                webView.webViewClient = client
                if (inputUrlTracker.didChange(url) && isAllowedUrlScheme(url)) {
                    client.onInitialLoad()
                    webView.loadUrl(url)
                }
            },
            modifier = Modifier.fillMaxSize()
        )
    }

    pendingExternalUrl?.let { requestedUrl ->
        AlertDialog(
            onDismissRequest = { pendingExternalUrl = null },
            title = { Text(stringResource(R.string.concierge_webview_open_external_title)) },
            text = { Text(requestedUrl) },
            confirmButton = {
                TextButton(onClick = {
                    pendingExternalUrl = null
                    tryOpenWithSystemHandler(context, requestedUrl)
                }) { Text(stringResource(R.string.concierge_webview_open_external_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingExternalUrl = null }) {
                    Text(stringResource(R.string.concierge_webview_open_external_cancel))
                }
            }
        )
    }
}

internal class InputUrlChangeTracker {
    private var lastInputUrl: String? = null

    fun didChange(url: String): Boolean {
        if (lastInputUrl == url) return false
        lastInputUrl = url
        return true
    }
}

/**
 * Applies security-hardened WebSettings for the sheet WebView.
 * - Enables DOM storage (localStorage/sessionStorage) so page scripts can use getItem/setItem.
 * - Disables file and content URL access to prevent local file inclusion.
 * - Enables Safe Browsing on API 26+ when available.
 */
@SuppressLint("SetJavaScriptEnabled")
private fun applySecureSettings(settings: WebSettings) {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
    settings.defaultTextEncodingName = StandardCharsets.UTF_8.name()
    settings.databaseEnabled = false
    @Suppress("DEPRECATION")
    settings.allowFileAccessFromFileURLs = false
    @Suppress("DEPRECATION")
    settings.allowUniversalAccessFromFileURLs = false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        settings.safeBrowsingEnabled = true
    }
}

/**
 * How a navigation inside the sheet WebView started.
 *
 * @property userInitiated The user tapped a link, or this is a server redirect of the link the
 * user opened in the sheet or of a tapped main-frame navigation.
 * @property mainFrame The navigation targets the top-level page rather than an iframe.
 */
internal data class SheetNavigation(
    val userInitiated: Boolean,
    val mainFrame: Boolean
)

/**
 * WebViewClient that handles URL navigation inside the sheet WebView. Only user-initiated
 * main-frame navigations may leave the WebView:
 * - http/https navigations open the host app when it is the approved App Link handler; otherwise
 *   they load in the WebView. Scripted and iframe navigations always load in the WebView.
 * - Other non-blocked schemes (e.g. tel:, mailto:, myapp://) cancel the navigation and call
 *   [requestExternalOpen], which asks the user before another app opens. Without a user gesture,
 *   or from an iframe, they are dropped.
 * - Dangerous schemes (javascript, file, content, intent, data) are always blocked.
 *
 * Android 6.0 (API 23) and lower report no gesture or redirect information, so every navigation
 * there is treated as a user-initiated main-frame navigation.
 */
internal class SecureSheetWebViewClient(
    private val context: Context,
    private val requestExternalOpen: (String) -> Unit
) : WebViewClient() {
    /**
     * True while a user-initiated main-frame navigation (the URL the sheet opened, or a tapped link)
     * is in flight. WebView reports no gesture on its server redirects, so they inherit it from here.
     */
    private var userNavigationPending = true

    /** Call before loading a new URL into the sheet. */
    fun onInitialLoad() {
        userNavigationPending = true
    }

    @RequiresApi(Build.VERSION_CODES.N)
    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest
    ): Boolean {
        val mainFrame = request.isForMainFrame
        val redirect = request.isRedirect
        val userInitiated = request.hasGesture() || (mainFrame && redirect && userNavigationPending)
        val handled = handleUrl(request.url?.toString(), SheetNavigation(userInitiated, mainFrame))
        // A scripted or cancelled main-frame navigation ends the user-initiated one.
        if (mainFrame) userNavigationPending = userInitiated && !handled
        return handled
    }

    @Suppress("DEPRECATION")
    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
        handleUrl(url, LEGACY_NAVIGATION)

    // Safety net for data: URLs that bypass shouldOverrideUrlLoading on some WebView versions.
    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        userNavigationPending = false
        if (url != null && url.startsWith("data:", ignoreCase = true)) {
            view.stopLoading()
            if (view.canGoBack()) view.goBack() else view.loadUrl("about:blank")
            return
        }
        super.onPageStarted(view, url, favicon)
    }

    internal fun handleUrl(url: String?, navigation: SheetNavigation): Boolean {
        if (url == null) return true
        if (isBlockedUrlScheme(url)) return true
        if (isAllowedUrlScheme(url)) {
            return navigation.userInitiated && navigation.mainFrame && tryOpenAsAppLink(context, url)
        }
        if (navigation.userInitiated && navigation.mainFrame) {
            requestExternalOpen(url)
        } else {
            Log.debug(ConciergeConstants.EXTENSION_NAME, TAG, "Dropped a non-web navigation without a main-frame user gesture")
        }
        return true
    }

    private companion object {
        val LEGACY_NAVIGATION = SheetNavigation(userInitiated = true, mainFrame = true)
    }
}
