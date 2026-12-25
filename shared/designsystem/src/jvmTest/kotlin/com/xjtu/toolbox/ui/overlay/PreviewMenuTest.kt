package com.xjtu.toolbox.ui.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.glass.GlassWindow
import com.xjtu.toolbox.ui.input.InputProfile
import com.xjtu.toolbox.ui.input.InputScene
import com.xjtu.toolbox.ui.input.appCombinedClickable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import top.yukonga.miuix.kmp.basic.Text

/** 长按预览（#1220）：长按、右键打开，手指不抬滑到选项上松手就选，点外面收起。 */
class PreviewMenuTest {
    private val events = mutableListOf<String>()
    private val row = Offset(200f, 230f)

    private fun page(profile: InputProfile = InputProfile.Touch, rich: Boolean = false, above: Int = 200, test: InputScene.() -> Unit) = InputScene.run(profile, {
        GlassWindow(glass = false) {
            Column(Modifier.fillMaxSize().background(Color.White).verticalScroll(rememberScrollState())) {
                Box(Modifier.height(above.dp))
                val menu = rememberPreviewMenu()
                PreviewMenu(menu, containerColor = Color(0xFFEEEEEE), header = "课程资料", preview = if (rich) ({
                    Column(Modifier.padding(20.dp)) { repeat(8) { Text("第 ${it + 1} 行内容") } }
                }) else null) {
                    option("下载") { events += "下载" }
                    option("分享") { events += "分享" }
                    divider()
                    option("删除", iconTint = Color.Red) { events += "删除" }
                }
                Box(Modifier.previewMenuAnchor(menu).fillMaxWidth().height(60.dp)
                    .appCombinedClickable(onLongClick = menu::open) { events += "点击" }) { Text("第一章课件") }
                Box(Modifier.height(2000.dp))
            }
        }
    }, test)

    @Test fun tapStillTaps() = page { touchDown(row); touchUp(row); advance(300); assertEquals(listOf("点击"), events) }

    @Test fun longPressOpensAndStaysAfterLifting() = page {
        touchDown(row); advance(700)
        val item = assertNotNull(find("分享"))
        shot("preview-lift"); touchUp(row); advance(400)
        assertNotNull(find("分享")); assertEquals(emptyList(), events)
        touchDown(item); touchUp(item); advance(900)
        assertEquals(listOf("分享"), events); assertNull(find("分享"))
    }

    @Test fun slidingOntoAnItemPicksIt() = page {
        touchDown(row); advance(700)
        val item = assertNotNull(find("删除"))
        touchMove((row + item) / 2f); touchMove(item); advance(200); shot("preview-slide"); touchUp(item); advance(900)
        assertEquals(listOf("删除"), events); assertNull(find("删除"))
    }

    /** 条目靠下，菜单弹在手指底下：按着抖一抖再抬手，只是打开菜单，不能选中压着的那一项。 */
    @Test fun liftingWithoutSlidingPicksNothing() = page(above = 690) {
        val low = Offset(100f, 720f)
        touchDown(low); advance(900)
        for (i in 1..6) touchMove(low + Offset(i % 3f, -(i % 4f)))
        advance(100); touchUp(low + Offset(2f, -3f)); advance(500)
        assertEquals(emptyList(), events); assertNotNull(find("删除"))
    }

    @Test fun rightClickOpensAndClickingOutsideCloses() = page(InputProfile.Pointer) {
        rightClick(row); assertNotNull(find("下载"))
        click(Offset(20f, 20f)); advance(900)
        assertNull(find("下载")); assertEquals(emptyList(), events)
    }

    @Test fun biggerPreviewGrowsFromTheRow() = page(rich = true) {
        touchDown(row); advance(120); shot("preview-rich-1"); advance(700); shot("preview-rich-2"); touchUp(row)
        assertNotNull(find("下载"))
    }

    /** 打开、收起都逐帧连着：任何一帧和前一帧都差得不多，最后一帧就是没打开过的样子。 */
    @Test fun everyFrameFollowsFromTheLast() = everyFrame(rich = false)

    @Test fun aBiggerPreviewIsContinuousToo() = everyFrame(rich = true)

    private fun everyFrame(rich: Boolean) = page(rich = rich) {
        // 按下的反馈退掉以后再比
        touchDown(row); advance(100); touchUp(row); advance(1500)
        val idle = framePixels()
        fun check(name: String, frames: Int) {
            var last = framePixels()
            val steps = (1..frames).map { framePixels().let { next -> difference(last, next).also { last = next } } }
            for (i in 1 until steps.size - 1) {
                // 单独一帧突然变、又变回来，就是闪
                val around = maxOf(steps[i - 1], steps[i + 1])
                assertTrue(steps[i] < around * 4f + 0.4f, "$name 第 $i 帧跳了：${steps[i - 1]} → ${steps[i]} → ${steps[i + 1]}")
            }
            if (name == "收起") assertTrue(difference(idle, last) < 0.01f, "收起后和原来不一样")
        }
        touchDown(row); advance(520)
        check("打开", 40)
        touchUp(row); advance(500)
        touchDown(Offset(20f, 20f)); touchUp(Offset(20f, 20f))
        check("收起", 70)
    }

    /** 两张画面平均每个分量差多少（0..255）。差一两级的不算：压暗退到最后是整屏一级一级地变，看不出来。 */
    private fun difference(a: ByteArray, b: ByteArray): Float {
        var sum = 0L
        for (i in a.indices) sum += kotlin.math.abs((a[i].toInt() and 255) - (b[i].toInt() and 255)).let { if (it <= 2) 0 else it }
        return sum.toFloat() / a.size
    }

    @Test fun liftedCardLeavesRoomForTheMenu() {
        val box = Size(400f, 800f)
        fun lift(top: Float, size: Size) = liftedRect(Rect(Offset(16f, top), Size(368f, 60f)), size, box, 40f, 760f, 16f, 200f, 520f)
        // 放得下：原处不动
        assertEquals(300f, lift(300f, Size(368f, 60f)).top)
        // 贴着下沿：往上让出菜单
        assertEquals(760f - 200f - 60f, lift(730f, Size(368f, 60f)).top)
        // 太高的预览等比缩小，不越过上沿
        val tall = lift(300f, Size(368f, 1040f))
        assertEquals(520f, tall.height); assertEquals(184f, tall.width); assertTrue(tall.top >= 40f)
    }
}
