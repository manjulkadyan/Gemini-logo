package com.manjulkadyan.unblend.monetize

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.OnPaidEventListener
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
 * AdMob: a banner on home, an interstitial after a batch, a rewarded ad that unlocks waiting saves and
 * an app open ad when the app comes back. Nothing loads before the consent check, and nothing
 * shows to Pro users. Remote Config can turn each format off.
 */
object Ads {
    private lateinit var app: Application
    private val started = AtomicBoolean(false)
    /** A consent check is running, so a retry never opens a second form. */
    private var gathering = false
    /** A rewarded ad request is running. */
    private var rewardedLoading = false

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
    /** When the last full-screen ad of any format showed. Two never run back to back. */
    private var lastFullScreenAt = 0L
    private var interstitialLoading = false
    private var appOpenLoading = false
    /** Wait before the next rewarded load after a failure. 0 after a success. */
    private var rewardedRetryMs = 0L

    /** A full-screen ad is on screen. */
    @Volatile private var showing = false
    /** The paywall or a purchase is on screen. No app open ad then. */
    @Volatile var suppressAppOpen = false
    /** Set before the app opens the photo picker, a share sheet or a browser. */
    @Volatile private var skipNextAppOpen = false
    /** The free-limit sheet is open. It holds the paywall and the rewarded ad, so no app open ad. */
    @Volatile var freeLimitOpen = false
    /** Google's consent form may be on screen. */
    @Volatile private var consentFormOpen = false
    private var backgroundAt = 0L
    private var current: WeakReference<Activity> = WeakReference(null)
    /** The activity in [current] is resumed now, not only started. */
    @Volatile private var resumed = false
    /** The app came back after [MIN_AWAY_MS]. Show the app open ad at the next resume. */
    @Volatile private var appOpenDue = false

    private val noAds: Boolean get() = Billing.pro.value

