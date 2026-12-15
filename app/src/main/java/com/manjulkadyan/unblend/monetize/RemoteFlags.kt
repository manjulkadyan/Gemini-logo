package com.manjulkadyan.unblend.monetize

import com.google.firebase.remoteconfig.FirebaseRemoteConfig
import com.google.firebase.remoteconfig.FirebaseRemoteConfigSettings

/**
 * Values the Firebase console can change without a release. The defaults below apply until a
 * fetch succeeds, and always when Firebase is not set up.
 */
object RemoteFlags {
    private val defaults: Map<String, Any> = mapOf(
        "free_saves_per_day" to 3L,
        "ads_enabled" to true,
        "banner_enabled" to true,
        "interstitial_enabled" to true,
        "interstitial_min_interval_seconds" to 180L,
        "app_open_enabled" to true,
        "rewarded_enabled" to true,
        "paywall_enabled" to true,
    )

    private var rc: FirebaseRemoteConfig? = null

    /** Sets the defaults and fetches new values in the background. Call after [Telemetry.init]. */
    fun init(debug: Boolean) {
        if (!Telemetry.firebaseReady) return
        rc = runCatching {
            FirebaseRemoteConfig.getInstance().apply {
                setConfigSettingsAsync(
                    FirebaseRemoteConfigSettings.Builder()
                        .setMinimumFetchIntervalInSeconds(if (debug) 0 else 3600)
                        .build(),
                )
                setDefaultsAsync(defaults)
                fetchAndActivate()
            }
        }.onFailure(Telemetry::recordError).getOrNull()
    }

    private fun long(key: String): Long = rc?.getLong(key) ?: defaults[key] as Long
    private fun bool(key: String): Boolean = rc?.getBoolean(key) ?: defaults[key] as Boolean

    val freeSavesPerDay: Int get() = long("free_saves_per_day").coerceIn(0, 1000).toInt()
    val adsEnabled: Boolean get() = bool("ads_enabled")
    val bannerEnabled: Boolean get() = adsEnabled && bool("banner_enabled")
    val interstitialEnabled: Boolean get() = adsEnabled && bool("interstitial_enabled")
    val interstitialMinIntervalMs: Long get() = long("interstitial_min_interval_seconds").coerceAtLeast(0) * 1000
    val appOpenEnabled: Boolean get() = adsEnabled && bool("app_open_enabled")
    val rewardedEnabled: Boolean get() = adsEnabled && bool("rewarded_enabled")
    val paywallEnabled: Boolean get() = bool("paywall_enabled")
}
