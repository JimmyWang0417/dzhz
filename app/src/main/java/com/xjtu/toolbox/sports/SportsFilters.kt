package com.xjtu.toolbox.sports

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.AppChipTabRow
import com.xjtu.toolbox.ui.components.AppCardColor
import androidx.compose.ui.graphics.Color

/** COUI 分类胶囊与边缘渐隐。 */
@Composable
internal fun SportsFilters(tabs: List<String>, selectedTabIndex: Int, onCard: Boolean = false, onTabSelected: (Int) -> Unit) {
    if (tabs.isEmpty()) return
    AppChipTabRow(options = tabs.indices.toList(), selected = selectedTabIndex.coerceIn(tabs.indices),
        onSelect = onTabSelected, label = { tabs[it] },
        // 不在卡片里就交给组件默认的页面底色：有壁纸时透明，写死 surface 会在壁纸上压出一条实底
        containerColor = if (onCard) AppCardColor else Color.Unspecified, bleed = 16.dp)
}
