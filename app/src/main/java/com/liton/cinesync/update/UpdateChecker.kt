package com.liton.cinesync.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import com.liton.cinesync.BuildConfig
import kotlinx.coroutines.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object UpdateChecker {
    val currentChannel = if (BuildConfig.APPLICATION_ID.endsWith(".preview")) UpdateChannel.PREVIEW else UpdateChannel.STABLE
    private const val RELEASE_SIGNER = "4661323246a693fcaca0d470e32dbf8a2c874322fcc67c06454eb48486c0f0be"

    suspend fun check(channel: UpdateChannel = currentChannel): Result<AppUpdate?> = withContext(Dispatchers.IO) {
        try {
            val abi = Build.SUPPORTED_ABIS.firstOrNull { it in setOf("arm64-v8a", "armeabi-v7a", "x86_64") }
                ?: error("No APK is available for this phone's processor")
            val body = readText("https://api.github.com/repos/liton021/cinesync/releases?per_page=30")
            Result.success(UpdateCatalog.select(body, channel, abi, BuildConfig.VERSION_NAME, BuildConfig.APPLICATION_ID))
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            Result.failure(IllegalStateException(error.message ?: "Could not check for updates"))
        }
    }

    suspend fun download(context: Context, update: AppUpdate, onProgress: (Float) -> Unit): Result<File> = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(folder, "${update.channel.label.lowercase()}-${update.version}.apk")
        val partial = File(folder, "${target.name}.part")
        try {
            val expected = update.checksum ?: update.checksumUrl?.let { link ->
                readText(link).lineSequence().map { it.trim().split(Regex("\\s+")) }
                    .firstOrNull { it.size == 2 && it[1].removePrefix("*") == update.assetName }?.first()
            } ?: error("This release has no verification checksum")
            fetchFile(update.assetUrl, partial, update.assetSize, onProgress)
            ensureActive()
            UpdateCatalog.verifyChecksum(partial, expected)
            verifyPackage(context, partial, update)
            ensureActive()
            if (target.exists()) target.delete()
            check(partial.renameTo(target)) { "Could not save the verified update" }
            Result.success(target)
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            Result.failure(IllegalStateException(error.message ?: "Download failed. Try again."))
        } finally { partial.delete() }
    }

    /** Cancellation closes the socket immediately, including while a read is blocked. */
    private suspend fun fetchFile(url: String, file: File, expectedSize: Long, progress: (Float) -> Unit): Unit =
        suspendCancellableCoroutine { continuation ->
            val connection = connection(url)
            val worker = CoroutineScope(continuation.context).launch(Dispatchers.IO) {
                try {
                    check(connection.responseCode == 200) { "Download failed (${connection.responseCode})" }
                    val total = expectedSize.takeIf { it > 0 } ?: connection.contentLengthLong
                    var copied = 0L
                    connection.inputStream.use { input -> file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var count = input.read(buffer)
                        while (count >= 0) {
                            ensureActive()
                            output.write(buffer, 0, count); copied += count
                            progress(if (total > 0) (copied.toFloat() / total).coerceIn(0f, 1f) else -1f)
                            count = input.read(buffer)
                        }
                    } }
                    if (expectedSize > 0) check(copied == expectedSize) { "The download is incomplete. Retry." }
                    if (continuation.isActive) continuation.resume(Unit)
                } catch (error: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                } finally { connection.disconnect() }
            }
            continuation.invokeOnCancellation { connection.disconnect(); worker.cancel() }
        }

    @Suppress("DEPRECATION")
    private fun verifyPackage(context: Context, file: File, update: AppUpdate) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = context.packageManager.getPackageArchiveInfo(file.absolutePath, flags) ?: error("The downloaded APK is invalid")
        require(archive.packageName == update.channel.packageName) { "The APK is for a different app" }
        require(archive.versionName == update.version) { "The APK version does not match this release" }
        val signatures = certificates(archive)
        require(RELEASE_SIGNER in signatures) { "The update's signing certificate could not be verified" }
        if (archive.packageName == context.packageName) {
            val installed = context.packageManager.getPackageInfo(context.packageName, flags)
            require(certificates(installed) == signatures) {
                "This Preview uses an older signing key. Remove only CineSync Preview once, then install the new Preview."
            }
            val installedCode = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong()
            val newCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
            require(newCode >= installedCode) { "Android cannot install an older app version over this one" }
        }
    }

    @Suppress("DEPRECATION")
    private fun certificates(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signatures.orEmpty().mapTo(hashSetOf()) { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }

    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun connection(url: String): HttpURLConnection {
        require(url.startsWith("https://")) { "The update link is invalid" }
        return (URL(url).openConnection() as HttpURLConnection).apply {
            setRequestProperty("user-agent", "CineSync-Android")
            connectTimeout = 15_000; readTimeout = 30_000; instanceFollowRedirects = true
        }
    }
    private fun readText(url: String): String {
        val connection = connection(url)
        try {
            check(connection.responseCode == 200) {
                if (connection.responseCode == 403 || connection.responseCode == 429) "GitHub is limiting update checks. Try again later."
                else "Could not reach GitHub (${connection.responseCode}). Try again."
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally { connection.disconnect() }
    }
}
