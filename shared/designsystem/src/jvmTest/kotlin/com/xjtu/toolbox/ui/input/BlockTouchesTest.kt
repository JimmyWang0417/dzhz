package com.xjtu.toolbox.ui.input

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.glass.CouiPageTopAppBar
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.glass.rememberReportedScrollState
import com.xjtu.toolbox.ui.glass.coui.CouiTopAppBarSurface
import com.xjtu.toolbox.ui.glass.coui.rememberCouiBackdrop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 顶栏空白不穿透（#1218）：触屏、鼠标都点不到、拖不动被盖住的正文，滚轮照滚。 */
class BlockTouchesTest {
    private val events = mutableListOf<String>()
    private var scrolled = 0
    private val blank = Offset(300f, 30f)
    private val button = Offset(20f, 30f)

    @Test fun tapOnTheBlankStaysOnTheBar() = page { click(blank); touchDown(blank); touchUp(blank); expect() }

    @Test fun buttonsInsideStillWork() = page {
        click(button); touchDown(button); touchUp(button)
        expect("按钮", "按钮")
    }

    @Test fun dragFromTheBlankDoesNotScroll() = page {
        drag(blank, Offset(300f, 0f), PointerType.Touch)
        expect(); assertEquals(0, scrolled)
    }

    @Test fun wheelOverTheBarStillScrolls() = page {
        hover(blank); wheel(blank, 3f, ctrl = false)
        assertTrue(scrolled > 0, "滚轮滚不动正文"); expect()
        click(blank); expect()
    }

    /** 首页展开时顶栏下面就是问候区。 */
    @Test fun homeBarLetsTouchesThrough() = page(block = false) { click(blank); expect("正文") }

    private fun expect(vararg names: String) = assertEquals(names.toList(), events.toList())

    private fun page(block: Boolean = true, test: InputScene.() -> Unit) = InputScene.run(InputProfile.Pointer, {
        val behavior = rememberCouiTopAppBarScrollBehavior()
        val scroll = rememberReportedScrollState(behavior)
        scrolled = scroll.value
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().verticalScroll(scroll).clickable { events += "正文" }) { Box(Modifier.height(3000.dp).fillMaxWidth()) }
            if (block) CouiPageTopAppBar(title = "标题", scrollBehavior = behavior, pinned = true, navigationIcon = {
                Box(Modifier.size(60.dp).clickable { events += "按钮" })
            }) else CouiTopAppBarSurface(Modifier.fillMaxWidth(), rememberCouiBackdrop(), blockTouches = false) {
                Box(Modifier.fillMaxWidth().height(60.dp))
            }
        }
    }, test)
}
