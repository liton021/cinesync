package com.liton.cinesync.sync.signaling

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.Query
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Initializes one SDK connection from the existing asset; no Gradle services plugin is needed. */
internal object FirebaseBackend {
    private var instance: FirebaseDatabase? = null

    suspend fun database(context: Context): FirebaseDatabase = withContext(Dispatchers.IO) {
        val config = FirebaseConfig.load(context) ?: error("No relay configured")
        val url = FirebaseConfig.databaseUrl(context) ?: error("No database configured")
        val database = synchronized(this@FirebaseBackend) {
            instance ?: run {
                val options = FirebaseOptions.Builder()
                    .setApplicationId(config.applicationId ?: "cinesync-database")
                    .setDatabaseUrl(url)
                    .setProjectId(config.projectId)
                    .apply { config.apiKey?.let { setApiKey(it) } }
                    .build()
                val app = FirebaseApp.getApps(context).firstOrNull { it.name == "cinesync-relay" }
                    ?: FirebaseApp.initializeApp(context.applicationContext, options, "cinesync-relay")
                FirebaseDatabase.getInstance(app, url).also {
                    // Durable chat is owned by RoomCache. Playback controls must not be
                    // persisted and replayed into another session after a process restart.
                    it.setPersistenceEnabled(false)
                    instance = it
                }
            }
        }
        if (config.anonymousAuth) {
            require(!config.apiKey.isNullOrBlank() && !config.applicationId.isNullOrBlank()) {
                "Firebase Auth needs apiKey and applicationId in firebase-config.json"
            }
            val auth = FirebaseAuth.getInstance(database.app)
            if (auth.currentUser == null) {
                try {
                    auth.signInAnonymously().awaitResult()
                } catch (error: Exception) {
                    val detail = error.message.orEmpty()
                    if (detail.contains("ADMIN_ONLY_OPERATION", ignoreCase = true) ||
                        detail.contains("operation is not allowed", ignoreCase = true)) {
                        throw IllegalStateException(
                            "Enable Anonymous Authentication in the Firebase Console.", error,
                        )
                    }
                    throw error
                }
            }
        }
        database
    }
}

internal suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        if (continuation.isActive) {
            if (task.isSuccessful) continuation.resume(task.result)
            else continuation.resumeWithException(task.exception ?: IllegalStateException("Firebase request failed"))
        }
    }
}

/** .info values live in the SDK's local info tree; get() sends a server read instead. */
internal suspend fun Query.awaitValue(
    accept: (DataSnapshot) -> Boolean = { true },
): DataSnapshot = suspendCancellableCoroutine { continuation ->
    val listener = object : ValueEventListener {
        override fun onDataChange(snapshot: DataSnapshot) {
            if (!accept(snapshot)) return
            removeEventListener(this)
            if (continuation.isActive) continuation.resume(snapshot)
        }

        override fun onCancelled(error: DatabaseError) {
            removeEventListener(this)
            if (continuation.isActive) continuation.resumeWithException(error.toException())
        }
    }
    addValueEventListener(listener)
    continuation.invokeOnCancellation { removeEventListener(listener) }
}
