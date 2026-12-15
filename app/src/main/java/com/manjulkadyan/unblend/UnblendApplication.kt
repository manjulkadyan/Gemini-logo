package com.manjulkadyan.unblend

import android.app.Application
import com.manjulkadyan.unblend.monetize.Ads
import com.manjulkadyan.unblend.monetize.Billing
import com.manjulkadyan.unblend.monetize.RemoteFlags
import com.manjulkadyan.unblend.monetize.Telemetry

class UnblendApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Telemetry.init(this)
        RemoteFlags.init(BuildConfig.DEBUG)
        Billing.init(this)
        Ads.init(this)
    }
}
