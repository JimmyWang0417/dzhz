package com.xjtu.toolbox.ui.skin

import io.github.dzhz.ui.skin.SkinArt
import io.github.dzhz.ui.skin.SkinLayer
import io.github.dzhz.ui.skin.SkinPattern
import io.github.dzhz.ui.skin.SkinShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * 把一套用 Kotlin 画的主题导成 `theme.json`。[parts] 是可能重复用到的笔画（猫头、整只坐着的猫），
 * 图里出现两次以上的抽成公用零件，其余照原样写进图里。
 */
internal fun exportTheme(box: BoxSkin, icons: Map<String, Pair<String, String>>, parts: Map<String, List<SkinShape>>): String {
    val skin = box.look
    val names = LinkedHashMap<String, SkinArt>()
    fun name(want: String, art: SkinArt?): String {
        if (art == null) return ""
        names.entries.firstOrNull { it.value.sameAs(art) }?.let { return it.key }
        names[want] = art
        return want
    }
    fun pattern(want: String, p: SkinPattern?) = p?.let { ThemePattern(name(want, it.art), it.size.value, it.gapX.value, it.gapY.value) }
    fun layer(want: String, l: SkinLayer) = ThemeLayer(
        name(want, l.art), l.height, l.at.name.lowercase(), l.repeat, l.x, l.stack, l.lift, l.minSide, l.minWidth, l.night,
    )
    val hero = skin.hero?.let { h ->
        ThemeHero(
            sky = h.sky.map { it.hex() }, skyDark = h.skyDark.map { it.hex() },
            subject = name("hero", h.subject), subjectDark = name("hero-dark", h.subjectDark),
            subjectWidth = h.subjectWidth.value, subjectEnd = h.subjectEnd.value, sink = h.sink.value,
            pattern = pattern("hero-pattern", h.pattern), patternDark = pattern("hero-pattern-dark", h.patternDark),
        )
    }
    val wallpaper = skin.wallpaper?.let { w ->
        ThemeWallpaper(
            sky = w.sky.map { it.hex() }, skyDark = w.skyDark.map { it.hex() },
            pattern = pattern("wallpaper-pattern", w.pattern), patternDark = pattern("wallpaper-pattern-dark", w.patternDark),
            layers = w.layers.mapIndexed { i, l -> layer("wallpaper-$i", l) },
        )
    }
    val states = ThemeStates(
        loading = skin.loader?.let { ThemeLoader(name("loading", it.still), name("loading-spin", it.spin), listOf(it.center.x, it.center.y), it.spinWidth, it.travel) },
        empty = name("empty", skin.empty), error = name("error", skin.error), closed = name("closed", skin.closed),
    )
    val controls = ThemeControls(
        perch = name("perch", skin.perch), progressTip = name("progress-tip", skin.progressTip),
        switchOn = name("switch-on", skin.switchThumb?.on), switchOff = name("switch-off", skin.switchThumb?.off),
    )
    val scenes = skin.scenes.mapValues { (key, s) ->
        ThemeScene(
            s.back.hex(), s.ground.hex(), name(key, s.figure), name("$key-alert", s.alert), s.bleed,
            s.layers.mapIndexed { i, l -> layer("$key-$i", l) },
        )
    }
    // 先当所有零件都能用，数一遍各用了几次，只用一次的不值得抽
    val order = parts.entries.sortedByDescending { it.value.size }.associate { it.key to it.value }
    var kept = order
    while (true) {
        val uses = names.values.flatMap { split(it.shapes, kept) }.mapNotNull { it.use.takeIf(String::isNotEmpty) }.groupingBy { it }.eachCount()
        val next = kept.filterKeys { (uses[it] ?: 0) >= 2 }
        if (next.size == kept.size) break
        kept = next
    }
    val file = ThemeFile(
        themeApi = THEME_API, id = skin.id, name = skin.name,
        colors = ThemeColors(ThemeSeed(skin.light.accent.hex(), skin.light.background.hex()), ThemeSeed(skin.dark.accent.hex(), skin.dark.background.hex())),
        parts = kept.mapValues { (_, shapes) -> shapes.map { it.toFile() } },
        art = names.mapValues { (_, art) -> ThemeArt(art.box.run { listOf(left, top, right, bottom) }.map(::tidy), split(art.shapes, kept)) },
        hero = hero, wallpaper = wallpaper,
        icons = icons.mapValues { (_, d) -> ThemeIcon(tidy(d.first), tidy(d.second)) },
        tiles = skin.tiles?.let { ThemeTiles(it.light.map { c -> c.hex() }, it.dark.map { c -> c.hex() }) },
        scenes = scenes, card = ThemeCard(skin.card.outlineWidth.value, skin.card.chipRadius.value),
        states = states, controls = controls, pidai = box.pidai,
        copy = ThemeCopy(skin.loadingText.orEmpty(), box.copy.freeDay.orEmpty(), box.copy.greeting, box.copy.chatter),
    )
    return Json.encodeToJsonElement(ThemeFile.serializer(), file).pretty()
}

