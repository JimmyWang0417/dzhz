package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.xjtu.toolbox.ui.glass.*
import com.xjtu.toolbox.ui.skin.AppSkins
import com.xjtu.toolbox.ui.skin.LocalSkinTone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class MobileGlassNavigationTest {
    @Test fun skikoPageReusesTheRecordedLayerAndReleasesItsMapping() {
        val wallpaper = mutableStateOf(false)
        lateinit var page: SkikoPageBackdrop
        lateinit var lookup: com.kyant.backdrop.backdrops.LayerBackdrop
        val scene = ImageComposeScene(180, 90, Density(1f)) {
            // Desktop stays on the classic path even though this test can render the shared backend.
            assertEquals(null, rememberCouiPageBackdrop())
            val parent = if (wallpaper.value) rememberSkikoPageBackdrop(null) else null
            page = rememberSkikoPageBackdrop(parent)
            lookup = bindPageGlass(page)
            Box(Modifier.fillMaxSize().glassSource(lookup))
        }
        try {
            scene.render(0L).close()
            val first = page
            assertSame(first.layer, lookup)
            assertSame(first, couiPageBackdropFor(lookup))
            wallpaper.value = true
            scene.render(16_000_000L).close()
            assertNotSame(first, page)
            assertSame(first.layer, lookup)
            assertSame(page, couiPageBackdropFor(lookup))
        } finally { scene.close() }
        assertEquals(null, couiPageBackdropFor(lookup))
    }

    @Test fun panelSamplesEveryRegisteredPageWhileTabsCross() {
        val pages = mutableStateOf(0)
        val scene = ImageComposeScene(80, 40, Density(1f)) {
            val shell = rememberSkikoPageBackdrop(null)
            val bar = remember(shell) { shell.createBarBackdrop() }
            val left = rememberSkikoPageBackdrop(null)
            val right = rememberSkikoPageBackdrop(null)
            LaunchedEffect(pages.value) {
                if (pages.value > 0) bar.samplePage(left)
                if (pages.value > 1) bar.samplePage(right)
            }
            Box(bar.recordInto(Modifier.fillMaxSize())) {
                Box(left.recordInto(Modifier.size(40.dp)).background(Color.Red))
                Box(Modifier.offset(x = 40.dp)) { Box(right.recordInto(Modifier.size(40.dp)).background(Color.Blue)) }
            }
            // 盖住页面本身，看到的只能是采样来的
            Box(Modifier.fillMaxSize().background(Color.Black))
            Box(Modifier.fillMaxSize().drawBackdrop((bar.asPageBackdrop() as SkikoPageBackdrop).source, shape = { RectangleShape }, effects = {}, shadow = null, highlight = null))
        }
        try {
            fun colors(count: Int): Pair<Color, Color> {
                pages.value = count
                lateinit var pixels: androidx.compose.ui.graphics.PixelMap
                repeat(4) { frame ->
                    val image = scene.render((count * 4 + frame) * 16_000_000L)
                    pixels = image.toComposeImageBitmap().toPixelMap()
                    image.close()
                }
                return pixels[20, 20] to pixels[60, 20]
            }
            for (count in 0..2) {
                val (l, r) = colors(count)
                assertEquals(Color.Red, l, "$count 页时左边")
                if (count != 1) assertEquals(Color.Blue, r, "$count 页时右边")
            }
        } finally { scene.close() }
    }

    @Test fun sharedBarBindsSlotsAndForwardsCapsuleBoundsAndMaxWidth() {
        var selectedTabs = setOf<Int>()
        var capsule = Rect.Zero
        val tabs = List(3) { index ->
            GlassTab(index) { selected -> if (selected) selectedTabs = selectedTabs + index }
        }
        val scene = ImageComposeScene(400, 200, Density(1f)) {
            val layer = rememberLayerBackdrop()
            val renderer = object : LayerBarRenderer {
                override val layers = listOf(layer)
                override val base = Color.Transparent
                override fun asPageBackdrop(): CouiPageBackdrop? = null
                override fun recordInto(modifier: Modifier) = modifier
            }
            CouiGlassBottomBar(
                backdrop = renderer,
                tabs = tabs,
                selectedIndex = 1,
                onTabSelected = {},
                maxWidth = 240.dp,
                capsuleModifier = Modifier.onGloballyPositioned { capsule = it.boundsInRoot() },
            )
        }
        try {
            scene.render(0L).close()
            assertEquals(setOf(1), selectedTabs)
            assertEquals(Rect(80f, 16f, 320f, 72f), capsule)
        } finally { scene.close() }
    }

    @Test fun selectedPillFollowsTheTheme() {
        val skin = AppSkins.all.first { it.perch != null }
        fun render(themed: Boolean): androidx.compose.ui.graphics.PixelMap {
            AppSkins.select(skin.takeIf { themed })
            val scene = ImageComposeScene(400, 88, Density(1f)) {
                CompositionLocalProvider(LocalSkinTone provides skin.tone(dark = false).takeIf { themed }) {
                    Box(Modifier.fillMaxSize().background(Color.White)) {
                        MobileGlassNavigation(Modifier, WindowInsets(0), 3, selectedIndex = 1, dark = false, itemContent = { _, _ -> }, onSelection = {}) { width, items ->
                            Box(Modifier.width(width).fillMaxHeight()) { items() }
                        }
                    }
                }
            }
            return try {
                scene.render(0L).let { image -> image.toComposeImageBitmap().toPixelMap().also { image.close() } }
            } finally { scene.close() }
        }
        try {
            // 胶囊 20..380 × 16..72，中间那格的药丸居中
            assertEquals(skin.tone(dark = false).accent, render(themed = true)[200, 44])
            // 药丸上沿到胶囊边的那道缝里站着耳朵；没有主题时那里是空的
            fun ears(map: androidx.compose.ui.graphics.PixelMap) = (140..260).count { map[it, 21] != Color.White }
            assertTrue(ears(render(themed = true)) > 4)
            assertEquals(0, ears(render(themed = false)))
        } finally { AppSkins.select(null) }
    }

    @Test fun mobileMaterialUsesTheOriginalPixelRadiusAndOrderedBlends() {
        val light = NavigationMaterial(false)
        val dark = NavigationMaterial(true)
        for (material in listOf(light, dark)) {
            assertEquals(25f, material.blurRadiusPx)
            assertEquals(BlendMode.Luminosity, material.secondMode)
        }
        assertEquals(Color(0xA3666666), light.firstColor)
        assertEquals(BlendMode.ColorDodge, light.firstMode)
        assertEquals(Color(0x80F0F0F0), light.secondColor)
        assertEquals(Color(0x80666666), dark.firstColor)
        assertEquals(BlendMode.Overlay, dark.firstMode)
        assertEquals(Color(0xB3262626), dark.secondColor)
    }

    @Test fun centeredMenuRespectsMaxWidthWithoutSystemInset() = measure(240.dp, 0, Rect(80f, 16f, 320f, 72f))
    @Test fun standaloneMenuFillsTheRowAboveTheSystemBar() = measure(Dp.Infinity, 32, Rect(20f, 16f, 380f, 72f))

    private fun measure(maxWidth: Dp, inset: Int, expectedMenu: Rect) {
        var menu = Rect.Zero
        var bar = Rect.Zero
        val scene = ImageComposeScene(400, 200, Density(1f)) {
            Box(Modifier.fillMaxSize()) {
                MobileGlassNavigation(
                    modifier = Modifier.onGloballyPositioned { bar = it.boundsInRoot() },
                    insets = WindowInsets(bottom = inset),
                    itemCount = 3,
                    selectedIndex = -1,
                    dark = false,
                    itemContent = { _, _ -> },
                    onSelection = {},
                    menuMaxWidth = maxWidth,
                ) { width, items ->
                    Box(Modifier.width(width).fillMaxHeight().onGloballyPositioned { menu = it.boundsInRoot() }) { items() }
                }
            }
        }
        try {
            scene.render(0L).close()
            assertEquals(expectedMenu, menu)
            assertEquals(if (inset == 0) 96f else 88f + inset, bar.height)
        } finally { scene.close() }
    }
}
