package com.liton.cinesync.ui.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.liton.cinesync.ui.components.CineAction
import com.liton.cinesync.ui.components.CinemaLayout
import com.liton.cinesync.ui.components.NameField
import com.liton.cinesync.ui.theme.*

@Composable
fun NameSetupScreen(onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val submit = { onSave(name.trim()) }
    CinemaLayout {
        Text(
            buildAnnotatedString {
                append("Watch together.\n")
                withStyle(SpanStyle(color = Violet)) { append("From anywhere.") }
            },
            style = CineType.Display, color = TextPrimary, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(14.dp))
        Text("What should your friends call you?", style = CineType.Body, color = TextSecondary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(26.dp))
        NameField(name, { name = it }, submit)
        Spacer(Modifier.height(14.dp))
        CineAction("Continue", submit, icon = Icons.AutoMirrored.Rounded.ArrowForward, enabled = name.isNotBlank())
    }
}
