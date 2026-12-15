package com.liton.cinesync.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liton.cinesync.R
import com.liton.cinesync.ui.theme.*

/** Keep the artwork and form side by side when the phone is turned. */
@Composable
fun CinemaLayout(
    onOpenSettings: (() -> Unit)? = null,
    enabled: Boolean = true,
    compactArtwork: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val config = LocalConfiguration.current
    val wide = config.screenWidthDp >= 620 && config.screenWidthDp > config.screenHeightDp
    val scroll = rememberScrollState()
    val artwork: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier) {
            Image(
                painter = painterResource(R.drawable.movie_night),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                0f to Ink, .28f to Color.Transparent, .74f to Color.Transparent, 1f to Ink,
            )))
            Row(
                Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(painterResource(R.drawable.ic_cinesync), null, Modifier.size(31.dp))
                Spacer(Modifier.width(9.dp))
                Text(
                    "CineSync", style = CineType.H1, fontSize = 24.sp, lineHeight = 32.sp,
                    color = TextPrimary, modifier = Modifier.weight(1f),
                )
                if (onOpenSettings != null) {
                    OutlinedIconButton(
                        onClick = onOpenSettings, enabled = enabled,
                        border = BorderStroke(1.dp, Color.White.copy(.14f)),
                        colors = IconButtonDefaults.outlinedIconButtonColors(
                            containerColor = InkCard.copy(.68f), contentColor = TextPrimary,
                        ),
                    ) { Icon(Icons.Outlined.Settings, "Settings", Modifier.size(22.dp)) }
                }
            }
        }
    }
    Row(Modifier.fillMaxSize().background(Ink), horizontalArrangement = Arrangement.Center) {
        if (wide) artwork(Modifier.weight(1f).fillMaxHeight())
        Column(
            Modifier.then(if (wide) Modifier.weight(1.2f) else Modifier.widthIn(max = 520.dp))
                .fillMaxSize().verticalScroll(scroll),
            verticalArrangement = if (wide) Arrangement.Center else Arrangement.Top,
        ) {
            if (!wide) {
                val ratio = if (compactArtwork) 1.32f else 1.13f
                artwork(Modifier.fillMaxWidth().aspectRatio(ratio))
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(top = if (wide) 22.dp else 0.dp, bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
        }
    }
}

@Composable
fun CineAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    secondary: Boolean = false,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    val active = enabled || busy
    val background = when {
        !active -> InkCard
        secondary -> InkRaised
        else -> Violet
    }
    Surface(
        onClick = onClick, enabled = enabled && !busy,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp), color = background,
        contentColor = when {
            !active -> TextDisabled
            secondary -> TextPrimary
            else -> Ink
        },
        border = if (secondary) BorderStroke(1.dp, InkBorder) else null,
    ) {
        val sheen = if (active && !secondary) {
            Modifier.background(Brush.horizontalGradient(listOf(Color(0xFFC7B6FF), Violet, Color(0xFFA796FF))))
        } else Modifier
        Row(
            Modifier.then(sheen).heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(19.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
            } else if (icon != null) {
                Icon(icon, null, Modifier.size(22.dp))
            }
            Text(label, style = CineType.Label)
        }
    }
}

@Composable
fun NameField(
    name: String,
    onChange: (String) -> Unit,
    onSubmit: () -> Unit,
    autoFocus: Boolean = false,
) {
    val focus = remember { FocusRequester() }
    OutlinedTextField(
        value = name, onValueChange = { onChange(it.take(40)) },
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
        singleLine = true,
        placeholder = { Text("Display name") },
        leadingIcon = { Icon(Icons.Outlined.Person, null) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) onSubmit() }),
        shape = RoundedCornerShape(18.dp), colors = cineFieldColors(),
    )
    if (autoFocus) LaunchedEffect(focus) { focus.requestFocus() }
}

@Composable
fun cineFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = InkCard, unfocusedContainerColor = InkRaised,
    focusedBorderColor = Violet, unfocusedBorderColor = InkBorder,
    focusedLeadingIconColor = Violet, unfocusedLeadingIconColor = TextSecondary,
    focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary,
    cursorColor = Violet,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onDismissRequest = onDismiss,
        containerColor = InkRaised, contentColor = TextPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle(color = InkBorder) },
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp).padding(bottom = 24.dp),
        ) {
            Text(title, style = CineType.H1)
            Spacer(Modifier.height(16.dp))
            content()
        }
    }
}
