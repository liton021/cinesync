package com.liton.cinesync.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.liton.cinesync.sync.*
import com.liton.cinesync.ui.theme.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun ChatPanel(
    messages: List<ChatMessage>,
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: (String) -> Unit,
    modifier: Modifier = Modifier,
    partnerPresent: Boolean = false,
    shape: Shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    onClose: (() -> Unit)? = null,
    onRetry: (String) -> Unit = {},
    partnerTyping: Boolean = false,
    partnerName: String? = null,
    readEnabled: Boolean = true,
    onMessagesVisible: (Set<String>) -> Unit = {},
    onAtLatest: () -> Unit = {},
    onSendReply: ((String, ChatReply?) -> Unit)? = null,
    onReact: (String, String) -> Unit = { _, _ -> },
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<ChatMessage?>(null) }
    var reply by remember { mutableStateOf<ChatReply?>(null) }
    var knownIds by remember { mutableStateOf(messages.map { it.id }.toSet()) }
    var unreadBelow by remember { mutableStateOf(emptySet<String>()) }
    val atLatest by remember { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 32 } }
    val visibleCallback by rememberUpdatedState(onMessagesVisible)
    val latestCallback by rememberUpdatedState(onAtLatest)
    val focus = remember { FocusRequester() }

    LaunchedEffect(messages.map { it.id }) {
        val incoming = messages.filter { !it.mine && it.id !in knownIds }.map { it.id }
        knownIds = messages.map { it.id }.toSet()
        if (messages.lastOrNull()?.mine == true || atLatest) list.scrollToItem(0)
        else unreadBelow = unreadBelow + incoming
    }
    LaunchedEffect(list, messages, readEnabled, selected) {
        if (!readEnabled || selected != null) return@LaunchedEffect
        snapshotFlow {
            list.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.toSet() to atLatest
        }.distinctUntilChanged().collect { (visible, latest) ->
            if (visible.isNotEmpty()) visibleCallback(visible)
            if (latest) { unreadBelow = emptySet(); latestCallback() }
        }
    }
    LaunchedEffect(reply?.id) { if (reply != null) focus.requestFocus() }

    BoxWithConstraints(modifier.fillMaxWidth().clip(shape).background(InkRaised)) {
        val short = maxHeight < 190.dp
        Column(Modifier.fillMaxSize()) {
            if (!short) {
                Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(start = 18.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Forum, null, Modifier.size(20.dp), tint = Violet)
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Room chat", style = CineType.Label, color = TextPrimary)
                        if (partnerTyping) Text("${partnerName ?: "Partner"} is typing…", style = CineType.Caption,
                            color = Mint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (onClose != null) IconButton(onClick = onClose) {
                        Icon(Icons.Rounded.Close, "Close chat", tint = TextSecondary)
                    }
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                if (messages.isEmpty()) {
                    if (!short) Text(
                        if (partnerPresent) "Say hello to start the conversation." else "Messages will appear here.",
                        Modifier.align(Alignment.Center).padding(horizontal = 20.dp),
                        style = CineType.Caption, color = TextSecondary, textAlign = TextAlign.Center)
                } else {
                    LazyColumn(state = list, reverseLayout = true, modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.Bottom)) {
                        itemsIndexed(messages.asReversed(), key = { _, message -> message.id }) { index, message ->
                            val previous = messages.getOrNull(messages.lastIndex - index - 1)
                            val newGroup = previous?.id?.substringBefore(':') != message.id.substringBefore(':')
                            MessageBubble(message, newGroup, onRetry, { selected = message }, onReact) { id ->
                                val original = messages.indexOfFirst { it.id == id }
                                if (original >= 0) scope.launch { list.animateScrollToItem(messages.lastIndex - original) }
                            }
                        }
                    }
                    if (!atLatest) FilledTonalButton(
                        onClick = { scope.launch { list.animateScrollToItem(0) } },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                    ) {
                        Icon(Icons.Rounded.ArrowDownward, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(when (unreadBelow.size) { 0 -> "Latest messages"; 1 -> "1 new message"; else -> "${unreadBelow.size} new messages" })
                    }
                }
            }
            if (short && partnerTyping) Text("${partnerName ?: "Partner"} is typing…",
                Modifier.padding(horizontal = 14.dp), style = CineType.Caption, color = Mint)
            reply?.let { quoted ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp).background(InkCard, RoundedCornerShape(10.dp)),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(3.dp).height(42.dp).background(Violet))
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Text("Replying to ${quoted.name}", style = CineType.Caption, color = Violet, maxLines = 1)
                        Text(quoted.text, style = CineType.Caption, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { reply = null }) { Icon(Icons.Rounded.Close, "Cancel reply", tint = TextSecondary) }
                }
            }
            Composer(draft, onDraftChange, { text ->
                if (onSendReply != null) onSendReply(text, reply) else onSend(text)
                reply = null
            }, short, focus)
        }
    }
    selected?.let { message ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text("Message") },
            text = {
                Column {
                    Text(message.text, maxLines = 3, overflow = TextOverflow.Ellipsis, style = CineType.Body)
                    Spacer(Modifier.height(16.dp))
                    CHAT_REACTIONS.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            row.forEach { emoji ->
                                TextButton(onClick = { onReact(message.id, emoji); selected = null },
                                    modifier = Modifier.semantics { contentDescription = "React with $emoji" }) {
                                    Text(emoji, style = CineType.H2)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                reply = ChatReply(message.id, message.text.take(160), if (message.mine) "You" else message.senderName ?: "Partner")
                selected = null
            }) { Text("Reply") } },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("Close") } })
    }
}

