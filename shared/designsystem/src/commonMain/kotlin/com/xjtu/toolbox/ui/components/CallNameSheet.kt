package com.xjtu.toolbox.ui.components

import io.github.dzhz.ui.fields.rememberDebouncedSave
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.profile.CallNameMode
import com.xjtu.toolbox.profile.CallNames
import com.xjtu.toolbox.profile.callNameOf
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.controls.AppCheckRow
import io.github.dzhz.ui.controls.AppOptionGroup
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.overlay.ElementAnchor
import io.github.dzhz.ui.overlay.ElementSheet

/**
 * 「怎么称呼你」：首页问候语、首页那句提问和设置页打开的是同一处，从点的地方（[anchor]）长出来。
 * 选了就生效并收起，自己写的在面板里接着填。[fullName] 是学校登记的姓名。
 */
@Composable
fun CallNameSheet(
    show: Boolean,
    account: String?,
    fullName: String,
    anchor: ElementAnchor?,
    /** 收完了。 */
    onDismissed: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val strings = CommonStrings.current
    // 点开看过就算答过了，不等收起：中途退出也不再问
    LaunchedEffect(show, account) { if (show) CallNames.answered(account) }
    ElementSheet(show, onDismissRequest = onDismiss, onDismissed = onDismissed, anchor = anchor, title = strings.callNameTitle) {
        val mode = CallNames.mode(account)
        val given = callNameOf(fullName)
        val pick: (CallNameMode) -> Unit = { CallNames.set(account, it); onDismiss() }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AppOptionGroup(Modifier.selectableGroup()) {
                val split = given != fullName.trim()
                if (split) AppCheckRow(given, mode == CallNameMode.GIVEN, note = strings.callNameGivenNote, multiple = false) { pick(CallNameMode.GIVEN) }
                if (fullName.isNotBlank()) AppCheckRow(
                    fullName.trim(), mode == CallNameMode.FULL || !split && mode == CallNameMode.GIVEN, note = strings.callNameFullNote, multiple = false,
                ) { pick(CallNameMode.FULL) }
                AppCheckRow(strings.callNameCustom, mode == CallNameMode.CUSTOM, multiple = false) { CallNames.set(account, CallNameMode.CUSTOM) }
                AppCheckRow(strings.callNameHidden, mode == CallNameMode.HIDDEN, multiple = false) { pick(CallNameMode.HIDDEN) }
            }
            if (mode == CallNameMode.CUSTOM) {
                // 输入时不截断：拼音还没选字时也会进输入框。停下来或收起时再按长度存
                var text by remember(account) { mutableStateOf(CallNames.custom(account)) }
                val save = rememberDebouncedSave { if (CallNames.mode(account) == CallNameMode.CUSTOM) CallNames.setCustom(account, text) }
                TextField(
                    text,
                    {
                        text = it
                        save.schedule()
                    },
                    Modifier.fillMaxWidth(), label = strings.callNameCustomLabel, singleLine = true,
                )
            }
        }
    }
}
