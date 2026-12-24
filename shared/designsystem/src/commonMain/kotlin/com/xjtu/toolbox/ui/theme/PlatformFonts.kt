package com.xjtu.toolbox.ui.theme

import androidx.compose.ui.text.font.FontFamily
import top.yukonga.miuix.kmp.theme.TextStyles

/**
 * 界面字体；null = 用框架默认的，不指定。
 *
 * 只有桌面需要指定：框架在 Windows 上的默认字体是 Segoe UI，没有汉字，回退时又不带语言，
 * 选中的是笔画偏细、按繁体习惯写字形的微软正黑体。这里只用系统自带的字体，不随包附带。
 *
 * 主题的文字样式已经带上它；不从 `MiuixTheme.textStyles` 出发、自己写 `TextStyle(...)` 的地方要传 `fontFamily`。
 */
expect val AppFontFamily: FontFamily?

internal fun TextStyles.withFontFamily(family: FontFamily?): TextStyles = if (family == null) this else copy(
    main = main.copy(fontFamily = family),
    paragraph = paragraph.copy(fontFamily = family),
    body1 = body1.copy(fontFamily = family),
    body2 = body2.copy(fontFamily = family),
    button = button.copy(fontFamily = family),
    footnote1 = footnote1.copy(fontFamily = family),
    footnote2 = footnote2.copy(fontFamily = family),
    headline1 = headline1.copy(fontFamily = family),
    headline2 = headline2.copy(fontFamily = family),
    subtitle = subtitle.copy(fontFamily = family),
    title1 = title1.copy(fontFamily = family),
    title2 = title2.copy(fontFamily = family),
    title3 = title3.copy(fontFamily = family),
    title4 = title4.copy(fontFamily = family),
)
