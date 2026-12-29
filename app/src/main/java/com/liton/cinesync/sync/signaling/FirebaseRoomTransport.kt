package com.liton.cinesync.sync.signaling

import android.content.Context
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.MutableData
import com.google.firebase.database.Query
import com.google.firebase.database.ServerValue
import com.google.firebase.database.Transaction
import com.google.firebase.database.ValueEventListener
import com.liton.cinesync.data.CHAT_HISTORY_LIMIT
import com.liton.cinesync.data.PreferencesRoomCache
import com.liton.cinesync.data.RoomCache
import com.liton.cinesync.data.StoredChat
import com.liton.cinesync.sync.ChatDelivery
import com.liton.cinesync.sync.MessageType
import com.liton.cinesync.sync.SyncMessage
import com.liton.cinesync.sync.QueueItem
import com.liton.cinesync.sync.CHAT_REACTIONS
import com.liton.cinesync.sync.CHAT_TEXT_LIMIT
import com.liton.cinesync.sync.supportedGifUrl
import com.liton.cinesync.sync.QUEUE_LIMIT
import com.liton.cinesync.sync.validVideoUrl
import com.liton.cinesync.push.PushWork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** SDK relay: durable chat/outbox, one playback snapshot and bounded, expiring live signals. */
internal class FirebaseRoomTransport(
    context: Context,
    private val clientId: String,
    private val nameProvider: () -> String = { "Movie fan" },
    private val cache: RoomCache = PreferencesRoomCache(context),
    private val enqueuePush: suspend (String, String) -> Unit = { room, key -> PushWork.event(context.applicationContext, room, "chat", key) },
    private val databaseProvider: suspend () -> FirebaseDatabase = { FirebaseBackend.database(context.applicationContext) },
) : RoomTransport {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _status = MutableStateFlow(ConnectionStatus.DISCONNECTED)
    override val status = _status.asStateFlow()
    private val _partner = MutableStateFlow<PartnerInfo?>(null)
    override val partner = _partner.asStateFlow()
    override val roomRole: RoomRole? get() = session?.role
    private val writeMutex = Mutex()
    private val chatWrites = mutableMapOf<String, Deferred<Boolean>>()
    @Volatile private var session: Session? = null

    private class Session(
        val code: String,
        val room: DatabaseReference,
        val role: RoomRole,
        val token: String = UUID.randomUUID().toString(),
    ) {
        var offsetMs = 0L
        var openedAtMs = System.currentTimeMillis()
        var connected = false
        var signalSequence = 0L
        var saved: SavedRoomState? = null
        var emit: ((RoomEvent) -> Unit)? = null
        var cleanup: (() -> Unit)? = null
        val receivedSignals = LinkedHashSet<String>()
        val receipted = hashSetOf<String>()
        val chatKeys = ConcurrentHashMap<String, String>()
        val presence: DatabaseReference get() = room.child("presence")
        fun serverNow() = System.currentTimeMillis() + offsetMs
    }

    override suspend fun openAsHost(code: String) = open(code, create = true)
    override suspend fun joinAsGuest(code: String, hostAddress: String) = open(code, create = false)

    private suspend fun open(code: String, create: Boolean): Result<Unit> {
        close()
        _status.value = ConnectionStatus.CONNECTING
        var step = "sign-in"
        return try {
            withTimeout(20_000L) {
                require(code.matches(Regex("[A-Z0-9]{4,8}"))) { "Invalid room code" }
                val db = databaseProvider()
                step = "room metadata"
                val room = db.reference.child("rooms").child(code)
                // Fetch before the transaction: a guest must not mistake an empty local
                // cache for a missing room and abort before contacting the server.
                val existing = room.child("meta").get().awaitResult()
                require(create || existing.exists()) { "Room $code was not found" }
                if (!create && existing.child("members").childrenCount >= 2L &&
                    !existing.child("members").hasChild(clientId)
                ) {
                    error("This room already belongs to two phones")
                }
                val authUid = if (FirebaseConfig.load(context = db.app.applicationContext)?.anonymousAuth == true) {
                    FirebaseAuth.getInstance(db.app).currentUser?.uid
                        ?: error("Anonymous Firebase Auth returned no user")
                } else null
                step = "room membership"
                val meta = room.child("meta").transact { data ->
                    val hostId = data.child("hostId").value as? String
                    if (hostId == null) {
                        if (!create) {
                            // The transaction cache can be cold even after get().
                            // Commit a no-op once so the server supplies its snapshot
                            // instead of treating null local data as a missing room.
                            return@transact true
                        }
                        data.child("hostId").value = clientId
                        data.child("createdAt").value = ServerValue.TIMESTAMP
                    }
                    if (create && hostId != null && hostId != clientId) return@transact false
                    val originalHost = hostId ?: clientId
                    val members = data.child("members")
                    // Preserve the creator when upgrading a legacy room.
                    if (!members.hasChild(originalHost)) members.child(originalHost).value = true
                    if (!members.hasChild(clientId)) {
                        if (members.childrenCount >= 2L) return@transact false
                        members.child(clientId).value = true
                    }
                    authUid?.let { data.child("authMembers").child(it).value = clientId }
                    data.child("protocol").value = 2
                    true
                } ?: error("This room already belongs to two phones")
                require(meta.exists()) { "Room $code was not found" }
                val role = if (meta.child("hostId").value == clientId) RoomRole.Host else RoomRole.Guest
                val active = Session(code, room, role)
                step = "connection status"
                // .info is maintained locally by Firebase. get() tries to read it
                // from the server and fails even after membership was committed.
                db.getReference(".info/connected").awaitValue { it.value == true }
                active.connected = true
                val offset = db.getReference(".info/serverTimeOffset").awaitValue().value as? Number
                active.offsetMs = offset?.toLong() ?: 0L
                active.openedAtMs = active.serverNow()
                step = "saved playback"
                val remoteState = readState(room.child("playback").get().awaitResult())
                val cachedState = cache.roomState(code)
                active.saved = listOfNotNull(remoteState, cachedState).maxByOrNull { it.updatedAtMs }
                active.saved?.let { cache.saveRoomState(code, it) }
                refreshPartner(active, active.presence.get().awaitResult())
                step = "chat history"
                migrateLegacyChat(room, meta)
                session = active
                _status.value = ConnectionStatus.CONNECTED
                if (cachedState != null && (remoteState == null || cachedState.updatedAtMs > remoteState.updatedAtMs)) {
                    saveRoomState(cachedState)
                }
            }
            Result.success(Unit)
        } catch (error: TimeoutCancellationException) {
            Log.w(TAG, "Room open timed out at $step", error)
            _status.value = ConnectionStatus.ERROR
            Result.failure(IllegalStateException("The relay did not respond. Try again.", error))
        } catch (error: CancellationException) {
            _status.value = ConnectionStatus.ERROR
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Room open failed at $step", error)
            _status.value = ConnectionStatus.ERROR
            Result.failure(error)
        }
    }

    override suspend fun loadRoomState(): SavedRoomState? = session?.saved

    override fun saveRoomState(state: SavedRoomState) {
        val active = session ?: return
        val snapshot = state.copy(updatedAtMs = active.serverNow())
        active.saved = snapshot
        scope.launch {
            cache.saveRoomState(active.code, snapshot)
            try {
                active.room.child("playback").transact { current ->
                    val previous = (current.child("updatedAtMs").value as? Number)?.toLong() ?: 0L
                    if (previous > snapshot.updatedAtMs) return@transact false
                    current.value = mapOf(
                        "url" to snapshot.url, "positionMs" to snapshot.positionMs,
                        "durationMs" to snapshot.durationMs, "paused" to snapshot.paused,
                        "rate" to snapshot.rate.toDouble(), "updatedAtMs" to snapshot.updatedAtMs,
                        "serverUpdatedAt" to ServerValue.TIMESTAMP, "updatedBy" to clientId,
                    )
                    true
                }
            } catch (error: Exception) {
                Log.w(TAG, "Playback save failed: ${error.message}")
            }
        }
    }

    override suspend fun send(message: SyncMessage) {
        if (message.type == MessageType.CHAT) { sendChat(message); return }
        val active = session ?: return
        // Offline controls have no meaning in a later session.
        if (!active.connected) return
        val slot = synchronized(active) { (active.signalSequence++ % SIGNAL_SLOTS).toString() }
        active.room.child("signals/$clientId/${active.token}/$slot").setValue(
            mapOf("message" to message.toMap(), "sentAtMs" to active.serverNow()),
        ).addOnFailureListener { Log.w(TAG, "Live signal failed: ${it.message}") }
    }

    override suspend fun sendChat(message: SyncMessage): Boolean {
        val active = session ?: return false
        val id = "${message.from}:${message.id}"
        val key = "${active.code}:$id"
        val job = writeMutex.withLock {
            chatWrites[key]?.takeUnless { it.isCompleted } ?: scope.async {
                persistChat(active, message)
            }.also { chatWrites[key] = it }
        }
        return try { job.await() } finally {
            writeMutex.withLock { if (chatWrites[key] === job && job.isCompleted) chatWrites.remove(key) }
        }
    }

    private suspend fun persistChat(active: Session, message: SyncMessage): Boolean {
        val id = "${message.from}:${message.id}"
        val previous = cache.chats(active.code).firstOrNull { it.id == id }
        if (previous != null && previous.delivery in setOf(ChatDelivery.SENT, ChatDelivery.DELIVERED, ChatDelivery.SEEN)) {
            active.emit?.invoke(RoomEvent.ChatStatus(id, previous.delivery))
            return true
        }
        val stored = StoredChat(
            message, ChatDelivery.SENDING,
            remoteKey = previous?.remoteKey ?: checkNotNull(active.room.child("chat").push().key),
            createdAtMs = previous?.createdAtMs ?: active.serverNow(),
        )
        cache.mergeChats(active.code, listOf(stored))
        active.chatKeys[id] = stored.remoteKey
        active.emit?.invoke(RoomEvent.ChatStatus(id, ChatDelivery.SENDING))
        return try {
            // updateChildren preserves a partner's receipt if the server accepted
            // an earlier attempt just before the sender lost its connection.
            active.room.child("chat/${stored.remoteKey}").updateChildren(
                message.toMap() + mapOf("createdAtMs" to stored.createdAtMs, "pushAt" to ServerValue.TIMESTAMP),
            ).awaitResult()
            // Independent durable work survives room teardown and process death.
            // A push failure must never change an already-saved chat to Failed.
            runCatching { enqueuePush(active.code, stored.remoteKey) }
            cache.mergeChats(active.code, listOf(stored.copy(delivery = ChatDelivery.SENT)))
            active.emit?.invoke(RoomEvent.ChatStatus(id, ChatDelivery.SENT))
            pruneChat(active)
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            cache.mergeChats(active.code, listOf(stored.copy(delivery = ChatDelivery.FAILED)))
            active.emit?.invoke(RoomEvent.ChatStatus(id, ChatDelivery.FAILED))
            false
        }
    }

    override suspend fun markChatsSeen(ids: Set<String>) {
        val active = session ?: return
        if (!active.connected) error("Room is reconnecting")
        val rows = cache.chats(active.code).filter { it.id in ids && it.message.from != clientId }
        val updates = rows.associate { "chat/${it.remoteKey}/readBy/$clientId" to ServerValue.TIMESTAMP }
        if (updates.isNotEmpty()) withTimeout(12_000) { active.room.updateChildren(updates).awaitResult() }
    }

    override suspend fun reactToChat(id: String, emoji: String?): Boolean {
        val active = session ?: return false
        if (!active.connected || emoji != null && emoji !in CHAT_REACTIONS) return false
        val key = active.chatKeys[id] ?: cache.chats(active.code).firstOrNull { it.id == id }?.remoteKey ?: return false
        return try {
            withTimeout(12_000) { active.room.child("chat/$key/reactions/$clientId").setValue(emoji).awaitResult() }
            true
        } catch (_: TimeoutCancellationException) { false }
        catch (error: CancellationException) { throw error } catch (_: Exception) { false }
    }

    override suspend fun editChat(id: String, text: String): Boolean {
        val active = session ?: return false
        if (!active.connected || text.isBlank() || text.length > CHAT_TEXT_LIMIT || !id.startsWith("$clientId:")) return false
        val key = active.chatKeys[id] ?: return false
        return try {
            withTimeout(12_000) {
                val ref = active.room.child("chat/$key")
                ref.get().awaitResult()
                ref.transact { row ->
                    if (row.child("from").value != clientId || row.child("id").value != id.substringAfter(':') ||
                        row.child("type").value != "CHAT" || row.child("payload/sticker").value != null) return@transact false
                    // Update only these fields. Receipts, original quotes and reactions survive edits.
                    row.child("payload/text").value = text
                    row.child("payload/gif").value = text.takeIf(::supportedGifUrl)
                    row.child("payload/editedAt").value = ServerValue.TIMESTAMP
                    true
                } != null
            }
        } catch (_: TimeoutCancellationException) { false }
        catch (e: CancellationException) { throw e } catch (_: Exception) { false }
    }

    override suspend fun addToQueue(item: QueueItem): Boolean {
        val active = session ?: return false
        if (!active.connected || !validVideoUrl(item.url)) return false
        val queueKey = active.room.child("queue").push().key ?: return false
        return try {
            withTimeout(12_000) {
                active.room.child("queue").transact { data ->
                    if (data.childrenCount >= QUEUE_LIMIT) return@transact false
                    data.child(queueKey).value = mapOf("id" to queueKey, "url" to item.url,
                        "title" to item.title.take(120), "addedBy" to item.addedBy.take(40))
                    true
                } != null
            }
        } catch (_: TimeoutCancellationException) { false }
        catch (error: CancellationException) { throw error } catch (_: Exception) { false }
    }

    override suspend fun removeFromQueue(id: String): Boolean {
        val active = session ?: return false
        if (!active.connected || !id.matches(Regex("[A-Za-z0-9_-]{1,120}"))) return false
        return try {
            withTimeout(12_000) { active.room.child("queue/$id").removeValue().awaitResult() }
            true
        } catch (_: TimeoutCancellationException) { false }
        catch (error: CancellationException) { throw error } catch (_: Exception) { false }
    }

    override fun events(): Flow<RoomEvent> = callbackFlow {
        val active = session
        if (active == null) { close(); return@callbackFlow }
        val listeners = mutableListOf<Pair<Query, ValueEventListener>>()
        val snapshots = Channel<DataSnapshot>(Channel.UNLIMITED)
        var presenceSnapshot: DataSnapshot? = null
        active.emit = { trySend(it) }
        trySend(RoomEvent.PartnerPresence(_partner.value != null))
        fun listen(query: Query, block: (DataSnapshot) -> Unit) {
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) = block(snapshot)
                override fun onCancelled(error: DatabaseError) {
                    trySend(RoomEvent.Status(ConnectionStatus.ERROR, error.message))
                    trySend(RoomEvent.Failed(error.message))
                }
            }
            listeners += query to listener
            query.addValueEventListener(listener)
        }
        val local = cache.chats(active.code)
        local.forEach { active.chatKeys[it.id] = it.remoteKey }
        trySend(RoomEvent.ChatHistory(local.map { it.message }, local.associate { it.id to it.delivery },
            local.associate { it.id to it.reactions }, initialSnapshot = true))
        // Flush only the current room's durable outbox. Failed writes remain tappable.
        local.filter { it.message.from == clientId && it.delivery == ChatDelivery.SENDING }.forEach {
            launch { sendChat(it.message) }
        }
        val chatCollector = launch(Dispatchers.IO) {
            var initialRemote = true
            for (snapshot in snapshots) {
                val rows = snapshot.children.mapNotNull { child ->
                    val message = decodeMessage(child.value) ?: return@mapNotNull null
                    if (message.type != MessageType.CHAT || message.payload.text.isNullOrBlank()) return@mapNotNull null
                    val id = "${message.from}:${message.id}"
                    val mine = message.from == clientId
                    val delivered = child.child("deliveredBy").children.any { it.key != message.from }
                    val seen = child.child("readBy").children.any { it.key != message.from }
                    val delivery = when {
                        mine && seen -> ChatDelivery.SEEN
                        !mine || delivered -> ChatDelivery.DELIVERED
                        else -> ChatDelivery.SENT
                    }
                    val reactions = child.child("reactions").children.mapNotNull { reaction ->
                        val emoji = reaction.value as? String
                        if (emoji !in CHAT_REACTIONS || reaction.key == null) null else reaction.key!! to emoji!!
                    }.toMap()
                    active.chatKeys[id] = child.key!!
                    StoredChat(message, delivery, child.key!!,
                        (child.child("createdAtMs").value as? Number)?.toLong() ?: 0L, reactions)
                }
                // Persist incoming messages before acknowledging delivery to the sender.
                cache.mergeChats(active.code, rows)
                trySend(RoomEvent.ChatHistory(rows.map { it.message }, rows.associate { it.id to it.delivery },
                    rows.associate { it.id to it.reactions }, initialSnapshot = initialRemote))
                initialRemote = false
                for (row in rows) {
                    if (row.message.from == clientId || !active.receipted.add(row.remoteKey)) continue
                    active.room.child("chat/${row.remoteKey}/deliveredBy/$clientId")
                        .setValue(ServerValue.TIMESTAMP).addOnFailureListener {
                            synchronized(active.receipted) { active.receipted.remove(row.remoteKey) }
                        }
                }
            }
        }
        listen(active.room.child("chat").orderByKey().limitToLast(CHAT_HISTORY_LIMIT)) { snapshots.trySend(it) }
        listen(active.room.child("queue").orderByKey().limitToFirst(QUEUE_LIMIT)) { snapshot ->
            val items = snapshot.children.mapNotNull { child ->
                val url = child.child("url").value as? String ?: return@mapNotNull null
                if (!validVideoUrl(url)) return@mapNotNull null
                QueueItem(child.key!!, url, (child.child("title").value as? String).orEmpty().take(120),
                    (child.child("addedBy").value as? String).orEmpty().take(40))
            }
            trySend(RoomEvent.Queue(items))
        }
        listen(active.room.database.getReference(".info/serverTimeOffset")) {
            active.offsetMs = (it.value as? Number)?.toLong() ?: 0L
        }
        listen(active.presence) {
            presenceSnapshot = it
            refreshPartner(active, it)
        }
        val ownPresence = active.presence.child("$clientId/${active.token}")
        val ownSignals = active.room.child("signals/$clientId/${active.token}")
        listen(active.room.database.getReference(".info/connected")) { snapshot ->
            active.connected = snapshot.value == true
            _status.value = if (active.connected) ConnectionStatus.CONNECTED else ConnectionStatus.RECONNECTING
            trySend(RoomEvent.Status(_status.value))
            if (active.connected) {
                launch {
                    ownPresence.onDisconnect().removeValue().awaitResult()
                    ownSignals.onDisconnect().removeValue().awaitResult()
                    if (session === active) ownPresence.setValue(presenceValue(active))
                }
            }
        }
        val signals = active.room.child("signals")
        val signalListener = object : ChildEventListener {
            private fun receive(snapshot: DataSnapshot) {
                if (snapshot.key == clientId) return
                for (connection in snapshot.children) for (slot in connection.children) {
                    val sentAt = (slot.child("sentAtMs").value as? Number)?.toLong() ?: continue
                    if (sentAt < active.openedAtMs || active.serverNow() - sentAt !in -1000L..SIGNAL_TTL_MS) continue
                    val message = decodeMessage(slot.child("message").value) ?: continue
                    if (!active.receivedSignals.add("${message.from}:${message.id}")) continue
                    while (active.receivedSignals.size > 256) active.receivedSignals.remove(active.receivedSignals.first())
                    trySend(RoomEvent.Message(message))
                }
            }
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) = receive(snapshot)
            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) = receive(snapshot)
            override fun onChildRemoved(snapshot: DataSnapshot) = Unit
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) = Unit
            override fun onCancelled(error: DatabaseError) { trySend(RoomEvent.Failed(error.message)) }
        }
        signals.addChildEventListener(signalListener)
        val presenceJob = launch {
            while (isActive) {
                if (active.connected) ownPresence.setValue(presenceValue(active))
                presenceSnapshot?.let { refreshPartner(active, it) }
                delay(5_000L)
            }
        }
        active.cleanup = { this@callbackFlow.close() }
        awaitClose {
            listeners.forEach { (query, listener) -> query.removeEventListener(listener) }
            signals.removeEventListener(signalListener)
            active.emit = null
            active.cleanup = null
            snapshots.close()
            chatCollector.cancel()
            presenceJob.cancel()
        }
    }.buffer(Channel.UNLIMITED)

    override fun close() {
        val previous = session
        session = null
        previous?.cleanup?.invoke()
        previous?.let {
            it.connected = false
            it.presence.child("$clientId/${it.token}").removeValue()
            it.room.child("signals/$clientId/${it.token}").removeValue()
        }
        _partner.value = null
        _status.value = ConnectionStatus.DISCONNECTED
    }

    private fun presenceValue(active: Session) = mapOf(
        "name" to nameProvider().take(40), "role" to if (active.role == RoomRole.Host) "host" else "guest",
        "ts" to ServerValue.TIMESTAMP,
    )

    private fun refreshPartner(active: Session, snapshot: DataSnapshot) {
        val peer = snapshot.children.asSequence().filter { it.key != clientId }.mapNotNull { device ->
            // v0.4.7 wrote one flat record at /presence/<clientId>. Keep reading
            // it during upgrade while also checking the SDK's per-connection nodes.
            val connections = (if (device.hasChild("ts")) sequenceOf(device) else emptySequence()) +
                device.children.asSequence()
            connections.firstOrNull {
                val at = (it.child("ts").value as? Number)?.toLong() ?: 0L
                active.serverNow() - at in -1000L..15_000L
            }?.let { connection ->
                PartnerInfo(device.key!!, connection.child("name").value as? String ?: "Partner",
                    if (connection.child("role").value == "host") RoomRole.Host else RoomRole.Guest)
            }
        }.firstOrNull()
        val changed = _partner.value != peer
        _partner.value = peer
        if (changed) active.emit?.invoke(RoomEvent.PartnerPresence(peer != null))
    }

    private suspend fun migrateLegacyChat(room: DatabaseReference, meta: DataSnapshot) {
        if (meta.child("chatMigrated").value == true) return
        // Key ordering is built in. Filtering by type on the server makes get()
        // fail without a custom index, including in a brand-new empty room.
        val legacy = room.child("messages").orderByKey().limitToLast(CHAT_HISTORY_LIMIT).get().awaitResult()
        val updates = mutableMapOf<String, Any?>()
        val chats = legacy.children.mapNotNull { child ->
            val message = decodeMessage(child.value)?.takeIf {
                it.type == MessageType.CHAT && !it.payload.text.isNullOrBlank()
            } ?: return@mapNotNull null
            child.key to message
        }.takeLast(50)
        for ((key, message) in chats) {
            updates["chat/$key"] = message.toMap()
        }
        updates["meta/chatMigrated"] = true
        room.updateChildren(updates).awaitResult()
    }

    private suspend fun pruneChat(active: Session) {
        // Keep a bounded history without ever replacing the chat list in the UI.
        runCatching {
            val recent = active.room.child("chat").orderByKey().limitToLast(CHAT_HISTORY_LIMIT + 1).get().awaitResult()
            if (recent.childrenCount <= CHAT_HISTORY_LIMIT) return@runCatching
            val boundary = recent.children.drop(1).first().key!!
            val old = active.room.child("chat").orderByKey().endBefore(boundary).limitToFirst(50).get().awaitResult()
            active.room.child("chat").updateChildren(old.children.associate { it.key!! to null }).awaitResult()
        }
    }

    private fun readState(snapshot: DataSnapshot): SavedRoomState? = runCatching {
        val map = snapshot.value ?: return null
        json.decodeFromJsonElement(SavedRoomState.serializer(), map.toJsonElement())
    }.getOrNull()?.takeIf { it.url.startsWith("https://", true) || it.url.startsWith("http://", true) }

    private fun decodeMessage(value: Any?): SyncMessage? = runCatching {
        json.decodeFromJsonElement(SyncMessage.serializer(), value.toJsonElement())
    }.getOrNull()

    private fun SyncMessage.toMap(): Map<String, Any?> =
        json.encodeToJsonElement(SyncMessage.serializer(), this).jsonObject.mapValues { it.value.toFirebaseValue() }

    private companion object {
        const val TAG = "CinesyncRelay"
        const val SIGNAL_SLOTS = 32
        const val SIGNAL_TTL_MS = 6_000L
    }
}

