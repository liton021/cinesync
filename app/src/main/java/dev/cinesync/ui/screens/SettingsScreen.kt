package dev.cinesync.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cinesync.data.AdBlockMode
import dev.cinesync.ui.theme.*
import dev.cinesync.web.AdBlockController

/**
 * Settings page: profile, playback placeholder, and the ad-blocking picker.
 *
 * The picker is additive — Built-in filters on-device, DNS routes lookups
 * through AdGuard, Both does the two together — and the note under it says
 * plainly what each mode can and cannot see.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    displayName: String,
    adBlockMode: AdBlockMode,
    onBack: () -> Unit,
    onRename: (String) -> Unit,
    onAdBlockModeChange: (AdBlockMode) -> Unit,
) {
    var name by remember(displayName) { mutableStateOf(displayName) }
    var editingName by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = Ink,
        topBar = {
            TopAppBar(
                title = { Text("Settings", style = CineType.H2, color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = TextPrimary,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Ink),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp),
        ) {
            Spacer(Modifier.height(10.dp))

            SectionLabel("PROFILE")

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = InkRaised,
                border = BorderStroke(1.dp, InkBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Display name", style = CineType.Caption, color = TextSecondary)
                        Spacer(Modifier.height(4.dp))
                        if (editingName) {
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it.take(40) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Violet,
                                    unfocusedBorderColor = InkBorder,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                ),
                            )
                        } else {
                            Text(name.ifBlank { "Movie fan" }, style = CineType.H2, color = TextPrimary)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    TextButton(
                        onClick = {
                            if (editingName) {
                                onRename(name)
                                editingName = false
                            } else {
                                editingName = true
                            }
                        },
                    ) {
                        Text(
                            text = if (editingName) "Save" else "Edit",
                            color = Violet,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            Spacer(Modifier.height(26.dp))
            SectionLabel("PLAYBACK")
            PlaceholderCard("Sync tolerance, drift correction and manual-mode preferences will live here.")

            Spacer(Modifier.height(26.dp))
            SectionLabel("AD BLOCKING")

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = InkRaised,
                border = BorderStroke(1.dp, InkBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val modes = AdBlockMode.entries
                    modes.forEachIndexed { index, mode ->
                        AdBlockRow(
                            mode = mode,
                            selected = mode == adBlockMode,
                            onClick = { onAdBlockModeChange(mode) },
                        )
                        if (index != modes.lastIndex) {
                            HorizontalDivider(color = InkBorder)
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = adBlockNote(adBlockMode),
                style = CineType.Caption,
                color = TextSecondary,
            )

            Spacer(Modifier.height(26.dp))
            SectionLabel("ABOUT")
            PlaceholderCard("Cinesync v0.2.8 · Synchronized watch-together for two.")
        }
    }
}

@Composable
private fun AdBlockRow(mode: AdBlockMode, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = mode.label,
                style = CineType.Body,
                color = if (selected) TextPrimary else TextSecondary,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
            Spacer(Modifier.height(2.dp))
            Text(text = mode.blurb, style = CineType.Caption, color = TextDisabled)
        }
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = "Selected",
                tint = Violet,
            )
        }
    }
}

/** Plain-language description of what the current mode does and does not see. */
private fun adBlockNote(mode: AdBlockMode): String {
    val dnsWarning = if (mode.usesDoh && !AdBlockController.isSupported) {
        " This phone runs Android 8 or older, so DNS mode falls back to the built-in list."
    } else {
        ""
    }
    return when (mode) {
        AdBlockMode.OFF ->
            "Nothing is filtered. Sites see the same requests any other browser would make."

        AdBlockMode.BUILT_IN ->
            "Built-in mode compares subresource requests with a bundled list of ad and tracker " +
                "hosts, on the device. Nothing is sent anywhere. It cannot block ads served from " +
                "the site's own domain, or fake download buttons that are ordinary page markup."

        AdBlockMode.DNS ->
            "DNS mode sends the domains you visit to AdGuard DNS " +
                "(dns.adguard-dns.com/dns-query) so ads, trackers and phishing hosts can be " +
                "dropped before a connection is made. The video itself still loads from the site " +
                "you opened. Only Cinesync's WebViews use this resolver; the phone's system DNS " +
                "and other apps are untouched.$dnsWarning"

        AdBlockMode.BOTH ->
            "Both modes at once: the on-device list plus AdGuard DNS-over-HTTPS. Strongest " +
                "filtering, and the DNS provider sees which domains are looked up. The video " +
                "still loads from the site you opened, and the phone's system DNS is " +
                "unchanged.$dnsWarning"
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text = text, style = CineType.Caption, color = TextDisabled)
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun PlaceholderCard(text: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = InkRaised,
        border = BorderStroke(1.dp, InkBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            style = CineType.Body,
            color = TextSecondary,
            modifier = Modifier.padding(16.dp),
        )
    }
}