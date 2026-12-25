package com.xjtu.toolbox.ui.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.glass.GlassWindow
import com.xjtu.toolbox.ui.glass.coui.DesktopGraphics
import com.xjtu.toolbox.ui.input.InputProfile
import com.xjtu.toolbox.ui.input.InputScene
import com.xjtu.toolbox.ui.input.appCombinedClickable
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue
import top.yukonga.miuix.kmp.basic.Text

/** 开着玻璃时长按预览的背景和菜单：背景模糊要铺满，浅色页面上的菜单不能发灰。 */
class GlassMenuSceneTest {
    @AfterTest fun off() { DesktopGraphics.accelerated = false }

    @Test fun menuOverWhite() = scene {
        rightClick(Offset(200f, 230f)); advance(1500); shot("glass-menu")
        // 右下角：以前模糊只画出左上一块，别处是黑的
        assertTrue(luminance(380, 780) > 0.6f, "背景 ${luminance(380, 780)}")
        // 菜单里没有字的地方（「小猫」右边）
        assertTrue(luminance(110, 336) > 0.9f, "菜单 ${luminance(110, 336)}")
    }

    private fun scene(test: InputScene.() -> Unit) {
        DesktopGraphics.accelerated = true
        InputScene.run(InputProfile.Pointer, {
            GlassWindow(glass = true) {
                Box(Modifier.fillMaxSize().background(Color(0xFFEFF0F3))) {
                    Box(Modifier.padding(top = 200.dp).fillMaxWidth().height(400.dp).background(Color.White)) {
                        val menu = rememberPreviewMenu()
                        PreviewMenu(menu, containerColor = Color.White) { option("默认", selected = true) {}; option("小猫") {} }
                        val anchor = rememberElementAnchor()
                        // 和消息列表的行一样：能长成弹窗，自己还带一层透明度
                        Box(Modifier.previewMenuAnchor(menu).morphSource(anchor, containerColor = Color.White).fillMaxWidth().height(60.dp)
                            .appCombinedClickable(onLongClick = menu::open) {}.alpha(1f)) { Text("主题") }
                    }
                }
            }
        }, test)
    }
}
