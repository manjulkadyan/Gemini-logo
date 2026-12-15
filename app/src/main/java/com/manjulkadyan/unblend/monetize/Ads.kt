package com.manjulkadyan.unblend.monetize

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.appopen.AppOpenAd
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import com.manjulkadyan.unblend.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AdMob: a banner on home, an interstitial after a batch, a rewarded ad for one extra save and
 * an app open ad when the app comes back. Nothing loads before the consent check, and nothing
 * shows to Pro users. Remote Config can turn each format off.
 */
object Ads {
    private lateinit var app: Application
    private val started = AtomicBoolean(false)

    private val _ready = MutableStateFlow(false)
    /** True when consent allows ads and the SDK is running. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _privacyOptionsRequired = MutableStateFlow(false)
    val privacyOptionsRequired: StateFlow<Boolean> = _privacyOptionsRequired.asStateFlow()

    private val _rewardedReady = MutableStateFlow(false)
    val rewardedReady: StateFlow<Boolean> = _rewardedReady.asStateFlow()

    private var interstitial: InterstitialAd? = null
    private var rewarded: RewardedAd? = null
    private var appOpen: AppOpenAd? = null
    private var appOpenLoadedAt = 0L
    private var lastInterstitialAt = 0L

    /** A full-screen ad is on screen. */
    @Volatile private var showing = false
    /** The paywall or a purchase is on screen. No app open ad then. */
    @Volatile var suppressAppOpen = false
    /** Set before the app opens the photo picker, a share sheet or a browser. */
    @Volatile private var skipNextAppOpen = false
    private var backgroundAt = 0L
    private var current: WeakReference<Activity> = WeakReference(null)

    private val noAds: Boolean get() = Billing.pro.value

