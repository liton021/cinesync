package com.liton.cinesync.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.liton.cinesync.ui.ScreenShape
import com.liton.cinesync.ui.theme.*
import com.liton.cinesync.sync.PlayerCommand
import com.liton.cinesync.web.PlayerWebView
import kotlinx.coroutines.delay

/**
 * Browser navigation and app navigation are separate:
 * - the top-left arrow returns to the room
 * - Back/Forward below navigate the WebView's page history
 * - Reload refreshes the current web page
 */
@Composable
fun BrowserScreen(
    webView: PlayerWebView,
    initialUrl: String,
    onBackToRoom: () -> Unit,
    onOpenInPlayer: (String) -> Unit,
) {
    var urlText by remember { mutableStateOf(initialUrl) }
    var editingUrl by remember { mutableStateOf(false) }
    val isEditingUrl by rememberUpdatedState(editingUrl)
    var canGoBack by remember { mutableStateOf(webView.canGoBack()) }
    var canGoForward by remember { mutableStateOf(webView.canGoForward()) }

    // In a wide (landscape) window the two toolbars and the action button
    // would eat most of the height, so they all shrink and the page keeps the
    // room that matters.
    val configuration = LocalConfiguration.current
    val compact = ScreenShape.isWide(configuration.screenWidthDp, configuration.screenHeightDp)

    LaunchedEffect(webView) {
        webView.send(PlayerCommand.SetCinemaMode(false))
    }

    val quickLinks = listOf(
        "YouTube" to "https://m.youtube.com",
        "Internet Archive" to "https://archive.org/details/movies",
        "Plex" to "https://app.plex.tv",
        "Jellyfin demo" to "https://demo.jellyfin.org",
    )

    // Keep the address bar and history buttons in sync with link navigation.
    LaunchedEffect(webView) {
        while (true) {
            webView.currentUrl()?.let { current ->
                if (!isEditingUrl && current != "about:blank") urlText = current
            }
            canGoBack = webView.canGoBack()
            canGoForward = webView.canGoForward()
            delay(300)
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
        Column(modifier = Modifier.fillMaxSize()) {
            // App navigation and address bar.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 48.dp else 56.dp)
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
                    onValueChange = {
                        urlText = it
                        editingUrl = true
                    },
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
                Spacer(Modifier.width(6.dp))
                Button(
                    onClick = {
                        val target = urlText.trim()
                        if (target.isNotEmpty()) {
                            webView.load(target)
                            editingUrl = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Violet),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.padding(end = 8.dp),
                ) {
                    Text("Go", color = Ink)
                }
            }

            // Web-page navigation controls: separate from the app's Back arrow.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 40.dp else 48.dp)
                    .background(InkRaised)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        if (webView.goBack()) editingUrl = false
                    },
                    enabled = canGoBack,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Previous web page",
                        tint = if (canGoBack) TextPrimary else TextDisabled,
                    )
                }
                IconButton(
                    onClick = {
                        if (webView.goForward()) editingUrl = false
                    },
                    enabled = canGoForward,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = "Next web page",
                        tint = if (canGoForward) TextPrimary else TextDisabled,
                    )
                }
                IconButton(onClick = {
                    webView.reload()
                    editingUrl = false
                }) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Reload page",
                        tint = TextPrimary,
                    )
                }

                Spacer(Modifier.width(4.dp))
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Quick links are a convenience, and in a short landscape
                    // window they cost more height than they are worth.
                    if (!compact) {
                        quickLinks.forEach { (label, link) ->
                            SuggestionChip(
                                onClick = {
                                    urlText = link
                                    editingUrl = false
                                    webView.load(link)
                                },
                                label = { Text(label, fontSize = 12.sp) },
                                colors = SuggestionChipDefaults.suggestionChipColors(
                                    labelColor = TextSecondary,
                                    containerColor = InkCard,
                                ),
                                border = BorderStroke(1.dp, InkBorder),
                            )
                        }
                    }
                }
            }

            // The same WebView instance is displayed in the room and browser.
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

            Button(
                onClick = {
                    val current = webView.currentUrl() ?: urlText.trim()
                    if (current.isNotBlank() && current != "about:blank") {
                        onOpenInPlayer(current)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(if (compact) 8.dp else 12.dp)
                    .height(if (compact) 44.dp else 50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Violet),
            ) {
                Text("Open in Player", color = Ink, fontSize = 15.sp)
            }
        }
    }
}
