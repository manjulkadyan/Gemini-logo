package com.manjulkadyan.unblend.monetize

import android.app.Activity
import android.content.Context
import com.manjulkadyan.unblend.BuildConfig
import com.manjulkadyan.unblend.Prefs
import com.manjulkadyan.unblend.ProPlan
import com.revenuecat.purchases.CustomerInfo
import com.revenuecat.purchases.LogLevel
import com.revenuecat.purchases.Offering
import com.revenuecat.purchases.Package
import com.revenuecat.purchases.PurchaseParams
import com.revenuecat.purchases.Purchases
import com.revenuecat.purchases.PurchasesConfiguration
import com.revenuecat.purchases.PurchasesErrorCode
import com.revenuecat.purchases.PurchasesTransactionException
import com.revenuecat.purchases.awaitCustomerInfo
import com.revenuecat.purchases.awaitOfferings
import com.revenuecat.purchases.awaitPurchase
import com.revenuecat.purchases.awaitRestore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A plan's price from Google Play: the text to show, the amount in micros and the ISO currency. */
data class PlanPrice(val formatted: String, val micros: Long, val currency: String)

/**
 * Pro subscriptions through RevenueCat. Pro is the "pro" entitlement. Without a RevenueCat key
 * in the build, [ready] is false and nobody is Pro (debug builds can still turn Pro on to test).
 */
object Billing {
    const val ENTITLEMENT = "pro"

    private lateinit var prefs: Prefs
    private val _pro = MutableStateFlow(false)
    val pro: StateFlow<Boolean> = _pro.asStateFlow()

    /** Local prices from Google Play, once the offering loads. Empty until then. */
    private val _prices = MutableStateFlow<Map<ProPlan, PlanPrice>>(emptyMap())
    val prices: StateFlow<Map<ProPlan, PlanPrice>> = _prices.asStateFlow()

    /** The plan behind the active Pro entitlement. Null for free users and while it is unknown. */
    private val _plan = MutableStateFlow<ProPlan?>(null)
    val plan: StateFlow<ProPlan?> = _plan.asStateFlow()

    private var offering: Offering? = null
    // The plan is matched against the offering, so it is matched again once the offering loads.
    private var lastInfo: CustomerInfo? = null

    val ready: Boolean get() = Purchases.isConfigured

    fun init(context: Context) {
        prefs = Prefs(context)
        // The last known state, so a cold start offline keeps Pro until RevenueCat answers.
        _pro.value = prefs.pro
        val key = BuildConfig.REVENUECAT_API_KEY
        if (key.isBlank()) {
            if (!BuildConfig.DEBUG) setPro(false)
            return
        }
        runCatching {
            if (BuildConfig.DEBUG) Purchases.logLevel = LogLevel.DEBUG
            Purchases.configure(PurchasesConfiguration.Builder(context, key).build())
            Purchases.sharedInstance.updatedCustomerInfoListener =
                com.revenuecat.purchases.interfaces.UpdatedCustomerInfoListener { apply(it) }
        }.onFailure(Telemetry::recordError)
    }

    /**
     * Links RevenueCat purchases to the same Analytics user, when Firebase runs too. Call only
     * once Analytics is allowed: asking for its ID creates one.
     */
    fun linkAnalytics() {
        if (!ready) return
        Telemetry.appInstanceId { id ->
            runCatching { Purchases.sharedInstance.setFirebaseAppInstanceID(id) }
        }
    }

    /** Refreshes Pro and prices. Safe to call often: RevenueCat caches both. */
    suspend fun refresh() {
        if (!ready) return
        runCatching { apply(Purchases.sharedInstance.awaitCustomerInfo()) }
        runCatching {
            val o = Purchases.sharedInstance.awaitOfferings().current
            offering = o
            if (o != null) {
                _prices.value = buildMap {
                    for (plan in ProPlan.entries) {
                        val p = packageOf(plan)?.product?.price ?: continue
                        put(plan, PlanPrice(p.formatted, p.amountMicros, p.currencyCode))
                    }
                }
                lastInfo?.let(::apply)
            }
        }
    }

