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
import android.webkit.WebSettings
import android.view.Gravity
import android.view.View
import android.webkit.WebChromeClient.CustomViewCallback
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.liton.cinesync.sync.PlayerCommand
import com.liton.cinesync.sync.PlayerHost
import com.liton.cinesync.sync.PlayerState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
 * Media state is collected from every HTTP(S) frame because many streaming
 * sites keep their actual HTML video element in a cross-origin iframe.
 */
class PlayerWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs), PlayerHost {

    private data class FrameState(
        val state: PlayerState,
        val pictureAspect: Float,
        val score: Double,
        val isMainFrame: Boolean,
        val reportedAtMs: Long,
    )

    private var webView = WebView(context)
    private var destroyed = false
    private var previousCrash = 0L
    private var lowData = false
    private var glow = false
    var onRendererLost: ((retrying: Boolean) -> Unit)? = null
    var onVisited: ((String, String) -> Unit)? = null
    private var listener: AgentEventListener? = null
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val frameReplies = LinkedHashMap<String, JavaScriptReplyProxy>()
    private val frameStates = LinkedHashMap<String, FrameState>()
    private val frameCinemaAvailable = HashMap<String, Boolean>()
    private var selectedFrameId: String? = null
    private var frameMessagingEnabled = false
    private var documentStartScript: ScriptHandler? = null
    private var lastKnownUrl: String? = null
    private var cinemaModeEnabled: Boolean = false
    private var pictureAspect = 0f
    private var forceSiteVolume: Boolean = false
    private var builtInBlocking: Boolean = false
    private var siteCustomView: View? = null
    private var siteCustomViewCallback: CustomViewCallback? = null

    /**
     * Reports the page's own fullscreen player (the site's fullscreen button).
     * The host uses it to rotate, hide system bars, and stop blocking touches.
     */
    var onWebFullscreenChanged: ((Boolean) -> Unit)? = null