    fun init(application: Application) {
        app = application
        // The answer from an earlier launch, so Analytics follows it from the first event.
        runCatching { Telemetry.applyConsent(app, UserMessagingPlatform.getConsentInformation(app).consentStatus) }
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) {
                current = WeakReference(a)
                resumed = true
                // Process onStart runs before this and uses the flag on a real return. If the app
                // never stopped (an ad or a picker on top), the flag is stale: clear it here.
                skipNextAppOpen = false
                if (appOpenDue) showAppOpen()
            }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityPaused(a: Activity) { if (current.get() === a) resumed = false }
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                backgroundAt = SystemClock.elapsedRealtime()
                appOpenDue = false
            }
            override fun onStart(owner: LifecycleOwner) { onForeground() }
        })
    }

    /**
     * Asks for consent where the law requires it (EEA, UK, Switzerland), then starts the SDK.
     * Call from the activity on every launch: Google caches the answer. Pro users see no form and
     * no ads, but the check still runs so they can change their analytics choice in Settings.
     */
    fun gatherConsent(activity: Activity) {
        if (gathering) return
        gathering = true
        val info = UserMessagingPlatform.getConsentInformation(activity)
        val params = ConsentRequestParameters.Builder().build()
        info.requestConsentInfoUpdate(activity, params, {
            // Read here, not before the request: Pro can start or expire while it runs.
            if (noAds) {
                gathering = false
                updatePrivacy(info)
                return@requestConsentInfoUpdate
            }
            consentFormOpen = true
            UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) {
                consentFormOpen = false
                gathering = false
                updatePrivacy(info)
                if (info.canRequestAds()) start()
            }
        }, {
            gathering = false
            // No answer (offline, for example): use the consent given before, if any.
            updatePrivacy(info)
            if (!noAds && info.canRequestAds()) start()
        })
        // Consent from an earlier launch lets ads load while the update runs.
        if (!noAds && info.canRequestAds()) start()
    }

    /** Opens Google's form where people change their ad and analytics choices. */
    fun showPrivacyOptions(activity: Activity) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) {
            val info = UserMessagingPlatform.getConsentInformation(activity)
            updatePrivacy(info)
            // A new yes to ads starts the SDK now, not at the next launch.
            if (!noAds && info.canRequestAds()) start()
        }
    }

    private fun updatePrivacy(info: ConsentInformation) {
        val analytics = analyticsAllowed(info)
        Telemetry.allowAnalytics(analytics)
        if (analytics) Billing.linkAnalytics()
        // Consent mode v2: the same answer sets each Analytics and ads consent type.
        Telemetry.applyConsent(app, info.consentStatus)
        _privacyOptionsRequired.value =
            info.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
    }

    /**
     * Analytics follows the same consent form as ads. Where the law asks for no consent it may
     * run. Where the GDPR applies the person must allow purpose 1, storing data on the device.
     * The form writes the answers to the default preferences, as the IAB TCF standard says.
     */
    private fun analyticsAllowed(info: ConsentInformation): Boolean = when (info.consentStatus) {
        ConsentInformation.ConsentStatus.NOT_REQUIRED -> true
        ConsentInformation.ConsentStatus.OBTAINED -> {
            val tcf = app.getSharedPreferences("${app.packageName}_preferences", Context.MODE_PRIVATE)
            tcf.getInt("IABTCF_gdprApplies", 0) != 1 ||
                tcf.getString("IABTCF_PurposeConsents", null)?.startsWith("1") == true
        }
        else -> false
    }

    private fun start() {
        if (!started.compareAndSet(false, true)) return
        // Google asks for initialize off the main thread. Loads must run on the main thread.
        Thread({
            MobileAds.initialize(app) {
                main.post {
                    _ready.value = true
                    preload()
                }
            }
        }, "ads-init").start()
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
            main.removeCallbacks(retryRewarded)
            rewardedRetryMs = 0
        } else preload()
    }

    fun skipNextAppOpen() { skipNextAppOpen = true }

    /**
     * The app opened to do something (a share, the tile, the widget, Edit or Open with), so no
     * app open ad covers it. Clears a pending ad and skips the next one, because the intent and
     * the process start can arrive in either order.
     */
    fun cancelPendingAppOpen() {
        appOpenDue = false
        skipNextAppOpen = true
        main.removeCallbacks(appOpenPoll)
    }

    /** Can a full-screen ad show now, given the gap since the last one? */
    private fun gapPassed(now: Long, minGapMs: Long) = lastFullScreenAt == 0L || now - lastFullScreenAt >= minGapMs

    private fun request() = AdRequest.Builder().build()

    // Interstitial -------------------------------------------------------------

    private fun loadInterstitial() {
        // No request before consent and the SDK start, and none for Pro.
        if (!_ready.value || noAds || interstitial != null || interstitialLoading) return
        interstitialLoading = true
        InterstitialAd.load(app, BuildConfig.ADMOB_INTERSTITIAL, request(), object : InterstitialAdLoadCallback() {
            override fun onAdLoaded(ad: InterstitialAd) {
                interstitialLoading = false
                ad.onPaidEventListener = paid("interstitial", ad.adUnitId)
                interstitial = ad
            }
            override fun onAdFailedToLoad(e: LoadAdError) {
                interstitialLoading = false
                interstitial = null; loadFailed("interstitial", e)
            }
        })
    }

    /**
     * Shows the interstitial after a batch if enough time passed since the last full-screen ad.
     * Only on the resumed activity, so it never opens behind another app.
     */
    fun maybeShowInterstitial(activity: Activity) {
        if (noAds || showing || !RemoteFlags.interstitialEnabled) return
        if (!resumed || current.get() !== activity || activity.isFinishing) return
        val now = SystemClock.elapsedRealtime()
        if (!gapPassed(now, RemoteFlags.interstitialMinIntervalMs)) return
        val ad = interstitial ?: return loadInterstitial()
        interstitial = null
        ad.fullScreenContentCallback = fullScreen("interstitial") { loadInterstitial() }
        lastFullScreenAt = now
        showing = true
        ad.show(activity)
    }

    // Rewarded -----------------------------------------------------------------

    private fun loadRewarded() {
        if (!_ready.value || noAds || !RemoteFlags.rewardedEnabled || rewarded != null || rewardedLoading) return
        rewardedLoading = true
        RewardedAd.load(app, BuildConfig.ADMOB_REWARDED, request(), object : RewardedAdLoadCallback() {
            override fun onAdLoaded(ad: RewardedAd) {
                rewardedLoading = false
                rewardedRetryMs = 0
                main.removeCallbacks(retryRewarded)
                ad.onPaidEventListener = paid("rewarded", ad.adUnitId)
                rewarded = ad; _rewardedReady.value = true
            }
            override fun onAdFailedToLoad(e: LoadAdError) {
                rewardedLoading = false
                rewarded = null; _rewardedReady.value = false
                loadFailed("rewarded", e)
                // Offline or no fill: try again later, so the watch-ad button does not stay off.
                rewardedRetryMs = if (rewardedRetryMs == 0L) REWARDED_RETRY_FIRST_MS
                else (rewardedRetryMs * 2).coerceAtMost(REWARDED_RETRY_MAX_MS)
                main.removeCallbacks(retryRewarded)
                main.postDelayed(retryRewarded, rewardedRetryMs)
            }
        })
    }

    private val retryRewarded = Runnable { loadRewarded() }

    /** Loads the rewarded ad now, for example when the free-limit sheet opens. */
    fun preloadRewarded() {
        if (rewarded != null || rewardedLoading) return
        main.removeCallbacks(retryRewarded)
        rewardedRetryMs = 0
        loadRewarded()
    }

    /**
     * Asks for a rewarded ad again when none is ready, for example after a failed load. If the app
     * started offline the ad SDK never started, so this runs the consent check again first.
     */
    fun ensureRewarded(activity: Activity) {
        if (noAds || !RemoteFlags.rewardedEnabled) return
        if (_ready.value) preloadRewarded() else gatherConsent(activity)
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
        ad.fullScreenContentCallback = fullScreen("rewarded") {
            // Counts toward the gap, so two full-screen ads never run back to back.
            lastFullScreenAt = SystemClock.elapsedRealtime()
            loadRewarded(); onClosed()
        }
        showing = true
        ad.show(activity) { onReward() }
        return true
    }

    // App open -----------------------------------------------------------------

    private fun loadAppOpen() {
        if (!_ready.value || noAds || appOpenLoading) return
        if (appOpen != null && !appOpenExpired()) return
        appOpenLoading = true
        AppOpenAd.load(app, BuildConfig.ADMOB_APP_OPEN, request(), object : AppOpenAd.AppOpenAdLoadCallback() {
            override fun onAdLoaded(ad: AppOpenAd) {
                appOpenLoading = false
                ad.onPaidEventListener = paid("app_open", ad.adUnitId)
                appOpen = ad; appOpenLoadedAt = SystemClock.elapsedRealtime()
            }
            override fun onAdFailedToLoad(e: LoadAdError) {
                appOpenLoading = false
                appOpen = null; loadFailed("app_open", e)
            }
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
        if (skip || away < MIN_AWAY_MS || appOpenBlocked()) return
        appOpenDue = true
        // The process starts before the activity resumes, so this usually waits for onActivityResumed.
        if (resumed) showAppOpen()
    }

    /**
     * Shows the app open ad only on a resumed activity and only when the lock screen is gone.
     * AdMob treats an ad behind the lock screen as an ad in the background, which is a policy
     * violation. While the phone is locked the ad stays due, and the resume after unlock shows it.
     */
    private fun showAppOpen() {
        if (!appOpenDue) return
        val activity = current.get() ?: return
        if (!resumed || activity.isFinishing) return
        if (keyguardLocked()) {
            // The unlock animation can still run at resume. Look again shortly, while resumed.
            main.removeCallbacks(appOpenPoll)
            main.postDelayed(appOpenPoll, 700)
            return
        }
        appOpenDue = false
        val now = SystemClock.elapsedRealtime()
        if (appOpenBlocked() || !gapPassed(now, RemoteFlags.appOpenMinIntervalMs)) return
        val ad = appOpen?.takeUnless { appOpenExpired() } ?: return loadAppOpen()
        appOpen = null
        ad.fullScreenContentCallback = fullScreen("app_open") { loadAppOpen() }
        lastFullScreenAt = now
        showing = true
        ad.show(activity)
    }

    private val appOpenPoll = Runnable { showAppOpen() }

    private fun appOpenBlocked() =
        noAds || showing || suppressAppOpen || freeLimitOpen || consentFormOpen || !RemoteFlags.appOpenEnabled

    private fun fullScreen(format: String, after: () -> Unit) = object : FullScreenContentCallback() {
        override fun onAdShowedFullScreenContent() {
            Telemetry.event(Ev.AD_SHOWN, "format" to format)
        }
        override fun onAdDismissedFullScreenContent() {
            showing = false
            after()
        }
        override fun onAdFailedToShowFullScreenContent(e: AdError) {
            Telemetry.event(Ev.AD_SHOW_FAILED, "format" to format, "code" to e.code)
            showing = false
            after()
        }
    }

    private val main by lazy { Handler(Looper.getMainLooper()) }

    private fun keyguardLocked(): Boolean =
        (app.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true

    private fun loadFailed(format: String, e: LoadAdError) {
        Telemetry.event(Ev.AD_LOAD_FAILED, "format" to format, "code" to e.code)
    }

    /** Forwards AdMob's estimated revenue for each impression to Analytics. */
    fun paid(format: String, unitId: String) = OnPaidEventListener { v ->
        Telemetry.adImpression(format, unitId, v.valueMicros, v.currencyCode)
    }

    /** Coming back from a quick task switch is not a new visit. */
    private const val MIN_AWAY_MS = 30_000L
    private const val REWARDED_RETRY_FIRST_MS = 30_000L
    private const val REWARDED_RETRY_MAX_MS = 600_000L
}
