package com.xjtu.toolbox.ui.theme

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 圆角五档（见 docs/ui-guidelines.md）。新代码只用这几档；老页面改到时顺手换掉手写的 dp。
 * 首页卡片组的圆角由用户在设置里调，不在此列。
 */
object AppCorner {
    /** 标签、徽标、小色块。 */
    val Tag = 4.dp
    /** 胶囊外的小按钮、输入框、列表里的小图。 */
    val Chip = 8.dp
    /** 卡片里再套的一块（内嵌信息块、图片）。 */
    val Inset = 12.dp
    /** 普通卡片。 */
    val Card = 16.dp
    /** 底部弹窗、头卡、整块大面板。 */
    val Sheet = 24.dp
}

/** 字号六档，最小 11sp（见 docs/ui-guidelines.md）。 */
object AppFontSize {
    /** 最小字号：角标、图注。比它小的字在常用字号设置下看不清。 */
    val Caption = 11.sp
    /** 次要说明、时间、计数。 */
    val Footnote = 12.sp
    /** 正文、列表主文字。 */
    val Body = 14.sp
    /** 卡片标题、强调的一行。 */
    val Subtitle = 16.sp
    /** 区块标题、头卡主角。 */
    val Title = 20.sp
    /** 大数字（时间、余额、GPA）。 */
    val Display = 34.sp
}
