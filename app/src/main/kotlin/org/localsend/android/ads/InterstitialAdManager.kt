package org.localsend.android.ads

import android.app.Activity
import android.content.Context
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback

class InterstitialAdManager(private val appContext: Context) {

    private var interstitialAd: InterstitialAd? = null
    private var isLoading = false
    private var lastShownMs = 0L

    fun loadAd() {
        if (interstitialAd != null || isLoading) return
        isLoading = true

        val request = AdRequest.Builder().build()
        InterstitialAd.load(
            appContext,
            AdConfig.INTERSTITIAL_AD_UNIT_ID,
            request,
            object : InterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: InterstitialAd) {
                    interstitialAd = ad
                    isLoading = false
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    interstitialAd = null
                    isLoading = false
                }
            }
        )
    }

    fun showIfAvailable(
        activity: Activity,
        isAdFree: Boolean,
        canRequestAds: Boolean,
        onProceed: () -> Unit
    ) {
        val now = System.currentTimeMillis()
        val ad = interstitialAd
        if (isAdFree || !canRequestAds || ad == null || (now - lastShownMs) < COOLDOWN_MS) {
            if (!isAdFree && canRequestAds && ad == null) loadAd()
            onProceed()
            return
        }

        lastShownMs = now
        interstitialAd = null

        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                loadAd()
                onProceed()
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                loadAd()
                onProceed()
            }
        }

        ad.show(activity)
    }

    companion object {
        private const val COOLDOWN_MS = 60_000L
    }
}
