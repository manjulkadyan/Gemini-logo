package com.manjulkadyan.unblend.monetize

import android.content.Context
import android.os.Bundle
import android.util.Log
import com.manjulkadyan.unblend.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.android.ump.ConsentInformation

/**
 * Analytics events and crash reports through Firebase. Every call does nothing when the build
 * has no google-services.json, so Firebase is never required. Events carry counts and kinds only:
 * never a file name, a path or image content.
 */
object Telemetry {
    private var analytics: FirebaseAnalytics? = null
    /** Properties set before Analytics was allowed are lost, so they are sent again then. */
    private val properties = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** True when Firebase started, so Remote Config and Crashlytics can be used too. */
    var firebaseReady = false
        private set

    fun init(context: Context) {
        firebaseReady = runCatching {
            FirebaseApp.getApps(context).isNotEmpty() || FirebaseApp.initializeApp(context) != null
        }.getOrDefault(false)
        if (!firebaseReady) return
        // Debug crashes stay out of the release dashboard. Analytics stays on for DebugView.
        runCatching { FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(!BuildConfig.DEBUG) }
        analytics = runCatching { FirebaseAnalytics.getInstance(context) }.getOrNull()
    }

    /**
     * Turns Analytics on or off. The manifest keeps it off until the consent check says it may
     * run. Firebase remembers the last value for the next launch.
     */
    fun allowAnalytics(allowed: Boolean) {
        val a = analytics ?: return
        runCatching {
            a.setAnalyticsCollectionEnabled(allowed)
            if (allowed) properties.forEach { (k, v) -> a.setUserProperty(k, v) }
        }
    }

    /**
     * Consent mode v2. The manifest denies all four types until the user answers.
     * Outside the EEA and the UK (no GDPR), or when no form is needed, all four are granted.
     * Otherwise the TCF purposes that Google's form wrote decide each type.
     * An UNKNOWN status keeps the denied defaults.
     */
    fun applyConsent(context: Context, umpStatus: Int) {
        val a = analytics ?: return
        if (umpStatus == ConsentInformation.ConsentStatus.UNKNOWN) return
        val tcf = context.getSharedPreferences(context.packageName + "_preferences", Context.MODE_PRIVATE)
        val gdprApplies = runCatching { tcf.getInt("IABTCF_gdprApplies", 0) }
            .getOrElse { tcf.getString("IABTCF_gdprApplies", "0")?.toIntOrNull() ?: 0 }
        val all = umpStatus == ConsentInformation.ConsentStatus.NOT_REQUIRED || gdprApplies != 1
        val purposes = tcf.getString("IABTCF_PurposeConsents", "").orEmpty()
        // Purpose N is the character at index N - 1.
        fun purpose(n: Int) = all || purposes.getOrNull(n - 1) == '1'
        fun status(on: Boolean) =
            if (on) FirebaseAnalytics.ConsentStatus.GRANTED else FirebaseAnalytics.ConsentStatus.DENIED
        val storage = purpose(1)
        runCatching {
            a.setConsent(
                mapOf(
                    FirebaseAnalytics.ConsentType.ANALYTICS_STORAGE to status(storage),
                    FirebaseAnalytics.ConsentType.AD_STORAGE to status(storage),
                    FirebaseAnalytics.ConsentType.AD_USER_DATA to status(storage && purpose(7)),
                    FirebaseAnalytics.ConsentType.AD_PERSONALIZATION to status(purpose(3) && purpose(4)),
                )
            )
        }
        if (BuildConfig.DEBUG) Log.d(TAG, "consent ump=$umpStatus gdpr=$gdprApplies purposes=$purposes")
    }

    fun event(name: String, vararg params: Pair<String, Any>) {
        if (BuildConfig.DEBUG) Log.d(TAG, "event $name ${params.joinToString { "${it.first}=${it.second}" }}")
        val a = analytics ?: return
        val b = bundle(*params)
        runCatching { a.logEvent(name, b) }
    }

    private fun bundle(vararg params: Pair<String, Any>): Bundle {
        val b = Bundle()
        for ((k, v) in params) when (v) {
            is Int -> b.putLong(k, v.toLong())
            is Long -> b.putLong(k, v)
            is Double -> b.putDouble(k, v)
            is Float -> b.putDouble(k, v.toDouble())
            is Boolean -> b.putLong(k, if (v) 1 else 0)
            else -> b.putString(k, v.toString())
        }
        return b
    }

    fun setPro(pro: Boolean) {
        userProperty("pro", pro.toString())
        customKey("pro", pro.toString())
    }

    fun userProperty(name: String, value: String?) {
        if (BuildConfig.DEBUG) Log.d(TAG, "user_property $name=$value")
        if (value == null) properties.remove(name) else properties[name] = value
        runCatching { analytics?.setUserProperty(name, value) }
    }

