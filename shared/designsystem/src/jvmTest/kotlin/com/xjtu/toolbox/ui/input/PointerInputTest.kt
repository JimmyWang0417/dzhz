package com.xjtu.toolbox.ui.input

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.AppPullToRefresh
import com.xjtu.toolbox.ui.components.AppTabPager
import com.xjtu.toolbox.ui.components.SwipeActionRow
import com.xjtu.toolbox.ui.components.SwipeSpec
import com.xjtu.toolbox.ui.components.ZoomableBox
import top.yukonga.miuix.kmp.basic.Text
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 指针档的键鼠操作（#1060），以及触屏档不受影响。 */
class PointerInputTest {
    private val events = mutableListOf<String>()

    // ---- 右键 = 长按 ----

    @Test
    fun rightClickRunsLongClickOnly() {
        nested(InputProfile.Pointer) { rightClick(Offset(300f, 300f)) }
        assertEquals(listOf("外长按"), events)
    }

    @Test
    fun rightClickGoesToInnermost() {
        nested(InputProfile.Pointer) { rightClick(Offset(50f, 50f)) }
        assertEquals(listOf("内长按"), events)
    }

    @Test
    fun leftClickStillClicks() {
        nested(InputProfile.Pointer) { click(Offset(300f, 300f)) }
        assertEquals(listOf("外点击"), events)
    }

    @Test
    fun touchProfileIgnoresRightClick() {
        nested(InputProfile.Touch) { rightClick(Offset(300f, 300f)) }
        assertEquals(emptyList(), events)
    }

    private fun nested(profile: InputProfile, block: InputScene.() -> Unit) = InputScene.run(profile, {
        Box(Modifier.size(400.dp).appCombinedClickable(onLongClick = { events += "外长按" }) { events += "外点击" }) {
            Box(Modifier.size(100.dp).appCombinedClickable(onLongClick = { events += "内长按" }) { events += "内点击" })
        }
    }, block)

    // ---- 刷新 ----

    @Test
    fun f5AndCtrlRRefresh() {
        refreshPage(InputProfile.Pointer) {
            press(Key.F5)
            press(Key.R, ctrl = true)
        }
        assertEquals(listOf("刷新", "刷新"), events)
    }

    @Test
    fun plainRDoesNotRefresh() {
        refreshPage(InputProfile.Pointer) { press(Key.R) }
        assertEquals(emptyList(), events)
    }

    @Test
    fun f5WhileLoadingDoesNotRefreshAgain() {
        refreshPage(InputProfile.Pointer, refreshing = true) { press(Key.F5) }
        assertEquals(emptyList(), events)
    }

    @Test
    fun touchProfileHasNoRefreshKey() {
        refreshPage(InputProfile.Touch) { press(Key.F5) }
        assertEquals(emptyList(), events)
    }

