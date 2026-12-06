package dev.cinesync.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cinesync.ui.theme.*

/**
 * Settings page. The layout is in place; the options themselves will be
 * filled in once the final list is decided.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    displayName: String,
    onBack: () -> Unit,
    onRename: (String) -> Unit,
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
            SectionLabel("ABOUT")
            PlaceholderCard("Cinesync v0.2.0 · Synchronized watch-together for two.")
        }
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
