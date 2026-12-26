package com.manjulkadyan.unblend.monetize

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.AdView
import com.manjulkadyan.unblend.BuildConfig

/** True when the home banner can show: consent given, not Pro, and Remote Config allows it. */
@Composable
fun bannerVisible(): Boolean {
    val ready by Ads.ready.collectAsState()
    val pro by Billing.pro.collectAsState()
    return ready && !pro && RemoteFlags.bannerEnabled
}

/** Anchored adaptive banner, as wide as the screen. Draws nothing until an ad can load. */
@Composable
fun HomeBanner(modifier: Modifier = Modifier) {
    if (!bannerVisible()) return
    val context = LocalContext.current
    val width = LocalConfiguration.current.screenWidthDp
    val view = remember(width) {
        AdView(context).apply {
            adUnitId = BuildConfig.ADMOB_BANNER
            setAdSize(AdSize.getLargeAnchoredAdaptiveBannerAdSize(context, width))
            onPaidEventListener = Ads.paid("banner", BuildConfig.ADMOB_BANNER)
            adListener = object : AdListener() {
                override fun onAdImpression() { Telemetry.event(Ev.BANNER_IMPRESSION) }
                override fun onAdFailedToLoad(e: LoadAdError) {
                    Telemetry.event(Ev.AD_LOAD_FAILED, "format" to "banner", "code" to e.code)
                }
            }
            loadAd(com.google.android.gms.ads.AdRequest.Builder().build())
        }
    }
    DisposableEffect(view) { onDispose { view.destroy() } }
    // Pause the banner while the app is in the background, so it does not refresh or count there.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(view, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> view.resume()
                Lifecycle.Event.ON_PAUSE -> view.pause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    AndroidView({ view }, modifier.fillMaxWidth().navigationBarsPadding())
}

fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