    init {
        addView(webView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        configure()
    }

    fun setAgentListener(value: AgentEventListener?) { listener = value }

    /** Enables the bundled host blocklist for this WebView's subresource loads. */
    fun setBuiltInBlocking(enabled: Boolean) { builtInBlocking = enabled }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun configure() {
        val browserUserAgent = cleanWebUserAgent(WebSettings.getDefaultUserAgent(context))
        webView.settings.apply {
            userAgentString = browserUserAgent
            javaScriptEnabled = true
            domStorageEnabled = true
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
        installFrameAgent()
        if (!frameMessagingEnabled) {
            webView.addJavascriptInterface(Bridge(), "CinesyncBridge")
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (view !== webView) return
                super.onPageStarted(view, url, favicon)
                updatePictureAspect(0f)
                frameCinemaAvailable.clear()
                if (url != null) lastKnownUrl = url
                if (frameMessagingEnabled) {
                    frameReplies.clear()
                    frameStates.clear()
                    selectedFrameId = null
                    listener?.onPlayerState(PlayerState())
                } else {
                    injectAgentFallback()
                }
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                if (!frameMessagingEnabled) injectAgentFallback()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (view !== webView) return
                super.onPageFinished(view, url)
                if (!frameMessagingEnabled) injectAgentFallback()
                if (url != null && view != null && url == view.url && url != "about:blank") onVisited?.invoke(url, view.title.orEmpty())
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                return uri.scheme != "http" && uri.scheme != "https"
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (!builtInBlocking) return null
                val url = request?.url ?: return null
                if (url.scheme != "http" && url.scheme != "https") return null
                if (request.isForMainFrame) return null
                return if (AdBlockFilter.isBlocked(context, url.host)) emptyResponse() else null
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: android.webkit.RenderProcessGoneDetail?,
            ): Boolean {
                if (view === webView && !destroyed) replaceRenderer()
                return true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) {
                    callback?.onCustomViewHidden()
                    return
                }
                // Two fullscreen requests in a row: keep the first one.
                if (siteCustomView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                siteCustomView = view
                siteCustomViewCallback = callback
                // The custom surface covers the original view. Hiding the
                // WebView can fire a page visibility change and pause media.
                addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                onWebFullscreenChanged?.invoke(true)
            }

            override fun onHideCustomView() {
                // The page hid itself; telling it again through the callback
                // would loop back into this method.
                clearSiteFullscreen(informHost = true, invokeCallback = false)
            }

            override fun onConsoleMessage(message: ConsoleMessage?): Boolean {
                message?.let { listener?.onAgentLog(it.messageLevel().name, it.message()) }
                return true
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                request.deny()
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: android.os.Message?,
            ): Boolean = false
        }
    }

    // Android invalidates the WebView itself when its renderer dies. Never
    // reload that instance. The outer FrameLayout stays attached to Compose.
    internal fun replaceRenderer() {
        val page = lastKnownUrl
        val cinema = cinemaModeEnabled
        val time = android.os.SystemClock.elapsedRealtime()
        val retry = previousCrash == 0L || time - previousCrash > 30_000L
        previousCrash = time
        clearSiteFullscreen(informHost = true)
        val old = webView
        removeView(old)
        frameStates.clear(); frameReplies.clear(); frameCinemaAvailable.clear()
        selectedFrameId = null
        documentStartScript = null
        frameMessagingEnabled = false
        cinemaModeEnabled = false
        pictureAspect = 0f
        webView = WebView(context)
        old.destroy()
        addView(webView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        configure()
        setCinemaViewport(cinema)
        if (page != null && page != "about:blank") {
            onRendererLost?.invoke(retry)
            if (retry) webView.loadUrl(page)
        }
    }

    /** Registers the agent before navigation in every supported frame. */
    private fun installFrameAgent() {
        val supportsMessages = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        val supportsDocumentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (!supportsMessages || !supportsDocumentStart) return

        try {
            WebViewCompat.addWebMessageListener(
                webView,
                "CinesyncFrameBridge",
                setOf("*"),
                object : WebViewCompat.WebMessageListener {
                    override fun onPostMessage(
                        view: WebView,
                        message: WebMessageCompat,
                        sourceOrigin: Uri,
                        isMainFrame: Boolean,
                        replyProxy: JavaScriptReplyProxy,
                    ) {
                        if (view !== webView || destroyed || sourceOrigin.scheme !in setOf("http", "https")) return
                        val raw = message.data ?: return
                        if (raw.length > MAX_BRIDGE_MESSAGE_CHARS) return
                        handleAgentMessage(raw, replyProxy, isMainFrame)
                    }
                },
            )
            val script = context.assets.open("sync-agent.js").bufferedReader().use { it.readText() }
            documentStartScript = WebViewCompat.addDocumentStartJavaScript(webView, script, setOf("*"))
            frameMessagingEnabled = true
        } catch (e: Exception) {
            listener?.onAgentLog("WARN", "Frame-aware player bridge unavailable: ${e.message}")
            frameMessagingEnabled = false
        }
    }

    /** Main-frame fallback for WebView providers without document-start messaging. */
    private fun injectAgentFallback() {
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
            webView.evaluateJavascript(optionsScript(), null)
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

    fun loadBlank() {
        lastKnownUrl = null
        webView.loadUrl("about:blank")
    }

    fun setCinemaMode(enabled: Boolean) {
        setCinemaViewport(enabled)
        broadcastCommand("""{"command":"setCinemaMode","enabled":$enabled}""", fallback =
            "window.__cinesync&&window.__cinesync.setCinemaMode($enabled);")
    }

    /**
     * Keep the page in a single landscape viewport for the movie. Responsive
     * sites can replace or collapse their player when the viewport shrinks,
     * and some will keep rejecting Play even once the rotation has finished.
     * Only the outer Android container follows the available space.
     */
    private fun setCinemaViewport(enabled: Boolean) {
        if (cinemaModeEnabled == enabled) return
        cinemaModeEnabled = enabled
        pictureAspect = 0f
        webView.layoutParams = if (enabled) {
            val metrics = resources.displayMetrics
            val width = maxOf(metrics.widthPixels, metrics.heightPixels)
            LayoutParams(width, width * 9 / 16, Gravity.CENTER)
        } else {
            webView.scaleX = 1f
            webView.scaleY = 1f
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        fitPicture()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (cinemaModeEnabled && minOf(w, h, oldw, oldh) > 0) {
            dispatchCommand("""{"command":"rememberPlayback"}""", fallback =
                "window.__cinesync&&window.__cinesync.rememberPlayback();")
        }
    }

    private fun updatePictureAspect(aspect: Float) {
        if (pictureAspect == aspect) return
        pictureAspect = aspect
        fitPicture()
    }

    private fun fitPicture() {
        if (!cinemaModeEnabled || width <= 0 || height <= 0 || webView.width <= 0 || webView.height <= 0) return
        val pageWidth = webView.width.toFloat()
        val pageHeight = webView.height.toFloat()
        // The agent reports an aspect only for a centered, contain-fitted
        // video. Fit the picture without including the site's black bars.
        val aspect = pictureAspect.takeIf { it > 0f } ?: (pageWidth / pageHeight)
        val pictureWidth = minOf(pageWidth, pageHeight * aspect)
        val pictureHeight = minOf(pageHeight, pageWidth / aspect)
        val scale = minOf(width / pictureWidth, height / pictureHeight)
        webView.scaleX = scale
        webView.scaleY = scale
    }

    /** Sets HTML media volume/mute state, without changing Android system volume. */
    fun setSiteVolumeMax(enabled: Boolean) {
        forceSiteVolume = enabled
        broadcastCommand("""{"command":"setForceAudible","enabled":$enabled}""", fallback =
            "window.__cinesync&&window.__cinesync.setForceAudible($enabled);")
    }

    /** True while the page is showing its own fullscreen player. */
    fun isShowingSiteFullscreen(): Boolean = siteCustomView != null

    /** Leaves the page's fullscreen player, e.g. from the system Back gesture. */
    fun exitSiteFullscreen(): Boolean {
        if (siteCustomView == null) return false
        clearSiteFullscreen(informHost = true, invokeCallback = true)
        return true
    }

    private fun clearSiteFullscreen(informHost: Boolean, invokeCallback: Boolean = false) {
        val view = siteCustomView
        val callback = siteCustomViewCallback
        siteCustomView = null
        siteCustomViewCallback = null
        if (view != null) removeView(view)
        if (invokeCallback) {
            try {
                callback?.onCustomViewHidden()
            } catch (_: Exception) {
            }
        }
        if (informHost && view != null) onWebFullscreenChanged?.invoke(false)
    }

    private fun optionsMessage() = """{"command":"watchOptions","lowData":$lowData,"glow":$glow}"""
    private fun optionsScript() = "window.__cinesync&&window.__cinesync.watchOptions($lowData,$glow);"

    fun setWatchOptions(saveData: Boolean, ambient: Boolean) {
        lowData = saveData
        glow = ambient
        broadcastCommand(optionsMessage(), optionsScript())
    }

    fun reload() {
        if (webView.url == null && lastKnownUrl != null) webView.loadUrl(lastKnownUrl!!) else webView.reload()
    }
    fun canGoBack(): Boolean = webView.canGoBack()
    fun goBack(): Boolean = if (webView.canGoBack()) { webView.goBack(); true } else false
    fun canGoForward(): Boolean = webView.canGoForward()
    fun goForward(): Boolean = if (webView.canGoForward()) { webView.goForward(); true } else false
    fun currentUrl(): String? = webView.url
    fun webView(): WebView = webView

    override fun send(command: PlayerCommand) {
        val target = webView
        post {
            if (destroyed || target !== webView) return@post
            if (command is PlayerCommand.SetCinemaMode) setCinemaViewport(command.enabled)
            dispatchPlayerCommand(command)
        }
    }

    private fun dispatchPlayerCommand(command: PlayerCommand) {
        val payload = when (command) {
            PlayerCommand.Play -> """{"command":"play"}"""
            PlayerCommand.Pause -> """{"command":"pause"}"""
            is PlayerCommand.PlayAt -> """{"command":"playAt","positionMs":${command.positionMs}}"""
            is PlayerCommand.PauseAt -> """{"command":"pauseAt","positionMs":${command.positionMs}}"""
            is PlayerCommand.SeekTo -> """{"command":"seekTo","positionMs":${command.positionMs},"resumePlaying":${command.resumePlaying}}"""
            is PlayerCommand.SetRate -> """{"command":"setRate","rate":${command.rate}}"""
            is PlayerCommand.SetQuality -> """{"command":"setQuality","height":${command.height ?: 0}}"""
            is PlayerCommand.SetCinemaMode -> """{"command":"setCinemaMode","enabled":${command.enabled}}"""
            PlayerCommand.GetState -> """{"command":"getState"}"""
        }
        if (frameMessagingEnabled) {
            val targets = if (command == PlayerCommand.GetState) {
                frameReplies.values.distinct()
            } else {
                selectedFrameId?.let { frameReplies[it] }?.let(::listOf).orEmpty()
            }
            if (targets.isNotEmpty()) {
                targets.forEach { proxy ->
                    try { proxy.postMessage(payload) } catch (_: Exception) { }
                }
                return
            }
        }
        webView.evaluateJavascript(fallbackJavaScript(command), null)
    }

    private fun dispatchCommand(payload: String, fallback: String) {
        val target = webView
        post {
            if (destroyed || target !== webView) return@post
            if (frameMessagingEnabled) {
                val proxy = selectedFrameId?.let { frameReplies[it] }
                if (proxy != null) {
                    try {
                        proxy.postMessage(payload)
                        return@post
                    } catch (_: Exception) { }
                }
            }
            webView.evaluateJavascript(fallback, null)
        }
    }

    /** Sends room-wide page settings to every frame, not only the selected video. */
    private fun broadcastCommand(payload: String, fallback: String) {
        val target = webView
        post {
            if (destroyed || target !== webView) return@post
            if (frameMessagingEnabled) {
                val targets = frameReplies.values.distinct()
                if (targets.isNotEmpty()) {
                    targets.forEach { proxy ->
                        try { proxy.postMessage(payload) } catch (_: Exception) { }
                    }
                    return@post
                }
            }
            webView.evaluateJavascript(fallback, null)
        }
    }

    private fun fallbackJavaScript(command: PlayerCommand): String = when (command) {
        PlayerCommand.Play -> "window.__cinesync&&window.__cinesync.play();"
        PlayerCommand.Pause -> "window.__cinesync&&window.__cinesync.pause();"
        is PlayerCommand.PlayAt -> "window.__cinesync&&window.__cinesync.playAt(${command.positionMs});"
        is PlayerCommand.PauseAt -> "window.__cinesync&&window.__cinesync.pauseAt(${command.positionMs});"
        is PlayerCommand.SeekTo -> "window.__cinesync&&window.__cinesync.seekTo(${command.positionMs},${command.resumePlaying});"
        is PlayerCommand.SetRate -> "window.__cinesync&&window.__cinesync.setRate(${command.rate});"
        is PlayerCommand.SetQuality -> "window.__cinesync&&window.__cinesync.setQuality(${command.height ?: 0});"
        is PlayerCommand.SetCinemaMode -> "window.__cinesync&&window.__cinesync.setCinemaMode(${command.enabled});"
        PlayerCommand.GetState -> "window.__cinesync&&window.CinesyncBridge&&window.CinesyncBridge.onAgentEvent(JSON.stringify({type:'state',payload:JSON.parse(window.__cinesync.getState())}));"
    }

    /** Receives frame reports on the WebView UI thread and selects the best media frame. */
    private fun handleAgentMessage(
        raw: String,
        replyProxy: JavaScriptReplyProxy?,
        isMainFrameFromWebView: Boolean?,
    ) {
        try {
            val obj = json.parseToJsonElement(raw).jsonObject
            val type = obj["type"]?.jsonPrimitive?.content ?: return
            val frameId = obj["frameId"]?.jsonPrimitive?.content ?: if (isMainFrameFromWebView == true) "main" else "unknown"
            val isMainFrame = isMainFrameFromWebView
                ?: (obj["mainFrame"]?.jsonPrimitive?.content == "true")
            if (replyProxy != null) {
                frameReplies[frameId] = replyProxy
                while (frameReplies.size > MAX_FRAME_REPLIES) {
                    val oldestFrame = frameReplies.keys.firstOrNull() ?: break
                    frameReplies.remove(oldestFrame)
                    frameStates.remove(oldestFrame)
                    if (selectedFrameId == oldestFrame) selectedFrameId = null
                }
            }
            val payload = obj["payload"]?.jsonObject

            when (type) {
                "ready", "hook" -> {
                    listener?.onAgentReady(payload?.get("hooks")?.jsonPrimitive?.intOrNull ?: 0)
                    if ((type == "ready" || type == "hook") && replyProxy != null) {
                        try {
                            replyProxy.postMessage("""{"command":"setCinemaMode","enabled":$cinemaModeEnabled}""")
                            replyProxy.postMessage("""{"command":"setForceAudible","enabled":$forceSiteVolume}""")
                            replyProxy.postMessage(optionsMessage())
                        } catch (_: Exception) { }
                    }
                }
                "missing" -> {
                    frameStates.remove(frameId)
                    frameCinemaAvailable.remove(frameId)
                    if (selectedFrameId == frameId) selectBestFrame()
                    if (frameStates.isEmpty()) {
                        listener?.onAgentMissing(payload?.get("reason")?.jsonPrimitive?.content ?: "unknown")
                    }
                }
                "buffering" -> listener?.onBuffering(payload?.get("stalled")?.jsonPrimitive?.content == "true")
                "blocked" -> listener?.onPlaybackBlocked(
                    payload?.get("reason")?.jsonPrimitive?.content ?: "Playback was blocked by the page"
                )
                "cinema" -> {
                    val enabled = payload?.get("enabled")?.jsonPrimitive?.content == "true"
                    val available = payload?.get("available")?.jsonPrimitive?.content == "true"
                    frameCinemaAvailable[frameId] = available
                    listener?.onCinemaStatus(
                        enabled,
                        frameCinemaAvailable.values.any { it } || frameStates.isNotEmpty(),
                    )
                }
                "cinemaUnavailable" -> {
                    // A main frame without a player must not warn while another
                    // frame already has the room's video hooked.
                    if (frameStates.isEmpty() && frameCinemaAvailable.values.none { it }) {
                        listener?.onCinemaUnavailable(
                            payload?.get("reason")?.jsonPrimitive?.content ?: "player_not_accessible"
                        )
                    }
                }
                "log" -> listener?.onAgentLog(
                    payload?.get("level")?.jsonPrimitive?.content ?: "debug",
                    payload?.get("message")?.jsonPrimitive?.content ?: "",
                )
                "state", "tick", "primary", "play", "pause", "seek", "rate" -> {
                    if (payload != null) {
                        val hooks = payload["hooks"]?.jsonPrimitive?.intOrNull ?: 0
                        val playerState = PlayerState(
                            positionMs = payload["pos"]?.jsonPrimitive?.longOrNull ?: 0L,
                            durationMs = payload["dur"]?.jsonPrimitive?.longOrNull ?: 0L,
                            paused = payload["paused"]?.jsonPrimitive?.content != "false",
                            rate = payload["rate"]?.jsonPrimitive?.content?.toFloatOrNull() ?: 1f,
                            stalled = payload["stalled"]?.jsonPrimitive?.content == "true",
                            hooked = hooks > 0,
                            hookCount = hooks,
                            ended = payload["ended"]?.jsonPrimitive?.content == "true",
                            qualityOptions = (payload["heights"] as? JsonArray)?.mapNotNull {
                                it.jsonPrimitive.intOrNull?.takeIf { h -> h in 1..8640 }
                            }?.distinct()?.sorted()?.take(20).orEmpty(),
                            quality = payload["quality"]?.jsonPrimitive?.intOrNull?.takeIf { it in 1..8640 },
                            bufferedMs = payload["bufferMs"]?.jsonPrimitive?.longOrNull?.coerceIn(0L, 600_000L),
                            ambientRgb = if (glow) payload["rgb"]?.jsonPrimitive?.intOrNull?.takeIf { it in 0..0xffffff } else null,
                            title = webView.title?.trim()?.take(100)?.takeUnless { it.startsWith("http") },
                        )
                        if (playerState.hooked) {
                            frameStates[frameId] = FrameState(
                                state = playerState,
                                pictureAspect = payload["pictureAspect"]?.jsonPrimitive?.doubleOrNull
                                    ?.takeIf { it in 0.2..5.0 }?.toFloat() ?: 0f,
                                score = payload["score"]?.jsonPrimitive?.doubleOrNull ?: fallbackScore(playerState),
                                isMainFrame = isMainFrame,
                                reportedAtMs = System.currentTimeMillis(),
                            )
                            selectBestFrame()
                        } else {
                            frameStates.remove(frameId)
                            if (selectedFrameId == frameId) selectBestFrame()
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Malformed or page-crafted bridge input is ignored.
        }
    }

    private fun selectBestFrame() {
        val now = System.currentTimeMillis()
        val best = frameStates.entries
            .filter { now - it.value.reportedAtMs <= FRAME_STATE_MAX_AGE_MS }
            .maxWithOrNull(
                compareBy<Map.Entry<String, FrameState>> { it.value.score }
                    .thenBy { if (it.value.isMainFrame) 1 else 0 }
                    .thenBy { it.value.state.positionMs },
            )
        if (best == null) {
            selectedFrameId = null
            updatePictureAspect(0f)
            listener?.onPlayerState(PlayerState())
            return
        }
        selectedFrameId = best.key
        updatePictureAspect(if (best.value.isMainFrame) best.value.pictureAspect else 0f)
        listener?.onPlayerState(best.value.state)
    }

    private fun fallbackScore(state: PlayerState): Double =
        (if (!state.paused) 20.0 else 0.0) + minOf(state.durationMs / 60_000.0, 120.0)

    fun destroy() {
        if (destroyed) return
        destroyed = true
        onRendererLost = null
        onVisited = null
        clearSiteFullscreen(informHost = false)
        onWebFullscreenChanged = null
        listener = null
        frameReplies.clear()
        frameStates.clear()
        frameCinemaAvailable.clear()
        try { documentStartScript?.remove() } catch (_: Exception) { }
        documentStartScript = null
        removeView(webView)
        webView.stopLoading()
        if (frameMessagingEnabled && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            try { WebViewCompat.removeWebMessageListener(webView, "CinesyncFrameBridge") } catch (_: Exception) { }
        }
        webView.removeJavascriptInterface("CinesyncBridge")
        webView.destroy()
    }

    private inner class Bridge {
        private val source = webView
        @android.webkit.JavascriptInterface
        fun onAgentEvent(raw: String) {
            if (raw.length > MAX_BRIDGE_MESSAGE_CHARS) return
            post { if (!destroyed && source === webView) handleAgentMessage(raw, null, null) }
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

    internal fun normalizeUrl(input: String): String? {
        val trimmed = input.trim().take(4_096)
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
        val candidate = if ("://" in trimmed) trimmed else "https://$trimmed"
        return try {
            val uri = Uri.parse(candidate).normalizeScheme()
            if (uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()) uri.toString() else null
        } catch (_: Exception) { null }
    }

    private companion object {
        const val MAX_BRIDGE_MESSAGE_CHARS = 8_192
        const val FRAME_STATE_MAX_AGE_MS = 15_000L
        const val MAX_FRAME_REPLIES = 64
    }
}
