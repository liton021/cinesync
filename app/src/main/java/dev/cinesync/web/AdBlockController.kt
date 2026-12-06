package dev.cinesync.web

import android.os.Build
import android.util.Log
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import dev.cinesync.data.AdBlockMode
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Wires the selected [AdBlockMode] to the WebViews.
 *
 * DNS-backed modes run a loopback proxy ([LocalDoHProxy]) and point every
 * WebView in the process at it with [ProxyController]. That is process-wide, but
 * Cinesync owns every WebView in the process, so the effect is limited to
 * Cinesync: the phone's system DNS and other apps are never touched.
 *
 * [ProxyController] needs Android 9 (API 29). Below that, DNS modes degrade to
 * the built-in filter and the UI says so.
 */
internal object AdBlockController {

    private const val TAG = "CinesyncProxy"

    private val callbackExecutor: Executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "cinesync-proxy-callback").apply { isDaemon = true }
    }

    @Volatile
    private var proxyPort: Int = -1

    val isSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /** Applies [mode]; safe to call repeatedly with the same value. */
    fun apply(mode: AdBlockMode) {
        if (!mode.usesDoh || !isSupported) {
            clear()
            return
        }
        try {
            val port = LocalDoHProxy.start()
            val config = ProxyConfig.Builder()
                .addProxyRule("http://127.0.0.1:$port")
                .build()
            val applied = ProxyController.getInstance().setProxyOverride(config, callbackExecutor, null)
            if (applied) {
                proxyPort = port
                Log.i(TAG, "WebView traffic routed through DoH proxy on $port")
            } else {
                Log.w(TAG, "WebView refused the proxy override")
            }
        } catch (e: Exception) {
            Log.w(TAG, "could not enable DoH proxy: ${e.message}")
            clear()
        }
    }

    /** Removes the proxy override, if one is installed. */
    fun clear() {
        if (proxyPort < 0) return
        proxyPort = -1
        try {
            ProxyController.getInstance().clearProxyOverride(callbackExecutor, null)
        } catch (e: Exception) {
            Log.w(TAG, "could not clear proxy override: ${e.message}")
        }
    }

    /** Full teardown: drop the override and stop listening. */
    fun shutdown() {
        clear()
        LocalDoHProxy.stop()
    }
}