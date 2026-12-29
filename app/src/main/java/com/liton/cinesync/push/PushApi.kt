package com.liton.cinesync.push

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.liton.cinesync.sync.signaling.FirebaseBackend
import com.liton.cinesync.sync.signaling.awaitResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal class PushApi(
    private val context: Context,
    private val idToken: (suspend () -> String)? = null,
) {
    /** Only public endpoint metadata ships in the APK. Firebase signs each caller. */
    suspend fun post(path: String, body: JSONObject): Int = withContext(Dispatchers.IO) {
        val token = idToken?.invoke() ?: run {
            val db = FirebaseBackend.database(context)
            FirebaseAuth.getInstance(db.app).currentUser?.getIdToken(false)?.awaitResult()?.token
                ?: error("Push authentication unavailable")
        }
        val connection = URL("https://cinesync-push.onelitonbd.workers.dev/v1/$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 12_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            // Do not log/store response bodies, authorization or device tokens.
            connection.responseCode
        } finally { connection.disconnect() }
    }

    companion object {
        fun room(code: String) = JSONObject().put("room", code).put("channel", PushState.channel)
    }
}
