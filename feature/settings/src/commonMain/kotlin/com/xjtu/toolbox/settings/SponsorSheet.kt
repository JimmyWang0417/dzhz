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

/**
 * 投喂小岱：选几元，去爱发电付款。每次打开重新看本月还剩多少。
 * 读取时就按能投喂的样子排好，读完只换余量那一行；再次打开先显示上一次读到的，但要等这一次读完才能前往付款。
 */
@Composable
internal fun SponsorSheet(show: Boolean, source: String, onOpenUrl: (String) -> Unit, onDismiss: () -> Unit) {
    val strings = SettingsStrings.current
    var stock by remember { mutableStateOf<SponsorStock>(SponsorStock.Loading) }
    var yuan by rememberSaveable { mutableIntStateOf(5) }
    var checking by remember { mutableStateOf(true) }
    LaunchedEffect(show) {
        if (!show) return@LaunchedEffect
        checking = true
        stock = Sponsor.load()
        checking = false
    }

    RoundSheet(show, onDismiss, title = strings.groupSponsor, halfFirst = false) {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            when (val now = stock) {
                SponsorStock.SoldOut -> {
                    Text(strings.sponsorFullMessage, color = DzhzTheme.colors.ink)
                    PillButton(CommonStrings.current.ok, onDismiss, Modifier.fillMaxWidth(), primary = true)
                }
                SponsorStock.Unknown -> {
                    SponsorIntro()
                    Text(strings.sponsorLeftUnknown, color = DzhzTheme.colors.ink)
                    SponsorNote(strings.sponsorBrowserNote)
                    PillButton(strings.sponsorGoButton, { onOpenUrl(Sponsor.itemUrl); onDismiss() }, Modifier.fillMaxWidth(), primary = true)
                }
                // 同一处调用：读完时不重建，读取期间填的都留着
                SponsorStock.Loading, is SponsorStock.Available ->
                    SponsorForm(now as? SponsorStock.Available, checking, yuan, { yuan = it }, source, onOpenUrl, onDismiss)
            }
        }
    }
}

/** 填金额和称呼。[item] 为 `null` 表示还没读到过余量；[checking] 时可以先填，读完才能前往付款。 */
@Composable
private fun SponsorForm(
    item: SponsorStock.Available?, checking: Boolean, yuan: Int, onYuan: (Int) -> Unit, source: String, onOpenUrl: (String) -> Unit, onDismiss: () -> Unit,
) {
    val strings = SettingsStrings.current
    var name by remember { mutableStateOf(SponsorPrefs.name) }
    val most = item?.most ?: Sponsor.MAX_YUAN
    val pay = yuan.coerceIn(1, most)

    SponsorIntro()
    when {
        item == null -> Text(strings.sponsorLeftLoading, color = DzhzTheme.colors.muted)
        item.left == null -> Text(strings.sponsorLeftUnlimited, color = DzhzTheme.colors.ink)
        else -> Text(strings.sponsorLeft(item.left), color = DzhzTheme.colors.ink)
    }
    if (most >= 2) AppSlider((1..most).map { "$it" }, pay - 1, { onYuan(it + 1) }, title = strings.sponsorAmountTitle, suffix = strings.sponsorAmountSuffix)
    TextField(name, { text -> text.take(Sponsor.MAX_NAME).let { name = it; SponsorPrefs.name = it } }, Modifier.fillMaxWidth(), label = strings.sponsorNameLabel, singleLine = true)
    SponsorNote(strings.sponsorBrowserNote + strings.sponsorOrderMetaNote)
    PillButton(
        strings.sponsorGoButton,
        {
            if (item != null && !checking) {
                onOpenUrl(Sponsor.payUrl(item.sku, pay, name, source))
                onDismiss()
            }
        },
        Modifier.fillMaxWidth(), primary = true, phase = if (checking) ButtonPhase.Busy else ButtonPhase.Idle, busyText = strings.sponsorReadingBusy,
    )
}

@Composable
private fun SponsorIntro() = Text(
    SettingsStrings.current.sponsorDisclaimer,
    color = DzhzTheme.colors.muted, style = DzhzTheme.type.small,
)

@Composable
private fun SponsorNote(text: String) = Text(text, color = DzhzTheme.colors.muted, style = DzhzTheme.type.note)
