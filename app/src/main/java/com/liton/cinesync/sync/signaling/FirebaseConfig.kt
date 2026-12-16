package com.liton.cinesync.sync.signaling

import android.content.Context
import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the Firebase connection details from `assets/firebase-config.json`.
 *
 * Expected shape (see firebase-config.example.json):
 * ```json
 * { "projectId": "flowmindbd",
 *   "databaseUrl": "https://your-project-default-rtdb.region.firebasedatabase.app" }
 * ```
 *
 * `databaseUrl` may be left blank: [databaseUrl] then probes the usual Realtime
 * Database hostnames for the project and keeps the first that exists. That way
 * the app works once the database is created in the console, without anyone
 * hand-copying a URL into the APK.
 *
 * The file is an asset, not a Gradle field, so CI stays green with no config and
 * a new config only needs a rebuild — no code change.
 */
internal object FirebaseConfig {

    private const val TAG = "CineSyncFirebase"
    private const val FILE = "firebase-config.json"

    data class Config(
        val projectId: String?,
        val databaseUrl: String?,
        val apiKey: String?,
        val githubToken: String?,
        val applicationId: String? = null,
        val anonymousAuth: Boolean = false,
    )

    private var cached: Config? = null

    @Volatile
    private var resolvedDatabaseUrl: String? = null

    fun load(context: Context): Config? {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: run {
                val config = try {
                    val text = context.assets.open(FILE).bufferedReader().use { reader -> reader.readText() }
                    val root = Json.parseToJsonElement(text).jsonObject
                    val apiKey = root["apiKey"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
                    val databaseUrl = root["databaseUrl"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
                    val projectId = root["projectId"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
                    if (databaseUrl != null || projectId != null) {
                        Config(
                            projectId = projectId,
                            databaseUrl = databaseUrl,
                            apiKey = apiKey,
                            githubToken = root["githubToken"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() },
                            applicationId = root["applicationId"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() },
                            anonymousAuth = root["anonymousAuth"]?.jsonPrimitive?.content == "true",
                        )
                    } else {
                        null
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "no usable firebase-config.json: ${e.message}")
                    null
                }
                cached = config
                config
            }
        }
    }

    fun isConfigured(context: Context): Boolean = load(context) != null

    /**
     * The Realtime Database base URL: the configured one, or the first candidate
     * that answers for the project. Blocking network call — never call on the
     * main thread.
     */
    fun databaseUrl(context: Context): String? {
        resolvedDatabaseUrl?.let { return it }
        val config = load(context) ?: return null
        config.databaseUrl?.let { explicit ->
            resolvedDatabaseUrl = explicit.trimEnd('/')
            return resolvedDatabaseUrl
        }
        val project = config.projectId ?: return null
        val candidates = listOf(
            "https://$project-default-rtdb.firebaseio.com",
            "https://$project-default-rtdb.asia-southeast1.firebasedatabase.app",
            "https://$project-default-rtdb.us-central1.firebasedatabase.app",
            "https://$project-default-rtdb.europe-west1.firebasedatabase.app",
        )
        for (candidate in candidates) {
            if (exists(candidate)) {
                resolvedDatabaseUrl = candidate
                Log.i(TAG, "using Realtime Database at $candidate")
                return candidate
            }
        }
        Log.w(TAG, "no Realtime Database found for project $project")
        return null
    }

    /** A 404 means the instance does not exist; 401/403 means it does but is locked. */
    private fun exists(base: String): Boolean {
        val connection = try {
            (URL("$base/.json?shallow=true").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 4_000
                useCaches = false
            }
        } catch (e: Exception) {
            return false
        }
        return try {
            connection.responseCode != HttpURLConnection.HTTP_NOT_FOUND
        } catch (e: Exception) {
            false
        } finally {
            connection.disconnect()
        }
    }
}
