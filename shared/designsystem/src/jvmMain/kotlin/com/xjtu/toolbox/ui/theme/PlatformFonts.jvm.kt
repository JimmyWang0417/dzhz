@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.xjtu.toolbox.ui.theme

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.SystemFont
import org.jetbrains.skia.FontMgr

/** 按顺序取第一个装了的：Windows、macOS、常见 Linux 发行版各自的简体中文界面字体。 */
private val CJK_FAMILIES = listOf(
    "Microsoft YaHei UI", "Microsoft YaHei",
    "PingFang SC",
    "Noto Sans CJK SC", "Source Han Sans SC", "Noto Sans SC", "WenQuanYi Micro Hei",
)

/**
 * 四档字重都交给系统挑最接近的一款：雅黑只有常规和粗体，500 落到常规、600 落到粗体。
 * 光栅化参数用框架默认（灰度抗锯齿、Normal hinting）：各档 hinting 放大比过，这一档最清楚；
 * ClearType 在毛玻璃、半透明图层里拿不到，开了会和旁边的字两种观感。
 */
actual val AppFontFamily: FontFamily? by lazy {
    CJK_FAMILIES.firstOrNull { FontMgr.default.matchFamily(it).count() > 0 }?.let { family ->
        FontFamily(listOf(400, 500, 600, 700).map { SystemFont(family, FontWeight(it)) })
    }
}
