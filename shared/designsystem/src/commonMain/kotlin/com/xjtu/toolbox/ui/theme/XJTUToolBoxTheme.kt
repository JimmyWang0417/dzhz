package com.xjtu.toolbox.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.error.isClosedNotice
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.l10n.TbdTextDecorator
import com.xjtu.toolbox.ui.skin.AppSkins
import io.github.dzhz.ui.LocalUiWords
import io.github.dzhz.ui.UiWords
import io.github.dzhz.ui.controls.LocalTextDecorator
import io.github.dzhz.ui.feedback.LocalClosedNotice
import io.github.dzhz.ui.input.InputProfile
import io.github.dzhz.ui.input.platformInputProfile
import io.github.dzhz.ui.theme.DzhzTheme

/**
 * @param darkModeOverride "system" | "light" | "dark" — 手动覆盖系统深色模式
 * @param dynamicColor 跟随系统壁纸 / 调色盘取色（Monet）
 * @param customColorHex 浅色模式的自选主题色（`#RRGGBB`），空串表示没选
 * @param inputProfile 触屏还是鼠标键盘的手感，默认按平台定
 * @param customDarkColorHex 深色模式的自选主题色；空串表示没单独选过，跟着 [customColorHex] 走
 */
@Composable
fun XJTUToolBoxTheme(
    darkModeOverride: String = "system",
    dynamicColor: Boolean = false,
    customColorHex: String = "",
    customDarkColorHex: String = "",
    applySystemBars: Boolean = true,
    useHomeWallpaperSeed: Boolean = false,
    systemPaletteSeed: (() -> Color?)? = null,
    inputProfile: InputProfile = platformInputProfile,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val darkTheme = when (darkModeOverride) {
        "light" -> false
        "dark" -> true
        else -> systemDark
    }
    // 明暗两档各用各的自选色：哪一档没选过就用另一档那个（老版本只存了一个色，也走这条路）。
    // 明暗是先算出来的，所以这里不能再让 miuix 自己按系统判断（MonetSystem），得显式给每一档的色。
    val seed = remember(customColorHex, customDarkColorHex, darkTheme) {
        val light = SettingsStore.normalizeThemeColor(customColorHex)
        val dark = SettingsStore.normalizeThemeColor(customDarkColorHex)
        val hex = if (darkTheme) dark.ifEmpty { light } else light.ifEmpty { dark }
        hex.takeIf { it.isNotEmpty() }?.removePrefix("#")?.toLong(16)?.let { Color(0xFF000000 or it) }
    }
    val wallpaperSeed = rememberHomeWallpaperSeed(useHomeWallpaperSeed && seed == null)
    val uiWords = when (AppLocale.current) {
        ResolvedLanguage.ZH_CN -> UiWords.Chinese
        ResolvedLanguage.EN -> UiWords.English
    }
    DzhzTheme(
        dark = darkTheme,
        dynamicColor = dynamicColor && systemPaletteSeed == null,
        seed = seed ?: if (dynamicColor && wallpaperSeed == null) systemPaletteSeed?.invoke() else null,
        wallpaperSeed = wallpaperSeed,
        skin = AppSkins.current?.look,
        applySystemBars = applySystemBars,
        inputProfile = inputProfile,
        // 学校说「没开放、还没到时间」的不算故障，不画成红色的错误
        content = {
            CompositionLocalProvider(
                LocalClosedNotice provides ::isClosedNotice,
                LocalUiWords provides uiWords,
                LocalTextDecorator provides TbdTextDecorator,
                content = content,
            )
        },
    )
}
