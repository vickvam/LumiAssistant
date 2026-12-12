package com.vickvam.lumi.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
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

// ======================================================================
// Bahasa desain Lumi: latar "aurora" lembut + kartu kaca + aksen gradasi
// ======================================================================

@Composable
fun AuroraBackground(content: @Composable () -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.3f
    val bg = MaterialTheme.colorScheme.background
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(bg)) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val a = if (dark) 0.22f else 0.35f
            fun blob(color: Color, cx: Float, cy: Float, r: Float) = drawCircle(
                brush = Brush.radialGradient(listOf(color.copy(alpha = a), Color.Transparent), center = Offset(cx, cy), radius = r),
                radius = r, center = Offset(cx, cy),
            )
            blob(Color(0xFF6DBEFF), size.width * 0.05f, size.height * 0.02f, size.width * 0.9f)
            blob(Color(0xFF8E9CFF), size.width * 1.0f, size.height * 0.30f, size.width * 0.75f)
            blob(Color(0xFF5FE1E8), size.width * 0.15f, size.height * 0.95f, size.width * 0.85f)
        }
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onBackground,
        ) { content() }
    }
}

@Composable
fun glassColor(): Color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.82f)

@Composable
fun glassBorder(): Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)

fun Modifier.glass(shape: Shape, fill: Color, border: Color): Modifier =
    this.clip(shape).background(fill).border(1.dp, border, shape)

@Composable
fun GradientButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    androidx.compose.foundation.layout.Box(
        modifier.height(54.dp).clip(shape)
            .background(if (enabled) LumiColors.gradientH else Brush.horizontalGradient(listOf(Color(0x552F7DE1), Color(0x552F7DE1))))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Color.White.copy(alpha = if (enabled) 1f else 0.7f), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    }
}

@Composable
fun IconBadge(emoji: String, size: Dp = 40.dp, tint: Color? = null) {
    androidx.compose.foundation.layout.Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.32f))
            .background(if (tint != null) Brush.linearGradient(listOf(tint.copy(alpha = 0.25f), tint.copy(alpha = 0.12f))) else LumiColors.gradient),
        contentAlignment = Alignment.Center,
    ) { Text(emoji, fontSize = (size.value * 0.45f).sp) }
}

/**
 * Tombol teks bergaya pil. Menggantikan TextButton bawaan di seluruh aplikasi
 * supaya setiap tombol yang bisa ditekan punya bentuk yang jelas.
 */
@Composable
fun TextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val shape = RoundedCornerShape(50)
    val primary = MaterialTheme.colorScheme.primary
    androidx.compose.foundation.layout.Row(
        modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            .defaultMinSize(minHeight = 38.dp)
            .clip(shape)
            .background(primary.copy(alpha = if (enabled) 0.10f else 0.04f))
            .border(1.dp, primary.copy(alpha = if (enabled) 0.22f else 0.08f), shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides primary.copy(alpha = if (enabled) 1f else 0.4f),
        ) {
            androidx.compose.material3.ProvideTextStyle(MaterialTheme.typography.labelLarge) { content() }
        }
    }
}

/** Kontrol geser dua pilihan (dipakai untuk Solo / Team, tema, dll). */
@Composable
fun SegmentedPicker(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Row(
        modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp), glassColor(), glassBorder()).padding(4.dp),
    ) {
        options.forEach { (key, label) ->
            val sel = key == selected
            androidx.compose.foundation.layout.Box(
                Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(16.dp))
                    .then(if (sel) Modifier.background(LumiColors.gradientH) else Modifier)
                    .clickable { onSelect(key) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium, fontSize = 14.sp,
                    color = if (sel) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
