package com.xjtu.toolbox.ui.components

import com.xjtu.toolbox.settings.SettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 卡片玻璃规则（首页与其余页共用，#963）：按背景实际糊到多少判断，层级加的那部分也算。 */
class WallpaperGlassRulesTest {

    @Test
    fun zeroDepthFollowsUserBlur() {
        // 首页和底栏页是 0 层：用户设的模糊就是实际模糊
        assertTrue(wallpaperGlassHasDetail(depthBlur(SettingsStore.HERO_IMAGE_BLUR_MIN, 0)))
        assertTrue(wallpaperGlassHasDetail(depthBlur(SettingsStore.HOME_WALLPAPER_BLUR_HIDES_GLASS - 1, 0)))
        assertFalse(wallpaperGlassHasDetail(depthBlur(SettingsStore.HOME_WALLPAPER_BLUR_HIDES_GLASS, 0)))
    }

    @Test
    fun pushedPagesNeverSampleCards() {
        // 压栈打开的页至少糊 7dp：用户模糊设成 0 也已糊平，卡片不再采样
        for (depth in 1..3) {
            assertFalse(wallpaperGlassHasDetail(depthBlur(SettingsStore.HERO_IMAGE_BLUR_MIN, depth)), "depth=$depth")
        }
    }

    @Test
    fun refractionUsesThinnerFrost() {
        assertEquals(LiquidGlassBlur, cardFrostRadius(refraction = true))
        assertEquals(WallpaperGlassBlur, cardFrostRadius(refraction = false))
    }
}
