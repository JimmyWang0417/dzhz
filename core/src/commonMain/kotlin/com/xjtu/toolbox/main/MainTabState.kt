package com.xjtu.toolbox.main

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue

/** 主界面选中的底栏格（[BarTab.id]）与底栏上有哪几格，放在导航根部，跳转时可直接切。 */
@Stable
class MainTabState(initialId: String) {
    private val current = mutableStateOf(initialId)

    /** 从页面内容跳过来之前在哪一格，返回键退这一步。点底栏是平级切换，不记。 */
    private var cameFrom: String? = null

    val selectedId: String get() = current.value

    /** 底栏从左到右的格子，跟着设置变（MainScreen 收集）。 */
    var bar by mutableStateOf(BottomTab.entries.map { BarTab.of(it) })

    /** 点底栏、左右滑这类平级切换：之后按返回直接回首页。点的就是当前这格也一样。 */
    fun select(id: String) = go(id, from = null)

    fun select(tab: BottomTab) = select(tab.name)

    /** 从页面里的内容跳到另一格：之后按返回先回到原来那格。首页是起点，跳去首页不留退路。 */
    fun jumpTo(id: String) {
        if (id != selectedId) go(id, from = selectedId.takeIf { id != BottomTab.HOME.name })
    }

    /** 返回键：跳过来的先回原来那格（还在底栏上的话），其余一律回首页；已经在首页返回 false。 */
    fun back(): Boolean {
        val target = cameFrom?.takeIf { id -> id != selectedId && bar.any { it.id == id } } ?: BottomTab.HOME.name
        if (target == selectedId) return false
        go(target, from = null)
        return true
    }

    private fun go(id: String, from: String?) {
        cameFrom = from
        if (id == current.value) return
        current.value = id
    }

    companion object {
        val Saver = Saver<MainTabState, String>(
            save = { it.selectedId },
            restore = { MainTabState(it) },
        )
    }
}
