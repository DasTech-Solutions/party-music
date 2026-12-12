package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min

enum class SyncWindowSizeClass {
    COMPACT_SMALL,
    COMPACT,
    MEDIUM,
    EXPANDED
}

@Immutable
data class SyncPartyDimens(
    val sizeClass: SyncWindowSizeClass = SyncWindowSizeClass.COMPACT,
    val isLandscape: Boolean = false,
    val scaleFactor: Float = 0.94f,
    val screenPadding: Dp = 12.dp,
    val cardPadding: Dp = 12.dp,
    val sectionSpacing: Dp = 10.dp,
    val itemSpacing: Dp = 8.dp,
    val cardCornerRadius: Dp = 16.dp,
    val buttonCornerRadius: Dp = 12.dp,
    val buttonHeight: Dp = 48.dp,
    val topBarVerticalPadding: Dp = 6.dp,
    val listThumbSize: Dp = 44.dp,
    val tileIconBoxSize: Dp = 38.dp,
    val iconSize: Dp = 18.dp,
    val playButtonSize: Dp = 62.dp,
    val waveHeight: Dp = 30.dp,
    val bottomListSpacer: Dp = 18.dp,
    val contentMaxWidth: Dp = 560.dp,
    val heroArtworkSize: Dp = 164.dp,
    val qrCodeSize: Dp = 188.dp,
    val scannerHeight: Dp = 184.dp,
    val onboardingHeroHeight: Dp = 156.dp,
    val splashIconSize: Dp = 96.dp
)

val LocalSyncPartyDimens = staticCompositionLocalOf { SyncPartyDimens() }

