package com.liton.cinesync.sync.signaling

import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.Query
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withTimeout

data class WatchMemory(val title: String, val started: Long, val seconds: Long)
data class MovieInvite(val sender: String, val sentAt: Long)
data class TogetherState(
    val code: String? = null, val schedule: Long? = null, val invite: MovieInvite? = null,
    val memories: List<WatchMemory> = emptyList(), val error: Boolean = false,
)

/** No presence or playback subscription is needed to see an invitation on Home. */
internal class TogetherStore(
    private val client: String,
    private val enqueueInvite: suspend (String, String) -> Unit = { _, _ -> },
    private val database: suspend () -> FirebaseDatabase,
) {
    private suspend fun room(code: String): DatabaseReference {
        require(code.matches(Regex("[A-Z0-9]{4,8}")))
        return database().reference.child("rooms/$code/together")
    }

    private fun Query.snapshots() = callbackFlow<DataSnapshot> {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) { trySend(snapshot) }
            override fun onCancelled(error: DatabaseError) { close(error.toException()) }
        }
        addValueEventListener(listener)
        awaitClose { removeEventListener(listener) }
    }

    suspend fun observe(code: String) = room(code).let { root ->
        combine(root.child("plans").snapshots(), root.child("memories").orderByKey().limitToLast(50).snapshots()) { plans, history ->
            val invite = plans.child("invite")
            val sent = (invite.child("at").value as? Number)?.toLong()
            val sender = invite.child("name").value as? String
            TogetherState(code, (plans.child("at").value as? Number)?.toLong(),
                if (invite.child("from").value != client && sender != null && sent != null &&
                    System.currentTimeMillis() - sent in -60_000L..3_600_000L) MovieInvite(sender.take(40), sent) else null,
                history.children.mapNotNull { row ->
                    val title = row.child("title").value as? String ?: return@mapNotNull null
                    val started = (row.child("started").value as? Number)?.toLong() ?: return@mapNotNull null
                    val seconds = (row.child("seconds").value as? Number)?.toLong() ?: return@mapNotNull null
                    WatchMemory(title.take(100), started, seconds.coerceAtLeast(0))
                }.reversed())
        }
    }

    suspend fun invite(code: String, name: String): Unit = withTimeout(12_000) {
        val id = java.util.UUID.randomUUID().toString()
        room(code).child("plans/invite").setValue(mapOf("name" to name.take(40), "from" to client,
            "id" to id, "at" to ServerValue.TIMESTAMP)).awaitResult()
        runCatching { enqueueInvite(code, id) }
    }

    suspend fun schedule(code: String, time: Long?): Unit = withTimeout(12_000) {
        room(code).child("plans/at").setValue(time).awaitResult()
    }

    suspend fun remember(code: String, key: String, memory: WatchMemory) = withTimeout(12_000) {
        val history = room(code).child("memories")
        history.child(key).setValue(mapOf("title" to memory.title.take(100), "started" to memory.started,
            "seconds" to memory.seconds)).awaitResult()
        if (memory.seconds == 10L) {
            val rows = history.orderByKey().limitToLast(51).get().awaitResult()
            if (rows.childrenCount > 50) rows.children.first().ref.removeValue().awaitResult()
        }
    }
}