@Composable
private fun Composer(draft: String, onDraftChange: (String) -> Unit, onSend: (String) -> Unit,
    short: Boolean, focus: FocusRequester) {
    val enabled = draft.isNotBlank()
    var expanded by remember { mutableStateOf(false) }
    val fill by animateColorAsState(if (enabled) Violet else InkBorder, label = "Send availability")
    fun submit() {
        if (enabled) { onSend(draft.trim()); onDraftChange(""); expanded = false }
    }
    Column {
        if (draft.length >= 120 || draft.contains('\n')) Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (draft.length >= CHAT_TEXT_LIMIT * .8) "${draft.length}/$CHAT_TEXT_LIMIT" else "",
                Modifier.weight(1f), style = CineType.Caption, color = if (draft.length == CHAT_TEXT_LIMIT) Amber else TextSecondary)
            IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(32.dp)) {
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    if (expanded) "Collapse message editor" else "Expand message editor", tint = TextSecondary)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (short) 6.dp else 12.dp),
            verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            BasicTextField(value = draft, onValueChange = { onDraftChange(it.take(CHAT_TEXT_LIMIT)) },
                modifier = Modifier.weight(1f).focusRequester(focus).background(InkCard, RoundedCornerShape(24.dp)),
                maxLines = if (expanded) 8 else if (short) 2 else 4,
                textStyle = CineType.Body.copy(color = TextPrimary), cursorBrush = SolidColor(Violet),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences,
                    imeAction = if (expanded) ImeAction.Default else ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 17.dp, vertical = 12.dp),
                        contentAlignment = Alignment.CenterStart) {
                        if (draft.isEmpty()) Text("Message", style = CineType.Body, color = TextSecondary, maxLines = 1)
                        field()
                    }
                })
            IconButton(onClick = ::submit, enabled = enabled, modifier = Modifier.size(48.dp).background(fill, CircleShape)) {
                Icon(Icons.Rounded.ArrowUpward, "Send", tint = if (enabled) Ink else TextSecondary)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(message: ChatMessage, newGroup: Boolean, onRetry: (String) -> Unit,
    onActions: () -> Unit, onReact: (String, String) -> Unit, onQuote: (String) -> Unit) {
    val mine = message.mine
    Column(Modifier.fillMaxWidth().padding(start = if (mine) 40.dp else 0.dp, end = if (mine) 0.dp else 40.dp),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        if (!mine && newGroup && message.senderName != null) Text(message.senderName,
            Modifier.padding(start = 6.dp, top = 5.dp, bottom = 4.dp), style = CineType.Caption, color = Violet,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Surface(color = if (mine) Violet else InkCard,
            modifier = Modifier.combinedClickable(onClick = {}, onLongClickLabel = "Reply or react", onLongClick = onActions),
            shape = RoundedCornerShape(18.dp, 18.dp, if (mine) 5.dp else 18.dp, if (mine) 18.dp else 5.dp)) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                message.reply?.let { quoted ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(Ink.copy(alpha = if (mine) .12f else .4f)).clickable { onQuote(quoted.id) }.padding(8.dp)) {
                        Text(quoted.name, style = CineType.Caption, color = if (mine) Ink else Violet, maxLines = 1)
                        Text(quoted.text, style = CineType.Caption, color = if (mine) Ink else TextSecondary,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(5.dp))
                }
                Text(message.text, style = CineType.Body, color = if (mine) Ink else TextPrimary)
            }
        }
        if (message.reactions.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            message.reactions.values.groupingBy { it }.eachCount().forEach { (emoji, count) ->
                FilterChip(selected = message.myReaction == emoji, onClick = { onReact(message.id, emoji) },
                    label = { Text("$emoji $count") })
            }
        }
        if (mine) Text(when (message.delivery) {
            ChatDelivery.SENDING -> "Sending…"
            ChatDelivery.SENT -> "Sent ✓"
            ChatDelivery.DELIVERED -> "Delivered ✓✓"
            ChatDelivery.SEEN -> "Seen ✓✓"
            ChatDelivery.FAILED -> "Failed · Tap to retry"
        }, modifier = Modifier.padding(top = 3.dp, bottom = 3.dp)
            .clickable(enabled = message.delivery == ChatDelivery.FAILED) { onRetry(message.id) }
            .padding(horizontal = 6.dp, vertical = 3.dp), style = CineType.Caption,
            color = when (message.delivery) {
                ChatDelivery.SEEN, ChatDelivery.DELIVERED -> Mint
                ChatDelivery.FAILED -> Coral
                else -> TextSecondary
            })
    }
}