fun computeSyncPartyDimens(maxWidth: Dp, maxHeight: Dp): SyncPartyDimens {
    val w = maxWidth.value.coerceAtLeast(280f)
    val h = maxHeight.value.coerceAtLeast(420f)
    val isLandscape = w > h

    val sizeClass = when {
        w < 360f || h < 660f -> SyncWindowSizeClass.COMPACT_SMALL
        w < 600f -> SyncWindowSizeClass.COMPACT
        w < 840f -> SyncWindowSizeClass.MEDIUM
        else -> SyncWindowSizeClass.EXPANDED
    }

    val widthScale = w / 390f
    val heightScale = h / 780f
    val rawScale = min(widthScale, heightScale)

    val scaleFactor = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL -> rawScale.coerceIn(0.82f, 0.90f)
        SyncWindowSizeClass.COMPACT -> rawScale.coerceIn(0.89f, 0.97f)
        SyncWindowSizeClass.MEDIUM -> 1.00f
        SyncWindowSizeClass.EXPANDED -> 1.05f
    }

    val screenPadding = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL -> 10.dp
        SyncWindowSizeClass.COMPACT -> 12.dp
        SyncWindowSizeClass.MEDIUM -> 16.dp
        SyncWindowSizeClass.EXPANDED -> 20.dp
    }

    val cardPadding = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL -> 10.dp
        SyncWindowSizeClass.COMPACT -> 12.dp
        SyncWindowSizeClass.MEDIUM -> 14.dp
        SyncWindowSizeClass.EXPANDED -> 16.dp
    }

    val sectionSpacing = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL -> 8.dp
        SyncWindowSizeClass.COMPACT -> 10.dp
        SyncWindowSizeClass.MEDIUM -> 12.dp
        SyncWindowSizeClass.EXPANDED -> 14.dp
    }

    val itemSpacing = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL -> 6.dp
        SyncWindowSizeClass.COMPACT -> 8.dp
        SyncWindowSizeClass.MEDIUM -> 10.dp
        SyncWindowSizeClass.EXPANDED -> 12.dp
    }

    val cardCornerRadius = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL -> 14.dp
        SyncWindowSizeClass.COMPACT -> 16.dp
        SyncWindowSizeClass.MEDIUM,
        SyncWindowSizeClass.EXPANDED -> 18.dp
    }

    val buttonCornerRadius = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL,
        SyncWindowSizeClass.COMPACT -> 12.dp
        SyncWindowSizeClass.MEDIUM,
        SyncWindowSizeClass.EXPANDED -> 14.dp
    }

    // Always >= 48.dp to satisfy Android accessibility minimum touch targets
    val buttonHeight = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL -> 48.dp
        SyncWindowSizeClass.COMPACT -> 48.dp
        SyncWindowSizeClass.MEDIUM -> 50.dp
        SyncWindowSizeClass.EXPANDED -> 52.dp
    }

    val topBarVerticalPadding = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL -> 4.dp
        SyncWindowSizeClass.COMPACT -> 6.dp
        SyncWindowSizeClass.MEDIUM,
        SyncWindowSizeClass.EXPANDED -> 8.dp
    }

    val listThumbSize = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL -> 40.dp
        SyncWindowSizeClass.COMPACT -> 44.dp
        SyncWindowSizeClass.MEDIUM,
        SyncWindowSizeClass.EXPANDED -> 48.dp
    }

    val tileIconBoxSize = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL -> 34.dp
        SyncWindowSizeClass.COMPACT -> 38.dp
        SyncWindowSizeClass.MEDIUM,
        SyncWindowSizeClass.EXPANDED -> 42.dp
    }

    val iconSize = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL,
        SyncWindowSizeClass.COMPACT -> 18.dp
        SyncWindowSizeClass.MEDIUM,
        SyncWindowSizeClass.EXPANDED -> 20.dp
    }

    val playButtonSize = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL -> 56.dp
        SyncWindowSizeClass.COMPACT -> 62.dp
        SyncWindowSizeClass.MEDIUM,
        SyncWindowSizeClass.EXPANDED -> 68.dp
    }

    val waveHeight = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL -> 26.dp
        SyncWindowSizeClass.COMPACT -> 30.dp
        SyncWindowSizeClass.MEDIUM,
        SyncWindowSizeClass.EXPANDED -> 34.dp
    }

    val bottomListSpacer = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL -> 12.dp
        SyncWindowSizeClass.COMPACT -> 16.dp
        SyncWindowSizeClass.MEDIUM,
        SyncWindowSizeClass.EXPANDED -> 20.dp
    }

    val contentMaxWidth = when (sizeClass) {
        SyncWindowSizeClass.COMPACT_SMALL,
        SyncWindowSizeClass.COMPACT -> 560.dp
        SyncWindowSizeClass.MEDIUM -> 640.dp
        SyncWindowSizeClass.EXPANDED -> 720.dp
    }

    val heroArtworkSize = min(w * 0.44f, h * 0.22f).coerceIn(116f, 200f).dp
    val qrCodeSize = min(w * 0.50f, h * 0.26f).coerceIn(148f, 224f).dp
    val scannerHeight = (h * 0.24f).coerceIn(152f, 224f).dp
    val onboardingHeroHeight = (h * 0.22f).coerceIn(116f, 188f).dp
    val splashIconSize = min(w * 0.26f, h * 0.14f).coerceIn(84f, 112f).dp

    return SyncPartyDimens(
        sizeClass = sizeClass,
        isLandscape = isLandscape,
        scaleFactor = scaleFactor,
        screenPadding = screenPadding,
        cardPadding = cardPadding,
        sectionSpacing = sectionSpacing,
        itemSpacing = itemSpacing,
        cardCornerRadius = cardCornerRadius,
        buttonCornerRadius = buttonCornerRadius,
        buttonHeight = buttonHeight,
        topBarVerticalPadding = topBarVerticalPadding,
        listThumbSize = listThumbSize,
        tileIconBoxSize = tileIconBoxSize,
        iconSize = iconSize,
        playButtonSize = playButtonSize,
        waveHeight = waveHeight,
        bottomListSpacer = bottomListSpacer,
        contentMaxWidth = contentMaxWidth,
        heroArtworkSize = heroArtworkSize,
        qrCodeSize = qrCodeSize,
        scannerHeight = scannerHeight,
        onboardingHeroHeight = onboardingHeroHeight,
        splashIconSize = splashIconSize
    )
}
