package com.liton.cinesync.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import com.liton.cinesync.R
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.liton.cinesync.sync.*
import com.liton.cinesync.ui.theme.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlin.math.abs
import kotlin.math.roundToInt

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
    onEdit: (suspend (String, String) -> Boolean)? = null,
    onSticker: ((String, ChatReply?) -> Unit)? = null,
    onLive: ((String, Boolean) -> Unit)? = null,
    opacity: Float = 1f,
    lowData: Boolean = false,
    ambient: Color? = null,
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<ChatMessage?>(null) }
    var reply by remember { mutableStateOf<ChatReply?>(null) }
    var editing by remember { mutableStateOf<ChatMessage?>(null) }
    var stickers by remember { mutableStateOf(false) }
    var live by remember { mutableStateOf(false) }
    fun quote(message: ChatMessage) {
        reply = ChatReply(message.id, message.text.take(160), if (message.mine) "You" else message.senderName ?: "Partner")
    }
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
    val canRead = readEnabled && selected == null && editing == null && !stickers && !live
    LaunchedEffect(list, messages, canRead) {
        if (!canRead) return@LaunchedEffect
        snapshotFlow {
            list.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.toSet() to atLatest
        }.distinctUntilChanged().collect { (visible, latest) ->
            if (visible.isNotEmpty()) visibleCallback(visible)
            if (latest) { unreadBelow = emptySet(); latestCallback() }
        }
    }
    LaunchedEffect(reply?.id) { if (reply != null) focus.requestFocus() }

    BoxWithConstraints(modifier.fillMaxWidth().clip(shape).background(InkRaised.copy(alpha = opacity))) {
        val short = maxHeight < 190.dp
        val compact = maxWidth < 300.dp && onLive != null && onClose != null
        if (ambient != null) Box(Modifier.fillMaxWidth().height(86.dp).background(
            androidx.compose.ui.graphics.Brush.verticalGradient(listOf(ambient.copy(alpha = .65f), Color.Transparent))))
        Column(Modifier.fillMaxSize()) {
            if (!short) {
                Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(start = 18.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (!compact) {
                        Icon(Icons.Outlined.Forum, null, Modifier.size(20.dp), tint = Violet)
                        Spacer(Modifier.width(9.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Room chat", style = CineType.Label, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (partnerTyping) Text("${partnerName ?: "Partner"} is typing…", style = CineType.Caption,
                            color = Mint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (onLive != null) {
                        Box {
                            IconButton(enabled = partnerPresent, onClick = { live = true }) {
                                Icon(Icons.Rounded.AddReaction, stringResource(R.string.live_reactions), tint = if (partnerPresent) Lilac else TextDisabled)
                            }
                            DropdownMenu(expanded = live, onDismissRequest = { live = false }) {
                                Row { LIVE_REACTIONS.forEach { emoji ->
                                    IconButton(onClick = { onLive(emoji, compact && emoji == "❤️"); live = false },
                                        modifier = Modifier.semantics { contentDescription = "Float $emoji" }) { Text(emoji, style = CineType.H2) }
                                } }
                            }
                        }
                        if (!compact) IconButton(enabled = partnerPresent, onClick = { onLive("❤️", true) }) {
                            Icon(Icons.Rounded.Favorite, stringResource(R.string.send_heart), tint = if (partnerPresent) Coral else TextDisabled)
                        }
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
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                        itemsIndexed(messages.asReversed(), key = { _, message -> message.id }) { index, message ->
                            val position = messages.lastIndex - index
                            MessageBubble(message, messages.getOrNull(position - 1), messages.getOrNull(position + 1),
                                onRetry, { selected = message }, onReact, { quote(message) }, lowData) { id ->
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
                        Text(stringResource(R.string.replying_to, quoted.name), style = CineType.Caption, color = Violet, maxLines = 1)
                        Text(quoted.text, style = CineType.Caption, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { reply = null }) { Icon(Icons.Rounded.Close, "Cancel reply", tint = TextSecondary) }
                }
            }
            Composer(draft, onDraftChange, { text ->
                if (onSendReply != null) onSendReply(text, reply) else onSend(text)
                reply = null
            }, short, focus, if (onSticker != null) ({ stickers = true }) else null)
        }
    }
    selected?.let { message ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text(stringResource(R.string.message_hint)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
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
                    if (onEdit != null && message.mine && message.sticker == null &&
                        message.delivery !in setOf(ChatDelivery.FAILED, ChatDelivery.SENDING)) {
                        TextButton(onClick = { editing = message; selected = null }) { Text(stringResource(R.string.edit_message)) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                quote(message)
                selected = null
            }) { Text(stringResource(R.string.reply_message)) } },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("Close") } })
    }
    editing?.let { line ->
        var value by remember(line.id) { mutableStateOf(line.text) }
        var busy by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { if (!busy) editing = null }, title = { Text(stringResource(R.string.edit_message)) }, text = {
            Column {
                OutlinedTextField(value, { value = it.take(CHAT_TEXT_LIMIT); failed = false }, maxLines = 5, enabled = !busy)
                if (failed) Text(stringResource(R.string.edit_failed), color = Coral)
            }
        }, confirmButton = { TextButton(enabled = !busy && value.isNotBlank(), onClick = {
            busy = true
            scope.launch {
                if (onEdit?.invoke(line.id, value) == true) editing = null else failed = true
                busy = false
            }
        }) { Text(stringResource(if (busy) R.string.saving_edit else R.string.save_edit)) } },
            dismissButton = { TextButton(onClick = { editing = null }, enabled = !busy) { Text(stringResource(R.string.cancel_action)) } })
    }
    if (stickers) FormSheet(stringResource(R.string.movie_stickers), { stickers = false }) {
        Text(stringResource(R.string.gif_hint), color = TextSecondary, style = CineType.Caption)
        CHAT_STICKERS.keys.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                row.forEach { key ->
                    TextButton(modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 8.dp),
                        onClick = { onSticker?.invoke(key, reply); reply = null; stickers = false }) { Sticker(key) }
                }
            }
        }
    }
}

