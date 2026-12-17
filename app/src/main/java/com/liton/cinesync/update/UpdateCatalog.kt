package com.liton.cinesync.update

import kotlinx.serialization.json.*
import java.io.File
import java.security.MessageDigest

enum class UpdateChannel(val label: String, val packageName: String, val assetPrefix: String) {
    STABLE("Stable", "com.liton.cinesync", "cinesync"),
    PREVIEW("Preview", "com.liton.cinesync.preview", "cinesync-preview"),
}

data class AppUpdate(val version: String, val notes: String, val assetName: String, val assetUrl: String,
    val assetSize: Long, val checksum: String?, val checksumUrl: String?, val channel: UpdateChannel)

/** Kept separate from Android so channel, version and asset selection can be exercised in unit tests. */
object UpdateCatalog {
    private val versionPattern = Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:-preview(?:\\.[0-9]+)?)?")
    fun compareVersions(left: String, right: String): Int {
        fun parts(value: String) = value.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(left); val b = parts(right)
        for (i in 0 until maxOf(a.size, b.size)) {
            val result = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (result != 0) return result
        }
        val ap = left.contains("-preview"); val bp = right.contains("-preview")
        if (ap != bp) return if (ap) -1 else 1
        return if (ap) (left.substringAfter("-preview.", "0").toIntOrNull() ?: 0)
            .compareTo(right.substringAfter("-preview.", "0").toIntOrNull() ?: 0) else 0
    }

    fun select(body: String, channel: UpdateChannel, abi: String, currentVersion: String, currentPackage: String): AppUpdate? {
        val releases = Json.parseToJsonElement(body).jsonArray
        val candidates = releases.mapNotNull { element ->
            val release = element.jsonObject
            if (release["draft"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null
            val preview = release["prerelease"]?.jsonPrimitive?.booleanOrNull == true
            if (preview != (channel == UpdateChannel.PREVIEW)) return@mapNotNull null
            val version = release["tag_name"]?.jsonPrimitive?.content?.removePrefix("v") ?: return@mapNotNull null
            if (!versionPattern.matches(version) || version.contains("-preview") != preview) return@mapNotNull null
            val filename = "${channel.assetPrefix}-$abi.apk"
            val assets = release["assets"]?.jsonArray.orEmpty().map { it.jsonObject }
            val asset = assets.firstOrNull { it["name"]?.jsonPrimitive?.content == filename } ?: return@mapNotNull null
            val url = asset["browser_download_url"]?.jsonPrimitive?.content ?: return@mapNotNull null
            if (!url.startsWith("https://github.com/liton021/cinesync/releases/download/")) return@mapNotNull null
            val sum = assets.firstOrNull { it["name"]?.jsonPrimitive?.content == "SHA256SUMS.txt" }
            val notes = release["body"]?.jsonPrimitive?.content.orEmpty().take(12_000)
                .lineSequence().map { it.replace(Regex("^#{1,6}\\s+"), "").replace("**", "").replace("`", "") }.joinToString("\n")
            AppUpdate(version, notes, filename, url,
                asset["size"]?.jsonPrimitive?.longOrNull ?: 0L,
                asset["digest"]?.jsonPrimitive?.content?.removePrefix("sha256:")?.takeIf { it.matches(Regex("[0-9a-fA-F]{64}")) },
                sum?.get("browser_download_url")?.jsonPrimitive?.content, channel)
        }
        val latest = candidates.maxWithOrNull { a, b -> compareVersions(a.version, b.version) } ?: return null
        return latest.takeIf { currentPackage != channel.packageName || compareVersions(it.version, currentVersion) > 0 }
    }

    fun verifyChecksum(file: File, expected: String) {
        require(expected.matches(Regex("[0-9a-fA-F]{64}"))) { "The release has no valid checksum" }
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            var count = input.read(buffer)
            while (count >= 0) { hash.update(buffer, 0, count); count = input.read(buffer) }
        }
        val actual = hash.digest().joinToString("") { "%02x".format(it) }
        require(actual.equals(expected, ignoreCase = true)) { "Download verification failed. Retry the download." }
    }
}
