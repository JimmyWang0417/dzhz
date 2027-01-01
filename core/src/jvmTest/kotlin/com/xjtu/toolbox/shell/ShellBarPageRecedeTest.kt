package com.xjtu.toolbox.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.nav.Recede
import io.github.dzhz.ui.nav.RecedePage
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals

/** 从底栏的页面打开下一页：顶栏留在原处，正文绕页面中心往后退。顶栏由壳画、由页面自己画都一样。页面 360×740。 */
@OptIn(ExperimentalComposeUiApi::class)
class ShellBarPageRecedeTest {
    @Test
    fun `底栏各页打开下一页时顶栏不动`() = SwingUtilities.invokeAndWait {
        for (ownTopBar in listOf(false, true)) {
            var depth by mutableFloatStateOf(0f)
            val seen = mutableMapOf<String, LayoutCoordinates>()
            val mark: @Composable (String) -> Unit = { name -> Box(Modifier.size(48.dp).onGloballyPositioned { seen[name] = it }) }
            val scene = ImageComposeScene(360, 740, Density(1f)) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    RecedePage({ depth }) {
                        ShellBarPage(
                            glass = false, ownTopBar = ownTopBar, statusTop = 0.dp,
                            bar = if (ownTopBar) null else { { mark("顶栏") } },
                            seed = BarHeightSeed(), wallpaper = null, solidBehindPage = true, frostCards = false,
                            ownBackground = false, sides = PaddingValues(0.dp),
                        ) { top ->
                            if (ownTopBar) PageScaffold("标题", navigationIcon = { mark("顶栏") }) { page -> Box(Modifier.padding(top = page.top)) { mark("正文") } }
                            else Box(Modifier.padding(top = top)) { mark("正文") }
                        }
                    }
                }
            }
            var now = 0L
            fun places(): Map<String, Offset> {
                repeat(6) { now += 16_000_000L; scene.render(now).close() }
                return seen.mapValues { it.value.localToRoot(Offset.Zero) }
            }
            try {
                val rest = places()
                depth = 1f
                val back = places()
                assertEquals(rest.getValue("顶栏"), back.getValue("顶栏"), "页面自己画顶栏=$ownTopBar")
                val from = rest.getValue("正文")
                val to = back.getValue("正文")
                assertEquals(180 + (from.x - 180) * Recede.SCALE, to.x, 0.5f)
                assertEquals(370 + (from.y - 370) * Recede.SCALE, to.y, 0.5f)
                depth = 0f
                assertEquals(rest, places())
            } finally {
                scene.close()
            }
        }
    }
}
