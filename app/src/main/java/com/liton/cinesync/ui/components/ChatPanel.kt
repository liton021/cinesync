package com.liton.cinesync.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.liton.cinesync.sync.ChatMessage
import com.liton.cinesync.sync.ChatDelivery
import com.liton.cinesync.ui.theme.*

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
) {
    val list = rememberLazyListState()
    val last = messages.lastOrNull()
    LaunchedEffect(last?.id) {
        // Leave people reading older messages in place when a reply arrives.
        if (last != null && (last.mine || list.firstVisibleItemIndex <= 1)) list.scrollToItem(0)
    }

    BoxWithConstraints(modifier.fillMaxWidth().clip(shape).background(InkRaised)) {
        val short = maxHeight < 190.dp
        Column(Modifier.fillMaxSize()) {
            if (!short) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(start = 18.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Forum, null, Modifier.size(20.dp), tint = Violet)
                    Spacer(Modifier.width(9.dp))
                    Text("Room chat", Modifier.weight(1f), style = CineType.Label, color = TextPrimary)
                    if (onClose != null) {
                        IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close chat", tint = TextSecondary) }
                    }
                }
            }
            if (messages.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                    if (!short) {
                        Text(
                            if (partnerPresent) "Say hello to start the conversation." else "Messages will appear here.",
                            style = CineType.Caption, color = TextSecondary, textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                // Reverse layout anchors the latest line above the keyboard as the viewport changes.
                LazyColumn(
                    state = list, reverseLayout = true,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.Bottom),
                ) {
                    itemsIndexed(messages.asReversed(), key = { _, message -> message.id }) { index, message ->
                        val previous = messages.getOrNull(messages.lastIndex - index - 1)
                        val newGroup = previous?.id?.substringBefore(':') != message.id.substringBefore(':')
                        MessageBubble(message, newGroup, onRetry)
                    }
                }
            }
            Composer(draft, onDraftChange, onSend, short)
        }
    }
}

@Composable
private fun Composer(draft: String, onDraftChange: (String) -> Unit, onSend: (String) -> Unit, short: Boolean) {
    val enabled = draft.isNotBlank()
    val fill by animateColorAsState(if (enabled) Violet else InkBorder, label = "Send availability")
    fun submit() {
        if (enabled) {
            onSend(draft.trim())
            onDraftChange("")
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (short) 6.dp else 12.dp),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        BasicTextField(
            value = draft, onValueChange = { onDraftChange(it.take(500)) },
            modifier = Modifier.weight(1f).background(InkCard, RoundedCornerShape(24.dp)),
            maxLines = if (short) 2 else 4,
            textStyle = CineType.Body.copy(color = TextPrimary), cursorBrush = SolidColor(Violet),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { submit() }),
            decorationBox = { field ->
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 17.dp, vertical = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (draft.isEmpty()) Text("Message", style = CineType.Body, color = TextSecondary, maxLines = 1)
                    field()
                }
            },
        )
        IconButton(onClick = ::submit, enabled = enabled, modifier = Modifier.size(48.dp).background(fill, CircleShape)) {
            Icon(Icons.Rounded.ArrowUpward, "Send", tint = if (enabled) Ink else TextSecondary)
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage, newGroup: Boolean, onRetry: (String) -> Unit) {
    val mine = message.mine
    Column(
        Modifier.fillMaxWidth().padding(start = if (mine) 40.dp else 0.dp, end = if (mine) 0.dp else 40.dp),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        if (!mine && newGroup && message.senderName != null) {
            Text(
                message.senderName, Modifier.padding(start = 6.dp, top = 5.dp, bottom = 4.dp),
                style = CineType.Caption, color = Violet, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Surface(
            color = if (mine) Violet else InkCard,
            shape = RoundedCornerShape(18.dp, 18.dp, if (mine) 5.dp else 18.dp, if (mine) 18.dp else 5.dp),
        ) {
            Text(
                message.text, Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                style = CineType.Body, color = if (mine) Ink else TextPrimary,
            )
        }
        if (mine) {
            Text(
                when (message.delivery) {
                    ChatDelivery.SENDING -> "Sending…"
                    ChatDelivery.SENT -> "Sent ✓"
                    ChatDelivery.DELIVERED -> "Delivered ✓✓"
                    ChatDelivery.FAILED -> "Failed · Tap to retry"
                },
                modifier = Modifier.padding(top = 3.dp, bottom = 3.dp)
                    .clickable(enabled = message.delivery == ChatDelivery.FAILED) { onRetry(message.id) }
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                style = CineType.Caption,
                color = when (message.delivery) {
                    ChatDelivery.DELIVERED -> Mint
                    ChatDelivery.FAILED -> Coral
                    else -> TextSecondary
                },
            )
        }
    }
}
