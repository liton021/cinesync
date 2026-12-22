package com.liton.cinesync.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import com.liton.cinesync.R
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.liton.cinesync.ui.components.CineAction
import com.liton.cinesync.ui.components.cineFieldColors
import com.liton.cinesync.ui.theme.*
import com.liton.cinesync.web.PlayerWebView
import com.liton.cinesync.data.SavedPage
import com.liton.cinesync.sync.validVideoUrl
import kotlinx.coroutines.delay

private data class Shortcut(val name: String, val url: String, val icon: ImageVector, val color: Color)

private val shortcuts = listOf(
    Shortcut("YouTube", "https://m.youtube.com", Icons.Rounded.SmartDisplay, Coral),
    Shortcut("Internet Archive", "https://archive.org/details/movies", Icons.Rounded.AccountBalance, Mint),
    Shortcut("Plex", "https://app.plex.tv", Icons.Rounded.Movie, Amber),
    Shortcut("Jellyfin demo", "https://demo.jellyfin.org", Icons.Rounded.VideoLibrary, Violet),
)

/** The browser keeps its own page history even when the shortcut list is open. */
@Composable
fun BrowserScreen(
    webView: PlayerWebView,
    initialUrl: String,
    onBackToRoom: () -> Unit,
    onOpenInPlayer: (String) -> Unit,
    favourites: List<SavedPage> = emptyList(),
    history: List<SavedPage> = emptyList(),
    onFavourite: ((String, String) -> Unit)? = null,
    onClearHistory: () -> Unit = {},
) {
    val focus = LocalFocusManager.current
    val clipboard = LocalClipboardManager.current
    fun currentPage() = webView.currentUrl()?.takeUnless { it == "about:blank" }.orEmpty()
    var page by remember { mutableStateOf(currentPage()) }
    var address by remember { mutableStateOf(page.ifEmpty { initialUrl }) }
    var editing by remember { mutableStateOf(false) }
    var showLinks by remember { mutableStateOf(page.isEmpty()) }
    var invalid by remember { mutableStateOf(false) }
    var back by remember { mutableStateOf(webView.canGoBack()) }
    var forward by remember { mutableStateOf(webView.canGoForward()) }
    var progress by remember { mutableIntStateOf(100) }

    LaunchedEffect(webView) {
        webView.setCinemaMode(false)
        while (true) {
            val current = currentPage()
            if (current != page) {
                page = current
                if (!editing && !showLinks) address = page
            }
            back = webView.canGoBack()
            forward = webView.canGoForward()
            progress = webView.webView().progress
            delay(300)
        }
    }

    fun edit(text: String) {
        editing = true
        address = text.take(4096)
        invalid = false
    }

    fun returnToPage() {
        focus.clearFocus()
        editing = false
        invalid = false
        showLinks = false
        address = page
    }

    fun open(input: String, inRoom: Boolean = false) {
        val url = webView.normalizeUrl(input)
        if (url == null) {
            invalid = true
            return
        }
        if (inRoom) {
            focus.clearFocus()
            onOpenInPlayer(url)
        } else {
            returnToPage()
            address = url
            webView.load(url)
        }
    }

    Column(Modifier.fillMaxSize().background(Ink), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.fillMaxWidth().padding(end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBackToRoom) { Icon(Icons.Rounded.Close, "Back to room", tint = TextPrimary) }
            OutlinedTextField(
                value = address, onValueChange = ::edit, singleLine = true, isError = invalid,
                modifier = Modifier.weight(1f), shape = RoundedCornerShape(18.dp), colors = cineFieldColors(),
                placeholder = { Text("Paste a link", maxLines = 1) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { open(address) }),
                trailingIcon = {
                    if (address.isEmpty()) {
                        IconButton(onClick = { clipboard.getText()?.text?.trim()?.let(::edit) }) {
                            Icon(Icons.Rounded.ContentPaste, "Paste link", tint = Violet)
                        }
                    } else {
                        IconButton(onClick = { edit("") }) { Icon(Icons.Rounded.Cancel, "Clear link", tint = TextSecondary) }
                    }
                },
            )
            TextButton(onClick = { open(address) }, enabled = address.isNotBlank()) { Text("Go") }
        }
        if (invalid) Text("Enter a valid web address.", style = CineType.Caption, color = Coral)
        val landing = showLinks || (page.isEmpty() && address.isBlank())
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(
                factory = { webView.apply { (parent as? android.view.ViewGroup)?.removeView(this) } },
                modifier = Modifier.fillMaxSize(),
            )
            if (landing) {
                Surface(Modifier.fillMaxSize(), color = Ink) {
                    Shortcuts({ open(it) }, favourites, history, onFavourite, onClearHistory)
                }
            } else if (progress in 1..99) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(3.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (!landing) {
                if (onFavourite != null) IconButton(onClick = { onFavourite(page, webView.webView().title.orEmpty()) }, enabled = validVideoUrl(page)) {
                    val saved = favourites.any { it.url == page }
                    Icon(if (saved) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                        stringResource(if (saved) R.string.remove_favourite else R.string.add_favourite), tint = if (saved) Amber else TextPrimary)
                }
                IconButton(onClick = { returnToPage(); webView.goBack() }, enabled = back) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous web page")
                }
                IconButton(onClick = { returnToPage(); webView.goForward() }, enabled = forward) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Next web page")
                }
                IconButton(onClick = { returnToPage(); webView.reload() }) { Icon(Icons.Rounded.Refresh, "Reload page") }
                IconButton(onClick = { showLinks = true }) { Icon(Icons.Rounded.GridView, "Quick links") }
            } else if (page.isNotBlank()) {
                IconButton(onClick = ::returnToPage) { Icon(Icons.Rounded.Language, "Return to web page") }
            }
            CineAction(
                if (landing) stringResource(R.string.open_in_room) else "Watch",
                onClick = {
                    val target = if (editing || landing) address else currentPage().ifBlank { address }
                    open(target, inRoom = true)
                },
                modifier = Modifier.weight(1f, fill = false).widthIn(max = 540.dp),
                icon = if (landing) Icons.Rounded.PlayArrow else null, enabled = address.isNotBlank(),
            )
        }
    }
}

