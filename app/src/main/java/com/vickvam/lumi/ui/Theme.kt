package com.vickvam.lumi.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vickvam.lumi.R

object LumiColors {
    val Sky = Color(0xFF8FD0FF)
    val Blue = Color(0xFF2F7DE1)
    val Deep = Color(0xFF1B5FBF)
    val gradient = Brush.linearGradient(listOf(Sky, Blue))
    val gradientH = Brush.horizontalGradient(listOf(Color(0xFF6DBEFF), Blue))
}

private val Light = lightColorScheme(
    primary = LumiColors.Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD9ECFF),
    onPrimaryContainer = Color(0xFF0B3C7A),
    secondary = Color(0xFF4AA8F0),
    secondaryContainer = Color(0xFFE3F2FF),
    onSecondaryContainer = Color(0xFF0B3C7A),
    background = Color(0xFFF4F9FF),
    surface = Color(0xFFF4F9FF),
    surfaceVariant = Color(0xFFE6F0FB),
    onSurfaceVariant = Color(0xFF4A5A70),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFEFF6FF),
    outline = Color(0xFFB5C8DE),
    outlineVariant = Color(0xFFD5E2F0),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF7CC4FF),
    onPrimary = Color(0xFF00315F),
    primaryContainer = Color(0xFF16477F),
    onPrimaryContainer = Color(0xFFD9ECFF),
    secondary = Color(0xFF8FD0FF),
    secondaryContainer = Color(0xFF1B3550),
    onSecondaryContainer = Color(0xFFD9ECFF),
    background = Color(0xFF0E1520),
    surface = Color(0xFF0E1520),
    surfaceVariant = Color(0xFF1B2533),
    onSurfaceVariant = Color(0xFFA9B8CC),
    surfaceContainer = Color(0xFF162030),
    surfaceContainerHigh = Color(0xFF1C2838),
    outline = Color(0xFF3D4D63),
    outlineVariant = Color(0xFF2A3647),
)

@Composable
fun LumiTheme(mode: String, content: @Composable () -> Unit) {
    val dark = when (mode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}

@Composable
fun LumiLogo(size: Dp = 40.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(LumiColors.gradient),
        contentAlignment = Alignment.Center,
    ) {
        Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = "Lumi", modifier = Modifier.size(size * 1.5f))
    }
}
