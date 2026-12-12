package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdView

fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/**
 * Policy-compliant Anchored Adaptive Banner Ad slot.
 * Renders cleanly ONLY when [enabled] is true (online + idle/not in Offline Party Mode),
 * collapses smoothly to 0dp when offline or if no ad fills, and destroys its AdView on disposal.
 */
@Composable
fun AdaptiveBannerAdSlot(
    adUnitId: String,
    enabled: Boolean,
    onLoadResult: (Boolean, String?) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    testTagName: String = "admob_adaptive_banner"
) {
    if (!enabled) return

    val context = LocalContext.current
    var isBannerLoaded by remember(adUnitId) { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTagName),
        contentAlignment = Alignment.Center
    ) {
        val adWidthDp = maxWidth.value.toInt().coerceAtLeast(320)

        val adView = remember(adUnitId, adWidthDp) {
            AdView(context).apply {
                this.adUnitId = adUnitId
                setAdSize(
                    AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(
                        context,
                        adWidthDp
                    )
                )
                adListener = object : AdListener() {
                    override fun onAdLoaded() {
                        isBannerLoaded = true
                        onLoadResult(true, null)
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        isBannerLoaded = false
                        onLoadResult(false, error.message)
                    }
                }
                loadAd(AdRequest.Builder().build())
            }
        }

        DisposableEffect(adView) {
            onDispose {
                runCatching { adView.destroy() }
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = if (isBannerLoaded) 1.dp else 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = if (isBannerLoaded) 4.dp else 0.dp),
                contentAlignment = Alignment.Center
            ) {
                AndroidView(
                    factory = { adView },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/**
 * Material 3 themed AdMob Native Ad card.
 * Completely hidden when offline, during Offline Party Mode, or before a NativeAd loads.
 */
@Composable
fun NativeAdCardSlot(
    nativeAd: NativeAd?,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val visible = enabled && nativeAd != null
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val onSurfaceVariantColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val primaryColor = MaterialTheme.colorScheme.primary.toArgb()
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary.toArgb()
    val badgeBgColor = MaterialTheme.colorScheme.secondaryContainer.toArgb()
    val badgeTextColor = MaterialTheme.colorScheme.onSecondaryContainer.toArgb()

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
        modifier = modifier
    ) {
        val ad = nativeAd ?: return@AnimatedVisibility
        StudioCard(
            borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("admob_native_ad_card")
        ) {
            AndroidView(
                modifier = Modifier.fillMaxWidth(),
                factory = { ctx ->
                    LayoutInflater.from(ctx).inflate(R.layout.ad_native_card, null) as NativeAdView
                },
                update = { adView ->
                    val badgeView = adView.findViewById<TextView>(R.id.ad_badge)
                    val advertiserView = adView.findViewById<TextView>(R.id.ad_advertiser)
                    val iconView = adView.findViewById<ImageView>(R.id.ad_app_icon)
                    val headlineView = adView.findViewById<TextView>(R.id.ad_headline)
                    val bodyView = adView.findViewById<TextView>(R.id.ad_body)
                    val ctaView = adView.findViewById<Button>(R.id.ad_call_to_action)

                    val density = adView.resources.displayMetrics.density
                    badgeView.background = GradientDrawable().apply {
                        cornerRadius = 6f * density
                        setColor(badgeBgColor)
                    }
                    badgeView.setTextColor(badgeTextColor)

                    headlineView.setTextColor(onSurfaceColor)
                    bodyView.setTextColor(onSurfaceVariantColor)
                    advertiserView.setTextColor(onSurfaceVariantColor)

                    ctaView.background = GradientDrawable().apply {
                        cornerRadius = 12f * density
                        setColor(primaryColor)
                    }
                    ctaView.setTextColor(onPrimaryColor)

                    adView.headlineView = headlineView
                    adView.bodyView = bodyView
                    adView.iconView = iconView
                    adView.advertiserView = advertiserView
                    adView.callToActionView = ctaView

                    headlineView.text = ad.headline.orEmpty()

                    if (ad.body.isNullOrBlank()) {
                        bodyView.visibility = View.GONE
                    } else {
                        bodyView.visibility = View.VISIBLE
                        bodyView.text = ad.body
                    }

                    if (ad.advertiser.isNullOrBlank()) {
                        advertiserView.visibility = View.GONE
                    } else {
                        advertiserView.visibility = View.VISIBLE
                        advertiserView.text = ad.advertiser
                    }

                    val iconDrawable = ad.icon?.drawable
                    if (iconDrawable != null) {
                        iconView.setImageDrawable(iconDrawable)
                        iconView.visibility = View.VISIBLE
                    } else {
                        iconView.visibility = View.GONE
                    }

                    if (ad.callToAction.isNullOrBlank()) {
                        ctaView.visibility = View.GONE
                    } else {
                        ctaView.visibility = View.VISIBLE
                        ctaView.text = ad.callToAction
                    }

                    adView.setNativeAd(ad)
                }
            )
        }
    }
}
