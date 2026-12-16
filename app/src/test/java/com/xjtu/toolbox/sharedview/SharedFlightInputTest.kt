package com.xjtu.toolbox.sharedview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.testing.ComposeTestApplication
import com.xjtu.toolbox.ui.components.SharedAnimatedContent
import com.xjtu.toolbox.ui.components.sharedFade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/**
 * 一镜到底飞行期间列表不滚动：返回列表的途中快速滑动，飞的那几块会落错位置（社区返回时的错位）。
 * 只拦滚动不拦点击：飞行中点击照常立刻响应。飞完之后列表照常能滑。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class)
@LooperMode(LooperMode.Mode.PAUSED)
class SharedFlightInputTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun listHoldsScrollButTakesTapsWhileFlyingBackAndScrollsAfterLanding() {
        var page by mutableIntStateOf(DETAIL)
        var taps = 0
        lateinit var list: LazyListState
        compose.setContent {
            list = rememberLazyListState()
            SharedAnimatedContent(
                targetState = page,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = { sharedFade(FLIGHT_MS) },
            ) { shown ->
                if (shown == LIST) {
                    LazyColumn(state = list, modifier = Modifier.fillMaxSize().testTag("list")) {
                        items(60) { BasicText("帖子 $it", Modifier.fillMaxWidth().height(64.dp).clickable { taps++ }) }
                    }
                } else {
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        compose.waitForIdle()

        compose.mainClock.autoAdvance = false
        val flightEnd = compose.mainClock.currentTime + FLIGHT_MS
        page = LIST
        // 先让这次改状态被重组看到，再推时钟进飞行中段
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        assertTrue("飞行中列表应已铺好", list.layoutInfo.totalItemsCount > 0)
        assertTrue("此时应仍在飞", compose.mainClock.currentTime < flightEnd)
        compose.onRoot().performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(100)
        assertEquals("飞行中拖动不该滚动列表", 0, list.firstVisibleItemIndex)
        assertEquals(0, list.firstVisibleItemScrollOffset)
        compose.onRoot().performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(50)
        compose.waitForIdle()
        assertTrue("此时应仍在飞", compose.mainClock.currentTime < flightEnd)
        assertEquals("飞行中点击应立刻响应", 1, taps)

        compose.mainClock.autoAdvance = true
        compose.mainClock.advanceTimeBy(FLIGHT_MS * 2L)
        compose.waitForIdle()
        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertTrue(
            "落地后列表应能正常滑动",
            list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0,
        )
    }

    private companion object {
        const val DETAIL = 1
        const val LIST = 0
        const val FLIGHT_MS = 3000
    }
}