@Composable
private fun Shortcuts(onPick: (String) -> Unit, favourites: List<SavedPage>, history: List<SavedPage>,
    onFavourite: ((String, String) -> Unit)?, onClearHistory: () -> Unit) {
    var showHistory by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text(stringResource(R.string.clear_question)) },
        text = { Text(stringResource(R.string.clear_hint)) },
        confirmButton = { TextButton(onClick = { onClearHistory(); confirmClear = false }) { Text(stringResource(R.string.clear_history)) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel_action)) } })
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 540.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 22.dp),
        ) {
            Text("Find a video", style = CineType.H1, color = TextPrimary)
            Spacer(Modifier.height(8.dp))
            Text("Paste a link above or browse a site to choose what to watch.", style = CineType.Body, color = TextSecondary)
            Spacer(Modifier.height(22.dp))
            if (onFavourite != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(!showHistory, { showHistory = false }, label = { Text(stringResource(R.string.favourites)) })
                    FilterChip(showHistory, { showHistory = true }, label = { Text(stringResource(R.string.history)) })
                }
                val pages = if (showHistory) history else favourites
                if (pages.isEmpty()) Text(stringResource(if (showHistory) R.string.no_visits else R.string.favourites_hint),
                    style = CineType.Caption, color = TextSecondary)
                if (showHistory && history.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text(stringResource(R.string.clear_history)) }
                pages.forEach { page ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(page.url) }.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(page.title, maxLines = 1, style = CineType.Label, color = TextPrimary)
                            Text(android.net.Uri.parse(page.url).host.orEmpty(), maxLines = 1, style = CineType.Caption, color = TextSecondary)
                        }
                        val saved = favourites.any { it.url == page.url }
                        IconButton(onClick = { onFavourite(page.url, page.title) }) { Icon(
                            if (saved) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                            stringResource(if (saved) R.string.remove_favourite else R.string.add_favourite), tint = if (saved) Amber else TextSecondary) }
                    }
                }
                Spacer(Modifier.height(20.dp))
                Text("Quick links", style = CineType.H2, color = TextPrimary)
                Spacer(Modifier.height(10.dp))
            }
            Surface(shape = RoundedCornerShape(22.dp), color = InkRaised) {
                Column {
                    shortcuts.forEachIndexed { index, link ->
                        if (index > 0) HorizontalDivider(Modifier.padding(start = 68.dp), color = InkCard)
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(link.url) }.padding(horizontal = 16.dp, vertical = 15.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(40.dp).background(link.color.copy(.12f), RoundedCornerShape(13.dp)),
                                contentAlignment = Alignment.Center,
                            ) { Icon(link.icon, null, tint = link.color) }
                            Text(link.name, Modifier.weight(1f).padding(horizontal = 12.dp), style = CineType.Label, color = TextPrimary)
                            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = TextSecondary)
                        }
                    }
                }
            }
        }
    }
}