/** 把一组笔画拆成「引用零件」和「单独的笔画」。 */
private fun split(shapes: List<SkinShape>, parts: Map<String, List<SkinShape>>): List<ThemeShape> = buildList {
    var i = 0
    while (i < shapes.size) {
        val hit = parts.firstNotNullOfOrNull { (name, part) -> placement(part, shapes, i)?.let { Triple(name, part, it) } }
        if (hit == null) add(shapes[i++].toFile())
        else {
            val (name, part, at) = hit
            add(ThemeShape(use = name, at = where(at.first, at.second), scale = tidy(at.third)))
            i += part.size
        }
    }
}

/** [shapes] 从 [from] 起是不是整组 [part] 挪了位置；是就给出横、纵、缩放。 */
private fun placement(part: List<SkinShape>, shapes: List<SkinShape>, from: Int): Triple<Float, Float, Float>? {
    if (from + part.size > shapes.size) return null
    val first = shapes[from]
    val scale = first.scale / part[0].scale
    val dx = first.dx - part[0].dx * scale
    val dy = first.dy - part[0].dy * scale
    val same = part.withIndex().all { (k, p) ->
        val s = shapes[from + k]
        p.d == s.d && p.fill == s.fill && p.stroke == s.stroke && p.width == s.width && p.alpha == s.alpha &&
            abs(s.scale - p.scale * scale) < 1e-3f && abs(s.dx - dx - p.dx * scale) < 1e-2f && abs(s.dy - dy - p.dy * scale) < 1e-2f
    }
    return if (same) Triple(dx, dy, scale) else null
}

private fun SkinShape.toFile() = ThemeShape(
    d = tidy(d), fill = fill?.hex().orEmpty(), stroke = stroke?.hex().orEmpty(), width = tidy(width), alpha = tidy(alpha),
    at = where(dx, dy), scale = tidy(scale),
)

private fun where(x: Float, y: Float): List<Float> = if (tidy(x) == 0f && tidy(y) == 0f) emptyList() else listOf(tidy(x), tidy(y))

private fun Color.hex(): String = toArgb().toUInt().toString(16).padStart(8, '0').uppercase().let { "#" + it.removePrefix("FF").takeIf { rest -> rest.length == 6 }.orEmpty().ifEmpty { it } }

private fun tidy(v: Float): Float = (v * 10000).roundToInt() / 10000f

private val LongDecimal = Regex("""-?\d*\.\d{4,}""")
private val TrailingZeros = Regex("""(\.\d*?)0+(?![\d.])""")
private val BareDot = Regex("""(\d)\.(?!\d)""")

/** 路径里的数留三位小数、去掉没用的零。`5.0.5` 这种紧挨着的两个数不动。 */
internal fun tidy(d: String): String = d
    .replace(LongDecimal) { m -> (m.value.toDouble() * 1000).let { Math.round(it) / 1000.0 }.toString() }
    .replace(TrailingZeros, "$1").replace(BareDot, "$1")

private fun SkinArt.sameAs(o: SkinArt): Boolean = this === o || box == o.box && shapes.size == o.shapes.size &&
    shapes.zip(o.shapes).all { (a, b) ->
        a.d == b.d && a.fill == b.fill && a.stroke == b.stroke && a.width == b.width && a.alpha == b.alpha && a.dx == b.dx && a.dy == b.dy && a.scale == b.scale
    }

/** 每张图、每个图标、每个场景各占一行：改了哪一张，diff 里只动哪一行。 */
private fun JsonElement.pretty(): String {
    val root = this as JsonObject
    fun num(text: String) = Regex("""(?<=[\[:,])(-?\d+)\.0(?=[,\]}])""").replace(text, "$1")
    return root.entries.joinToString(",\n", "{\n", "\n}\n") { (key, value) ->
        val body = if (key in setOf("parts", "art", "icons", "scenes") && value is JsonObject) {
            value.entries.joinToString(",\n", "{\n", "\n  }") { (k, v) -> "    \"$k\": ${num(v.toString())}" }
        } else num(value.toString())
        "  \"$key\": $body"
    }
}
