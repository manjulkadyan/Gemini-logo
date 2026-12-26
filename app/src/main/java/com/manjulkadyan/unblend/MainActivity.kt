package com.manjulkadyan.unblend

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.manjulkadyan.unblend.monetize.Ads
import com.manjulkadyan.unblend.monetize.Billing
import com.manjulkadyan.unblend.ui.ThemeMode
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import com.manjulkadyan.unblend.ui.UnblendApp
import com.manjulkadyan.unblend.ui.UnblendTheme

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleShare(intent)
        Ads.gatherConsent(this)
        // Listens before the refresh below, which is where an expired Pro turns off.
        lifecycleScope.launch {
            Billing.pro.drop(1).collect { pro ->
                Ads.onProChanged(pro)
                if (!pro) Ads.gatherConsent(this@MainActivity)
            }
        }
        lifecycleScope.launch { Billing.refresh() }
        setContent {
            SystemBarsFollowTheme(vm.theme)
            UnblendTheme(vm.theme) { UnblendApp(vm) }
        }
    }

    /** Sets the status and navigation bar icon colours from the in-app theme, not only the phone's. */
    @Composable
    private fun SystemBarsFollowTheme(mode: ThemeMode) {
        val dark = when (mode) {
            ThemeMode.SYSTEM -> isSystemInDarkTheme()
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
        }
        DisposableEffect(dark) {
            val style = if (dark) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            }
            enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            onDispose {}
        }
    }

    override fun onStart() {
        super.onStart()
        AppVisibility.foreground = true
    }

    override fun onStop() {
        AppVisibility.foreground = false
        super.onStop()
    }

    /** The photo picker, a share sheet or a web page: coming back from them is no new visit. */
    @Deprecated("Deprecated in Java")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        Ads.skipNextAppOpen()
        super.startActivityForResult(intent, requestCode, options)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(intent: Intent?) {
        intent ?: return
        // Reopened from Recents: the files were handled when the app first got them.
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        // A share, Edit, Open with, the tile or the widget came here to do a job. No app open ad on top.
        if (intent.action != null && intent.action != Intent.ACTION_MAIN) Ads.cancelPendingAppOpen()
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.streamExtra())
            Intent.ACTION_SEND_MULTIPLE -> intent.streamListExtra()
            // Gallery "Edit" and "Open with".
            Intent.ACTION_EDIT, Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Launchers.ACTION_PICK -> {
                vm.requestPicker()
                emptyList()
            }
            else -> emptyList()
        }
        vm.add(uris)
    }

    @Suppress("DEPRECATION")
    private fun Intent.streamExtra(): Uri? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else getParcelableExtra(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun Intent.streamListExtra(): List<Uri> =
        (if (Build.VERSION.SDK_INT >= 33) getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else getParcelableArrayListExtra(Intent.EXTRA_STREAM)) ?: emptyList()
}
