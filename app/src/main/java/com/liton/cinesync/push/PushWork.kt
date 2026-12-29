package com.liton.cinesync.push

import android.content.Context
import androidx.work.*
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.firebase.messaging.FirebaseMessaging
import com.liton.cinesync.RoomService
import com.liton.cinesync.data.SettingsRepository
import com.liton.cinesync.sync.signaling.awaitResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal object PushWork {
    val registrationLock = Mutex()
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    fun refresh(context: Context) {
        val request = OneTimeWorkRequestBuilder<PushRegistrationWorker>().setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        WorkManager.getInstance(context).enqueueUniqueWork("push-registration", ExistingWorkPolicy.REPLACE, request)
    }
    fun periodic(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("push-refresh", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<PushRegistrationWorker>(1, TimeUnit.DAYS).setConstraints(network)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
    }
    suspend fun event(context: Context, room: String, kind: String, key: String) {
        if (!room.matches(Regex("[A-Z0-9]{4,8}")) || !key.matches(Regex("[A-Za-z0-9_-]{1,120}"))) return
        val operation = WorkManager.getInstance(context).enqueueUniqueWork("push:$room:$kind:$key", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<PushEventWorker>().setConstraints(network)
                .setInputData(workDataOf("room" to room, "kind" to kind, "key" to key, "at" to System.currentTimeMillis()))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS).build())
        suspendCancellableCoroutine<Unit> { continuation ->
            operation.result.addListener({
                if (continuation.isActive) {
                    try { operation.result.get(); continuation.resume(Unit) }
                    catch (_: Exception) { continuation.resumeWithException(IllegalStateException("Push outbox could not be saved")) }
                }
            }, Executor { it.run() })
        }
    }
}

/** Refresh token, permission and paired-invite registration after upgrades/reboots and token rotation. */
class PushRegistrationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = PushWork.registrationLock.withLock { synchronizeRegistration() }
    private suspend fun synchronizeRegistration(): Result {
        val app = applicationContext
        val settings = SettingsRepository(app)
        val rooms = (settings.roomHistory.first().map { it.code } + listOfNotNull(settings.pairedRoom.first()?.code)).toSet()
        val paired = settings.pairedRoom.first()?.code
        val enabled = settings.chatNotifications.first()
        PushState.configure(app, enabled, rooms, paired)
        val allowed = enabled && RoomService.notificationsAllowed(app)
        val wanted = rooms.takeIf { allowed }.orEmpty()
        var registered = PushState.registered(app)
        if (wanted.isEmpty() && registered.isEmpty()) {
            PushState.status(app, when {
                !enabled -> "Push notifications are off"
                !RoomService.notificationsAllowed(app) -> "Allow notifications in Android settings"
                else -> "Open a room to enable push notifications"
            })
            return Result.success()
        }
        return try {
            val api = PushApi(app)
            var retry = false
            for (room in registered - wanted) {
                val result = api.post("unregister", PushApi.room(room))
                if (result in 200..299) {
                    registered = registered - room; PushState.registered(app, registered)
                } else retry = true
            }
            if (wanted.isNotEmpty()) {
                if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app) != ConnectionResult.SUCCESS) {
                    PushState.status(app, "Google Play services unavailable; live-room messages still work")
                    return Result.success()
                }
                val messaging = FirebaseMessaging.getInstance()
                messaging.isAutoInitEnabled = true
                val token = messaging.token.awaitResult()
                for (room in wanted) {
                    // Persist intent first: if Android cancels this worker just
                    // after HTTP success, a replacement can still unregister it.
                    PushState.registered(app, registered + room)
                    val result = api.post("register", PushApi.room(room).put("token", token).put("invites", room == paired))
                    when {
                        result in 200..299 -> { registered = registered + room; PushState.registered(app, registered) }
                        result == 403 -> registered = registered - room
                        else -> retry = true
                    }
                }
            }
            PushState.registered(app, registered)
            PushState.status(app, when {
                retry -> "Push setup will retry when you're online"
                !enabled -> "Push notifications are off"
                !allowed -> "Allow notifications in Android settings"
                wanted.isEmpty() -> "Open a room to enable push notifications"
                !registered.containsAll(wanted) -> "Reopen your room to finish push setup"
                else -> "Push ready · recent-room messages and paired invitations"
            })
            if (retry && runAttemptCount < 8) Result.retry() else Result.success()
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) {
            PushState.status(app, "Push setup will retry when you're online")
            if (runAttemptCount < 8) Result.retry() else Result.success()
        }
    }
}

/** Durable sender-side outbox; the Worker takes over FCM retries after HTTP 202. */
class PushEventWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val room = inputData.getString("room") ?: return Result.failure()
        val kind = inputData.getString("kind") ?: return Result.failure()
        val key = inputData.getString("key") ?: return Result.failure()
        val expires = if (kind == "invite") 3_600_000L else 86_400_000L
        if (System.currentTimeMillis() - inputData.getLong("at", 0L) > expires) return Result.success()
        return try {
            val result = PushApi(applicationContext).post("events", PushApi.room(room).put("kind", kind).put("key", key))
            when {
                result in 200..299 -> Result.success()
                result == 403 || result == 422 || result == 400 -> Result.failure()
                runAttemptCount < 10 -> Result.retry()
                else -> Result.failure()
            }
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { if (runAttemptCount < 10) Result.retry() else Result.failure() }
    }
}
