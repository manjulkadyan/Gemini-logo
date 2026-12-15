package com.manjulkadyan.unblend.monetize

import android.content.Context
import android.os.Bundle
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics

/**
 * Analytics events and crash reports through Firebase. Every call does nothing when the build
 * has no google-services.json, so Firebase is never required. Events carry counts and kinds only:
 * never a file name, a path or image content.
 */
object Telemetry {
    private var analytics: FirebaseAnalytics? = null

    /** True when Firebase started, so Remote Config and Crashlytics can be used too. */
    var firebaseReady = false
        private set

    fun init(context: Context) {
        firebaseReady = runCatching {
            FirebaseApp.getApps(context).isNotEmpty() || FirebaseApp.initializeApp(context) != null
        }.getOrDefault(false)
        if (!firebaseReady) return
        analytics = runCatching { FirebaseAnalytics.getInstance(context) }.getOrNull()
    }

    fun event(name: String, vararg params: Pair<String, Any>) {
        val a = analytics ?: return
        val b = Bundle()
        for ((k, v) in params) when (v) {
            is Int -> b.putLong(k, v.toLong())
            is Long -> b.putLong(k, v)
            is Double -> b.putDouble(k, v)
            is Float -> b.putDouble(k, v.toDouble())
            is Boolean -> b.putLong(k, if (v) 1 else 0)
            else -> b.putString(k, v.toString())
        }
        runCatching { a.logEvent(name, b) }
    }

    fun setPro(pro: Boolean) {
        runCatching { analytics?.setUserProperty("pro", pro.toString()) }
    }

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
    const val PURCHASE_FAILED = "purchase_failed"
    const val RESTORE_COMPLETED = "restore_completed"
    const val REWARDED_EARNED = "rewarded_earned"
    const val AD_SHOWN = "ad_shown"
}