@Composable
private fun Composer(draft: String, onDraftChange: (String) -> Unit, onSend: (String) -> Unit,
    short: Boolean, focus: FocusRequester, stickers: (() -> Unit)?) {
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
            if (stickers != null) IconButton(onClick = stickers) { Icon(Icons.Rounded.EmojiEmotions, stringResource(R.string.stickers), tint = Lilac) }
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
                        if (draft.isEmpty()) Text(stringResource(R.string.message_hint), style = CineType.Body, color = TextSecondary, maxLines = 1)
                        field()
                    }
                })
            IconButton(onClick = ::submit, enabled = enabled, modifier = Modifier.size(48.dp).background(fill, CircleShape)) {
                Icon(Icons.Rounded.ArrowUpward, "Send", tint = if (enabled) Ink else TextSecondary)
            }
        }
    }
}

private fun ChatMessage.sameSenderAs(other: ChatMessage?): Boolean =
    other != null && mine == other.mine && id.substringBefore(':') == other.id.substringBefore(':')

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(message: ChatMessage, previous: ChatMessage?, next: ChatMessage?,
    onRetry: (String) -> Unit, onActions: () -> Unit, onReact: (String, String) -> Unit,
    onReply: () -> Unit, lowData: Boolean, onQuote: (String) -> Unit) {
    val mine = message.mine
    val newGroup = !message.sameSenderAs(previous)
    // Join only the sender-facing edge. A reaction row breaks the join, not the sender group.
    val topCorner = if (!newGroup && previous?.reactions.isNullOrEmpty()) 0.dp else 18.dp
    val bottomCorner = if (message.sameSenderAs(next) && message.reactions.isEmpty()) 0.dp else 5.dp
    val failed = mine && message.delivery == ChatDelivery.FAILED
    var drag by remember(message.id) { mutableFloatStateOf(0f) }
    val threshold = with(LocalDensity.current) { 48.dp.toPx() }
    val reply by rememberUpdatedState(onReply)
    Column(Modifier.fillMaxWidth().padding(start = if (mine) 40.dp else 0.dp, end = if (mine) 0.dp else 40.dp,
        top = if (newGroup && previous != null) 5.dp else 0.dp),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        if (!mine && newGroup && message.senderName != null) Text(message.senderName,
            Modifier.padding(start = 6.dp, top = 5.dp, bottom = 4.dp), style = CineType.Caption, color = Violet,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Surface(color = if (mine) Violet else InkCard,
            modifier = Modifier.offset { IntOffset(drag.roundToInt(), 0) }
                .pointerInput(message.id, threshold) {
                    detectHorizontalDragGestures(onDragCancel = { drag = 0f }, onDragEnd = {
                        if (abs(drag) >= threshold) reply()
                        drag = 0f
                    }) { change, dx ->
                        change.consume()
                        drag = (drag + dx).coerceIn(-threshold * 1.4f, threshold * 1.4f)
                    }
                }.combinedClickable(onClick = { if (failed) onRetry(message.id) },
                    onClickLabel = if (failed) stringResource(R.string.retry_message) else null,
                    onLongClickLabel = "Reply or react", onLongClick = onActions),
            shape = if (mine) RoundedCornerShape(18.dp, topCorner, bottomCorner, 18.dp)
                else RoundedCornerShape(topCorner, 18.dp, 18.dp, bottomCorner)) {
            Column(Modifier.padding(start = 14.dp, end = if (mine) 10.dp else 14.dp, top = 9.dp, bottom = 9.dp)) {
                message.reply?.let { quoted ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(Ink.copy(alpha = if (mine) .12f else .4f)).clickable { onQuote(quoted.id) }.padding(8.dp)) {
                        Text(quoted.name, style = CineType.Caption, color = if (mine) Ink else Violet, maxLines = 1)
                        Text(quoted.text, style = CineType.Caption, color = if (mine) Ink else TextSecondary,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(5.dp))
                }
                val ink = if (mine) Ink else TextPrimary
                MessageBody(message, lowData, ink)
                if (message.edited) Text(stringResource(R.string.edited), style = CineType.Caption, color = ink.copy(alpha = .78f))
            }
        }
        if (message.reactions.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            message.reactions.values.groupingBy { it }.eachCount().forEach { (emoji, count) ->
                FilterChip(selected = message.myReaction == emoji, onClick = { onReact(message.id, emoji) },
                    label = { Text("$emoji $count") })
            }
        }
    }
}

@Composable
private fun MessageBody(message: ChatMessage, lowData: Boolean, ink: Color) {
    val direction = LocalLayoutDirection.current
    var trailingSpace by remember(message.text) { mutableIntStateOf(0) }
    // Reserve the same space for every status so an acknowledgement can't reflow the text.
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.weight(1f, fill = false)) {
            when {
                message.sticker != null -> Sticker(message.sticker, ink)
                message.gifUrl != null -> SharedGif(message.gifUrl, lowData, ink)
                else -> Text(message.text, style = CineType.Body, color = ink,
                    onTextLayout = if (!message.mine) null else ({ layout ->
                        // Follow the last word even when an earlier line is much wider.
                        val last = layout.lineCount - 1
                        val gap = if (direction == LayoutDirection.Ltr) layout.size.width - layout.getLineRight(last)
                            else layout.getLineLeft(last)
                        trailingSpace = gap.roundToInt().coerceAtLeast(0)
                    }))
            }
        }
        if (message.mine) DeliveryMark(message.delivery, Modifier.offset { IntOffset(-trailingSpace, 0) })
    }
}

