package com.xjtu.toolbox.desktop

import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalComposeUiApi::class)
class DesktopPluginNavigationJvmTest {
    @Test
    fun `从详情和工具页返回保留订阅及市场标签，离开插件后重新进入从已安装开始`() {
        val route = mutableStateOf<AppRoute>(AppRoute.Plugins)
        var tab: MutableIntState? = null
        val scene = ImageComposeScene(width = 64, height = 64, density = Density(1f)) {
            if (route.value.isDesktopPluginRoute()) {
                DesktopPluginNavigation(route.value) { page ->
                    // Mirror MobilePluginsPage's saveable tab without starting catalog or storage work.
                    if (page == AppRoute.Plugins) {
                        val selected = rememberSaveable { mutableIntStateOf(0) }
                        SideEffect { tab = selected }
                    } else {
                        SideEffect { tab = null }
                    }
                }
            }
        }
        var frame = 0L
        fun show(target: AppRoute) {
            route.value = target
            Snapshot.sendApplyNotifications()
            scene.render(++frame * 16_000_000L)
        }
        try {
            show(AppRoute.Plugins)
            assertEquals(0, assertNotNull(tab).intValue)
            for (selected in listOf(1, 2)) {
                assertNotNull(tab).intValue = selected
                show(AppRoute.PluginDetail("test"))
                assertNull(tab)
                if (selected == 2) {
                    show(AppRoute.PluginTools("test"))
                    show(AppRoute.PluginDetail("test"))
                }
                show(AppRoute.Plugins)
                assertEquals(selected, assertNotNull(tab).intValue)
            }
            show(AppRoute.Main)
            show(AppRoute.Plugins)
            assertEquals(0, assertNotNull(tab).intValue)
        } finally {
            scene.close()
        }
    }
}
