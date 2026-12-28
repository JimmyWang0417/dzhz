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

    RoundSheet(show, onDismiss, title = "投喂小岱", halfFirst = false) {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            if (full) {
                Text("小岱这个月已经吃饱啦，谢谢大家", color = DzhzTheme.colors.ink)
            } else {
                Text(
                    "自愿支援，付一次算一次。优先用于域名、服务器等开支，结余用来感谢参与维护的同学。所有功能一直免费，不提供额外权益。",
                    color = DzhzTheme.colors.muted, style = DzhzTheme.type.small,
                )
                if (item != null) {
                    if (most >= 2) {
                        AppSlider((1..most).map { "$it" }, pay - 1, { yuan = it + 1 }, title = "金额", suffix = " 元")
                    } else {
                        Text("本月还差 1 元", color = DzhzTheme.colors.ink)
                    }
                    TextField(name, { text -> text.take(Sponsor.MAX_NAME).let { name = it; SponsorPrefs.name = it } }, Modifier.fillMaxWidth(), label = "怎么称呼你（选填，会出现在感谢名单）", singleLine = true)
                }
                Text(
                    "将在浏览器中打开爱发电付款，需要用手机号或邮箱验证。" +
                        if (item == null) "" else "订单会附上应用版本和系统类型，不含账号信息。",
                    color = DzhzTheme.colors.muted, style = DzhzTheme.type.note,
                )
            }
            PillButton(
                if (full) "好" else "前往爱发电",
                {
                    if (!full) onOpenUrl(item?.let { Sponsor.payUrl(it.sku, pay, name, source) } ?: Sponsor.itemUrl)
                    onDismiss()
                },
                Modifier.fillMaxWidth(), primary = true, phase = if (loading) ButtonPhase.Busy else ButtonPhase.Idle, busyText = "正在打开",
            )
        }
    }
}
