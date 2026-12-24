package com.xjtu.toolbox.ui.input

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.ui.glass.LocalScrollReportActive

/** 页面级快捷键的登记处：后登记的（更里层、更晚打开的）先看，返回 true 就不再往下传。 */
@Stable
internal class AppShortcuts {
    private val handlers = mutableListOf<(KeyEvent) -> Boolean>()

    fun add(handler: (KeyEvent) -> Boolean) {
        handlers += handler
    }

    fun remove(handler: (KeyEvent) -> Boolean) {
        handlers -= handler
    }

    fun dispatch(event: KeyEvent): Boolean =
        event.type == KeyEventType.KeyDown && handlers.asReversed().toList().any { it(event) }
}

private val LocalAppShortcuts = staticCompositionLocalOf<AppShortcuts?> { null }

/**
 * 快捷键的根节点，由主题在指针档下套一层；触屏档、已经在里面时什么都不加。
 *
 * 按键从焦点所在处往上冒泡，到这里时文本框、游戏等都已经先看过，被它们用掉的不会传到。
 * 没有任何焦点时按键不进组合树，所以这里自己接住焦点。
 */
@Composable
internal fun AppShortcutHost(content: @Composable () -> Unit) {
    if (!LocalInputProfile.current.isPointer || LocalAppShortcuts.current != null) return content()
    val shortcuts = remember { AppShortcuts() }
    val requester = remember { FocusRequester() }
    var hasFocus by remember { mutableStateOf(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(hasFocus, windowFocused) {
        if (hasFocus || !windowFocused) return@LaunchedEffect
        // 让一帧：窗口切回来、焦点在控件之间交接时会短暂没有焦点，别抢
        withFrameNanos { }
        requester.requestFocus()
    }
    Box(
        Modifier
            .onKeyEvent(shortcuts::dispatch)
            .onFocusChanged { hasFocus = it.hasFocus }
            .focusRequester(requester)
            .focusTarget(),
        propagateMinConstraints = true,
    ) {
        CompositionLocalProvider(LocalAppShortcuts provides shortcuts, content = content)
    }
}

/** 本页可见期间响应按键；[onKey] 返回 true 表示用掉了。触屏档不登记。 */
@Composable
internal fun AppShortcut(enabled: Boolean = true, onKey: (KeyEvent) -> Boolean) {
    val shortcuts = LocalAppShortcuts.current ?: return
    val current by rememberUpdatedState(onKey)
    val isEnabled by rememberUpdatedState(enabled)
    val pageVisible by rememberUpdatedState(LocalPageVisible.current)
    // 翻页器里的邻页也在组合里，只有选中的那页响应
    val pageActive by rememberUpdatedState(LocalScrollReportActive.current)
    DisposableEffect(shortcuts) {
        val handler: (KeyEvent) -> Boolean = { isEnabled && pageActive && pageVisible.peek() && current(it) }
        shortcuts.add(handler)
        onDispose { shortcuts.remove(handler) }
    }
}

/**
 * 左右翻页在指针档的替代：← 传 -1，→ 传 1；[onStep] 返回 false 表示翻不动，按键继续往外层传。
 * 标签页用 `AppTabPager` 就已经带上；自己放 `HorizontalPager` 的页面调它。
 */
@Composable
fun HorizontalArrowKeys(enabled: Boolean = true, onStep: (Int) -> Boolean) = AppShortcut(enabled) { event ->
    val step = event.horizontalArrow
    step != 0 && onStep(step)
}

/** F5、Ctrl+R（macOS 为 Command+R）。 */
internal val KeyEvent.isRefreshKey: Boolean
    get() = when (key) {
        Key.F5 -> !isAltPressed && !isShiftPressed && !isCtrlPressed && !isMetaPressed
        Key.R -> (isCtrlPressed || isMetaPressed) && !isAltPressed && !isShiftPressed
        else -> false
    }

/** 不带修饰键的 ← / →：-1 / 1，其余为 0。 */
internal val KeyEvent.horizontalArrow: Int
    get() = when {
        isAltPressed || isShiftPressed || isCtrlPressed || isMetaPressed -> 0
        key == Key.DirectionLeft -> -1
        key == Key.DirectionRight -> 1
        else -> 0
    }
