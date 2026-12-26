package com.manjulkadyan.unblend.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import com.manjulkadyan.unblend.MainViewModel
import com.manjulkadyan.unblend.R
import com.manjulkadyan.unblend.monetize.Ads

/** Web pages the app opens. Settings and the paywall use the same addresses. */
object Links {
    private const val SITE = "https://revaramdoot.com"
    const val PRIVACY = "$SITE/privacy-unblend"
    const val TERMS = "$SITE/terms-unblend"
    const val DELETE_DATA = "$SITE/unblend/delete_data"
    const val LICENSES = "$SITE/unblend/licenses"

    /** The Settings "About" rows, in order. */
    val LEGAL = listOf(
        R.string.privacy_policy to PRIVACY,
        R.string.terms_of_service to TERMS,
        R.string.delete_your_data to DELETE_DATA,
        R.string.open_source_licenses to LICENSES,
    )

    /** Google Play's page for this app's subscription, where it can be changed or cancelled. */
    fun manageSubscription(packageName: String) =
        "https://play.google.com/store/account/subscriptions?package=$packageName"
}

/**
 * Opens a web page in the browser. The person comes back from it, so the next app open ad is
 * skipped. Without a browser, the view model shows a message.
 */
@Composable
fun rememberOpenUrl(vm: MainViewModel): (String) -> Unit {
    val context = LocalContext.current
    return remember(context, vm) {
        { url ->
            try {
                Ads.skipNextAppOpen()
                context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
            } catch (_: ActivityNotFoundException) {
                vm.noBrowser()
            }
        }
    }
}
