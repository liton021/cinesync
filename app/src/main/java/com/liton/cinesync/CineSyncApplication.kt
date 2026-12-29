package com.liton.cinesync

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.liton.cinesync.data.SettingsRepository
import com.liton.cinesync.push.PushNotifications
import com.liton.cinesync.push.PushState
import com.liton.cinesync.push.PushWork
import com.liton.cinesync.sync.signaling.FirebaseConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class CineSyncApplication : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    override fun onCreate() {
        super.onCreate()
        val config = FirebaseConfig.load(this) ?: return
        val id = config.applicationId ?: return
        val key = config.apiKey ?: return
        // Messaging requires the DEFAULT app. Room auth remains on the existing
        // cinesync-relay app, so an upgrade never changes the two-phone identity.
        if (FirebaseApp.getApps(this).none { it.name == FirebaseApp.DEFAULT_APP_NAME }) {
            FirebaseApp.initializeApp(this, FirebaseOptions.Builder().setApplicationId(id).setApiKey(key)
                .setProjectId(config.projectId).setGcmSenderId(id.split(':').getOrNull(1).orEmpty()).build())
        }
        PushState.restoreStatus(this)
        PushWork.periodic(this)
        val settings = SettingsRepository(this)
        scope.launch {
            combine(settings.roomHistory, settings.pairedRoom, settings.chatNotifications) { history, pair, enabled ->
                Triple((history.map { it.code } + listOfNotNull(pair?.code)).toSet(), pair?.code, enabled)
            }.distinctUntilChanged().collect { (rooms, pair, enabled) ->
                PushState.configure(this@CineSyncApplication, enabled, rooms, pair)
                if (!enabled) {
                    RoomService.clearChatNotification(this@CineSyncApplication)
                    PushNotifications.clear(this@CineSyncApplication)
                }
                PushWork.refresh(this@CineSyncApplication)
            }
        }
    }
}
