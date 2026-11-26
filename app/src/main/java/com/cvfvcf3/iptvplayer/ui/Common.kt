package com.cvfvcf3.iptvplayer.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Bg = Color(0xFF0E0E12)
val Card = Color(0xFF1A1A23)
val CardHi = Color(0xFF2A2A38)
val Accent = Color(0xFF8B7BFF)
val Dim = Color(0xFF9A9AAE)

@Composable
fun IptvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent, onPrimary = Color.White,
            background = Bg, onBackground = Color.White,
            surface = Card, onSurface = Color.White,
            surfaceVariant = CardHi
        ),
        content = content
    )
}

/** Visible focus state for D-pad: white border + slight scale. Place BEFORE clickable. */
fun Modifier.tvFocus(shape: Shape = RoundedCornerShape(10.dp)): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.04f else 1f, label = "focusScale")
    Modifier
        .onFocusChanged { focused = it.isFocused }
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .border(3.dp, if (focused) Color.White else Color.Transparent, shape)
}

@OptIn(ExperimentalFoundationApi::class)
fun Modifier.tvClickable(
    shape: Shape = RoundedCornerShape(10.dp),
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier = this.tvFocus(shape).clip(shape).combinedClickable(onClick = onClick, onLongClick = onLongClick)

@Composable
fun TvButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.tvFocus(RoundedCornerShape(50)),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        colors = ButtonDefaults.buttonColors(containerColor = CardHi, contentColor = Color.White)
    ) { Text(text, maxLines = 1, fontSize = 14.sp) }
}

@Composable
fun TvChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier
            .tvClickable(shape, onClick = onClick)
            .background(if (selected) Accent else CardHi)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) { Text(label, color = Color.White, maxLines = 1, fontSize = 14.sp) }
}

@Composable
fun PinDialog(
    title: String,
    check: (String) -> Boolean,
    onOk: (String) -> Unit,
    onDismiss: () -> Unit,
    errorText: String = "Wrong PIN"
) {
    var pin by remember { mutableStateOf("") }
    var err by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = pin,
                onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) { pin = it; err = false } },
                singleLine = true,
                isError = err,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                supportingText = { if (err) Text(errorText) },
                modifier = Modifier.focusRequester(focus)
            )
        },
        confirmButton = {
            TvButton("OK") { if (check(pin)) onOk(pin) else { err = true; pin = "" } }
        },
        dismissButton = { TvButton("Cancel", onClick = onDismiss) }
    )
}
