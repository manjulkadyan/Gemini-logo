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

/**
 * Pro subscriptions through RevenueCat. Pro is the "pro" entitlement. Without a RevenueCat key
 * in the build, [ready] is false and nobody is Pro (debug builds can still turn Pro on to test).
 */
object Billing {
    const val ENTITLEMENT = "pro"

    private lateinit var prefs: Prefs
    private val _pro = MutableStateFlow(false)
    val pro: StateFlow<Boolean> = _pro.asStateFlow()

    /** Local prices from Google Play, once the offering loads. Null until then. */
    private val _prices = MutableStateFlow<Map<ProPlan, String>>(emptyMap())
    val prices: StateFlow<Map<ProPlan, String>> = _prices.asStateFlow()

    private var offering: Offering? = null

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
                    o.monthly?.let { put(ProPlan.MONTHLY, it.product.price.formatted) }
                    o.annual?.let { put(ProPlan.YEARLY, it.product.price.formatted) }
                    o.lifetime?.let { put(ProPlan.LIFETIME, it.product.price.formatted) }
                }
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
        val ent = info.entitlements.active[ENTITLEMENT]
        val plan = ent?.productIdentifier?.let { id ->
            ProPlan.entries.firstOrNull { packageOf(it)?.product?.id?.substringBefore(':') == id.substringBefore(':') }
        }
        setPro(ent != null, plan)
    }

    private fun setPro(v: Boolean, plan: ProPlan? = null) {
        prefs.pro = v
        _pro.value = v
        Telemetry.setPro(v)
        Telemetry.userProperty("plan", if (!v) "none" else plan?.name?.lowercase() ?: "unknown")
    }
}
