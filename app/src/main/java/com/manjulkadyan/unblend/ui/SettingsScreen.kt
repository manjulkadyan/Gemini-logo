package com.manjulkadyan.unblend.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.manjulkadyan.unblend.AiModel
import com.manjulkadyan.unblend.BuildConfig
import com.manjulkadyan.unblend.FormatPref
import com.manjulkadyan.unblend.MainViewModel
import com.manjulkadyan.unblend.NamePref
import com.manjulkadyan.unblend.ProPlan
import com.manjulkadyan.unblend.R
import com.manjulkadyan.unblend.monetize.Ads
import com.manjulkadyan.unblend.monetize.PaywallSource
import com.manjulkadyan.unblend.monetize.findActivity
import java.util.Locale

private enum class Picker { FORMAT, NAME, THEME }

@Composable
fun SettingsScreen(vm: MainViewModel) {
    val c = Ub.colors
    val context = LocalContext.current
    val open = rememberOpenUrl(vm)
    var picker by remember { mutableStateOf<Picker?>(null) }
    val formatLabels = listOf(
        FormatPref.SAME to stringResource(R.string.format_same_each),
        FormatPref.JPEG to stringResource(R.string.format_jpeg),
        FormatPref.PNG to stringResource(R.string.format_png),
    )
    val nameLabels = listOf(
        NamePref.SUFFIX to stringResource(R.string.file_name_suffix),
        NamePref.SAME to stringResource(R.string.file_name_same),
    )
    val themeLabels = listOf(
        ThemeMode.SYSTEM to stringResource(R.string.theme_system),
        ThemeMode.LIGHT to stringResource(R.string.theme_light),
        ThemeMode.DARK to stringResource(R.string.theme_dark),
    )
    Column(Modifier.fillMaxSize().background(c.ground)) {
        AppBar(
            title = stringResource(R.string.settings),
            navigation = { UbIconButton(R.drawable.ic_back, stringResource(R.string.back), { vm.back() }) },
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            SectionLabel(stringResource(R.string.saving))
            Column(Modifier.fillMaxWidth().background(c.surface)) {
                SettingRow(stringResource(R.string.save_to), stringResource(R.string.save_to_value), null)
                Hairline(Modifier.padding(start = Space.l))
                SettingRow(stringResource(R.string.format), formatLabels.first { it.first == vm.format }.second, { picker = Picker.FORMAT })
                Hairline(Modifier.padding(start = Space.l))
                SettingRow(stringResource(R.string.file_name), nameLabels.first { it.first == vm.naming }.second, { picker = Picker.NAME })
                if (vm.recent.isNotEmpty()) {
                    Hairline(Modifier.padding(start = Space.l))
                    SettingRow(stringResource(R.string.clear_recent), stringResource(R.string.clear_recent_detail), vm::clearRecent)
                }
            }
            SectionLabel(stringResource(R.string.display))
            Column(Modifier.fillMaxWidth().background(c.surface)) {
                SettingRow(stringResource(R.string.theme), themeLabels.first { it.first == vm.theme }.second, { picker = Picker.THEME })
                Hairline(Modifier.padding(start = Space.l))
                // Android 13 and later keep a language per app; older phones follow the phone.
                if (Build.VERSION.SDK_INT >= 33) {
                    SettingRow(stringResource(R.string.language), currentLanguage(), {
                        val intent = Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        try {
                            // The person comes back from system settings, so no app open ad.
                            Ads.skipNextAppOpen()
                            context.startActivity(intent)
                        } catch (_: ActivityNotFoundException) {}
                    })
                } else {
                    SettingRow(stringResource(R.string.language), stringResource(R.string.language_follows_phone), null)
                }
            }
            SectionLabel(stringResource(R.string.ai_models))
            Column(Modifier.fillMaxWidth().background(c.surface)) {
                if (vm.models.files(AiModel.FILL) == null) {
                    SettingRow(
                        stringResource(R.string.ai_fill), stringResource(R.string.model_not_downloaded, bytesLabel(AiModel.FILL.bytes)),
                        { vm.withModel(AiModel.FILL) {} },
                    )
                }
                if (vm.models.files(AiModel.OBJECTS) == null) {
                    SettingRow(
                        stringResource(R.string.object_selection), stringResource(R.string.model_not_downloaded, bytesLabel(AiModel.OBJECTS.bytes)),
                        { vm.withModel(AiModel.OBJECTS) {} },
                    )
                }
                if (vm.modelBytes > 0) {
                    SettingRow(stringResource(R.string.model_delete), stringResource(R.string.model_delete_detail, bytesLabel(vm.modelBytes)), vm::deleteModels)
                }
            }
            SectionLabel(stringResource(R.string.what_unblend_changes))
            Text(
                stringResource(R.string.what_unblend_changes_body), style = Ub.type.bodySm, color = c.ink,
                modifier = Modifier.fillMaxWidth().background(c.surface).padding(Space.l),
            )
            SectionLabel(stringResource(R.string.unblend_pro))
            Column(Modifier.fillMaxWidth().background(c.surface)) {
                if (vm.pro) {
                    SettingRow(stringResource(R.string.unblend_pro), stringResource(R.string.pro_active), null)
                    // A lifetime purchase has nothing to manage. An unknown plan shows the row.
                    if (vm.proPlan != ProPlan.LIFETIME) {
                        Hairline(Modifier.padding(start = Space.l))
                        SettingRow(
                            stringResource(R.string.manage_subscription), stringResource(R.string.manage_subscription_detail),
                            { open(Links.manageSubscription(context.packageName)) },
                        )
                    }
                } else if (vm.paywallEnabled) {
                    val monthly = vm.prices[ProPlan.MONTHLY]
                    val body = if (monthly != null) stringResource(R.string.pro_row_body, monthly.formatted)
                        else stringResource(R.string.pro_row_body_plain)
                    SettingRow(stringResource(R.string.unlock_pro), body, { vm.openProSheet(PaywallSource.SETTINGS) })
                }
                Hairline(Modifier.padding(start = Space.l))
                SettingRow(stringResource(R.string.restore_purchase), null, vm::restorePurchase)
            }
            // Only where the law asks for it (EEA, UK, Switzerland). Pro users need it too, for analytics.
            val privacyOptions by Ads.privacyOptionsRequired.collectAsState()
            if (privacyOptions) {
                SectionLabel(stringResource(R.string.privacy))
                Column(Modifier.fillMaxWidth().background(c.surface)) {
                    SettingRow(stringResource(R.string.privacy_options), stringResource(R.string.privacy_options_detail), {
                        context.findActivity()?.let(Ads::showPrivacyOptions)
                    })
                }
            }
            SectionLabel(stringResource(R.string.about))
            Column(Modifier.fillMaxWidth().background(c.surface)) {
                Links.LEGAL.forEachIndexed { i, (title, url) ->
                    if (i > 0) Hairline(Modifier.padding(start = Space.l))
                    SettingRow(stringResource(title), null, { open(url) })
                }
            }
            Text(
                stringResource(R.string.version, BuildConfig.VERSION_NAME), style = Ub.type.caption, color = c.inkMuted,
                modifier = Modifier.padding(Space.l),
            )
        }
    }
    when (picker) {
        Picker.FORMAT -> ChoiceSheet(stringResource(R.string.format), formatLabels, vm.format, vm::chooseFormat) { picker = null }
        Picker.NAME -> ChoiceSheet(stringResource(R.string.file_name), nameLabels, vm.naming, vm::chooseNaming) { picker = null }
        Picker.THEME -> ChoiceSheet(stringResource(R.string.theme), themeLabels, vm.theme, vm::chooseTheme) { picker = null }
        null -> Unit
    }
}

/** Name of the language the app shows, in that language. */
@Composable
private fun currentLanguage(): String {
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
}
