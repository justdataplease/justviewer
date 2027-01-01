@file:OptIn(ExperimentalTextApi::class)

package com.justdataplease.justviewer.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.justdataplease.justviewer.R

// Albert Sans and the corner radii of Just a Toolbox, so the suite reads as one family.
private fun albert(weight: Int) = Font(
    R.font.albert_sans,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val AlbertSans = FontFamily(albert(400), albert(500), albert(600), albert(700), albert(800))

private fun TextStyle.albert(weight: Int) = copy(fontFamily = AlbertSans, fontWeight = FontWeight(weight))

private val ViewerTypography = Typography().run {
    copy(
        displayLarge = displayLarge.albert(800), displayMedium = displayMedium.albert(800), displaySmall = displaySmall.albert(800),
        headlineLarge = headlineLarge.albert(800), headlineMedium = headlineMedium.albert(800), headlineSmall = headlineSmall.albert(800),
        titleLarge = titleLarge.albert(700), titleMedium = titleMedium.albert(700), titleSmall = titleSmall.albert(700),
        bodyLarge = bodyLarge.albert(500), bodyMedium = bodyMedium.albert(500), bodySmall = bodySmall.albert(500),
        labelLarge = labelLarge.albert(700), labelMedium = labelMedium.albert(600), labelSmall = labelSmall.albert(600),
    )
}

val PanelShape = RoundedCornerShape(24.dp)
val ControlShape = RoundedCornerShape(16.dp)

private val ViewerShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = ControlShape,
    medium = PanelShape,
    large = PanelShape,
    extraLarge = PanelShape,
)

/** Graphite for primary actions, the app's coral for selection and highlights. */
val Graphite = Color(0xFF1C1F22)
val Coral = Color(0xFFFF8A73)
val CoralDeep = Color(0xFF9A3A27)

private val Light = lightColorScheme(
    primary = Graphite, onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE2DA), onPrimaryContainer = Color(0xFF3B0D04), inversePrimary = Coral,
    secondary = CoralDeep, onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE2DA), onSecondaryContainer = Color(0xFF3B0D04),
    tertiary = Color(0xFF416559), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD8EBE2), onTertiaryContainer = Color(0xFF173C30),
    background = Color(0xFFF5F6F7), onBackground = Color(0xFF15181B),
    surface = Color(0xFFF5F6F7), onSurface = Color(0xFF15181B),
    surfaceVariant = Color(0xFFEEF0F2), onSurfaceVariant = Color(0xFF5B636B),
    surfaceTint = Color.Transparent, inverseSurface = Graphite, inverseOnSurface = Color(0xFFF1F2F4),
    surfaceBright = Color.White, surfaceDim = Color(0xFFDCE0E3),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAFAFB),
    surfaceContainer = Color(0xFFF0F1F3), surfaceContainerHigh = Color(0xFFE9EBEE), surfaceContainerHighest = Color(0xFFE2E5E8),
    outline = Color(0xFF7D868E), outlineVariant = Color(0xFFD5DADF), scrim = Color.Black,
    error = Color(0xFFB3261E), onError = Color.White, errorContainer = Color(0xFFFDE2DF), onErrorContainer = Color(0xFF410E0B),
)

private val Dark = darkColorScheme(
    primary = Coral, onPrimary = Color(0xFF3B0D04),
    primaryContainer = Color(0xFF5C2417), onPrimaryContainer = Color(0xFFFFDAD1), inversePrimary = CoralDeep,
    secondary = Color(0xFFE7BDB2), onSecondary = Color(0xFF442A23),
    secondaryContainer = Color(0xFF5D4038), onSecondaryContainer = Color(0xFFFFDAD1),
    tertiary = Color(0xFFB1D1C2), onTertiary = Color(0xFF173C30),
    tertiaryContainer = Color(0xFF2F5345), onTertiaryContainer = Color(0xFFD8EBE2),
    background = Color(0xFF121416), onBackground = Color(0xFFE5EAED),
    surface = Color(0xFF121416), onSurface = Color(0xFFE5EAED),
    surfaceVariant = Color(0xFF2E3438), onSurfaceVariant = Color(0xFFBDC5CB),
    surfaceTint = Color.Transparent, inverseSurface = Color(0xFFE5EAED), inverseOnSurface = Color(0xFF20272C),
    surfaceBright = Color(0xFF383D41), surfaceDim = Color(0xFF121416),
    surfaceContainerLowest = Color(0xFF0D0F10), surfaceContainerLow = Color(0xFF1A1D20),
    surfaceContainer = Color(0xFF1E2225), surfaceContainerHigh = Color(0xFF282C30), surfaceContainerHighest = Color(0xFF33373B),
    outline = Color(0xFF8B949B), outlineVariant = Color(0xFF3F464B), scrim = Color.Black,
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005), errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
)

/** Selection and highlight colour that reads on both schemes. */
val ColorSchemeAccent: Color @Composable get() = if (isSystemInDarkTheme()) Coral else CoralDeep

@Composable
fun ViewerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = ViewerTypography,
        shapes = ViewerShapes,
        content = content,
    )
}

/** Keeps the phone awake while [on]: timed lyrics, slideshows and videos. */
@Composable
fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

/** The launcher glyph on a graphite tile, as in every suite header. */
@Composable
fun BrandTile(size: Dp = 34.dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(Graphite),
        contentAlignment = Alignment.Center,
    ) {
        // The adaptive-icon foreground keeps its glyph in the middle 44%, so draw it larger than the tile.
        Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.requiredSize(size * 1.5f))
    }
}
