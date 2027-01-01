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
import kotlinx.coroutines.delay

/**
 * 投喂小岱：选几元，去爱发电付款。每次打开重新看本月还剩多少。
 * 读取时就按能投喂的样子排好，读完只换余量那一行；没读准就隔一会儿重读，不闪回读取中，跨月时从头再读。
 */
@Composable
internal fun SponsorSheet(show: Boolean, source: String, onOpenUrl: (String) -> Unit, onDismiss: () -> Unit) {
    val strings = SettingsStrings.current
    var stock by remember { mutableStateOf<SponsorStock>(SponsorStock.Loading) }
    var yuan by rememberSaveable { mutableIntStateOf(5) }
    var message by remember { mutableStateOf("") } // 放在表单外面：重读时表单可能消失又出现，填的不能丢
    LaunchedEffect(show) {
        if (!show) return@LaunchedEffect
        while (true) {
            val month = Sponsor.month()
            stock = SponsorStock.Loading
            var settled = false
            var failed = 0
            while (Sponsor.month() == month) {
                if (!settled) {
                    val reading = Sponsor.load()
                    stock = Sponsor.merge(stock, reading.stock)
                    settled = reading.settled
                }
                delay(if (settled) 30_000 else Sponsor.retryDelay(failed++))
            }
        }
    }

    RoundSheet(show, onDismiss, title = strings.groupSponsor, halfFirst = false) {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            when (val now = stock) {
                SponsorStock.Full -> {
                    Text(strings.sponsorFullMessage, color = DzhzTheme.colors.ink)
                    PillButton(CommonStrings.current.ok, onDismiss, Modifier.fillMaxWidth(), primary = true)
                }
                SponsorStock.Unknown -> {
                    SponsorIntro()
                    Text(strings.sponsorLeftUnknown, color = DzhzTheme.colors.ink)
                    PillButton(strings.sponsorItemButton, { onOpenUrl(Sponsor.ITEM_URL); onDismiss() }, Modifier.fillMaxWidth(), primary = true)
                    PillButton(strings.sponsorBoardButton, { onOpenUrl(Sponsor.BOARD_URL); onDismiss() }, Modifier.fillMaxWidth())
                }
                // 同一处调用：读完时不重建，读取期间填的都留着
                SponsorStock.Loading, is SponsorStock.Available ->
                    SponsorForm(now as? SponsorStock.Available, yuan, { yuan = it }, message, { message = it }, source, onOpenUrl, onDismiss)
            }
        }
    }
}

/** 读取余量时可先填写称呼和留言，读完才能前往付款。 */
@Composable
private fun SponsorForm(
    item: SponsorStock.Available?, yuan: Int, onYuan: (Int) -> Unit, message: String, onMessage: (String) -> Unit,
    source: String, onOpenUrl: (String) -> Unit, onDismiss: () -> Unit,
) {
    val strings = SettingsStrings.current
    var name by remember { mutableStateOf(SponsorPrefs.name) }
    val most = item?.most ?: Sponsor.MAX_YUAN

    SponsorIntro()
    when {
        item == null -> Text(strings.sponsorLeftLoading, color = DzhzTheme.colors.muted)
        item.exact && item.left != null -> Text(strings.sponsorLeft(item.left), color = DzhzTheme.colors.ink)
        most > 0 -> Text(strings.sponsorLeftUnknown, color = DzhzTheme.colors.ink)
    }
    if (most == 0) {
        SponsorNote(strings.sponsorNoStock)
        PillButton(CommonStrings.current.ok, onDismiss, Modifier.fillMaxWidth(), primary = true)
        return
    }
    val pay = yuan.coerceIn(1, most)
    if (most == 1) Text(strings.sponsorAmountTitle + " 1" + strings.sponsorAmountSuffix, color = DzhzTheme.colors.ink)
    else AppSlider((1..most).map { "$it" }, pay - 1, { onYuan(it + 1) }, title = strings.sponsorAmountTitle, suffix = strings.sponsorAmountSuffix)
    TextField(name, { text -> text.take(Sponsor.MAX_NAME).let { name = it; SponsorPrefs.name = it } }, Modifier.fillMaxWidth(), label = strings.sponsorNameLabel, singleLine = true)
    TextField(message, { onMessage(it.take(Sponsor.MAX_MESSAGE)) }, Modifier.fillMaxWidth(), label = strings.sponsorMessageLabel, singleLine = false)
    SponsorNote(strings.sponsorPublicNote)
    SponsorNote(strings.sponsorBrowserNote + strings.sponsorOrderMetaNote)
    PillButton(
        strings.sponsorGoButton,
        {
            if (item != null) {
                onOpenUrl(Sponsor.payUrl(item.sku, pay, name, source, message))
                onDismiss()
            }
        },
        Modifier.fillMaxWidth(), primary = true, phase = if (item == null) ButtonPhase.Busy else ButtonPhase.Idle, busyText = strings.sponsorReadingBusy,
    )
}

@Composable
private fun SponsorIntro() = Text(
    SettingsStrings.current.sponsorDisclaimer,
    color = DzhzTheme.colors.muted, style = DzhzTheme.type.small,
)

@Composable
private fun SponsorNote(text: String) = Text(text, color = DzhzTheme.colors.muted, style = DzhzTheme.type.note)
