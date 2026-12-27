package com.xjtu.toolbox.ui.skin

import io.github.dzhz.ui.skin.SkinTone
import io.github.dzhz.ui.skin.deriveSkinTone
import io.github.dzhz.ui.controls.hsvComponents
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.Color
import io.github.dzhz.ui.theme.contrast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SkinToneTest {

    private fun check(name: String, tone: SkinTone) {
        for ((what, color) in listOf("正文" to tone.ink, "次要字" to tone.summary, "主色字" to tone.primary)) {
            assertTrue(contrast(color, tone.background) >= 4.5f, "$name：$what 在页面上看不清 ${contrast(color, tone.background)}")
            assertTrue(contrast(color, tone.card) >= 4.5f, "$name：$what 在卡片上看不清 ${contrast(color, tone.card)}")
        }
        assertTrue(contrast(tone.onAccent, tone.accent) >= 4.5f, "$name：选中块上的字看不清")
    }

    @Test
    fun `内置主题的字都看得清`() {
        for (skin in AppSkins.all.map { it.look }) {
            check("${skin.name} 浅色", skin.tone(dark = false))
            check("${skin.name} 深色", skin.tone(dark = true))
        }
    }

    @Test
    fun `随便挑主色也推得出看得清的字`() {
        val picks = listOf(0xFFFFFF00, 0xFFFFFFFF, 0xFF000000, 0xFF00FFFF, 0xFFFF66CC, 0xFF3F5FA8, 0xFF7F7F7F, 0xFF00FF00)
        for (pick in picks) {
            check("浅色 ${pick.toString(16)}", deriveSkinTone(Color(pick), Color(0xFFFBF4EA), dark = false))
            check("深色 ${pick.toString(16)}", deriveSkinTone(Color(pick), Color(0xFF1C1713), dark = true))
        }
    }

    @Test
    fun `作者的主色原样保留，色相不跑`() {
        val tone = AppSkins.all.first { it.id == "cat" }.look.tone(dark = false)
        assertEquals(Color(0xFFF3A85C), tone.accent)
        val (from, _, _) = tone.accent.hsvComponents()
        val (to, _, _) = tone.primary.hsvComponents()
        assertTrue(kotlin.math.abs(from - to) < 3f, "当字用的主色只变深浅：$from → $to")
    }

    @Test
    fun `字压在整屏背景的哪一处都看得清`() {
        for (skin in AppSkins.all.map { it.look }) for (dark in listOf(false, true)) {
            val tone = skin.tone(dark)
            val wallpaper = skin.wallpaper ?: continue
            val shapes = wallpaper.layers.filter { it.night == null || it.night == dark }.flatMap { layer ->
                val dim = if (layer.night == true) 0.1f else 0.86f
                layer.art.shapes.flatMap { s ->
                    listOfNotNull(s.fill, s.stroke).map { c ->
                        val drawn = if (dark) androidx.compose.ui.graphics.lerp(c, tone.background, dim) else c
                        androidx.compose.ui.graphics.lerp(tone.background, drawn, s.alpha)
                    }
                }
            }
            val behind = (if (dark) wallpaper.skyDark else wallpaper.sky) + shapes
            behind.forEach { assertTrue(contrast(tone.ink, it) >= 4.5f, "${skin.id} dark=$dark $it ${contrast(tone.ink, it)}") }
        }
    }

    @Test
    fun `图标和小图的路径都解析得了`() {
        for (skin in AppSkins.all.map { it.look }) {
            assertTrue(skin.icons.isNotEmpty())
            val arts = listOfNotNull(skin.hero?.subject, skin.hero?.subjectDark, skin.hero?.pattern?.art, skin.perch, skin.loader?.still, skin.loader?.spin, skin.empty, skin.progressTip, skin.switchThumb?.on, skin.switchThumb?.off, skin.wallpaper?.pattern?.art, skin.wallpaper?.patternDark?.art) + skin.wallpaper?.layers.orEmpty().map { it.art }
            arts.forEach { art -> art.shapes.forEach { assertTrue(PathParser().parsePathString(it.d).toNodes().size > 1, it.d) } }
        }
    }
}