    fun init(application: Application) {
        app = application
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) { current = WeakReference(a) }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) { backgroundAt = SystemClock.elapsedRealtime() }
            override fun onStart(owner: LifecycleOwner) { onForeground() }
        })
    }

    /**
     * Asks for consent where the law requires it (EEA, UK, Switzerland), then starts the SDK.
     * Call from the activity on every launch: Google caches the answer.
     */
    fun gatherConsent(activity: Activity) {
        if (noAds) return
        val info = UserMessagingPlatform.getConsentInformation(activity)
        val params = ConsentRequestParameters.Builder().build()
        info.requestConsentInfoUpdate(activity, params, {
            UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) {
                updatePrivacy(info)
                if (info.canRequestAds()) start()
            }
        }, {
            // No answer (offline, for example): use the consent given before, if any.
            updatePrivacy(info)
            if (info.canRequestAds()) start()
        })
        // Consent from an earlier launch lets ads load while the update runs.
        if (info.canRequestAds()) start()
    }

    /** Opens Google's form where people change their ad choices. */
    fun showPrivacyOptions(activity: Activity) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) {
            val info = UserMessagingPlatform.getConsentInformation(activity)
            updatePrivacy(info)
        }
    }

    private fun updatePrivacy(info: ConsentInformation) {
        _privacyOptionsRequired.value =
            info.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
    }

    private fun start() {
        if (!started.compareAndSet(false, true)) return
        MobileAds.initialize(app) {
            _ready.value = true
            preload()
        }
    }

    private fun preload() {
        if (!_ready.value || noAds) return
        if (RemoteFlags.interstitialEnabled) loadInterstitial()
        if (RemoteFlags.rewardedEnabled) loadRewarded()
        if (RemoteFlags.appOpenEnabled) loadAppOpen()
    }

    /** Pro was bought: drop everything already loaded. */
    fun onProChanged(pro: Boolean) {
        if (pro) {
            interstitial = null; rewarded = null; appOpen = null
            _rewardedReady.value = false
        } else preload()
    }

    fun skipNextAppOpen() { skipNextAppOpen = true }

    private fun request() = AdRequest.Builder().build()

    // Interstitial -------------------------------------------------------------

    private fun loadInterstitial() {
        if (interstitial != null) return
        InterstitialAd.load(app, BuildConfig.ADMOB_INTERSTITIAL, request(), object : InterstitialAdLoadCallback() {
            override fun onAdLoaded(ad: InterstitialAd) { interstitial = ad }
            override fun onAdFailedToLoad(e: LoadAdError) { interstitial = null }
        })
    }

    /** Shows the interstitial after a batch if enough time passed since the last one. */
    fun maybeShowInterstitial(activity: Activity) {
        if (noAds || showing || !RemoteFlags.interstitialEnabled) return
        val now = SystemClock.elapsedRealtime()
        if (lastInterstitialAt != 0L && now - lastInterstitialAt < RemoteFlags.interstitialMinIntervalMs) return
        val ad = interstitial ?: return loadInterstitial()
        interstitial = null
        ad.fullScreenContentCallback = fullScreen("interstitial") { loadInterstitial() }
        lastInterstitialAt = now
        showing = true
        ad.show(activity)
    }

    // Rewarded -----------------------------------------------------------------

    private fun loadRewarded() {
        if (rewarded != null) return
        RewardedAd.load(app, BuildConfig.ADMOB_REWARDED, request(), object : RewardedAdLoadCallback() {
            override fun onAdLoaded(ad: RewardedAd) { rewarded = ad; _rewardedReady.value = true }
            override fun onAdFailedToLoad(e: LoadAdError) { rewarded = null; _rewardedReady.value = false }
        })
    }

    /**
     * Shows the rewarded ad. [onReward] runs once if the person watched to the end, and
     * [onClosed] runs when the ad goes away. Returns false when no ad was ready.
     */
    fun showRewarded(activity: Activity, onReward: () -> Unit, onClosed: () -> Unit): Boolean {
        if (noAds || showing || !RemoteFlags.rewardedEnabled) return false
        val ad = rewarded ?: run { loadRewarded(); return false }
        rewarded = null
        _rewardedReady.value = false
        ad.fullScreenContentCallback = fullScreen("rewarded") { loadRewarded(); onClosed() }
        showing = true
        ad.show(activity) { onReward() }
        return true
    }

    // App open -----------------------------------------------------------------

    private fun loadAppOpen() {
        if (appOpen != null && !appOpenExpired()) return
        AppOpenAd.load(app, BuildConfig.ADMOB_APP_OPEN, request(), object : AppOpenAd.AppOpenAdLoadCallback() {
            override fun onAdLoaded(ad: AppOpenAd) { appOpen = ad; appOpenLoadedAt = SystemClock.elapsedRealtime() }
            override fun onAdFailedToLoad(e: LoadAdError) { appOpen = null }
        })
    }

    // Google drops app open ads after four hours.
    private fun appOpenExpired() = SystemClock.elapsedRealtime() - appOpenLoadedAt > 4 * 3600_000L

    private fun onForeground() {
        val skip = skipNextAppOpen
        skipNextAppOpen = false
        // The cold start shows the splash and the consent form, not an ad.
        if (backgroundAt == 0L) return
        val away = SystemClock.elapsedRealtime() - backgroundAt
        if (skip || away < MIN_AWAY_MS || noAds || showing || suppressAppOpen || !RemoteFlags.appOpenEnabled) return
        val activity = current.get() ?: return
        val ad = appOpen?.takeUnless { appOpenExpired() } ?: return loadAppOpen()
        appOpen = null
        ad.fullScreenContentCallback = fullScreen("app_open") { loadAppOpen() }
        showing = true
        ad.show(activity)
    }

    private fun fullScreen(format: String, after: () -> Unit) = object : FullScreenContentCallback() {
        override fun onAdShowedFullScreenContent() {
            Telemetry.event(Ev.AD_SHOWN, "format" to format)
        }
        override fun onAdDismissedFullScreenContent() {
            showing = false
            after()
        }
        override fun onAdFailedToShowFullScreenContent(e: AdError) {
            showing = false
            after()
        }
    }

    /** Coming back from a quick task switch is not a new visit. */
    private const val MIN_AWAY_MS = 30_000L
}
