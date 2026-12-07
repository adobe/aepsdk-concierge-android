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

import android.content.ContextWrapper
import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * Runs [SecureSheetWebViewClient] against real WebView navigations: a server redirect that follows
 * a tap must keep the tap's user gesture and request confirmation, while one that follows a
 * scripted navigation must be dropped.
 */
class SecureSheetWebViewClientRedirectTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val launched = Collections.synchronizedList(mutableListOf<String>())
    private val confirmations = Collections.synchronizedList(mutableListOf<String>())
    private lateinit var server: ServerSocket
    private var webView: WebView? = null

    @Before
    fun startServer() {
        server = ServerSocket(0)
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use {
                    val path = it.getInputStream().bufferedReader().readLine().orEmpty().split(" ").getOrNull(1)
                    it.getOutputStream().write(response(path).toByteArray())
                }
            }
        }
    }

    @After
    fun stopServer() {
        server.close()
    }

    private fun response(path: String?): String = when (path) {
        "/go" -> "HTTP/1.1 302 Found\r\nLocation: concierge-test://return\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        "/tap" -> page("""<a href="/go" style="display:block;width:100vw;height:100vh">Continue</a>""")
        "/script" -> page("""<script>setTimeout(function () { location.href = '/go' }, 300)</script>""")
        else -> "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
    }

    private fun page(body: String): String {
        val html = "<html><body style=\"margin:0\">$body</body></html>"
        return "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${html.length}\r\nConnection: close\r\n\r\n$html"
    }

    private fun showPage(scenario: ActivityScenario<ComponentActivity>, path: String) {
        scenario.onActivity { activity ->
            val recording = object : ContextWrapper(activity) {
                override fun startActivity(intent: Intent) {
                    launched += intent.dataString.orEmpty()
                }
            }
            webView = WebView(activity).apply {
                @Suppress("SetJavaScriptEnabled")
                settings.javaScriptEnabled = true
                webViewClient = SecureSheetWebViewClient(recording) { confirmations += it }
                activity.setContentView(this)
                loadUrl("http://127.0.0.1:${server.localPort}$path")
            }
        }
        await("page $path loaded") {
            var loaded = false
            instrumentation.runOnMainSync {
                val view = requireNotNull(webView)
                loaded = view.progress == 100 && view.url?.endsWith(path) == true
            }
            loaded
        }
    }

    private fun tapWebView() {
        val location = IntArray(2)
        var width = 0
        var height = 0
        instrumentation.runOnMainSync {
            val view = requireNotNull(webView)
            view.getLocationOnScreen(location)
            width = view.width
            height = view.height
        }
        val x = location[0] + width / 2f
        val y = location[1] + height / 2f
        val down = SystemClock.uptimeMillis()
        instrumentation.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
        instrumentation.sendPointerSync(MotionEvent.obtain(down, down + 50, MotionEvent.ACTION_UP, x, y, 0))
    }

    private fun await(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            instrumentation.waitForIdleSync()
            if (condition()) return
            SystemClock.sleep(50)
        }
        fail("Timed out waiting for $description; confirmations=$confirmations launched=$launched")
    }

    @Test
    fun redirectAfterATapKeepsTheUserGesture() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            showPage(scenario, "/tap")
            tapWebView()
            await("confirmation request") { confirmations.isNotEmpty() }
            assertEquals(listOf("concierge-test://return"), confirmations.toList())
            assertEquals(emptyList<String>(), launched.toList())
        }
    }

    @Test
    fun redirectAfterAScriptedNavigationIsDropped() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            showPage(scenario, "/script")
            // The scripted navigation fires after 300ms; give the redirect time to be handled.
            SystemClock.sleep(2_000)
            instrumentation.waitForIdleSync()
            assertEquals(emptyList<String>(), confirmations.toList())
            assertEquals(emptyList<String>(), launched.toList())
        }
    }
}

