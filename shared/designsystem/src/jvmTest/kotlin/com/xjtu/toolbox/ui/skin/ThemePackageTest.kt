package com.xjtu.toolbox.ui.skin

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface

/** 读主题包：半成品能用，写错了说得清哪里错。 */
class ThemePackageTest {
    private val colors = """"colors": {"light": {"accent": "#3366FF", "background": "#F0F4FF"}, "dark": {"accent": "#88AAFF", "background": "#101420"}}"""
    private fun theme(rest: String = "", api: Int = 1) = """{"themeApi": $api, "id": "ocean", "name": "海", $colors${if (rest.isEmpty()) "" else ", $rest"}}"""
    private fun problems(json: String, read: (String) -> ByteArray? = { null }) = assertFailsWith<ThemeFormatException> { readTheme(json, read = read) }.problems

    @Test
    fun twoColorsAreEnough() {
        val skin = readTheme(theme()).look
        assertEquals("海", skin.name)
        assertEquals(Color(0xFF3366FF), skin.light.accent)
        assertNull(skin.hero)
        assertNull(skin.error)
        assertTrue(skin.icons.isEmpty() && skin.scenes.isEmpty())
    }

    @Test
    fun unknownFieldsAreIgnoredButNewerApiIsNot() {
        assertEquals("ocean", readTheme(theme(""""sparkles": {"count": 3}""")).id)
        assertTrue(problems(theme(api = 99)).single().contains("更新版本的 App"))
    }

    @Test
    fun sharedPartsLandWhereAsked() {
        val skin = readTheme(
            theme(
                """"parts": {"dot": [{"d": "M0 0h2v2Z", "fill": "#FF0000", "at": [1, 2], "scale": 2}]},
                "art": {"sad": {"box": [0, 0, 10, 10], "shapes": [{"use": "dot", "at": [10, 20], "scale": 3}, {"d": "M0 0L5 5", "stroke": "#80000000", "width": 1}]}},
                "states": {"error": "sad"}""",
            ),
        ).look
        val (dot, line) = assertNotNull(skin.error).shapes
        assertEquals(Triple(13f, 26f, 6f), Triple(dot.dx, dot.dy, dot.scale))
        assertEquals(Color(0x80000000), line.stroke)
    }

    @Test
    fun everyMistakeIsNamedAtOnce() {
        val found = problems(
            theme(
                """"art": {"a": {"box": [0, 0, 10], "shapes": []}, "b": {"box": [0, 0, 9, 9], "shapes": [{"d": "不是路径", "fill": "red"}, {"use": "nope"}]}},
                "hero": {"sky": []}, "tiles": {"light": ["#FFFFFF"], "dark": []},
                "scenes": {"library": {"back": "#FFF", "ground": "#FFFFFF", "figure": "missing", "layers": [{"art": "b", "height": 1, "at": "ceiling"}]}},
                "copy": {"loading": "${"长".repeat(30)}", "greeting": {"brunch": "哟"}, "chatter": ["这一句超过了气泡能放下的十四个字"]}""",
            ),
        ).joinToString("\n")
        for (where in listOf(
            "art.a.box", "art.b.shapes[0].d", "「red」", "「nope」", "hero.sky", "tiles.light", "「#FFF」", "「missing」", "「ceiling」", "layers[0].height",
            "copy.loading", "copy.greeting.brunch", "copy.chatter[0]",
        )) assertTrue(where in found, "没提到 $where：\n$found")
    }

    @Test
    fun brokenJsonSaysSo() {
        assertTrue(problems("{").single().startsWith("theme.json 读不出来"))
        assertTrue(problems("""{"themeApi": 1, "id": "Bad Id", "name": ""}""").let { list -> list.any { it.startsWith("id") } && list.any { it.startsWith("name") } && list.any { "colors.light.accent" in it } })
    }

    @Test
    fun picturesComeFromThePackage() {
        val webp = assertNotNull(Surface.makeRasterN32Premul(32, 20).makeImageSnapshot().encodeToData(EncodedImageFormat.WEBP)).bytes
        val json = theme(""""hero": {"image": "bg.webp", "lightText": true}, "wallpaper": {"image": "bg.webp"}""")
        val skin = readTheme(json) { if (it == "bg.webp") webp else null }.look
        assertNotNull(skin.hero?.image)
        assertEquals(skin.hero!!.image, skin.hero!!.imageDark)
        assertTrue(skin.hero!!.lightText)
        assertNotNull(skin.wallpaper?.image)
        assertTrue(problems(json).any { "包里没有「bg.webp」" in it })
        assertTrue(problems(json) { "不是图片".encodeToByteArray() }.any { "不是能用的图片" in it })
    }

    @Test
    fun tooMuchArtIsRefused() {
        val shape = """{"d": "M0 0h1", "fill": "#000000"}"""
        val art = """"art": {"big": {"box": [0, 0, 1, 1], "shapes": [${List(6001) { shape }.joinToString(",")}]}}"""
        assertTrue(problems(theme(art)).any { "6001 笔" in it })
    }

    @Test
    fun textsFallBackToTheApps() {
        val copy = readTheme(theme(""""copy": {"loading": " 起网中… ", "greeting": {"night": "潮落了"}}""")).also { assertEquals("起网中…", it.look.loadingText) }.copy
        assertEquals(mapOf("night" to "潮落了"), copy.greeting)
        assertNull(copy.freeDay)
    }

    @Test
    fun loaderReadsItsNumbers() {
        val art = """"art": {"a": {"box": [0, 0, 9, 9], "shapes": [{"d": "M0 0h1", "fill": "#000000"}]}}"""
        val loader = assertNotNull(readTheme(theme("""$art, "states": {"loading": {"still": "a", "spin": "a", "center": [1, 2], "spinWidth": 5}}""")).look.loader)
        assertEquals(Offset(1f, 2f), loader.center)
    }
}