    private fun refreshPage(profile: InputProfile, refreshing: Boolean = false, block: InputScene.() -> Unit) = InputScene.run(profile, {
        AppPullToRefresh(isRefreshing = refreshing, onRefresh = { events += "刷新" }, modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize())
        }
    }, block)

    // ---- 切栏 ----

    private val tab = mutableIntStateOf(1)
    private val field = mutableStateOf(TextFieldValue("abc", TextRange(3)))

    @Test
    fun arrowsSwitchTabsAndStopAtEnds() = tabs(InputProfile.Pointer) {
        press(Key.DirectionRight)
        assertEquals(2, tab.intValue)
        press(Key.DirectionRight)
        assertEquals(2, tab.intValue)
        repeat(2) { press(Key.DirectionLeft) }
        assertEquals(0, tab.intValue)
    }

    @Test
    fun arrowsStayInFocusedTextField() = tabs(InputProfile.Pointer) {
        click(Offset(200f, 25f))
        press(Key.MoveEnd)
        press(Key.DirectionLeft)
        assertEquals(1, tab.intValue)
        assertEquals(TextRange(2), field.value.selection)
    }

    @Test
    fun touchProfileHasNoArrowKeys() = tabs(InputProfile.Touch) {
        press(Key.DirectionRight)
        assertEquals(1, tab.intValue)
    }

    private fun tabs(profile: InputProfile, block: InputScene.() -> Unit) = InputScene.run(profile, {
        Column(Modifier.fillMaxSize()) {
            BasicTextField(field.value, { field.value = it }, Modifier.fillMaxWidth().height(50.dp))
            AppTabPager(pageCount = 3, selectedTabIndex = tab.intValue, onTabSelected = { tab.intValue = it }, modifier = Modifier.fillMaxSize()) {
                Text("第 $it 栏")
            }
        }
    }, block)

    // ---- 侧滑行 ----

    @Test
    fun hoverShowsSwipeActionsAsButtons() = swipeRow(InputProfile.Pointer) {
        assertNull(find("标为已读"))
        hover(Offset(100f, 30f))
        click(assertNotNull(find("标为已读"), "悬停后应出现动作按钮"))
        assertEquals(listOf("已读"), events)
        hover(Offset(100f, 700f))
        assertNull(find("标为已读"), "鼠标移开后收起")
    }

    @Test
    fun touchProfileShowsNoHoverButtons() = swipeRow(InputProfile.Touch) {
        hover(Offset(100f, 30f))
        assertNull(find("标为已读"))
    }

    private fun swipeRow(profile: InputProfile, block: InputScene.() -> Unit) = InputScene.run(profile, {
        Box(Modifier.fillMaxSize()) {
            val read = SwipeSpec("标为已读", emptyIcon, Color.Blue, removesRow = false) { events += "已读" }
            SwipeActionRow(swipeLeft = read, swipeRight = null) { Text("一条通知", Modifier.fillMaxWidth().height(60.dp)) }
        }
    }, block)

    private val emptyIcon = ImageVector.Builder("empty", 24.dp, 24.dp, 24f, 24f).build()

    // ---- 缩放 ----

    @Test
    fun ctrlWheelZoomsAndPlainWheelDoesNot() {
        var width = 0f
        InputScene.run(InputProfile.Pointer, {
            ZoomableBox(Modifier.fillMaxSize()) { transform ->
                // 量变换后的一个小块，不会被视口裁到
                Box(transform.fillMaxSize().padding(start = 190.dp, top = 390.dp)) {
                    Box(Modifier.size(20.dp).onGloballyPositioned { width = it.boundsInRoot().width })
                }
            }
        }) {
            val before = width
            wheel(Offset(200f, 400f), -1f, ctrl = false)
            assertEquals(before, width, "不按 Ctrl 的滚轮留给页面滚动")
            wheel(Offset(200f, 400f), -1f, ctrl = true)
            val zoomed = width
            assertTrue(zoomed > before, "向上滚应放大：$before → $zoomed")
            wheel(Offset(200f, 400f), 1f, ctrl = true)
            assertTrue(width < zoomed, "向下滚应缩小")
        }
    }

    // ---- 拖动排序 ----

    @Test
    fun mouseDragsAtOnceButFingerStillNeedsLongPress() {
        reorder(InputProfile.Pointer) { drag(Offset(50f, 50f), Offset(50f, 200f), PointerType.Mouse) }
        assertEquals(listOf("拿起", "放下"), events)
        events.clear()
        reorder(InputProfile.Pointer) { drag(Offset(50f, 50f), Offset(50f, 200f), PointerType.Touch) }
        assertFalse("拿起" in events)
        reorder(InputProfile.Touch) { drag(Offset(50f, 50f), Offset(50f, 200f), PointerType.Touch) }
        assertFalse("拿起" in events)
    }

    @Test
    fun rightButtonDragDoesNotPickUp() {
        reorder(InputProfile.Pointer) {
            drag(Offset(50f, 50f), Offset(50f, 200f), PointerType.Mouse, PointerButton.Secondary)
        }
        assertEquals(emptyList(), events)
    }

    @Test
    fun plainMouseClickDoesNotPickUp() {
        reorder(InputProfile.Pointer) { click(Offset(50f, 50f)) }
        assertEquals(emptyList(), events)
    }

    private fun reorder(profile: InputProfile, block: InputScene.() -> Unit) = InputScene.run(profile, {
        Box(Modifier.size(400.dp).pointerInput(Unit) {
            detectReorderDragGestures(
                pointer = profile.isPointer,
                onDragStart = { events += "拿起" },
                onDrag = { _, _ -> },
                onDragEnd = { events += "放下" },
                onDragCancel = { events += "取消" },
            )
        })
    }, block)
}
