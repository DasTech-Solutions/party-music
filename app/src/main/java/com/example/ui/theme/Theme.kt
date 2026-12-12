package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.core.model.ThemeMode

private val SyncPartyDarkColorScheme = darkColorScheme(
    primary = ElectricViolet,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF282266),
    onPrimaryContainer = Color(0xFFE4E0FF),
    secondary = LuminousCyan,
    onSecondary = Color(0xFF002925),
    secondaryContainer = Color(0xFF0A393A),
    onSecondaryContainer = Color(0xFFA7FFF5),
    tertiary = SyncSuccess,
    onTertiary = Color(0xFF002417),
    background = MidnightBg,
    onBackground = TextPrimaryDark,
    surface = MidnightSecondaryBg,
    onSurface = TextPrimaryDark,
    surfaceVariant = MidnightSurface,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = MidnightBg,
    surfaceContainerLow = MidnightSecondaryBg,
    surfaceContainer = MidnightSurface,
    surfaceContainerHigh = MidnightSurfaceElevated,
    surfaceContainerHighest = Color(0xFF253754),
    outline = MidnightBorder,
    outlineVariant = Color(0xFF1B2940),
    error = SyncError,
    onError = Color.White,
    errorContainer = Color(0xFF4B1620),
    onErrorContainer = Color(0xFFFFD9DD)
)

private val SyncPartyLightColorScheme = lightColorScheme(
    primary = ElectricViolet,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE7E4FF),
    onPrimaryContainer = Color(0xFF1F166E),
    secondary = LuminousCyanDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCFFAF5),
    onSecondaryContainer = Color(0xFF003732),
    tertiary = Color(0xFF16996A),
    onTertiary = Color.White,
    background = LightBg,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightBg,
    surfaceContainer = LightSecondaryBg,
    surfaceContainerHigh = LightSurfaceVariant,
    outline = Color(0xFFC5D0E4),
    outlineVariant = Color(0xFFDAE2F0),
    error = Color(0xFFD93848),
    onError = Color.White
)

val SyncPartyShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun SyncPartyTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val useDarkTheme = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = if (useDarkTheme) SyncPartyDarkColorScheme else SyncPartyLightColorScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !useDarkTheme
                    isAppearanceLightNavigationBars = !useDarkTheme
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val dimens = remember(maxWidth, maxHeight) {
            computeSyncPartyDimens(maxWidth = maxWidth, maxHeight = maxHeight)
        }
        val adaptiveTypography = remember(dimens.scaleFactor) {
            scaledSyncPartyTypography(dimens.scaleFactor)
        }

        CompositionLocalProvider(LocalSyncPartyDimens provides dimens) {
            MaterialTheme(
                colorScheme = colorScheme,
                typography = adaptiveTypography,
                shapes = SyncPartyShapes,
                content = content
            )
        }
    }
}
