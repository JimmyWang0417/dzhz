package com.xjtu.toolbox.ui.skin

import io.github.dzhz.ui.skin.SkinArt
import io.github.dzhz.ui.skin.SkinLayer
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「小猫」画在 `skin/cat/` 里（Kotlin，好拼、好改），App 里只带导出来的主题包 [CatThemeJson]，和别人做的主题走同一条路。
 * 改了猫以后带上环境变量 `WRITE_THEMES=1` 跑一遍这个测试，会重写 `CatTheme.kt`。
 */
class CatThemeTest {
    private val json by lazy { exportTheme(CatSkin, CatIconPaths, CatParts) }

    @Test
    fun packIsUpToDate() {
        val file = File("src/commonMain/kotlin/com/xjtu/toolbox/ui/skin/CatTheme.kt")
        val source = kotlinSource(json)
        if (System.getenv("WRITE_THEMES") != null) file.writeText(source)
        assertEquals(source, file.readText().replace("\r\n", "\n"), "猫改过了，主题包没重新导出：带上 WRITE_THEMES=1 再跑一遍")
    }

    /** 从包里读回来的和 Kotlin 画的一笔不差。 */
    @Test
    fun packReadsBackTheSame() {
        val readBox = readTheme(json)
        val read = readBox.look
        val drawn = CatSkin.look
        assertEquals(drawn.id to drawn.name, read.id to read.name)
        assertEquals(drawn.light.accent to drawn.light.background, read.light.accent to read.light.background)
        assertEquals(drawn.dark.accent to drawn.dark.background, read.dark.accent to read.dark.background)
        val hero = assertNotNull(read.hero)
        val heroDrawn = drawn.hero!!
        assertEquals(heroDrawn.sky to heroDrawn.skyDark, hero.sky to hero.skyDark)
        assertEquals(listOf(heroDrawn.subjectWidth, heroDrawn.subjectEnd, heroDrawn.sink), listOf(hero.subjectWidth, hero.subjectEnd, hero.sink))
        same("头图主体", heroDrawn.subject, hero.subject)
        same("头图主体（深色）", heroDrawn.subjectDark, hero.subjectDark)
        same("头图图案", heroDrawn.pattern?.art, hero.pattern?.art)
        same("头图图案（深色）", heroDrawn.patternDark?.art, hero.patternDark?.art)
        val wall = assertNotNull(read.wallpaper)
        val wallDrawn = assertNotNull(drawn.wallpaper)
        assertEquals(wallDrawn.sky to wallDrawn.skyDark, wall.sky to wall.skyDark)
        same("背景图案", wallDrawn.pattern?.art, wall.pattern?.art)
        layers("背景", wallDrawn.layers, wall.layers)
        assertEquals(drawn.scenes.keys, read.scenes.keys)
        for ((key, scene) in drawn.scenes) {
            val got = read.scenes.getValue(key)
            assertEquals(Triple(scene.back, scene.ground, scene.bleed), Triple(got.back, got.ground, got.bleed), key)
            same(key, scene.figure, got.figure)
            same("$key 出事时", scene.alert, got.alert)
            layers(key, scene.layers, got.layers)
        }
        assertEquals(drawn.icons.keys, read.icons.keys)
        assertEquals(drawn.tiles?.run { light to dark }, read.tiles?.run { light to dark })
        assertEquals(drawn.card.outlineWidth to drawn.card.chipRadius, read.card.outlineWidth to read.card.chipRadius)
        same("加载", drawn.loader?.still, read.loader?.still)
        same("加载里滚的球", drawn.loader?.spin, read.loader?.spin)
        assertEquals(drawn.loader?.run { listOf(center.x, center.y, spinWidth, travel) }, read.loader?.run { listOf(center.x, center.y, spinWidth, travel) })
        for ((name, pair) in mapOf(
            "空" to (drawn.empty to read.empty), "出错" to (drawn.error to read.error), "没开放" to (drawn.closed to read.closed),
            "耳朵" to (drawn.perch to read.perch), "进度条" to (drawn.progressTip to read.progressTip),
            "开关开" to (drawn.switchThumb?.on to read.switchThumb?.on), "开关关" to (drawn.switchThumb?.off to read.switchThumb?.off),
        )) same(name, pair.first, pair.second)
        assertEquals(drawn.loadingText, read.loadingText)
        assertEquals(CatSkin.pidai, readBox.pidai)
        assertEquals(CatSkin.copy.run { listOf(freeDay, greeting, chatter) }, readBox.copy.run { listOf(freeDay, greeting, chatter) })
    }

