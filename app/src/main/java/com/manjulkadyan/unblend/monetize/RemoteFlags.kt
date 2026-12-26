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
        "app_open_min_interval_seconds" to 240L,
        "rewarded_enabled" to true,
        "paywall_enabled" to true,
        "rewarded_saves_per_ad" to 5L,
        "quota_chip_enabled" to true,
        "upsell_last_free_save" to true,
        "upsell_after_batch" to true,
        "paywall_default_plan" to "yearly",
        "lifetime_enabled" to true,
        "model_mirror" to "",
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
    private fun string(key: String): String = rc?.getString(key)?.takeIf { it.isNotBlank() } ?: defaults[key] as String

    val freeSavesPerDay: Int get() = long("free_saves_per_day").coerceIn(0, 1000).toInt()
    val adsEnabled: Boolean get() = bool("ads_enabled")
    val bannerEnabled: Boolean get() = adsEnabled && bool("banner_enabled")
    val interstitialEnabled: Boolean get() = adsEnabled && bool("interstitial_enabled")
    val interstitialMinIntervalMs: Long get() = long("interstitial_min_interval_seconds").coerceAtLeast(0) * 1000
    val appOpenEnabled: Boolean get() = adsEnabled && bool("app_open_enabled")
    /** The app open ad waits this long after any full-screen ad, its own included. */
    val appOpenMinIntervalMs: Long get() = long("app_open_min_interval_seconds").coerceAtLeast(0) * 1000
    val rewardedEnabled: Boolean get() = adsEnabled && bool("rewarded_enabled")
    val paywallEnabled: Boolean get() = bool("paywall_enabled")

    /** How many waiting saves one rewarded ad unlocks. At least 1. */
    val rewardedSavesPerAd: Int get() = long("rewarded_saves_per_ad").coerceIn(1, 100).toInt()
    val quotaChipEnabled: Boolean get() = bool("quota_chip_enabled")
    val upsellLastFreeSave: Boolean get() = paywallEnabled && bool("upsell_last_free_save")
    val upsellAfterBatch: Boolean get() = paywallEnabled && bool("upsell_after_batch")

    /** "monthly", "yearly" or "lifetime". Anything else reads as yearly. */
    val paywallDefaultPlan: String get() = string("paywall_default_plan").lowercase()
    /** Folder address to download AI models from before their usual source, or null. */
    val modelMirror: String? get() = string("model_mirror").trimEnd('/').takeIf { it.startsWith("https://") }
    val lifetimeEnabled: Boolean get() = bool("lifetime_enabled")
}
