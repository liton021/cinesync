package dev.cinesync.ui

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cinesync.sync.PlayerState
import dev.cinesync.sync.SyncEngine
import dev.cinesync.sync.signaling.ConnectionStatus
import dev.cinesync.ui.screens.HomeScreen
import dev.cinesync.ui.screens.RoomScreen
import dev.cinesync.web.AgentEventListener
import dev.cinesync.web.PlayerWebView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun CinesyncApp() {
    val context = LocalContext.applicationContext
    val scope = rememberCoroutineScope()

    // Stub transport for room events
    val transport = remember {
        object : dev.cinesync.sync.signaling.RoomTransport {
            private val _status = kotlinx.coroutines.flow.MutableStateFlow(ConnectionStatus.CONNECTED)
            private val _partner = kotlinx.coroutines.flow.MutableStateFlow<dev.cinesync.sync.signaling.PartnerInfo?>(null)
            override val status = _status.asStateFlow()
            override val partner = _partner.asStateFlow()

            override suspend fun openAsHost(code: String): Result<Unit> {
                _status.value = ConnectionStatus.CONNECTED
                return Result.success(Unit)
            }
            override suspend fun joinAsGuest(code: String, hostAddress: String): Result<Unit> {
                _status.value = ConnectionStatus.CONNECTED
                return Result.success(Unit)
            }
            override suspend fun send(message: dev.cinesync.sync.SyncMessage) {}
            override fun events(): kotlinx.coroutines.flow.Flow<dev.cinesync.sync.signaling.RoomEvent> =
                kotlinx.coroutines.flow.emptyFlow()
            override fun close() { _status.value = ConnectionStatus.DISCONNECTED }
        }
    }

    val webView = remember {
        PlayerWebView(context).apply {
            load("https://www.youtube.com/embed/jfKfPfyJRdk") // Default safe test fixture
        }
    }

    val engine = remember {
        SyncEngine(
            player = webView,
            transport = transport,
            scope = scope,
        )
    }

    val uiState by engine.state.collectAsStateWithLifecycle()

    DisposableEffect(webView) {
        webView.setAgentListener(object : AgentEventListener {
            override fun onPlayerState(state: PlayerState) {
                engine.setPlayerState(state)
            }
            override fun onAgentReady(hooks: Int) {}
            override fun onAgentMissing(reason: String) {}
            override fun onBuffering(stalled: Boolean) {}
            override fun onAgentLog(level: String, message: String) {}
        })
        onDispose {
            webView.setAgentListener(null)
            webView.destroy()
        }
    }

    if (uiState.roomCode == null) {
        HomeScreen(
            onCreateRoom = { code ->
                scope.launch { engine.createRoom(code) }
            },
            onJoinRoom = { code, hostAddr ->
                scope.launch { engine.joinRoom(code, hostAddr) }
            },
        )
    } else {
        RoomScreen(
            roomCode = uiState.roomCode!!,
            uiState = uiState,
            webView = webView,
            onLoadUrl = { url -> engine.loadUrl(url) },
            onPlay = { pos -> engine.onLocalPlay(pos) },
            onPause = { pos -> engine.onLocalPause(pos) },
            onSeek = { pos, resume -> engine.onLocalSeek(pos, resume) },
            onLeave = { engine.leave() },
        )
    }
}
