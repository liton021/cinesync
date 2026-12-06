package com.liton.cinesync.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.AttributeSet
import android.webkit.ConsoleMessage
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.liton.cinesync.sync.PlayerCommand
import com.liton.cinesync.sync.PlayerHost
import com.liton.cinesync.sync.PlayerState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayInputStream

/** Receives safely parsed events from the in-page sync agent. */
interface AgentEventListener {
    fun onPlayerState(state: PlayerState)
    fun onAgentReady(hooks: Int)
    fun onAgentMissing(reason: String)
    fun onBuffering(stalled: Boolean)
    fun onPlaybackBlocked(reason: String)
    fun onCinemaStatus(enabled: Boolean, available: Boolean)
    fun onCinemaUnavailable(reason: String)
    fun onAgentLog(level: String, message: String)
}

/**
 * A WebView container whose JS bridge is intentionally small and defensive.
 * Do not add general-purpose eval or file access methods to the bridge.
 */
class PlayerWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs), PlayerHost {

    private val webView = WebView(context)
    private var listener: AgentEventListener? = null
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private var lastKnownUrl: String? = null
    private var cinemaModeEnabled: Boolean = false
    private var forceSiteVolume: Boolean = false
    private var builtInBlocking: Boolean = false

    init {
        addView(webView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        configure()
    }

    fun setAgentListener(value: AgentEventListener?) { listener = value }

    /**
     * Turns the bundled host blocklist on or off for this WebView's subresource
     * loads. DNS-based filtering is process-wide and handled by
     * [AdBlockController], not here.
     */
    fun setBuiltInBlocking(enabled: Boolean) { builtInBlocking = enabled }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun configure() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // Cinesync's native controls explicitly request play after a user tap.
            // WebView otherwise treats the JS bridge call as autoplay and rejects it.
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        webView.setBackgroundColor(android.graphics.Color.BLACK)
        webView.addJavascriptInterface(Bridge(), "CinesyncBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (url != null) lastKnownUrl = url
                injectAgent()
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                injectAgent()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                injectAgent()
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                // Stay within HTTP(S). Don't turn this into an arbitrary URI launcher.
                return uri.scheme != "http" && uri.scheme != "https"
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (!builtInBlocking) return null
                val url = request?.url ?: return null
                if (url.scheme != "http" && url.scheme != "https") return null
                // Never blank the document itself: the user asked for that page.
                if (request.isForMainFrame) return null
                return if (AdBlockFilter.isBlocked(context, url.host)) emptyResponse() else null
            }

            override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                post { removeAllViews(); addView(webView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }
                webView.loadUrl(lastKnownUrl ?: "about:blank")
                return true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage?): Boolean {
                message?.let { listener?.onAgentLog(it.messageLevel().name, it.message()) }
                return true
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                // No page origin gets microphone permission by default.
                request.deny()
            }

            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                return false
            }
        }
    }

    private fun injectAgent() {
        try {
            val script = context.assets.open("sync-agent.js").bufferedReader().use { it.readText() }
            webView.evaluateJavascript(script, null)
            webView.evaluateJavascript(
                "window.__cinesync&&window.__cinesync.setCinemaMode($cinemaModeEnabled);",
                null,
            )
            webView.evaluateJavascript(
                "window.__cinesync&&window.__cinesync.setForceAudible($forceSiteVolume);",
                null,
            )
        } catch (e: Exception) {
            listener?.onAgentLog("ERROR", "Agent injection failed: ${e.message}")
        }
    }

    override fun load(url: String) {
        val safe = normalizeUrl(url) ?: run {
            listener?.onAgentLog("WARN", "Enter a valid http or https URL")
            return
        }
        lastKnownUrl = safe
        webView.loadUrl(safe)
    }

    /** Loads an empty page, so the room shows a clean placeholder until a URL is picked. */
    fun loadBlank() {
        lastKnownUrl = null
        webView.loadUrl("about:blank")
    }

    fun setCinemaMode(enabled: Boolean) {
        cinemaModeEnabled = enabled
        webView.evaluateJavascript("window.__cinesync&&window.__cinesync.setCinemaMode($enabled);", null)
    }

    /** Sets HTML media volume/mute state, without changing Android system volume. */
    fun setSiteVolumeMax(enabled: Boolean) {
        forceSiteVolume = enabled
        webView.evaluateJavascript("window.__cinesync&&window.__cinesync.setForceAudible($enabled);", null)
    }

    fun reload() = webView.reload()
    fun canGoBack(): Boolean = webView.canGoBack()
    fun goBack(): Boolean = if (webView.canGoBack()) { webView.goBack(); true } else false
    fun canGoForward(): Boolean = webView.canGoForward()
    fun goForward(): Boolean = if (webView.canGoForward()) { webView.goForward(); true } else false
    fun currentUrl(): String? = webView.url
    fun webView(): WebView = webView

    override fun send(command: PlayerCommand) {
        val js = when (command) {
            PlayerCommand.Play -> "window.__cinesync&&window.__cinesync.play();"
            PlayerCommand.Pause -> "window.__cinesync&&window.__cinesync.pause();"
            is PlayerCommand.PlayAt -> "window.__cinesync&&window.__cinesync.playAt(${command.positionMs});"
            is PlayerCommand.PauseAt -> "window.__cinesync&&window.__cinesync.pauseAt(${command.positionMs});"
            is PlayerCommand.SeekTo -> "window.__cinesync&&window.__cinesync.seekTo(${command.positionMs},${command.resumePlaying});"
            is PlayerCommand.SetRate -> "window.__cinesync&&window.__cinesync.setRate(${command.rate});"
            is PlayerCommand.SetCinemaMode -> {
                cinemaModeEnabled = command.enabled
                "window.__cinesync&&window.__cinesync.setCinemaMode(${command.enabled});"
            }
            PlayerCommand.GetState -> "window.__cinesync&&window.CinesyncBridge&&window.CinesyncBridge.onAgentEvent(JSON.stringify({type:'state',payload:JSON.parse(window.__cinesync.getState())}));"
        }
        post { webView.evaluateJavascript(js, null) }
    }

    fun destroy() {
        listener = null
        removeView(webView)
        webView.stopLoading()
        webView.removeJavascriptInterface("CinesyncBridge")
        webView.destroy()
    }

    private inner class Bridge {
        @android.webkit.JavascriptInterface
        fun onAgentEvent(raw: String) {
            if (raw.length > 8_192) return
            try {
                val obj = json.parseToJsonElement(raw).jsonObject
                val type = obj["type"]?.jsonPrimitive?.content ?: return
                val p = obj["payload"]?.jsonObject
                when (type) {
                    "ready", "hook" -> listener?.onAgentReady(p?.get("hooks")?.jsonPrimitive?.intOrNull ?: 0)
                    "missing" -> listener?.onAgentMissing(p?.get("reason")?.jsonPrimitive?.content ?: "unknown")
                    "buffering" -> listener?.onBuffering(p?.get("stalled")?.jsonPrimitive?.content == "true")
                    "blocked" -> listener?.onPlaybackBlocked(
                        p?.get("reason")?.jsonPrimitive?.content ?: "Playback was blocked by the page"
                    )
                    "cinema" -> {
                        val enabled = p?.get("enabled")?.jsonPrimitive?.content == "true"
                        val available = p?.get("available")?.jsonPrimitive?.content == "true"
                        listener?.onCinemaStatus(enabled, available)
                    }
                    "cinemaUnavailable" -> listener?.onCinemaUnavailable(
                        p?.get("reason")?.jsonPrimitive?.content ?: "player_not_accessible"
                    )
                    "state", "tick", "primary", "play", "pause", "seek", "rate" -> {
                        if (p != null) {
                            val state = PlayerState(
                                positionMs = p["pos"]?.jsonPrimitive?.longOrNull ?: 0L,
                                durationMs = p["dur"]?.jsonPrimitive?.longOrNull ?: 0L,
                                paused = p["paused"]?.jsonPrimitive?.content != "false",
                                rate = p["rate"]?.jsonPrimitive?.content?.toFloatOrNull() ?: 1f,
                                stalled = p["stalled"]?.jsonPrimitive?.content == "true",
                                hookCount = p["hooks"]?.jsonPrimitive?.intOrNull ?: 0,
                            ).let { parsed -> parsed.copy(hooked = parsed.hookCount > 0) }
                            listener?.onPlayerState(state)
                        }
                    }
                }
            } catch (_: Exception) {
                // Malformed or page-crafted bridge input is ignored.
            }
        }

        @android.webkit.JavascriptInterface
        fun log(level: String, message: String) {
            if (message.length <= 1_024) listener?.onAgentLog(level.take(16), message)
        }
    }

    /** A 204 with no body: the blocked subresource simply never arrives. */
    private fun emptyResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "utf-8",
        204,
        "No Content",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0)),
    )

    private fun normalizeUrl(input: String): String? {
        val trimmed = input.trim().take(4_096)
        if (trimmed.isEmpty()) return null
        val candidate = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) trimmed
            else "https://$trimmed"
        return try {
            val uri = Uri.parse(candidate)
            if (uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()) uri.toString() else null
        } catch (_: Exception) { null }
    }
}