private suspend fun DatabaseReference.transact(update: (MutableData) -> Boolean): DataSnapshot? =
    suspendCancellableCoroutine { continuation ->
        runTransaction(object : Transaction.Handler {
            override fun doTransaction(currentData: MutableData): Transaction.Result =
                if (update(currentData)) Transaction.success(currentData) else Transaction.abort()
            override fun onComplete(error: DatabaseError?, committed: Boolean, currentData: DataSnapshot?) {
                if (!continuation.isActive) return
                if (error != null) continuation.resumeWithException(error.toException())
                else continuation.resume(if (committed) currentData else null)
            }
        }, false)
    }

private fun Any?.toJsonElement(): kotlinx.serialization.json.JsonElement = when (this) {
    null -> kotlinx.serialization.json.JsonNull
    is Map<*, *> -> JsonObject(entries.associate { it.key.toString() to it.value.toJsonElement() })
    is Boolean -> JsonPrimitive(this)
    is Number -> JsonPrimitive(this)
    else -> JsonPrimitive(toString())
}

private fun kotlinx.serialization.json.JsonElement.toFirebaseValue(): Any? = when (this) {
    kotlinx.serialization.json.JsonNull -> null
    is JsonObject -> mapValues { it.value.toFirebaseValue() }
    is JsonPrimitive -> if (isString) content else content.toBooleanStrictOrNull()
        ?: content.toLongOrNull() ?: content.toDoubleOrNull()
    else -> null
}

/** Legacy export reader, kept for migration tools and their regression test. */
internal fun Json.recentChats(snapshot: JsonObject?): List<SyncMessage> = snapshot?.entries.orEmpty().asSequence()
    .filter { (_, value) -> value is JsonObject && value["type"] == JsonPrimitive("CHAT") }
    .sortedByDescending { it.key }
    .mapNotNull { (_, value) -> runCatching { decodeFromJsonElement(SyncMessage.serializer(), value) }.getOrNull() }
    .filterNot { it.payload.text.isNullOrBlank() }.take(50).toList().asReversed()
