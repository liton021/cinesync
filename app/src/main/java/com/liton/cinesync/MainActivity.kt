package com.liton.cinesync

import android.os.Bundle
import android.os.Build
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.util.Rational
import android.Manifest
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import com.liton.cinesync.ui.CinesyncApp
import com.liton.cinesync.ui.theme.CinesyncTheme
import com.liton.cinesync.ui.theme.Ink
import com.liton.cinesync.sync.sharedVideoLink
import com.liton.cinesync.push.PushNotifications
import com.liton.cinesync.push.PushState
import com.liton.cinesync.push.PushWork

class MainActivity : ComponentActivity() {
    var roomPip by mutableStateOf(false)
        private set
    var openRoomRequest by mutableStateOf(0)
        private set
    var sharedLink by mutableStateOf<String?>(null)
        private set
    var reminderRoom by mutableStateOf<String?>(null)
        private set
    var pushRoom by mutableStateOf<String?>(null)
        private set

    private fun readIncoming(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_SEND -> if (intent.type == "text/plain") {
                sharedLink = sharedVideoLink(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty())
                if (sharedLink == null) android.widget.Toast.makeText(this, R.string.share_link_hint, android.widget.Toast.LENGTH_SHORT).show()
            }
            MovieReminder.OPEN -> reminderRoom = intent.getStringExtra("room")?.takeIf { it.matches(Regex("[A-Z0-9]{4,8}")) }
            PushNotifications.OPEN -> pushRoom = intent.getStringExtra("room")?.takeIf { PushState.knownRoom(this, it) }
        }
    }

    fun consumeLink() { sharedLink = null }
    fun consumeReminder() { reminderRoom = null }
    fun consumePush() { pushRoom = null }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("sharedLink", sharedLink)
        outState.putString("reminderRoom", reminderRoom)
        outState.putString("pushRoom", pushRoom)
    }
    var pipSourceBounds: Rect? = null
    private var pipEligible = false
    private var pipPaused = true
    private var roomPipParams: PictureInPictureParams? = null
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { PushWork.refresh(this) }
    val pipSupported: Boolean get() = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) readIncoming(intent) else {
            sharedLink = savedInstanceState.getString("sharedLink")
            reminderRoom = savedInstanceState.getString("reminderRoom")
            pushRoom = savedInstanceState.getString("pushRoom")
        }
        WindowCompat.setDecorFitsSystemWindows(window, true)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = false
        setContent {
            CinesyncTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
                    CinesyncApp()
                }
            }
        }
    }

    fun requestRoomNotifications(explicit: Boolean = false) {
        if (Build.VERSION.SDK_INT < 33 || RoomService.notificationsAllowed(this)) return
        val prefs = getSharedPreferences("notification-permission", MODE_PRIVATE)
        if (!explicit && prefs.getBoolean("asked", false)) return
        prefs.edit().putBoolean("asked", true).apply()
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun configureRoomPip(eligible: Boolean, paused: Boolean) {
        pipEligible = eligible && pipSupported
        pipPaused = paused
        if (!pipSupported) return
        val toggle = PendingIntent.getBroadcast(this, 30,
            Intent(this, RoomPlaybackReceiver::class.java).setAction(RoomPlaybackReceiver.ACTION_TOGGLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val label = if (paused) "Play" else "Pause"
        val action = RemoteAction(Icon.createWithResource(this,
            if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause), label, label, toggle)
        val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).setActions(listOf(action))
        pipSourceBounds?.takeUnless { it.isEmpty }?.let { builder.setSourceRectHint(it) }
        if (Build.VERSION.SDK_INT >= 31) builder.setAutoEnterEnabled(pipEligible && !paused).setSeamlessResizeEnabled(true)
        roomPipParams = builder.build()
        runCatching { setPictureInPictureParams(roomPipParams!!) }
    }

    fun enterRoomPip() {
        if (!pipEligible) return
        runCatching { enterPictureInPictureMode(roomPipParams ?: PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()) }
            .onSuccess { entered -> if (!entered) RoomSession.current?.engine?.showMessage("Allow Picture-in-Picture in Android's app settings.") }
            .onFailure { RoomSession.current?.engine?.showMessage("Picture-in-Picture is unavailable. Check Android's app settings.") }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && pipEligible && !pipPaused) enterRoomPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        roomPip = isInPictureInPictureMode
    }

    override fun onResume() { super.onResume(); RoomSession.current?.setVisible(true); PushWork.refresh(this) }
    override fun onPause() { RoomSession.current?.setVisible(false); super.onPause() }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Incoming shares/reminders are one-shot requests; never replace the
        // task's base intent with a link that might reopen on recreation.
        if (intent.action == "com.liton.cinesync.OPEN_ROOM") setIntent(intent)
        readIncoming(intent)
        if (intent.action == "com.liton.cinesync.OPEN_ROOM") openRoomRequest++
    }
}
