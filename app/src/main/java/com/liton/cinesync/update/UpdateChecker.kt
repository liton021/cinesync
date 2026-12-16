package com.liton.cinesync.update

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.liton.cinesync.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app updates from the project's public GitHub releases. The release page
 * redirect is used instead of the GitHub API, so checking for updates is not
 * subject to the unauthenticated API rate limit and never asks for a token.
 */
object UpdateChecker {

    private const val TAG = "CineSyncUpdate"
    private const val REPO = "liton021/cinesync"
    private const val RELEASES = "https://github.com/$REPO/releases"
    private const val LATEST = "$RELEASES/latest"
    private const val USER_AGENT = "CineSync-Android"
    private val SUPPORTED_ABIS = setOf("arm64-v8a", "armeabi-v7a", "x86_64")

    data class Update(
        val version: String,
        val notes: String,
        val assetName: String,
        val assetUrl: String,
        val assetSize: Long,
    )

    /** Null result means "already up to date". */
    suspend fun check(): Result<Update?> = withContext(Dispatchers.IO) {
        val version = try {
            latestVersion()
        } catch (e: Exception) {
            return@withContext Result.failure(IllegalStateException("Could not reach GitHub: ${e.message}"))
        } ?: return@withContext Result.failure(
            IllegalStateException("Could not find the latest public GitHub release")
        )
        if (!isNewer(version, BuildConfig.VERSION_NAME)) return@withContext Result.success(null)
        val asset = pickAsset()
            ?: return@withContext Result.failure(IllegalStateException("This release has no APK for this phone"))
        Result.success(
            Update(
                version = version,
                notes = "",
                assetName = asset,
                assetUrl = "$RELEASES/download/v$version/$asset",
                assetSize = 0L,
            )
        )
    }

    /** Downloads the APK for this phone into the cache and returns the file. */
    suspend fun download(
        context: Context,
        update: Update,
        onProgress: (Float) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, "cinesync-${update.version}.apk")

        try {
            val location = redirectTarget(update.assetUrl)
                ?: return@withContext Result.failure(IllegalStateException("Download link was refused"))
            val connection = (URL(location).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("user-agent", USER_AGENT)
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            try {
                if (connection.responseCode != 200) {
                    return@withContext Result.failure(
                        IllegalStateException("Download failed (${connection.responseCode})")
                    )
                }
                val total = if (update.assetSize > 0) update.assetSize else connection.contentLengthLong
                var copied = 0L
                connection.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var read = input.read(buffer)
                        while (read != -1) {
                            output.write(buffer, 0, read)
                            copied += read
                            if (total > 0) onProgress((copied.toFloat() / total).coerceIn(0f, 1f))
                            read = input.read(buffer)
                        }
                    }
                }
                Result.success(target)
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            Log.w(TAG, "download failed: ${e.message}")
            Result.failure(IllegalStateException("Download failed: ${e.message}"))
        }
    }

    /** Hands the APK to the system installer; Android asks the user to confirm. */
    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun pickAsset(): String? {
        for (abi in Build.SUPPORTED_ABIS) {
            if (abi in SUPPORTED_ABIS) return "cinesync-$abi.apk"
        }
        return null
    }

    private fun isNewer(candidate: String, current: String): Boolean {
        val a = candidate.split('.').map { it.toIntOrNull() ?: 0 }
        val b = current.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        for (index in 0 until maxOf(a.size, b.size)) {
            val left = a.getOrElse(index) { 0 }
            val right = b.getOrElse(index) { 0 }
            if (left != right) return left > right
        }
        return false
    }

    private fun latestVersion(): String? {
        val connection = (URL(LATEST).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("accept", "text/html")
            setRequestProperty("user-agent", USER_AGENT)
            instanceFollowRedirects = false
            connectTimeout = 10_000
            readTimeout = 15_000
        }
        return try {
            when (val code = connection.responseCode) {
                in 300..399 -> {
                    val location = connection.getHeaderField("location").orEmpty()
                    val tag = location.substringAfterLast("/releases/tag/", "")
                        .substringBefore('?').substringBefore('#').trim()
                    tag.removePrefix("v").takeIf { Regex("[0-9]+(\\.[0-9]+)*").matches(it) }
                }
                else -> {
                    Log.w(TAG, "latest release page answered $code")
                    null
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    /**
     * GitHub answers an asset request with a redirect to a short-lived signed
     * URL; that URL is fetched without extra headers.
     */
    private fun redirectTarget(url: String): String? {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("accept", "application/octet-stream")
            setRequestProperty("user-agent", USER_AGENT)
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 15_000
        }
        return try {
            when (val code = connection.responseCode) {
                in 300..399 -> connection.getHeaderField("location") ?: url
                200 -> url
                else -> {
                    Log.w(TAG, "asset request answered $code")
                    null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "asset request failed: ${e.message}")
            null
        } finally {
            connection.disconnect()
        }
    }
}
