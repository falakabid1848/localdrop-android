package org.localsend.android.ads

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.nativead.MediaView
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.google.android.gms.ads.nativead.NativeAdView

@Composable
fun AdMobNativeAdCard(
    canRequestAds: Boolean,
    isAdFree: Boolean,
    modifier: Modifier = Modifier
) {
    if (!canRequestAds || isAdFree) return

    val context = LocalContext.current
    var nativeAd by remember { mutableStateOf<NativeAd?>(null) }

    DisposableEffect(canRequestAds) {
        val loader = AdLoader.Builder(context, AdConfig.NATIVE_AD_UNIT_ID)
            .forNativeAd { ad ->
                nativeAd?.destroy()
                nativeAd = ad
            }
            .withAdListener(object : AdListener() {
                override fun onAdFailedToLoad(error: LoadAdError) {
                    nativeAd = null
                }
            })
            .withNativeAdOptions(NativeAdOptions.Builder().build())
            .build()

        loader.loadAd(AdRequest.Builder().build())

        onDispose {
            nativeAd?.destroy()
            nativeAd = null
        }
    }

    val loadedAd = nativeAd ?: return
    val primaryColor = MaterialTheme.colorScheme.primary.toArgb()
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary.toArgb()
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            AndroidView(
                modifier = Modifier.fillMaxWidth(),
                factory = { ctx ->
                    val adView = NativeAdView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                    }

                    val root = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                    }

                    val header = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }

                    val iconView = ImageView(ctx).apply {
                        val sizePx = (40 * ctx.resources.displayMetrics.density).toInt()
                        layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                            marginEnd = (10 * ctx.resources.displayMetrics.density).toInt()
                        }
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }

                    val titleCol = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }

                    val adBadge = TextView(ctx).apply {
                        text = "Ad"
                        textSize = 10f
                        setTextColor(onPrimaryColor)
                        setBackgroundColor(primaryColor)
                        val padH = (6 * ctx.resources.displayMetrics.density).toInt()
                        val padV = (2 * ctx.resources.displayMetrics.density).toInt()
                        setPadding(padH, padV, padH, padV)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                    }

                    val headlineView = TextView(ctx).apply {
                        textSize = 15f
                        setTextColor(textColor)
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    }

                    val bodyView = TextView(ctx).apply {
                        textSize = 12f
                        setTextColor(mutedColor)
                        maxLines = 2
                    }

                    titleCol.addView(adBadge)
                    titleCol.addView(headlineView)
                    titleCol.addView(bodyView)

                    header.addView(iconView)
                    header.addView(titleCol)

                    val mediaView = MediaView(ctx).apply {
                        val hPx = (140 * ctx.resources.displayMetrics.density).toInt()
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            hPx
                        ).apply {
                            topMargin = (10 * ctx.resources.displayMetrics.density).toInt()
                            bottomMargin = (10 * ctx.resources.displayMetrics.density).toInt()
                        }
                    }

                    val ctaButton = Button(ctx).apply {
                        setBackgroundColor(primaryColor)
                        setTextColor(onPrimaryColor)
                        textSize = 13f
                        isAllCaps = false
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                    }

                    root.addView(header)
                    root.addView(mediaView)
                    root.addView(ctaButton)
                    adView.addView(root)

                    adView.iconView = iconView
                    adView.headlineView = headlineView
                    adView.bodyView = bodyView
                    adView.mediaView = mediaView
                    adView.callToActionView = ctaButton
                    adView
                },
                update = { adView ->
                    (adView.headlineView as? TextView)?.text = loadedAd.headline
                    (adView.bodyView as? TextView)?.apply {
                        text = loadedAd.body
                        visibility = if (loadedAd.body.isNullOrBlank()) View.GONE else View.VISIBLE
                    }
                    (adView.iconView as? ImageView)?.apply {
                        val drawable = loadedAd.icon?.drawable
                        setImageDrawable(drawable)
                        visibility = if (drawable == null) View.GONE else View.VISIBLE
                    }
                    (adView.callToActionView as? Button)?.apply {
                        text = loadedAd.callToAction
                        visibility = if (loadedAd.callToAction.isNullOrBlank()) View.GONE else View.VISIBLE
                    }
                    adView.mediaView?.visibility =
                        if (loadedAd.mediaContent == null) View.GONE else View.VISIBLE
                    adView.setNativeAd(loadedAd)
                }
            )
        }
    }
}