@Composable
private fun DeliveryMark(delivery: ChatDelivery, modifier: Modifier) {
    val (icon, label) = when (delivery) {
        ChatDelivery.SENDING -> Icons.Rounded.Schedule to R.string.sending
        ChatDelivery.SENT -> Icons.Rounded.Done to R.string.message_sent
        ChatDelivery.DELIVERED -> Icons.Rounded.DoneAll to R.string.message_delivered
        ChatDelivery.SEEN -> Icons.Rounded.DoneAll to R.string.message_seen
        ChatDelivery.FAILED -> Icons.Rounded.Error to R.string.message_failed
    }
    val status = stringResource(label)
    Icon(icon, contentDescription = null, modifier = modifier.size(19.dp).semantics { stateDescription = status },
        tint = when (delivery) {
            ChatDelivery.SEEN -> ReceiptGreen
            ChatDelivery.FAILED -> ReceiptRed
            else -> Ink.copy(alpha = .62f)
        })
}

@Composable
private fun Sticker(key: String, ink: Color = Lilac) {
    val label = CHAT_STICKERS[key] ?: return
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        MovieSticker(key)
        Text(label.substringAfter(' '), style = CineType.Caption, color = ink, textAlign = TextAlign.Center)
    }
}

@Composable
private fun SharedGif(url: String, lowData: Boolean, ink: Color) {
    val context = LocalContext.current.applicationContext
    var load by remember(url, lowData) { mutableStateOf(!lowData) }
    var failed by remember(url) { mutableStateOf(false) }
    if (!load || failed) {
        Text(stringResource(if (failed) R.string.gif_failed else R.string.load_gif), color = ink,
            modifier = Modifier.clickable { failed = false; load = true }.padding(10.dp))
        return
    }
    val loader = remember(context) { GifImages.loader(context) }
    val request = remember(url) { ImageRequest.Builder(context).data(url).size(480, 360)
        .diskCachePolicy(CachePolicy.DISABLED).memoryCachePolicy(CachePolicy.DISABLED).build() }
    AsyncImage(model = request, imageLoader = loader, contentDescription = "Shared GIF",
        modifier = Modifier.widthIn(max = 200.dp).height(136.dp), onError = { failed = true })
}

private object GifImages {
    private var instance: ImageLoader? = null
    fun loader(context: android.content.Context): ImageLoader = instance ?: ImageLoader.Builder(context)
        .okHttpClient {
            okhttp3.OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
                val response = chain.proceed(chain.request())
                val bytes = response.body?.contentLength() ?: -1L
                if (bytes !in 1L..8_388_608L) {
                    response.close()
                    throw java.io.IOException("GIF size unavailable or over 8 MB")
                }
                response
            }.build()
        }
        .components {
            if (android.os.Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory()) else add(GifDecoder.Factory())
        }.build().also { instance = it }
}
