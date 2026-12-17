package com.xjtu.toolbox.widget

import android.util.TypedValue
import android.widget.RemoteViews

/**
 * 给桌面卡片里的一块纯色（课程色条、课程浅底、待办色条）上色的唯一做法：
 * 视图本身不带背景，每次用 `setBackgroundColor` 给它**新建**一个纯色背景，圆角用视图轮廓裁。
 *
 * 不能对布局里写死的形状图 `setColorFilter`：同一张图在桌面进程里各行共用一份状态，
 * 一行改色别的行跟着变（HyperOS 上所有色条同色，#448）。也不能每种颜色画一张小位图塞过去：
 * 位图怎么缓存、怎么复用是各家桌面自己的事，荣耀上照样串（上完的课不变灰、颜色对不上，#966）。
 * 纯色背景是每个视图自己的，没有可共用的东西；`setBackgroundColor` 和轮廓圆角各家桌面都支持。
 *
 * 布局里这块**不要**写 `android:background` / `android:src`：从资源加载的纯色背景各视图同样共用一份状态。
 * 另外布局里这个 ImageView 必须写 `android:clipToOutline="true"`：这里只给轮廓半径，不开裁剪背景仍是直角（#966）。
 */
internal fun RemoteViews.setColorBlock(viewId: Int, color: Int, cornerDp: Float) {
    setInt(viewId, "setBackgroundColor", color)
    setViewOutlinePreferredRadius(viewId, cornerDp, TypedValue.COMPLEX_UNIT_DIP)
}

/** 2x2 课程浅底的透明度（原来那张底图是 #38FFFFFF，着色后保留它的透明度）。 */
internal const val COURSE_TONE_ALPHA = 0x38

internal fun Int.withAlpha(alpha: Int): Int = (this and 0x00FFFFFF) or (alpha shl 24)
