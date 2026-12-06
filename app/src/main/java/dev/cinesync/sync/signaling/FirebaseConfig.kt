package dev.cinesync.sync.signaling

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Reads the Firebase Realtime Database connection details from
 * `assets/firebase-config.json`.
 *
 * The file is deliberately an asset, not a Gradle field: the same code path
 * serves debug and release builds, CI stays green when the file is absent, and
 * adding it later needs no code change — only a rebuild. When it is missing the
 * app keeps the honest single-device behaviour and the UI says so.
 *
 * Expected shape (see firebase-config.example.json):
 * ```json
 * { "databaseUrl": "https://your-project-default-rtdb.firebaseio.com",
 *   "apiKey": "AIza..." }
 * ```
 */
internal object FirebaseConfig {

    private const val FILE = "firebase-config.json"

    data class Config(val databaseUrl: String, val apiKey: String?)

    private var cached: Config? = null

    fun load(context: Context): Config? {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: run {
                val config = try {
                    val text = context.assets.open(FILE).bufferedReader().use { reader -> reader.readText() }
                    val root = Json.parseToJsonElement(text).jsonObject
                    val url = root["databaseUrl"]?.jsonPrimitive?.content?.trim().orEmpty()
                    val key = root["apiKey"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
                    if (url.startsWith("https://")) {
                        Config(databaseUrl = url.trimEnd('/'), apiKey = key)
                    } else {
                        null
                    }
                } catch (e: Exception) {
                    null
                }
                cached = config
                config
            }
        }
    }

    fun isConfigured(context: Context): Boolean = load(context) != null
}