package com.liton.cinesync.update

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import com.liton.cinesync.BuildConfig
import com.liton.cinesync.sync.signaling.FirebaseConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app updates from the project's GitHub releases.
 *
 * The repository is private, so a read-only GitHub token is required. It lives in
 * `assets/firebase-config.json` under `githubToken` and is used only for release
 * lookups and asset downloads. Without a token the UI says so instead of failing
 * silently.
 */
object UpdateChecker {

    private const val TAG = "CineSyncUpdate"
    private const val REPO = "liton021/cinesync"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val USER_AGENT = "CineSync-Android"

    private val json = Json { ignoreUnknownKeys = true }

    data class Update(
        val version: String,
        val notes: String,
        val assetName: String,
        val assetUrl: String,
        val assetSize: Long,
    )

    @Serializable
    private data class ReleaseDto(
        @SerialName("tag_name") val tagName: String = "",
        @SerialName("body") val body: String? = null,
        @SerialName("assets") val assets: List<AssetDto> = emptyList(),
    )

    @Serializable
    private data class AssetDto(
        @SerialName("name") val name: String = "",
        @SerialName("size") val size: Long = 0,
        @SerialName("browser_download_url") val browserUrl: String = "",
    )

    /** Null result means "already up to date". */
    suspend fun check(context: Context): Result<Update?> = withContext(Dispatchers.IO) {
        val token = FirebaseConfig.load(context)?.githubToken
        if (token.isNullOrBlank()) {
            return@withContext Result.failure(
                IllegalStateException("No GitHub token configured, so updates can't be checked automatically.")
            )
        }
        val response = try {
            request(API, token)
        } catch (e: Exception) {
            return@withContext Result.failure(IllegalStateException("Could not reach GitHub: ${e.message}"))
        }
        if (response.code != 200) {
            return@withContext Result.failure(
                IllegalStateException("GitHub answered ${response.code}. Check that the token can read the repository.")
            )
        }
        val release = try {
            json.decodeFromString(ReleaseDto.serializer(), response.body)
        } catch (e: Exception) {
            return@withContext Result.failure(IllegalStateException("Unreadable release data"))
        }
        val version = release.tagName.removePrefix("v").trim()
        if (version.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Release has no version tag"))
        }
        if (!isNewer(version, BuildConfig.VERSION_NAME)) {
            return@withContext Result.success(null)
        }
        val asset = pickAsset(release.assets)
            ?: return@withContext Result.failure(IllegalStateException("Release has no APK for this phone"))
        Result.success(
            Update(
                version = version,
                notes = release.body.orEmpty().take(1_500),
                assetName = asset.name,
                assetUrl = asset.browserUrl,
                assetSize = asset.size,
            )
        )
    }

    /** Downloads the APK for this phone into the cache and returns the file. */
    suspend fun download(
        context: Context,
        update: Update,
        onProgress: (Float) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val token = FirebaseConfig.load(context)?.githubToken
            ?: return@withContext Result.failure(IllegalStateException("No GitHub token configured"))
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, "cinesync-${update.version}.apk")

        try {
            val location = redirectTarget(update.assetUrl, token)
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

    private fun pickAsset(assets: List<AssetDto>): AssetDto? {
        val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        val preferred = when {
            abi.contains("arm64") -> "arm64-v8a"
            abi.contains("armeabi") -> "armeabi-v7a"
            abi.contains("x86_64") -> "x86_64"
            else -> "universal"
        }
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        return apks.firstOrNull { it.name.contains(preferred, ignoreCase = true) }
            ?: apks.firstOrNull { it.name.contains("universal", ignoreCase = true) }
            ?: apks.firstOrNull()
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

    private data class Response(val code: Int, val body: String)

    private fun request(url: String, token: String): Response {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("accept", "application/vnd.github+json")
            setRequestProperty("authorization", "Bearer $token")
            setRequestProperty("user-agent", USER_AGENT)
            connectTimeout = 10_000
            readTimeout = 15_000
        }
        return try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            Response(code, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally {
            connection.disconnect()
        }
    }

    /**
     * GitHub answers an asset request with a redirect to a short-lived signed
     * URL; that URL must be fetched without the Authorization header.
     */
    private fun redirectTarget(url: String, token: String): String? {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("accept", "application/octet-stream")
            setRequestProperty("authorization", "Bearer $token")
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