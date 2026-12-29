package com.xjtu.toolbox.settings

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.surface.AppInsetColor
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.schedule.CourseColors
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.controls.AppColorPicker
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import io.github.dzhz.ui.fields.TextField

/**
 * 自选主题色弹窗：浅色、深色两档分开设，按钮只决定「现在在改哪一档」。
 *
 * 两档颜色都按原样落到主题上（见 `XJTUToolBoxTheme` 的 `withExactPrimary`），
 * 所以这里预览的就是最终效果，不再拿种子色去推一档色阶。
 */
@Composable
internal fun ThemeColorDialog(
    initialLightHex: String,
    initialDarkHex: String,
    onDismiss: () -> Unit,
    onConfirm: (lightHex: String, darkHex: String) -> Unit,
) {
    val strings = SettingsStrings.current
    val common = CommonStrings.current
    // 先在 Composable 上下文中获取当前系统/App 的主题状态
    val isSystemDark = LocalIsDarkTheme.current
    // 默认先摊开用户此刻正在看的那一档
    var editingDark by remember { mutableStateOf(isSystemDark) }
    var lightHex by remember { mutableStateOf(initialLightHex.ifEmpty { DEFAULT_HEX }) }
    // 深色没单独选过就继承浅色那个，别一进弹窗就变成另一个色
    var darkHex by remember { mutableStateOf(initialDarkHex.ifEmpty { initialLightHex.ifEmpty { DEFAULT_HEX } }) }
    val hex = if (editingDark) darkHex else lightHex
    val color = CourseColors.parseHex(hex) ?: Color(0xFF3482FF)
    val setHex: (String) -> Unit = { value -> if (editingDark) darkHex = value else lightHex = value }
    val valid = CourseColors.parseHex(lightHex) != null && CourseColors.parseHex(darkHex) != null
    RoundDialog(
        show = true,
        title = strings.customThemeColorTitle,
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            io.github.dzhz.ui.controls.AppSegmentedTabs(
                tabs = listOf(strings.themeLightTab, strings.themeDarkTab),
                selectedTabIndex = if (editingDark) 1 else 0,
                onTabSelected = { editingDark = it == 1 },
                compact = true,
            )
            // 色板和输入框只认当前这一档，切按钮就把它们换成那一档的颜色
            // 不要取色器自带的色条：下面的预览已经把这个色画在真实界面上了
            AppColorPicker(color = color, onColorChanged = { setHex(CourseColors.toHex(it)) }, showPreview = false)
            TextField(
                value = hex,
                onValueChange = setHex,
                label = if (editingDark) strings.themeDarkHexLabel else strings.themeLightHexLabel,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            XJTUToolBoxTheme(
                darkModeOverride = if (editingDark) "dark" else "light",
                customColorHex = lightHex,
                customDarkColorHex = darkHex,
                applySystemBars = false,
            ) {
                SolidCard(Modifier.fillMaxWidth(), color = AppInsetColor, corner = Corners.Block, padding = PaddingValues(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (editingDark) strings.themeDarkPreview else strings.themeLightPreview, color = DzhzTheme.colors.ink)
                        Box(
                            Modifier.fillMaxWidth().height(32.dp)
                                .background(DzhzTheme.colors.accent, RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            // 字色和真实主题同一道对比度门（见 readableOn），这一条就是最终效果
                            Text(strings.themeOnAccentSample, color = DzhzTheme.colors.onAccent)
                        }
                    }
                }
            }
            DialogButtons(strings.actionApply, { onConfirm(lightHex, darkHex) }, cancel = common.cancel, onCancel = onDismiss, enabled = valid)
        }
    }
}

/** 没选过色时的起点，和旧弹窗一致。 */
private const val DEFAULT_HEX = "#3482FF"
