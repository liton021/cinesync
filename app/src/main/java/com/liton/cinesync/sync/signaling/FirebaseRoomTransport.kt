package com.liton.cinesync.sync.signaling

import android.content.Context
import android.util.Log
import com.liton.cinesync.sync.MessageType
import com.liton.cinesync.sync.SyncMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/**
 * Real relay transport backed by a Firebase Realtime Database.
 *
 * Layout in the database:
 * ```
 * /rooms/<CODE>/meta.json                 { hostId, createdAt }
 * /rooms/<CODE>/messages.json             push-id -> SyncMessage
 * /rooms/<CODE>/presence/<clientId>.json  { name, role, ts }
 * ```
 *
 * Messages are published with a plain POST and received over the Realtime
 * Database event stream (server-sent events), so no SDK or Google services
 * plugin is needed — just a database URL and a web API key in
 * `assets/firebase-config.json`.
 *
 * This is a two-person app, so the trade-off is explicit: the room code is the
 * only thing keeping a room private, and the database rules must be tightened
 * before this is used for anything sensitive (see docs/SETUP.md).
 */
internal class FirebaseRoomTransport(
    context: Context,
    private val nameProvider: () -> String = { "Movie fan" },
) : RoomTransport {

    private val appContext = context.applicationContext

    // Resolved lazily: the first lookup may probe several hostnames over the
    // network, which must not happen while the composition is building the UI.
    private val baseUrl: String? by lazy { FirebaseConfig.databaseUrl(appContext) }
    private val apiKey: String? by lazy { FirebaseConfig.load(appContext)?.apiKey }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val clientId: String = UUID.randomUUID().toString()

    private val _status = MutableStateFlow(ConnectionStatus.DISCONNECTED)
    override val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    private val _partner = MutableStateFlow<PartnerInfo?>(null)
    override val partner: StateFlow<PartnerInfo?> = _partner.asStateFlow()

    private var roomCode: String? = null

    // Chat lines fetched once when joining, so the panel opens with history
    // instead of looking empty even though the database remembers everything.
    private var history: List<SyncMessage> = emptyList()
    private var role: RoomRole = RoomRole.Guest
    private var presenceJob: Job? = null

    @Volatile
    private var closed = false

    override suspend fun openAsHost(code: String): Result<Unit> = withContext(Dispatchers.IO) {
        val base = baseUrl
        if (base.isNullOrBlank()) {
            return@withContext Result.failure(IllegalStateException("No relay configured"))
        }
        roomCode = code
        role = RoomRole.Host
        closed = false
        _status.value = ConnectionStatus.CONNECTING

        val meta = buildJsonObject {
            put("hostId", clientId)
            put("createdAt", System.currentTimeMillis())
        }.toString()
        if (request("PUT", "/rooms/$code/meta.json", meta) == null) {
            _status.value = ConnectionStatus.ERROR
            return@withContext Result.failure(IllegalStateException("Could not reach the relay"))
        }
        _status.value = ConnectionStatus.CONNECTED
        history = loadChatHistory(code)
        startPresence(code)
        Result.success(Unit)
    }

    override suspend fun joinAsGuest(code: String, hostAddress: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val base = baseUrl
            if (base.isNullOrBlank()) {
                return@withContext Result.failure(IllegalStateException("No relay configured"))
            }
            roomCode = code
            role = RoomRole.Guest
            closed = false
            _status.value = ConnectionStatus.CONNECTING

            val meta = request("GET", "/rooms/$code/meta.json", null)
            if (meta == null || meta.trim() == "null" || meta.isBlank()) {
                _status.value = ConnectionStatus.ERROR
                return@withContext Result.failure(IllegalStateException("Room $code was not found"))
            }
            _status.value = ConnectionStatus.CONNECTED
            history = loadChatHistory(code)
            startPresence(code)
            Result.success(Unit)
        }

    override suspend fun send(message: SyncMessage) {
        val code = roomCode ?: return
        val body = json.encodeToString(SyncMessage.serializer(), message)
        withContext(Dispatchers.IO) {
            request("POST", "/rooms/$code/messages.json", body)
        }
    }

    override fun events(): Flow<RoomEvent> = channelFlow {
        val code = roomCode
        if (code == null) {
            trySend(RoomEvent.Failed("No room is open"))
            close()
            return@channelFlow
        }

        if (history.isNotEmpty()) {
            for (message in history) trySend(RoomEvent.Message(message))
            history = emptyList()
        }

        while (isActive && !closed) {
            try {
                withContext(Dispatchers.IO) {
                    streamMessages(code) { event -> trySend(event) }
                }
            } catch (e: Exception) {
                if (!closed) Log.w(TAG, "relay stream failed: ${e.message}")
            }
            if (closed) break
            _status.value = ConnectionStatus.RECONNECTING
            delay(RETRY_DELAY_MS)
        }
        if (closed) _status.value = ConnectionStatus.DISCONNECTED
    }

    override fun close() {
        closed = true
        val code = roomCode
        roomCode = null
        presenceJob?.cancel()
        presenceJob = null
        scope.cancel()
        _status.value = ConnectionStatus.DISCONNECTED
        _partner.value = null
        if (code != null) {
            // The scope is gone, so the presence delete gets its own daemon thread.
            Thread({
                request("DELETE", "/rooms/$code/presence/$clientId.json", null)
            }, "cinesync-presence-delete").apply { isDaemon = true }.start()
        }
    }

    private fun startPresence(code: String) {
        presenceJob?.cancel()
        presenceJob = scope.launch {
            while (isActive && !closed) {
                val body = buildJsonObject {
                    put("name", nameProvider().take(40))
                    put("role", if (role == RoomRole.Host) "host" else "guest")
                    put("ts", System.currentTimeMillis())
                }.toString()
                request("PUT", "/rooms/$code/presence/$clientId.json", body)
                delay(PRESENCE_INTERVAL_MS)
            }
        }
    }

    /** Last [HISTORY_LIMIT] chat messages, oldest first. Blocking, IO thread only. */
    private fun loadChatHistory(code: String): List<SyncMessage> {
        val base = baseUrl ?: return emptyList()
        val query = buildString {
            apiKey?.let { append("auth=${URLEncoder.encode(it, "UTF-8")}&") }
            append("orderBy=%22%24key%22&limitToLast=$HISTORY_LIMIT")
        }
        val connection = try {
            (URL("$base/rooms/$code/messages.json?$query").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return try {
            if (connection.responseCode !in 200..299) return emptyList()
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            val root = json.parseToJsonElement(text).jsonObject
            root.entries
                .sortedBy { it.key }
                .mapNotNull { entry ->
                    try {
                        json.decodeFromJsonElement(SyncMessage.serializer(), entry.value)
                    } catch (e: Exception) {
                        null
                    }
                }
                .filter { it.type == MessageType.CHAT }
        } catch (e: Exception) {
            Log.w(TAG, "history load failed: ${e.message}")
            emptyList()
        } finally {
            connection.disconnect()
        }
    }

    /** Blocking server-sent-events reader; call from a background thread. */
    private fun streamMessages(code: String, onEvent: (RoomEvent) -> Unit) {
        val base = baseUrl ?: return
        val url = URL("$base/rooms/$code/messages.json${authParam()}")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("accept", "text/event-stream")
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = 0
            useCaches = false
        }
        try {
            connection.connect()
            if (connection.responseCode !in 200..299) {
                onEvent(RoomEvent.Failed("Relay returned ${connection.responseCode}"))
                return
            }
            val reader: BufferedReader = connection.inputStream.bufferedReader()
            var data = StringBuilder()
            while (true) {
                val line = reader.readLine() ?: break
                when {
                    line.isEmpty() -> {
                        handleEventPayload(data.toString(), onEvent)
                        data = StringBuilder()
                    }
                    line.startsWith(":") -> Unit
                    line.startsWith("data:") -> data.append(line.substring(5).trim())
                    else -> Unit
                }
            }
            handleEventPayload(data.toString(), onEvent)
        } finally {
            connection.disconnect()
        }
    }

    private fun handleEventPayload(raw: String, onEvent: (RoomEvent) -> Unit) {
        val payload = raw.trim()
        if (payload.isEmpty() || payload == "null") return
        val root = try {
            json.parseToJsonElement(payload).jsonObject
        } catch (e: Exception) {
            return
        }
        val path = root["path"]
        if (path !is JsonPrimitive) return
        val pathText = path.contentOrNull ?: return
        // The first event of the stream is a snapshot of the whole node, and
        // Realtime Database reports its path relative to the subscription ("/").
        // Replaying it would fire last session's PLAY/SEEK at whoever just
        // joined, so only live pushes are handled here. Chat history is fetched
        // separately by loadChatHistory.
        if (pathText == "/" || pathText.endsWith("/messages")) return
        val value = root["data"] ?: return
        if (value !is JsonObject) return

        val node = value.jsonObject
        if (node["from"] != null && node["type"] != null) {
            emitMessage(node, onEvent)
            return
        }
        // Initial snapshot of the whole messages node: push-id -> message.
        for (child in node.values) {
            if (child is JsonObject && child.jsonObject["from"] != null) {
                emitMessage(child.jsonObject, onEvent)
            }
        }
    }

    private fun emitMessage(node: JsonObject, onEvent: (RoomEvent) -> Unit) {
        val message = try {
            json.decodeFromJsonElement(SyncMessage.serializer(), node)
        } catch (e: Exception) {
            return
        }
        if (message.from == clientId) return
        if (message.type == MessageType.BYE) {
            _partner.value = null
            onEvent(RoomEvent.PartnerPresence(false))
            return
        }
        val partnerRole = if (role == RoomRole.Host) RoomRole.Guest else RoomRole.Host
        _partner.value = PartnerInfo(
            id = message.from,
            name = message.payload.name ?: _partner.value?.name ?: "Partner",
            role = partnerRole,
        )
        onEvent(RoomEvent.PartnerPresence(true))
        onEvent(RoomEvent.Message(message))
    }

    private fun authParam(): String {
        val key = apiKey ?: return ""
        return "?auth=${URLEncoder.encode(key, "UTF-8")}"
    }

    /** Returns the response body on 2xx, or null on any failure. */
    private fun request(method: String, path: String, body: String?): String? {
        val base = baseUrl ?: return null
        val connection = (URL("$base$path${authParam()}").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            useCaches = false
            if (body != null) {
                doOutput = true
                setRequestProperty("content-type", "application/json")
            }
        }
        try {
            if (body != null) {
                connection.outputStream.use { stream -> stream.write(body.toByteArray(Charsets.UTF_8)) }
            }
            if (connection.responseCode !in 200..299) return null
            return connection.inputStream.bufferedReader().use { reader -> reader.readText() }
        } catch (e: Exception) {
            Log.w(TAG, "$method $path failed: ${e.message}")
            return null
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TAG = "CinesyncRelay"
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 10_000
        const val PRESENCE_INTERVAL_MS = 5_000L
        const val RETRY_DELAY_MS = 2_000L
        const val HISTORY_LIMIT = 50
    }
}