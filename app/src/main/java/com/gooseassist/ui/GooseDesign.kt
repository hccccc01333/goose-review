package com.gooseassist.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Compatibility names retain existing callers while sharing native visual roles.
@Composable
fun GradientTitle(text: String, style: TextStyle) {
    Text(text, style = style, color = MaterialTheme.colorScheme.onSurface)
}

@Composable
fun IconBubble(emoji: String, tint: Color, size: Dp = 42.dp) {
    val icon = when (emoji) {
        "🎭" -> Icons.Default.Face
        "⚙️" -> Icons.Default.Settings
        "📍", "🗺️" -> Icons.Default.LocationOn
        else -> Icons.Default.Info
    }
    Surface(Modifier.size(size), shape = RoundedCornerShape(12.dp), color = tint.copy(alpha = .09f)) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.padding(size * .24f))
    }
}

@Composable
fun PulsingDot(active: Boolean, color: Color) {
    Surface(Modifier.size(8.dp), shape = CircleShape, color = color.copy(alpha = if (active) 1f else .35f)) {}
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    GooseInfoCard(modifier = modifier, content = content)
}

@Composable
fun GradientButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, danger: Boolean = false) {
    Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary),
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp), contentPadding = PaddingValues(16.dp)) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun SlimProgress(progress: Float, color: Color, modifier: Modifier = Modifier) {
    LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = modifier.fillMaxWidth().height(6.dp),
        color = color, trackColor = color.copy(alpha = .12f))
}
