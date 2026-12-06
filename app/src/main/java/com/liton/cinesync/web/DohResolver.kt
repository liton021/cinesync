package com.liton.cinesync.web

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Minimal DNS-over-HTTPS resolver backed by AdGuard DNS.
 *
 * Only A records are requested: that is all the loopback proxy in
 * [LocalDoHProxy] needs in order to open a socket. Answers are cached for a few
 * minutes so a page load does not turn into one HTTPS query per subresource.
 *
 * If the DoH endpoint cannot be reached, the system resolver is used as a
 * fallback so browsing keeps working — that fallback is the only case where a
 * lookup leaves the device in the clear.
 */
internal object DohResolver {

    const val PROVIDER_NAME = "AdGuard DNS"
    const val ENDPOINT = "https://dns.adguard-dns.com/dns-query"
    const val FAMILY_ENDPOINT = "https://family.adguard-dns.com/dns-query"

    private const val TTL_MS = 5 * 60 * 1000L
    private const val NEGATIVE_TTL_MS = 60 * 1000L
    private const val TIMEOUT_MS = 4_000

    private class Entry(val addresses: List<String>, val expiresAt: Long)

    private val cache = ConcurrentHashMap<String, Entry>()

    private val dataField = Regex("\"data\"\\s*:\\s*\"([0-9A-Fa-f:.]+)\"")
    private val ipv4Shape = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    /**
     * Resolved IP literals for [host], or null when the name should be treated
     * as blocked (AdGuard answered with no usable address).
     */
    fun resolve(host: String): List<String>? {
        val key = host.trim().lowercase().removeSuffix(".")
        if (key.isEmpty()) return null

        val now = System.currentTimeMillis()
        cache[key]?.let { entry ->
            if (entry.expiresAt > now) {
                return if (entry.addresses.isEmpty()) null else entry.addresses
            }
        }

        val addresses = try {
            query(key).ifEmpty { systemFallback(key) }
        } catch (e: Exception) {
            systemFallback(key)
        }

        cache[key] = Entry(
            addresses = addresses,
            expiresAt = now + if (addresses.isEmpty()) NEGATIVE_TTL_MS else TTL_MS,
        )
        return if (addresses.isEmpty()) null else addresses
    }

    private fun query(host: String): List<String> {
        val url = URL("$ENDPOINT?name=${URLEncoder.encode(host, "UTF-8")}&type=A")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("accept", "application/dns-json")
            setRequestProperty("user-agent", "Cinesync")
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            useCaches = false
        }
        try {
            connection.connect()
            if (connection.responseCode !in 200..299) return emptyList()
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            return dataField.findAll(body)
                .map { match -> match.groupValues[1] }
                .filter { candidate -> ipv4Shape.matches(candidate) && isRealIpv4(candidate) }
                .distinct()
                .toList()
        } finally {
            connection.disconnect()
        }
    }

    private fun isRealIpv4(candidate: String): Boolean =
        candidate.split('.').all { part -> (part.toIntOrNull() ?: -1) in 0..255 }

    private fun systemFallback(host: String): List<String> = try {
        InetAddress.getAllByName(host).map { address -> address.hostAddress }.distinct()
    } catch (e: Exception) {
        emptyList()
    }
}