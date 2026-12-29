package com.xjtu.toolbox.settings

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.ReorderRows
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.fillMaxHeight
import io.github.dzhz.ui.controls.AppCheckbox
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.overlay.RoundSheet

private val ROW_HEIGHT = 48.dp

/**
 * 编辑底栏中间那几格：从首页一级功能（[candidates]）里勾选，已选的排在最上面、按底栏从左到右，
 * 按住右侧把手或长按整行拖动排序。首页和我的固定在两端。[icon] 与首页宫格同一套，null 时不画。
 */
@Composable
internal fun BottomBarDialog(
    candidates: List<AppService>,
    initial: List<AppRoute>,
    icon: ((AppRoute) -> ImageVector)?,
    agentTab: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (List<AppRoute>) -> Unit,
) {
    val strings = SettingsStrings.current
    val common = CommonStrings.current
    val chosen = remember { mutableStateListOf(*initial.toTypedArray()) }
    val rows = chosen + candidates.map { it.route }.filterNot { it in chosen }
    fun canToggle(route: AppRoute) =
        if (route in chosen) chosen.size > BottomBarTabs.MIN_MIDDLE else chosen.size < BottomBarTabs.MAX_MIDDLE

    RoundSheet(
        halfFirst = false,
        show = true,
        title = strings.bottomBarTitle,
        summary = strings.bottomBarSummary(
            BottomBarTabs.MIN_MIDDLE,
            BottomBarTabs.MAX_MIDDLE,
            if (agentTab) strings.bottomBarAgentFixed else strings.bottomBarAgentBubble,
        ),
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                (listOf(strings.tabHome) + chosen.map(BottomBarTabs::label) + strings.tabProfile).joinToString(" · "),
                color = DzhzTheme.colors.accent,
                style = DzhzTheme.type.small,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            // 列表单独滚；weight 让平板横屏弹窗被限高时先压列表，按钮不被裁掉
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                ReorderRows(
                    rows,
                    key = { it },
                    onMove = { from, to -> chosen.add(to, chosen.removeAt(from)) },
                    rowHeight = ROW_HEIGHT,
                    // 没勾的不在底栏上，不排序，也不给已选的让位
                    canMove = { it in chosen },
                ) { route ->
                    val checked = route in chosen
                    Row(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .toggleable(checked, enabled = canToggle(route), role = Role.Checkbox) { if (it) chosen.add(route) else chosen.remove(route) }
                            .alpha(if (checked || canToggle(route)) 1f else 0.4f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppCheckbox(checked, null)
                        Spacer(Modifier.width(12.dp))
                        icon?.let {
                            Icon(it(route), contentDescription = null, tint = DzhzTheme.colors.muted, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(BottomBarTabs.label(route), color = DzhzTheme.colors.ink, modifier = Modifier.weight(1f))
                    }
                }
            }
            DialogButtons(common.save, { onConfirm(chosen.toList()) }, cancel = common.cancel, onCancel = onDismiss, modifier = Modifier.padding(top = 12.dp))
        }
    }
}
