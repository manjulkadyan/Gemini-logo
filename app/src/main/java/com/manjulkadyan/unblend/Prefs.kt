package com.manjulkadyan.unblend

import android.content.Context
import com.manjulkadyan.unblend.monetize.RemoteFlags
import com.manjulkadyan.unblend.ui.ThemeMode
import java.time.LocalDate

enum class FormatPref { SAME, JPEG, PNG }
enum class NamePref { SUFFIX, SAME }

/** Pro plans. Prices come from Google Play through RevenueCat, with string resources as a fallback. */
enum class ProPlan { MONTHLY, YEARLY, LIFETIME }

/** Small settings store. Free saves reset at local midnight. [pro] caches the last known Pro state. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("unblend", Context.MODE_PRIVATE)

    var theme: ThemeMode
        get() = runCatching { ThemeMode.valueOf(sp.getString("theme", null)!!) }.getOrDefault(ThemeMode.SYSTEM)
        set(v) = sp.edit().putString("theme", v.name).apply()

    var format: FormatPref
        get() = runCatching { FormatPref.valueOf(sp.getString("format", null)!!) }.getOrDefault(FormatPref.SAME)
        set(v) = sp.edit().putString("format", v.name).apply()

    var naming: NamePref
        get() = runCatching { NamePref.valueOf(sp.getString("naming", null)!!) }.getOrDefault(NamePref.SUFFIX)
        set(v) = sp.edit().putString("naming", v.name).apply()

    var pro: Boolean
        get() = sp.getBoolean("pro", false)
        set(v) = sp.edit().putBoolean("pro", v).apply()

    /** True once a copy was saved, so the provenance note has been read at least once. */
    var hasSaved: Boolean
        get() = sp.getBoolean("has_saved", false)
        set(v) = sp.edit().putBoolean("has_saved", v).apply()

    /** Copies saved, shared or copied over the app's lifetime. Drives the review prompt. */
    var totalExports: Int
        get() = sp.getInt("total_exports", 0)
        set(v) = sp.edit().putInt("total_exports", v).apply()

    /** The in-app review is asked for at most once. */
    var reviewAsked: Boolean
        get() = sp.getBoolean("review_asked", false)
        set(v) = sp.edit().putBoolean("review_asked", v).apply()

    /** Notification permission is asked for at most once, before the first background run. */
    var notificationsAsked: Boolean
        get() = sp.getBoolean("notifications_asked", false)
        set(v) = sp.edit().putBoolean("notifications_asked", v).apply()

    fun savesLeftToday(): Int {
        if (pro) return Int.MAX_VALUE
        if (isNewDay()) return RemoteFlags.freeSavesPerDay
        return (RemoteFlags.freeSavesPerDay + sp.getInt("saves_bonus", 0) - sp.getInt("saves_used", 0)).coerceAtLeast(0)
    }

    fun countSave() {
        if (pro) return
        rollDay()
        sp.edit().putInt("saves_used", sp.getInt("saves_used", 0) + 1).apply()
    }

    /** Adds [n] saves for today, after a rewarded ad. */
    fun grantBonusSaves(n: Int) {
        if (n <= 0) return
        rollDay()
        sp.edit().putInt("saves_bonus", sp.getInt("saves_bonus", 0) + n).apply()
    }

    private fun rollDay() {
        if (isNewDay()) {
            sp.edit().putString("saves_day", LocalDate.now().toString())
                .putInt("saves_used", 0).putInt("saves_bonus", 0).apply()
        }
    }

    /**
     * True when the stored day is before today, so setting the clock back gives no new saves.
     * A stored day more than one day ahead is a wrong clock (one day covers time zone travel),
     * and it resets too, so a bad date cannot block saves for months.
     */
    private fun isNewDay(): Boolean {
        val today = LocalDate.now()
        val stored = sp.getString("saves_day", null)
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: return true
        return stored.isBefore(today) || stored.isAfter(today.plusDays(1))
    }
}
