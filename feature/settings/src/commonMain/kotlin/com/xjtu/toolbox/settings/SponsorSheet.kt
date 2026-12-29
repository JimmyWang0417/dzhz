package com.xjtu.toolbox.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.controls.AppSlider
import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.theme.DzhzTheme

/** 投喂小岱：选几元，去爱发电付款。每次打开重新看本月还剩多少。 */
@Composable
internal fun SponsorSheet(show: Boolean, source: String, onOpenUrl: (String) -> Unit, onDismiss: () -> Unit) {
    val strings = SettingsStrings.current
    val common = CommonStrings.current
    var item by remember { mutableStateOf<SponsorItem?>(null) }
    var loading by remember { mutableStateOf(true) }
    var yuan by rememberSaveable { mutableIntStateOf(5) }
    var name by remember(show) { mutableStateOf(SponsorPrefs.name) }
    LaunchedEffect(show) {
        if (!show) return@LaunchedEffect
        loading = true
        item = Sponsor.load()
        loading = false
    }
    val most = minOf(item?.left ?: Sponsor.MAX_YUAN, Sponsor.MAX_YUAN)
    val full = !loading && item != null && most <= 0
    val pay = yuan.coerceIn(1, most.coerceAtLeast(1))

    RoundSheet(show, onDismiss, title = strings.groupSponsor, halfFirst = false) {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            if (full) {
                Text(strings.sponsorFullMessage, color = DzhzTheme.colors.ink)
            } else {
                Text(
                    strings.sponsorDisclaimer,
                    color = DzhzTheme.colors.muted, style = DzhzTheme.type.small,
                )
                if (item != null) {
                    if (most >= 2) {
                        AppSlider((1..most).map { "$it" }, pay - 1, { yuan = it + 1 }, title = strings.sponsorAmountTitle, suffix = strings.sponsorAmountSuffix)
                    } else {
                        Text(strings.sponsorRemainingOne, color = DzhzTheme.colors.ink)
                    }
                    TextField(name, { text -> text.take(Sponsor.MAX_NAME).let { name = it; SponsorPrefs.name = it } }, Modifier.fillMaxWidth(), label = strings.sponsorNameLabel, singleLine = true)
                }
                Text(
                    strings.sponsorBrowserNote +
                        if (item == null) "" else strings.sponsorOrderMetaNote,
                    color = DzhzTheme.colors.muted, style = DzhzTheme.type.note,
                )
            }
            PillButton(
                if (full) common.ok else strings.sponsorGoButton,
                {
                    if (!full) onOpenUrl(item?.let { Sponsor.payUrl(it.sku, pay, name, source) } ?: Sponsor.itemUrl)
                    onDismiss()
                },
                Modifier.fillMaxWidth(), primary = true, phase = if (loading) ButtonPhase.Busy else ButtonPhase.Idle, busyText = strings.sponsorOpeningBusy,
            )
        }
    }
}
