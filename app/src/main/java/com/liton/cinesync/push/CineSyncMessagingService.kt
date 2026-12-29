package com.liton.cinesync.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.liton.cinesync.MainActivity
import com.liton.cinesync.R
import com.liton.cinesync.RoomService
import com.liton.cinesync.RoomSession
import com.liton.cinesync.sync.ChatNotice

class CineSyncMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) { PushWork.refresh(applicationContext) }
    override fun onMessageReceived(message: RemoteMessage) { PushNotifications.receive(this, message.data) }
    override fun onDeletedMessages() { PushWork.refresh(applicationContext) }
}

internal object PushNotifications {
    const val OPEN = "com.liton.cinesync.OPEN_PUSH_ROOM"
    const val INVITE_NOTIFICATION = 202

    fun receive(context: Context, data: Map<String, String>) {
        val event = PushEvent.parse(data, PushState.channel, System.currentTimeMillis()) ?: return
        if (!PushState.accepts(context, event) || !RoomService.notificationsAllowed(context)) return
        val session = RoomSession.current
        if (!PushState.claim(context, event.room, event.event)) return
        if (session?.appVisible == true && session.engine.state.value.roomCode == event.room) return
        if (event.kind == "chat") {
            RoomService.showChatNotification(context, event.room,
                ChatNotice(event.event.removePrefix("chat:"), event.name, event.body), claimed = true)
        } else {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel("movie-invitations", "Movie night invitations", NotificationManager.IMPORTANCE_DEFAULT))
            manager.notify(INVITE_NOTIFICATION, NotificationCompat.Builder(context, "movie-invitations")
                .setSmallIcon(R.drawable.ic_notification).setContentTitle("${event.name} · Movie night")
                .setContentText(event.body).setStyle(NotificationCompat.BigTextStyle().bigText(event.body))
                .setContentIntent(openRoom(context, event.room)).setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setCategory(NotificationCompat.CATEGORY_SOCIAL).build())
        }
    }

    fun openRoom(context: Context, room: String): PendingIntent = PendingIntent.getActivity(context, 21,
        Intent(context, MainActivity::class.java).setAction(OPEN)
            .setData(Uri.parse("cinesync-push://room/$room")).putExtra("room", room)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun clear(context: Context) { context.getSystemService(NotificationManager::class.java).cancel(INVITE_NOTIFICATION) }
}
