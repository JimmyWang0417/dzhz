package com.xjtu.toolbox.ui.skin

import io.github.dzhz.ui.skin.LayerEdge
import io.github.dzhz.ui.skin.backOn
import io.github.dzhz.ui.skin.propSize
import io.github.dzhz.ui.skin.sceneLayout
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.compositeOver
import io.github.dzhz.ui.theme.contrast
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SceneLayoutTest {
    /** 一格约 84dp、缝 8dp：w×h 格的卡片有多大。 */
    private fun cells(w: Int, h: Int) = Pair(w * 84f + (w - 1) * 8f, h * 84f + (h - 1) * 8f)

    @Test
    fun `1x1 到 4x4 每种尺寸画都在卡里，字和画不重叠`() {
        for (w in 1..4) for (h in 1..4) for (crowded in listOf(false, true)) for (bleed in listOf(false, true)) for (font in listOf(1f, 1.3f)) {
            val (cw, ch) = cells(w, h)
            val l = sceneLayout(cw, ch, dp = 1f, crowded = crowded, bleed = bleed, fontScale = font)
            val name = "${w}x$h 明细=$crowded 贴边=$bleed 字号=$font"
            assertTrue(l.figure.left >= 0f && l.figure.top >= 0f && l.figure.right <= cw && l.figure.bottom <= ch, "$name 画出界：${l.figure}")
            assertTrue(l.figure.width >= 36f, "$name 画太小：${l.figure.width}")
            if (w == 1 && h == 1) continue
            val textRight = cw - l.endReserve
            val textBottom = ch - l.bottomReserve
            val overlapX = textRight - l.figure.left
            val overlapY = textBottom - l.figure.top
            // 字自己有 10 上下的内边距，画框四角又是空的：叠量在这以内看不出，再多就是真压上了
            assertTrue(overlapX <= 18f || overlapY <= 18f, "$name 字和画重叠：右 $overlapX 下 $overlapY")
            assertTrue(textRight >= 84f - 12f && textBottom >= 70f, "$name 留给字的地方太小：$textRight × $textBottom")
        }
    }

    @Test
    fun `每张画面的字、摆件、主体两两不压，横的大卡字不踩到地面`() {
        for (skin in AppSkins.all.map { it.look }) for ((key, scene) in skin.scenes) {
            assertTrue(scene.layers.count { it.at == LayerEdge.BESIDE } <= 1, "$key 摆件多于一件")
            var shown = 0
            // 卡片能拖着改大小，不只整格
            var w = 84f
            while (w <= 400f) {
                var h = 84f
                while (h <= 360f) {
                    for (crowded in listOf(false, true)) for (font in listOf(1f, 1.3f, 1.6f)) {
                        val l = sceneLayout(w, h, 1f, crowded, scene.bleed, font, scene.propSize)
                        val name = "$key $w×$h 明细=$crowded 字号=$font"
                        // 字自己有 10 的内边距，扣掉才是真有字的地方
                        val textRight = w - l.endReserve - 10f
                        val textBottom = h - l.bottomReserve - 10f
                        if (l.bottomReserve > 0f || l.endReserve > 0f) assertTrue(textBottom <= h - l.ground + 0.5f, "$name 字踩到地面")
                        val prop = l.prop ?: continue
                        shown++
                        assertTrue(prop.left >= 0f && prop.top >= 0f, "$name 摆件出界：$prop")
                        assertTrue(prop.right <= l.figure.left, "$name 摆件压着主体：$prop ${l.figure}")
                        assertTrue(prop.left >= textRight || prop.top >= textBottom, "$name 摆件压着字：$prop 字到 $textRight × $textBottom")
                    }
                    h += 23f
                }
                w += 23f
            }
            if (scene.propSize != null) assertTrue(shown > 0, "$key 的摆件在哪种尺寸都画不出来")
        }
    }

    @Test
    fun `一般手机上的 4x2 放得下摆件，大字还有地方`() {
        val prop = AppSkins.all.first { it.id == "cat" }.look.scenes.getValue(com.xjtu.toolbox.nav.AppRoute.CampusCard.id).propSize
        val l = sceneLayout(340f, 166f, 1f, crowded = false, prop = prop)
        assertTrue(l.prop != null)
        // 「¥128.60」约 116，左边距 16
        assertTrue(340f - l.endReserve - 10f - 16f >= 116f, "只剩 ${340f - l.endReserve - 26f}")
    }

    @Test
    fun `2x2 放得下标题、大字和一行说明`() {
        val (w, h) = cells(2, 2)
        // 14 上边距 + 20 标题 + 7 + 31 大字 + 2 + 14 说明 + 10 下边距；字号大了中间那些跟着长
        for (font in listOf(1f, 1.3f)) {
            val room = h - sceneLayout(w, h, 1f, crowded = false, fontScale = font).bottomReserve
            assertTrue(room >= 24f + 74f * font, "字号 $font 只剩 $room")
        }
    }

    @Test
    fun `拖着改大小时画不会突然变没`() {
        var w = 84f
        while (w <= 360f) {
            var h = 84f
            while (h <= 360f) {
                assertTrue(sceneLayout(w, h, 1f, false).figure.width > 30f, "$w × $h")
                h += 7f
            }
            w += 7f
        }
    }

    @Test
    fun `每张画面的底色上正文都看得清，路径都解析得了`() {
        for (skin in AppSkins.all.map { it.look }) for (dark in listOf(false, true)) {
            val tone = skin.tone(dark)
            skin.scenes.forEach { (key, scene) ->
                val back = scene.backOn(tone)
                assertTrue(contrast(tone.ink, back) >= 7f, "$key dark=$dark 正文 ${contrast(tone.ink, back)}")
                assertTrue(contrast(tone.summaryOnScene.compositeOver(back), back) >= 4.5f, "$key dark=$dark 小字")
                (scene.figure.shapes + scene.alert?.shapes.orEmpty() + scene.layers.flatMap { it.art.shapes }).forEach { assertTrue(PathParser().parsePathString(it.d).toNodes().size > 1, "$key ${it.d}") }
            }
        }
    }

    @Test
    fun `有图标的功能都有画面`() {
        val cat = AppSkins.all.first { it.id == "cat" }.look
        val noCard = setOf("HOME", "PIDAI", "PROFILE", "settings", "iclassface", "jiaocai1")
        assertEquals(emptySet(), cat.icons.keys - cat.scenes.keys - noCard)
    }
}
