package com.xjtu.toolbox.ui.input

import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.SinkFeedback

/**
 * 界面按哪种输入方式定手感（#1060）。页面不判断平台，只在组件里读 [LocalInputProfile]。
 *
 * [Pointer] 只是多出键鼠的操作方式并缩短动效，触屏手势照样能用：带触摸屏的电脑、手机浏览器也走这一档。
 */
enum class InputProfile {
    /** 触屏：按压反馈缓，靠下拉、横滑、长按操作。 */
    Touch,

    /** 鼠标键盘：有悬停反馈，按压反馈短，手势都有按键或按钮替代。 */
    Pointer;

    val isPointer: Boolean get() = this == Pointer

    /** 转场、错峰这类时长：[touchMs] 是触屏的值，指针档取一半。 */
    fun motionMs(touchMs: Int): Int = if (isPointer) touchMs / 2 else touchMs

    fun motionMs(touchMs: Long): Long = if (isPointer) touchMs / 2 else touchMs
}

/** 当前档位，由 `XJTUToolBoxTheme` 按平台提供；不在主题里时按触屏。 */
val LocalInputProfile = staticCompositionLocalOf { InputProfile.Touch }

/** 本平台的档位：桌面、Web 为指针，安卓为触屏。 */
expect val platformInputProfile: InputProfile

/** 可点卡片的按压形变：触屏下沉，指针不形变，反馈由 [cardShowsIndication] 打开的底色变化承担。 */
@Composable
fun appPressFeedbackType(): PressFeedbackType =
    if (LocalInputProfile.current.isPointer) PressFeedbackType.None else PressFeedbackType.Sink

/** 触屏下只靠下沉、不变底色的卡片，指针档要打开底色变化，否则悬停和按下都没有反馈。 */
@Composable
fun cardShowsIndication(): Boolean = LocalInputProfile.current.isPointer

/** `SinkFeedback` 的按档位版本：触屏下沉，指针用全局的悬停 / 按压底色。底色按节点的裁剪画，圆角元素先 `clip`。 */
@Composable
fun appSinkFeedback(): Indication =
    if (LocalInputProfile.current.isPointer) LocalIndication.current else SinkFeedback()
