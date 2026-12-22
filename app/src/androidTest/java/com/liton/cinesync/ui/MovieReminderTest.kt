package com.liton.cinesync.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.liton.cinesync.MovieReminder
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class MovieReminderTest {
    @Test fun reschedulingAndCancellationInvalidateOldAlarmDeliveries() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        val code = "NIGHTA"
        val receiver = MovieReminder()
        fun notifyAt(time: Long) = receiver.onReceive(context, Intent(context, MovieReminder::class.java)
            .setData(Uri.parse("cinesync://movie-night/$code")).putExtra("time", time))
        fun posted() = manager.activeNotifications.filter { it.tag == code }
        val first = System.currentTimeMillis() + 60_000
        val second = first + 60_000
        try {
            MovieReminder.sync(context, code, first)
            MovieReminder.sync(context, code, second)
            notifyAt(first)
            assertTrue(posted().isEmpty())
            MovieReminder.sync(context, code, null)
            notifyAt(second)
            assertTrue(posted().isEmpty())
            MovieReminder.sync(context, code, second)
            receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
            // Deliver the matching alarm directly; actual inexact alarm timing is up to Android.
            notifyAt(second)
            runBlocking { withTimeout(5_000) { while (posted().isEmpty()) delay(50) } }
            val notice = posted().single()
            assertTrue(notice.notification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString().contains(code))
            assertNotNull(notice.notification.contentIntent)
        } finally {
            MovieReminder.sync(context, code, null, force = true)
            manager.cancel(code, 202)
        }
    }
}
