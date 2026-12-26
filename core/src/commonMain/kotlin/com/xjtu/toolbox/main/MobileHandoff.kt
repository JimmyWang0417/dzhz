package com.xjtu.toolbox.main

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.nav.AppRoute

/**
 * 一镜到底的窗口里要去底栏上的页面、要切底栏格或回主界面：这些只在主界面上成立，
 * 独立页关掉，由主界面接着做（和主界面里从子页去底栏页一样：子页收起，切到那一格）。
 */
object MobileHandoff {
    sealed interface Request {
        data class Route(val route: AppRoute) : Request
        data class Tab(val tab: BottomTab) : Request
    }

    var pending by mutableStateOf<Request?>(null)
}
