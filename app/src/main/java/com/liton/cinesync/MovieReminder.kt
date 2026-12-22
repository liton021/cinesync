package com.liton.cinesync

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat

/** One synced, inexact alarm per room. No wakeup loop, server sender or exact-alarm permission. */
class MovieReminder : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            prefs.all.forEach { (room, time) -> if (time is Long) sync(context, room, time, force = true) }
            return
        }
        val room = intent.data?.lastPathSegment ?: return
        val time = prefs.getLong(room, 0L)
        if (time <= 0 || time != intent.getLongExtra("time", 0L)) return
        prefs.edit().remove(room).apply()
        if (!RoomService.notificationsAllowed(context) || System.currentTimeMillis() - time > 3_600_000L) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.movie_night), NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(context, MainActivity::class.java).setAction(OPEN).setData(intent.data).putExtra("room", room)
        val tap = PendingIntent.getActivity(context, 52, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(room, 202, NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.night_now)).setContentText(context.getString(R.string.night_notification, room))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(tap).build())
    }

    companion object {
        const val OPEN = "com.liton.cinesync.MOVIE_REMINDER"
        private const val STORE = "movie-night-alarms"
        private const val CHANNEL = "movie-nights"

        fun sync(context: Context, room: String, at: Long?, force: Boolean = false) {
            val prefs = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
            val saved = prefs.getLong(room, 0L)
            if (!force && saved == (at ?: 0L)) return
            val alarm = context.getSystemService(AlarmManager::class.java)
            val trigger = Intent(context, MovieReminder::class.java)
                .setData(Uri.parse("cinesync://movie-night/$room")).putExtra("time", at ?: 0L)
            val pending = PendingIntent.getBroadcast(context, 51, trigger,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            if (at == null || at <= System.currentTimeMillis()) {
                alarm.cancel(pending)
                prefs.edit().remove(room).apply()
            } else {
                prefs.edit().putLong(room, at).apply()
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            }
        }
    }
}
