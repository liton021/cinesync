package dev.cinesync.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.cinesync.ui.theme.*
import dev.cinesync.web.PlayerWebView

/**
 * A real browser surface that shares the room's WebView instance, so whatever
 * the user opens here is what plays in the room.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    webView: PlayerWebView,
    initialUrl: String,
    onBackToRoom: () -> Unit,
    onOpenInPlayer: (String) -> Unit,
) {
    var urlText by remember { mutableStateOf(initialUrl) }

    val quickLinks = listOf(
        "YouTube" to "https://m.youtube.com",
        "Internet Archive" to "https://archive.org/details/movies",
        "Plex" to "https://app.plex.tv",
        "Jellyfin demo" to "https://demo.jellyfin.org",
    )

    Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
        Column(modifier = Modifier.fillMaxSize()) {

            // ── Top bar ─────────────────────────────────────────────────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .background(InkRaised),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBackToRoom) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to room",
                        tint = TextPrimary,
                    )
                }
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    placeholder = { Text("Paste a link", color = TextDisabled) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Violet,
                        unfocusedBorderColor = InkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        cursorColor = Violet,
                    ),
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        val target = urlText.trim()
                        if (target.isNotEmpty()) {
                            webView.load(target)
                            urlText = target
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Violet),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.padding(end = 8.dp),
                ) {
                    Text("Go", color = Ink)
                }
            }

            // ── Quick links ─────────────────────────────────────────────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Ink)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                quickLinks.forEach { (label, link) ->
                    SuggestionChip(
                        onClick = {
                            urlText = link
                            webView.load(link)
                        },
                        label = { Text(label, fontSize = 13.sp) },
                        colors = SuggestionChipDefaults.suggestionChipColors(
                            labelColor = TextSecondary,
                            containerColor = InkCard,
                        ),
                        border = SuggestionChipDefaults.suggestionChipBorder(
                            borderColor = InkBorder,
                        ),
                    )
                }
            }

            // ── The shared WebView ─────────────────────────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Ink),
            ) {
                AndroidView(
                    factory = { _ ->
                        webView.apply {
                            (parent as? android.view.ViewGroup)?.removeView(this)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // ── Open in the player ─────────────────────────────────────────
            Button(
                onClick = {
                    val current = webView.currentUrl() ?: urlText.trim()
                    if (current.isNotBlank()) onOpenInPlayer(current)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Violet),
            ) {
                Text("Open in Player", color = Ink, fontSize = 15.sp)
            }
        }
    }
}
