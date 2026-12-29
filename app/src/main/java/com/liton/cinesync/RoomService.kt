package com.liton.cinesync

import android.Manifest
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.liton.cinesync.sync.*
import com.liton.cinesync.push.PushState
import com.liton.cinesync.push.PushNotifications
import kotlinx.coroutines.*
import java.util.UUID

/** Keeps only the current room alive; it never creates a room after process death. */
class RoomService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val session = RoomSession.current
        if (session == null || session.engine.state.value.roomCode == null) { stopSelf(); return START_NOT_STICKY }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(ROOM_CHANNEL, "Active room", NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel(CHAT_CHANNEL, "Room messages", NotificationManager.IMPORTANCE_DEFAULT))
        val notification = roomNotification(session.engine.state.value)
        if (Build.VERSION.SDK_INT >= 29) startForeground(ROOM_NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(ROOM_NOTIFICATION, notification)
        if (!started) {
            started = true
            var lastNotice = session.engine.state.value.chatNotice?.id
            var lastSummary = ""
            scope.launch {
                session.engine.state.collect { state ->
                    if (state.roomCode == null) { stopSelf(); return@collect }
                    val summary = "${state.roomCode}:${state.connectionStatus}:${state.networkAvailable}:${state.partnerPresent}"
                    if (summary != lastSummary) {
                        lastSummary = summary
                        manager.notify(ROOM_NOTIFICATION, roomNotification(state))
                    }
                    val notice = state.chatNotice
                    if (notice != null && notice.id != lastNotice) {
                        lastNotice = notice.id
                        if (!session.appVisible && session.chatNotifications && notificationsAllowed(this@RoomService)) {
                            showChatNotification(this@RoomService, state.roomCode, notice)
                        } else if (session.appVisible) PushState.claim(this@RoomService, state.roomCode, "chat:${notice.id}")
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun roomNotification(state: SyncUiState): Notification = NotificationCompat.Builder(this, ROOM_CHANNEL)
        .setSmallIcon(R.drawable.ic_notification).setContentTitle("CineSync · ${state.roomCode}")
        .setContentText(roomConnectionLabel(state.connectionStatus, state.networkAvailable, state.partnerPresent, state.partnerName))
        .setContentIntent(openRoomIntent(this)).setOngoing(true).setOnlyAlertOnce(true)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setCategory(NotificationCompat.CATEGORY_SERVICE).build()

    override fun onTaskRemoved(rootIntent: Intent?) { RoomSession.current?.leave(); stopSelf() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        private const val ROOM_CHANNEL = "active-room"
        private const val CHAT_CHANNEL = "room-messages"
        private const val ROOM_NOTIFICATION = 200
        private const val CHAT_NOTIFICATION = 201
        internal fun showChatNotification(context: Context, room: String, notice: ChatNotice, claimed: Boolean = false) {
            if (!notificationsAllowed(context) || !claimed && !PushState.claim(context, room, "chat:${notice.id}")) return
            val manager = getManager(context)
            manager.createNotificationChannel(NotificationChannel(CHAT_CHANNEL, "Room messages", NotificationManager.IMPORTANCE_DEFAULT))
            val session = RoomSession.current?.takeIf { it.engine.state.value.roomCode == room }
            val notification = NotificationCompat.Builder(context, CHAT_CHANNEL).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(notice.name).setContentText(notice.text.take(200))
                .setStyle(NotificationCompat.BigTextStyle().bigText(notice.text.take(1000)))
                .setContentIntent(if (session != null) openRoomIntent(context) else PushNotifications.openRoom(context, room))
                .setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            // A live session can reply inline. A cold notification opens the
            // room safely instead of silently starting a WebView/background room.
            if (session != null) {
                val token = UUID.randomUUID().toString()
                session.replyToken = token
                val target = Intent(context, ReplyReceiver::class.java).setAction(token)
                    .putExtra("room", room).putExtra("message", notice.id)
                val flags = PendingIntent.FLAG_CANCEL_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                notification.addAction(NotificationCompat.Action.Builder(R.drawable.ic_notification, context.getString(R.string.reply_message),
                    PendingIntent.getBroadcast(context, 40, target, flags))
                    .addRemoteInput(RemoteInput.Builder("reply").setLabel(context.getString(R.string.message_hint)).build())
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY).build())
            }
            manager.notify(CHAT_NOTIFICATION, notification.build())
        }
        fun notificationsAllowed(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
        fun clearChatNotification(context: Context) { getManager(context).cancel(CHAT_NOTIFICATION) }
        private fun getManager(context: Context) = context.getSystemService(NotificationManager::class.java)
        fun openRoomIntent(context: Context): PendingIntent = PendingIntent.getActivity(context, 20,
            Intent(context, MainActivity::class.java).setAction("com.liton.cinesync.OPEN_ROOM")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}

class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val session = RoomSession.current ?: return
        val s = session.engine.state.value
        if (s.roomCode == null || s.roomCode != intent.getStringExtra("room") || session.replyToken == null ||
            intent.action != session.replyToken || s.chatNotice?.id != intent.getStringExtra("message")) return
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence("reply")?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        session.replyToken = null
        session.engine.sendChat(text)
        RoomService.clearChatNotification(context)
    }
}

class RoomPlaybackReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_TOGGLE) RoomSession.current?.engine?.togglePlayback()
    }
    companion object { const val ACTION_TOGGLE = "com.liton.cinesync.PIP_TOGGLE" }
}
