package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density

// COUI 里只有系统才答得上来的几件事。安卓照原厂问系统，Skia 各端（桌面、网页、以后的 iOS 和鸿蒙）共用一份。

/** 这块画布能不能跑着色器：安卓的软件画布（截图、导出位图）不行。 */
internal expect val Canvas.couiRunsShaders: Boolean

/** 这次事件来自系统。Compose 自己合成的取消事件没有平台事件。 */
internal expect fun PointerEvent.isFromPlatform(): Boolean

/** 屏幕刷新率（Hz），分类栏的惯性预测按它定步长。 */
@Composable
internal expect fun displayRefreshRate(): Float

/** 屏幕短边（dp）。原厂投影的默认光源高度按它校准；用到时才问系统。 */
@Composable
internal expect fun rememberDisplayShortSideDp(): Lazy<Float>

/**
 * [Modifier.Node] 所在的窗口每画一帧之前喊一声 [onPreDraw]，返回撤掉它的函数。
 * 弹窗、对话框这些另开窗口的采样者靠它跟着重画；整个界面画在同一块画布上的端不需要。
 */
internal expect fun Modifier.Node.observePreDraw(onPreDraw: () -> Unit): () -> Unit

/** 系统「粗体文字」之类的字重补偿。 */
@Composable
internal expect fun couiSystemFontWeight(weight: Int): Int

/** 安卓文字上下那圈字体留白要不要；别的端没有这回事，返回 null。 */
internal expect fun couiPlatformTextStyle(includeFontPadding: Boolean): PlatformTextStyle?

/**
 * 原厂 TextView 的一份排版：[family] 是安卓系统字体族名，[pixels] 是取整后的像素字号，
 * [lineSpacing] 是行距倍数（只加在行下方，末行不加）。
 */
internal expect fun couiTextStyle(
    family: String, weight: Int, pixels: Float, lineSpacing: Float, includeFontPadding: Boolean, density: Density,
): TextStyle
