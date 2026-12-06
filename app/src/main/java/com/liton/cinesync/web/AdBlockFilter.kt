package com.liton.cinesync.web

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * Host matcher for the bundled built-in blocklist (assets/adblock-hosts.txt).
 *
 * The list is loaded once per process, off the main thread, and kept in memory.
 * Matching is suffix based, so a listed domain also covers its subdomains.
 */
internal object AdBlockFilter {

    /** Cache slot used inside [hosts]; keeps the map type simple. */
    private const val KEY = "hosts"

    private val hosts = ConcurrentHashMap<String, List<String>>()

    private fun load(context: Context): List<String> {
        hosts[KEY]?.let { return it }
        return synchronized(this) {
            hosts[KEY] ?: run {
                val loaded = readList(context)
                hosts[KEY] = loaded
                loaded
            }
        }
    }

    private fun readList(context: Context): List<String> {
        val text = try {
            context.assets.open("adblock-hosts.txt").bufferedReader().use { reader -> reader.readText() }
        } catch (e: Exception) {
            return emptyList()
        }
        return text.lineSequence()
            .map { line -> line.substringBefore('#').trim().lowercase() }
            .filter { line -> line.isNotEmpty() }
            .toList()
    }

    /**
     * True when [host] is the blocked domain itself or a subdomain of one.
     * Called from WebView's background thread, never from the UI thread.
     */
    fun isBlocked(context: Context, host: String?): Boolean {
        val candidate = host?.trim()?.lowercase()?.removeSuffix(".").orEmpty()
        if (candidate.isEmpty()) return false
        for (domain in load(context)) {
            if (candidate == domain || candidate.endsWith(".$domain")) return true
        }
        return false
    }
}