    /** The price of [plan] as an amount and an ISO currency code, for purchase events. */
    fun priceOf(plan: ProPlan): Pair<Double, String>? {
        val p = packageOf(plan)?.product?.price ?: return null
        return p.amountMicros / 1_000_000.0 to p.currencyCode
    }

    /** How many percent a year on the yearly plan saves over twelve months, or null if unknown. */
    fun yearlySaving(): Int? {
        val (month, monthCurrency) = priceOf(ProPlan.MONTHLY) ?: return null
        val (year, yearCurrency) = priceOf(ProPlan.YEARLY) ?: return null
        if (monthCurrency != yearCurrency || month <= 0) return null
        return ((1 - year / (12 * month)) * 100).toInt().takeIf { it > 0 }
    }

    private fun packageOf(plan: ProPlan): Package? = when (plan) {
        ProPlan.MONTHLY -> offering?.monthly
        ProPlan.YEARLY -> offering?.annual
        ProPlan.LIFETIME -> offering?.lifetime
    }

    sealed interface Result {
        data object Purchased : Result
        data object Cancelled : Result
        /** Google Play waits for the payment, for example a slow UPI or a cash payment. */
        data object Pending : Result
        data object NotAvailable : Result
        data class Failed(val message: String?) : Result
    }

    suspend fun purchase(activity: Activity, plan: ProPlan): Result {
        if (!ready) return Result.NotAvailable
        if (offering == null) refresh()
        val pkg: Package = packageOf(plan) ?: return Result.NotAvailable
        return try {
            val r = Purchases.sharedInstance.awaitPurchase(PurchaseParams.Builder(activity, pkg).build())
            apply(r.customerInfo)
            if (_pro.value) Result.Purchased else Result.Failed(null)
        } catch (e: PurchasesTransactionException) {
            when {
                e.userCancelled -> Result.Cancelled
                e.code == PurchasesErrorCode.PaymentPendingError -> Result.Pending
                else -> Result.Failed(e.message)
            }
        } catch (e: Exception) {
            Telemetry.recordError(e)
            Result.Failed(e.message)
        }
    }

    /** Returns true when a Pro purchase came back. */
    suspend fun restore(): Boolean? {
        if (!ready) return null
        return try {
            apply(Purchases.sharedInstance.awaitRestore())
            _pro.value
        } catch (e: Exception) {
            null
        }
    }

    /** Debug builds without a RevenueCat key: turns Pro on so the paid flow can be tried. */
    fun debugGrant() {
        if (BuildConfig.DEBUG) setPro(true, ProPlan.YEARLY)
    }

    private fun apply(info: CustomerInfo) {
        lastInfo = info
        val ent = info.entitlements.active[ENTITLEMENT]
        setPro(ent != null, ent?.let { planOf(it.productIdentifier, it.productPlanIdentifier) })
    }

    /**
     * Matches an entitlement to a plan. Google Play subscription products have the ID
     * "subscription:basePlan", so monthly and yearly can share one subscription. The full ID is
     * matched first and the subscription ID alone after that.
     */
    private fun planOf(productId: String, basePlan: String?): ProPlan? {
        val full = if (basePlan != null && ':' !in productId) "$productId:$basePlan" else productId
        return ProPlan.entries.firstOrNull { packageOf(it)?.product?.id == full }
            ?: ProPlan.entries.firstOrNull {
                packageOf(it)?.product?.id?.substringBefore(':') == productId.substringBefore(':')
            }
    }

    private fun setPro(v: Boolean, plan: ProPlan? = null) {
        prefs.pro = v
        _pro.value = v
        _plan.value = if (v) plan else null
        Telemetry.setPro(v)
        Telemetry.userProperty("plan", if (!v) "none" else plan?.name?.lowercase() ?: "unknown")
    }
}
