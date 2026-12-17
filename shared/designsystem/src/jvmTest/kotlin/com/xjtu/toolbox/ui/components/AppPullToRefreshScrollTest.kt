package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 刷新期间列表要能滑（#1055）：miuix 刷新圈停着时吃掉全部滚动，数据拉多久就锁多久。
 * 这里数据一直不拉完，看刷新圈收起后列表能不能往上滑。
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class AppPullToRefreshScrollTest {
    @Test
    fun pulledRefreshHandsScrollBackWhileStillLoading() = withList(indicateBackgroundLoad = true) {
        swipe(fromY = 200f, toY = 700f)
        assertEquals(1, refreshCalls.intValue, "下拉过阈值要发起一次刷新")
        loading.value = true
        advance(REFRESH_HOLD_MS + 1_000)
        swipe(fromY = 700f, toY = 200f)
        assertTrue(loading.value)
        assertTrue(list.firstVisibleItemIndex > 0, "数据还在拉，刷新圈收起后列表应能上滑")
    }

    @Test
    fun backgroundLoadOnlyBlocksScrollBriefly() = withList(indicateBackgroundLoad = true) {
        loading.value = true
        advance(REFRESH_HOLD_MS + 1_000)
        swipe(fromY = 700f, toY = 200f)
        assertTrue(list.firstVisibleItemIndex > 0, "后台加载弹出的刷新圈到点要收起")
    }

    @Test
    fun backgroundLoadWithoutIndicatorNeverBlocksScroll() = withList(indicateBackgroundLoad = false) {
        loading.value = true
        advance(100)
        swipe(fromY = 700f, toY = 200f)
        assertTrue(list.firstVisibleItemIndex > 0, "不弹刷新圈的后台加载不该拦滑动")
    }

    @Test
    fun pullDuringBackgroundLoadJoinsIt() = withList(indicateBackgroundLoad = false) {
        loading.value = true
        advance(100)
        swipe(fromY = 200f, toY = 700f)
        assertEquals(0, refreshCalls.intValue, "已经在拉时下拉不再重复发请求")
    }

    private class Fixture(
        val scene: ImageComposeScene,
        val clock: kotlinx.coroutines.test.TestDispatcher,
        val list: LazyListState,
        val loading: androidx.compose.runtime.MutableState<Boolean>,
        val refreshCalls: androidx.compose.runtime.MutableIntState,
    ) {
        private var now = 0L

        fun frame(ms: Long = 16) {
            clock.scheduler.advanceTimeBy(ms)
            now += ms
            scene.render(now * 1_000_000)
            clock.scheduler.runCurrent()
        }

        fun advance(ms: Long) = repeat((ms / 16).toInt()) { frame() }

        fun swipe(fromY: Float, toY: Float) {
            val x = 200f
            scene.sendPointerEvent(PointerEventType.Press, Offset(x, fromY), timeMillis = now, type = PointerType.Touch)
            for (step in 1..20) {
                frame()
                val y = fromY + (toY - fromY) * step / 20
                scene.sendPointerEvent(PointerEventType.Move, Offset(x, y), timeMillis = now, type = PointerType.Touch)
            }
            frame()
            scene.sendPointerEvent(PointerEventType.Release, Offset(x, toY), timeMillis = now, type = PointerType.Touch)
            advance(800)
        }
    }

    private fun withList(indicateBackgroundLoad: Boolean, block: Fixture.() -> Unit) {
        val clock = StandardTestDispatcher()
        val list = LazyListState()
        val loading = mutableStateOf(false)
        val refreshCalls = mutableIntStateOf(0)
        val scene = ImageComposeScene(400, 800, Density(1f), coroutineContext = clock) {
            MiuixTheme {
                AppPullToRefresh(
                    isRefreshing = loading.value,
                    onRefresh = { refreshCalls.intValue++ },
                    modifier = Modifier.fillMaxSize(),
                    indicateBackgroundLoad = indicateBackgroundLoad,
                ) {
                    LazyColumn(Modifier.fillMaxSize(), state = list) {
                        items(100) { Text("第 $it 行", Modifier.fillMaxWidth().height(60.dp)) }
                    }
                }
            }
        }
        try {
            Fixture(scene, clock, list, loading, refreshCalls).apply {
                frame()
                block()
            }
        } finally {
            scene.close()
        }
    }
}
