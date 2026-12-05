package dev.cinesync.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cinesync.sync.PlayerState
import dev.cinesync.sync.SyncEngine
import dev.cinesync.ui.screens.HomeScreen
import dev.cinesync.ui.screens.RoomScreen
import dev.cinesync.web.AgentEventListener
import dev.cinesync.web.PlayerWebView
import kotlinx.coroutines.launch

@Composable
fun CinesyncApp() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()

    val webView = remember {
        PlayerWebView(context).apply {
            load("https://www.youtube.com/embed/jfKfPfyJRdk")
        }
    }

    val engine = remember {
        SyncEngine(
            player = webView,
            transport = LocalRoomTransport(),
            scope = scope,
        )
    }

    val uiState by engine.state.collectAsStateWithLifecycle()

    DisposableEffect(webView) {
        webView.setAgentListener(object : AgentEventListener {
            override fun onPlayerState(state: PlayerState) = engine.setPlayerState(state)
            override fun onAgentReady(hooks: Int) = Unit
            override fun onAgentMissing(reason: String) = engine.setManualMode(true)
            override fun onBuffering(stalled: Boolean) = Unit
            override fun onAgentLog(level: String, message: String) = Unit
        })
        onDispose {
            webView.setAgentListener(null)
            webView.destroy()
        }
    }

    val roomCode = uiState.roomCode
    if (roomCode == null) {
        HomeScreen(
            onCreateRoom = { code -> scope.launch { engine.createRoom(code) } },
            onJoinRoom = { code, hostAddress -> scope.launch { engine.joinRoom(code, hostAddress) } },
        )
    } else {
        RoomScreen(
            roomCode = roomCode,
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
