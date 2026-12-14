package com.xjtu.toolbox.ui.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.AppIconMenu
import com.xjtu.toolbox.ui.components.AppDropdownMenuItem
import com.xjtu.toolbox.ui.components.AppDropdownSubMenu
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * JVM 桌面端没有 COUI 材质：菜单退回仓库原有的 `AppDropdownMenu`，版式与 COUI 那边对齐
 * （选中项主题色加粗 + 勾、禁用项变淡、子菜单带 summary）。按钮本身变成菜单，见 [AppIconMenu]。
 */
@Composable
actual fun CouiIconMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier,
    icon: @Composable () -> Unit,
    content: CouiMenuScope.() -> Unit,
) {
    val entries = rememberCouiMenuEntries(content)
    AppIconMenu(expanded, onExpandedChange, icon, modifier) {
        CouiFallbackEntries(entries) { onExpandedChange(false) }
    }
}

/** DSL 条目 → `AppDropdownMenu` 的内容。 */
@Composable
private fun CouiFallbackEntries(entries: List<CouiMenuEntry>, onDismiss: () -> Unit) {
    entries.forEach { entry ->
        when (entry) {
            is CouiMenuEntry.Option -> {
                val colors = MiuixTheme.colorScheme
                val selected = entry.checked ?: entry.selected
                val color = if (selected) colors.primary else colors.onSurface
                val leadingIcon: (@Composable () -> Unit)? = entry.icon?.let { imageVector ->
                    {
                        Icon(
                            imageVector = imageVector,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = color,
                        )
                    }
                }
                AppDropdownMenuItem(
                    text = {
                        Text(
                            entry.text,
                            style = MiuixTheme.textStyles.body1,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = color,
                        )
                    },
                    onClick = {
                        if (entry.checked == null) onDismiss()
                        entry.onClick()
                    },
                    leadingIcon = leadingIcon,
                    // 选中态改用勾：和 COUI 侧 selected 的语义一致
                    trailingIcon = if (selected) {
                        {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = "已选",
                                tint = color,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        null
                    },
                    enabled = entry.enabled,
                )
            }

            is CouiMenuEntry.Submenu -> {
                val leadingIcon: (@Composable () -> Unit)? = entry.icon?.let { imageVector ->
                    {
                        Icon(
                            imageVector = imageVector,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                AppDropdownSubMenu(
                    title = entry.title,
                    summary = entry.summary,
                    leadingIcon = leadingIcon,
                ) {
                    CouiFallbackEntries(entry.children, onDismiss)
                }
            }

            CouiMenuEntry.Divider -> Spacer(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .height(0.5.dp)
                    .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.07f))
            )
        }
    }
}
