package com.xjtu.toolbox.main

import com.xjtu.toolbox.core.l10n.CoreStrings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.xjtu.toolbox.platform.showBriefMessage
import kotlin.time.TimeSource

/** 主界面选中的底栏格（[BarTab.id]）与底栏上有哪几格，放在导航根部，跳转时可直接切。 */
@Stable
class MainTabState(initialId: String) {
    private val current = mutableStateOf(initialId)

    /** 切过来之前在哪几格，最近的在最后。每格只记一次，最多记「底栏格数 − 1」步：页签页常驻，限的是能退几步。 */
    private val history = ArrayDeque<String>()

    /** 这一次切换是不是返回键退回来的：外壳据此让当前页缩回自己的按钮，而不是让上一页再放大一次。 */
    var returning by mutableStateOf(false)
        private set

    // A pending handoff belongs to this visit only, including back and direct tab selection.
    internal var onSelectedTabExit: (() -> Unit)? = null

    private fun changeSelection(id: String) {
        if (current.value == id) return
        val exit = onSelectedTabExit
        onSelectedTabExit = null
        current.value = id
        exit?.invoke()
    }

    var selectedId: String
        get() = current.value
        set(value) {
            if (value == current.value) return
            history.remove(current.value)
            history.addLast(current.value)
            val limit = (bar.size - 1).coerceAtLeast(0)
            while (history.size > limit) history.removeFirst()
            history.remove(value)
            returning = false
            changeSelection(value)
        }

    /** 底栏从左到右的格子，跟着设置变（MainScreen 收集）。 */
    var bar by mutableStateOf(BottomTab.entries.map { BarTab.of(it) })

    /** 上游主界面平级切换后直接返回首页，内容跳转只保留一步来源。 */
    fun select(id: String) {
        history.clear()
        returning = false
        changeSelection(id)
    }

    fun jumpTo(id: String) {
        if (id == selectedId) return
        history.clear()
        if (id == BottomTab.HOME.name) jumpHome() else selectedId = id
    }

    fun back(): Boolean {
        if (back(bar.mapTo(HashSet()) { it.id })) return true
        if (selectedId == BottomTab.HOME.name) return false
        jumpHome()
        return true
    }

    fun select(tab: BottomTab) {
        selectedId = tab.name
    }

    /** 页面按钮先退出详情，底栏内的页面直接选首页。系统返回另走 consumeBack。 */
    fun pageBack(popPage: () -> Boolean = { false }) {
        if (!popPage()) select(BottomTab.HOME)
    }

    /** 兜底回首页：不记入历史。记了的话，返回键会在首页和原页之间来回切，永远退不出 App。 */
    fun jumpHome() {
        returning = false
        changeSelection(BottomTab.HOME.name)
    }

    /** 退回上一格；没有可退的（或那几格已经不在底栏上）返回 false。 */
    fun back(onBar: Set<String>): Boolean {
        while (history.isNotEmpty()) {
            val previous = history.removeLast()
            if (previous == current.value || previous !in onBar) continue
            returning = true
            changeSelection(previous)
            return true
        }
        return false
    }

    companion object {
        val Saver = Saver<MainTabState, String>(
            save = { it.selectedId },
            restore = { MainTabState(it) },
        )
    }
}

fun List<BarTab>.selectedOf(id: String): BarTab = firstOrNull { it.id == id } ?: first()

/** 设置中移除当前格后，画面和选中状态都回到同一格。 */
@Composable
fun BindMobileTabs(tabs: MainTabState, bar: List<BarTab>) {
    LaunchedEffect(tabs, bar) {
        tabs.bar = bar
        snapshotFlow { bar.selectedOf(tabs.selectedId).id }.collect { tabs.selectedId = it }
    }
}

/** 退出手势属于主界面，系统只负责在第二次返回时关闭窗口。 */
class MobileExit(
    private val nowMillis: () -> Long = monotonicMillis(),
    private val notify: (String) -> Unit = { showBriefMessage(it) },
) {
    private var lastPress: Long? = null

    internal fun confirm(): Boolean {
        val now = nowMillis()
        val previous = lastPress
        if (previous != null && now - previous in 0L until 2000L) {
            lastPress = null
            return false
        }
        lastPress = now
        notify(CoreStrings.current.exitPromptAgain)
        return true
    }
}

private fun monotonicMillis(): () -> Long {
    val start = TimeSource.Monotonic.markNow()
    return { start.elapsedNow().inWholeMilliseconds }
}

/** 浮层由框架先处理。根部依次收起搜索、退详情和底栏，在首页按第二次返回时交回平台。 */
fun MainTabState.consumeBack(
    bar: List<BarTab>,
    exit: MobileExit,
    search: MobileHomeSearch? = null,
    popPage: () -> Boolean = { false },
): Boolean {
    if (search?.expanded == true) {
        search.expanded = false
        return true
    }
    if (popPage() || back(bar.mapTo(HashSet()) { it.id })) return true
    if (bar.selectedOf(selectedId).core == BottomTab.HOME) return exit.confirm()
    jumpHome()
    return true
}