    @Test
    fun appUsesThePack() {
        assertEquals(json, CatThemeJson)
        assertEquals(listOf("cat"), AppSkins.all.map { it.id })
    }

    @Test
    fun tidyKeepsPathsMeaningTheSame() {
        assertEquals("M-6.2 4a6.2 5 0 1 0 12.4 0", tidy("M-6.2 4.0a6.2 5.0 0 1 0 12.4 0.0"))
        assertEquals("M10 20.5h100", tidy("M10 20.500h100"))
        assertEquals("M5.0.5 1", tidy("M5.0.5 1.0"))
        assertEquals("M1.234 0", tidy("M1.23399997 0"))
    }

    private fun layers(where: String, drawn: List<SkinLayer>, read: List<SkinLayer>) {
        assertEquals(drawn.size, read.size, where)
        drawn.zip(read).forEachIndexed { i, (a, b) ->
            assertEquals(listOf(a.height, a.at, a.repeat, a.x, a.stack, a.lift, a.minSide, a.minWidth, a.night), listOf(b.height, b.at, b.repeat, b.x, b.stack, b.lift, b.minSide, b.minWidth, b.night), "$where 第 $i 层")
            same("$where 第 $i 层", a.art, b.art)
        }
    }

    private fun same(where: String, drawn: SkinArt?, read: SkinArt?) {
        if (drawn == null) return assertNull(read, where)
        assertNotNull(read, where)
        assertEquals(drawn.box, read.box, where)
        assertEquals(drawn.shapes.size, read.shapes.size, "$where 笔数")
        drawn.shapes.zip(read.shapes).forEachIndexed { i, (a, b) ->
            val at = "$where 第 $i 笔"
            assertEquals(tidy(a.d), b.d, at)
            assertEquals(a.fill to a.stroke, b.fill to b.stroke, at)
            for ((x, y) in listOf(a.width to b.width, a.alpha to b.alpha, a.scale to b.scale)) assertTrue(abs(x - y) < 1e-3f, "$at：$x ≠ $y")
            for ((x, y) in listOf(a.dx to b.dx, a.dy to b.dy)) assertTrue(abs(x - y) < 2e-2f, "$at 位置：$x ≠ $y")
        }
    }

    /** 一条字符串常量最多 65535 字节，拆成几段。 */
    private fun kotlinSource(json: String): String {
        val chunks = mutableListOf(StringBuilder())
        for (line in json.lines()) for (piece in line.chunked(CHUNK)) {
            if (chunks.last().length + piece.length > CHUNK) chunks += StringBuilder()
            chunks.last().append(piece)
            if (piece.length < CHUNK || line.length % CHUNK == 0 && line.endsWith(piece)) chunks.last().append('\n')
        }
        val body = chunks.joinToString(",\n") { "\"\"\"" + it + "\"\"\"" }
        check("$" !in body)
        return "package com.xjtu.toolbox.ui.skin\n\n" +
            "// l10n-ignore-file\n" +
            "// 由 CatThemeTest 从 jvmTest 的 skin/cat/ 导出，别手改。改猫的办法见那个测试，格式见 docs/themes.md。\n" +
            "internal val CatThemeJson: String\n    get() = listOf(\n$body,\n    ).joinToString(\"\").trimEnd() + \"\\n\"\n"
    }

    private companion object { const val CHUNK = 20000 }
}
