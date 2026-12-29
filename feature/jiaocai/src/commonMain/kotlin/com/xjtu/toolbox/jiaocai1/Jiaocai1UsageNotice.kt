package com.xjtu.toolbox.jiaocai1

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import com.xjtu.toolbox.jiaocai.l10n.JiaocaiStrings
import com.xjtu.toolbox.platform.keyValueStore
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.overlay.RoundDialog

private const val PREFS = "feature_hints"
private const val KEY = "jiaocai1_hint_shown"

/**
 * 首次进入教材全文库时的使用声明。
 * 用 WindowDialog：浏览页和阅读器都能弹，不依赖哪一层 Scaffold。
 *
 * 这是一份需要用户真正表态的声明，所以**只有点「我已阅读并同意」才算同意**：
 * 返回键和点弹窗外部都等同于「不同意」——退出功能，且不写入已读标记，下次进来照旧弹。
 *
 * onDismissRequest 不能传 null：[WindowDialog] 是独立窗口，返回键由它自己处理，先藏内容再回调。
 * 没有回调的话透明窗口还盖在页面上，吃掉之后所有触摸和返回键，页面就退不出去了。
 *
 * @param onDecline 用户拒绝或按返回时调用，应当把用户带离本功能。
 */
@Composable
fun Jiaocai1UsageNotice(onDecline: () -> Unit) {
    val prefs = remember { keyValueStore(PREFS) }
    val show = remember { mutableStateOf(!prefs.getBoolean(KEY, false)) }
    if (!show.value) return

    /** 同意：记下标记，以后不再弹。 */
    fun accept() {
        show.value = false
        prefs.putBoolean(KEY, true)
    }

    /** 拒绝：不留标记，直接退出功能。 */
    fun decline() {
        show.value = false
        onDecline()
    }

    val strings = JiaocaiStrings.current
    RoundDialog(
        show = show.value,
        title = strings.usageNoticeTitle,
        summary = strings.usageNoticeSummary,
        onDismissRequest = { decline() },
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                strings.usageNoticeBody1,
                style = DzhzTheme.type.small,
                color = DzhzTheme.colors.muted,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                strings.usageNoticeBody2,
                style = DzhzTheme.type.small,
                color = DzhzTheme.colors.muted,
            )
            Spacer(Modifier.height(12.dp))
            PillButton(
                text = strings.usageNoticeAccept,
                onClick = { accept() },
                modifier = Modifier.fillMaxWidth(),
                primary = true
            )
            Spacer(Modifier.height(8.dp))
            PillButton(
                text = strings.usageNoticeDecline,
                onClick = { decline() },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