    /** A key on every later crash report, for example the last screen. */
    fun customKey(key: String, value: String) {
        if (!firebaseReady) return
        runCatching { FirebaseCrashlytics.getInstance().setCustomKey(key, value) }
    }

    /**
     * Ad revenue from an AdMob paid event, as the Firebase `ad_impression` event, so Analytics
     * shows ad revenue next to purchases.
     */
    fun adImpression(format: String, unitName: String, valueMicros: Long, currency: String) {
        event(
            FirebaseAnalytics.Event.AD_IMPRESSION,
            FirebaseAnalytics.Param.AD_PLATFORM to "admob",
            FirebaseAnalytics.Param.AD_FORMAT to format,
            FirebaseAnalytics.Param.AD_UNIT_NAME to unitName,
            FirebaseAnalytics.Param.VALUE to valueMicros / 1_000_000.0,
            FirebaseAnalytics.Param.CURRENCY to currency,
        )
    }

    /** The Analytics app instance ID, for RevenueCat. Null when Firebase is off. */
    fun appInstanceId(onResult: (String) -> Unit) {
        val a = analytics ?: return
        runCatching { a.appInstanceId.addOnSuccessListener { id -> if (id != null) onResult(id) } }
    }

    private const val TAG = "UnblendTelemetry"

    /** Sends a caught exception that the app recovered from. */
    fun recordError(t: Throwable) {
        if (!firebaseReady) return
        runCatching { FirebaseCrashlytics.getInstance().recordException(t) }
    }
}

/** Event names, kept in one place so the Firebase console stays tidy. */
object Ev {
    const val IMAGE_OPENED = "image_opened"
    const val VIDEO_OPENED = "video_opened"
    const val MARK_FOUND = "mark_found"
    const val NO_MARK = "no_mark"
    const val SAVE_COMPLETED = "save_completed"
    const val SHARE_COMPLETED = "share_completed"
    const val COPY_COMPLETED = "copy_completed"
    const val BATCH_COMPLETED = "batch_completed"
    const val FREE_LIMIT_SHOWN = "free_limit_shown"
    const val PAYWALL_SHOWN = "paywall_shown"
    const val PURCHASE_STARTED = "purchase_started"
    const val PURCHASE_COMPLETED = "purchase_completed"
    const val PURCHASE_CANCELLED = "purchase_cancelled"
    const val PURCHASE_PENDING = "purchase_pending"
    const val PURCHASE_FAILED = "purchase_failed"
    const val RESTORE_COMPLETED = "restore_completed"
    const val REWARDED_EARNED = "rewarded_earned"
    const val AD_SHOWN = "ad_shown"
    const val AD_LOAD_FAILED = "ad_load_failed"
    const val AD_SHOW_FAILED = "ad_show_failed"
    const val BANNER_IMPRESSION = "banner_impression"
    const val PAYWALL_DISMISSED = "paywall_dismissed"
    const val PLAN_SELECTED = "plan_selected"
    const val PURCHASE_NOT_READY = "purchase_not_ready"
    const val RESTORE_FAILED = "restore_failed"
    const val REWARDED_OFFERED = "rewarded_offered"
    const val REWARDED_NOT_READY = "rewarded_not_ready"
    const val SAVE_FAILED = "save_failed"
    const val SHARE_FAILED = "share_failed"
    const val COPY_FAILED = "copy_failed"
    const val PASTE_FAILED = "paste_failed"
    const val BRUSH_USED = "brush_used"
    const val OBJECT_TAPPED = "object_tapped"
    const val OBJECTS_ERASED = "objects_erased"
    const val TEXT_SEARCHED = "text_searched"
    const val TEXT_REMOVED = "text_removed"
    const val FACES_BLURRED = "faces_blurred"
    const val MARK_FOLLOWED = "mark_followed"
    const val PREVIEW_PLAYED = "preview_played"
    const val AREA_FILLED = "area_filled"
    const val MODEL_DOWNLOAD = "model_download"
    const val COMPARE_OPENED = "compare_opened"
    const val SHOW_CHANGES_OPENED = "show_changes_opened"
    const val UNDO = "undo"
    const val HIDDEN_DATA_OPENED = "hidden_data_opened"
    const val HIDDEN_DATA_SAVED = "hidden_data_saved"
    const val UPSELL_SHOWN = "upsell_shown"
}

/** Where a paywall opened from. Sent as the `source` param. */
object PaywallSource {
    const val SETTINGS = "settings"
    const val SAVE_LIMIT = "save_limit"
    const val SHARE_LIMIT = "share_limit"
    const val COPY_LIMIT = "copy_limit"
    const val QUOTA_CHIP = "quota_chip"
    const val UPSELL_LAST_FREE = "upsell_last_free"
    const val UPSELL_BATCH = "upsell_batch"
}
