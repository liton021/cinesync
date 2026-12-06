package com.liton.cinesync.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liton.cinesync.ui.theme.*

/**
 * First-launch screen: asks for the user's name once, then never again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NameSetupScreen(onSave: (String) -> Unit) {
    var name by remember { mutableStateOf("") }

    Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(text = "CINESYNC", style = CineType.Display, color = TextPrimary)
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Watch together, wherever you are.",
                style = CineType.Body,
                color = TextSecondary,
            )

            Spacer(Modifier.height(40.dp))

            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = { Text("What should we call you?") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) onSave(name) }),
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Violet,
                    unfocusedBorderColor = InkBorder,
                    focusedLabelColor = Violet,
                    unfocusedLabelColor = TextSecondary,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    cursorColor = Violet,
                ),
            )

            Spacer(Modifier.height(20.dp))

            Button(
                onClick = { onSave(name) },
                enabled = name.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Violet,
                    disabledContainerColor = InkCard,
                ),
            ) {
                Text(
                    text = "Continue",
                    color = if (name.isNotBlank()) Ink else TextDisabled,
                    fontSize = 16.sp,
                )
            }
        }
    }
}
