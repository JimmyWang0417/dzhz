package com.xjtu.toolbox.ui.skin

import io.github.dzhz.ui.skin.AppSkin
import io.github.dzhz.ui.skin.LayerEdge
import io.github.dzhz.ui.skin.SkinArt
import io.github.dzhz.ui.skin.SkinCard
import io.github.dzhz.ui.skin.SkinHero
import io.github.dzhz.ui.skin.SkinImage
import io.github.dzhz.ui.skin.SkinLayer
import io.github.dzhz.ui.skin.SkinLoader
import io.github.dzhz.ui.skin.SkinPattern
import io.github.dzhz.ui.skin.SkinScene
import io.github.dzhz.ui.skin.SkinSeed
import io.github.dzhz.ui.skin.SkinShape
import io.github.dzhz.ui.skin.SkinThumb
import io.github.dzhz.ui.skin.SkinTiles
import io.github.dzhz.ui.skin.SkinWallpaper
import io.github.dzhz.ui.skin.placed
import io.github.dzhz.ui.skin.skinIcon
import com.xjtu.toolbox.home.GreetingPeriod
import com.xjtu.toolbox.ui.l10n.CommonStrings
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.platform.decodeImageSize
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

// 主题包：一份 theme.json，加上它提到的图片和字体。只有数据，没有代码。
// 内置的「小猫」和以后装进来的主题走同一条路读进来，格式说明见 docs/themes.md，改这里要一起改。

/** 主题格式的版本：加了旧 App 读不懂、又不能当没看见的东西时才加一。 */
const val THEME_API = 1

/** 主题包读不了。[problems] 每条都说清是哪一项、哪里不对，给写主题的人看。 */
class ThemeFormatException(val problems: List<String>) : IllegalArgumentException(problems.joinToString("；"))

@Serializable
internal class ThemeFile(
    val themeApi: Int = 0,
    val id: String = "",
    val name: String = "",
    val colors: ThemeColors = ThemeColors(),
    /** 几张图共用的一组笔画（猫头、爪子），图里用 `use` 引用。 */
    val parts: Map<String, List<ThemeShape>> = emptyMap(),
    val art: Map<String, ThemeArt> = emptyMap(),
    val hero: ThemeHero? = null,
    val wallpaper: ThemeWallpaper? = null,
    val icons: Map<String, ThemeIcon> = emptyMap(),
    val tiles: ThemeTiles? = null,
    val scenes: Map<String, ThemeScene> = emptyMap(),
    val card: ThemeCard = ThemeCard(),
    val states: ThemeStates = ThemeStates(),
    val controls: ThemeControls = ThemeControls(),
    val pidai: String? = null,
    val copy: ThemeCopy = ThemeCopy(),
    val fonts: ThemeFonts = ThemeFonts(),
)

@Serializable internal class ThemeColors(val light: ThemeSeed = ThemeSeed(), val dark: ThemeSeed = ThemeSeed())
@Serializable internal class ThemeSeed(val accent: String = "", val background: String = "")

/** 一笔（有 [d]），或者引用一组共用笔画（有 [use]）。[at] 和 [scale] 把它挪到位。 */
@Serializable
internal class ThemeShape(
    val d: String = "",
    val use: String = "",
    val fill: String = "",
    val stroke: String = "",
    val width: Float = 0f,
    val alpha: Float = 1f,
    val at: List<Float> = emptyList(),
    val scale: Float = 1f,
)

/** [box] 是画布的左、上、右、下。 */
@Serializable internal class ThemeArt(val box: List<Float> = emptyList(), val shapes: List<ThemeShape> = emptyList())
@Serializable internal class ThemePattern(val art: String = "", val size: Float = 0f, val gapX: Float = 0f, val gapY: Float = 0f)

@Serializable
internal class ThemeHero(
    val sky: List<String> = emptyList(),
    val skyDark: List<String> = emptyList(),
    val image: String = "",
    val imageDark: String = "",
    /** 图片偏暗、上面要配白字时写 true。 */
    val lightText: Boolean = false,
    val subject: String = "",
    val subjectDark: String = "",
    val subjectWidth: Float = 78f,
    val subjectEnd: Float = 76f,
    val sink: Float = 0f,
    val pattern: ThemePattern? = null,
    val patternDark: ThemePattern? = null,
)

@Serializable
internal class ThemeWallpaper(
    val sky: List<String> = emptyList(),
    val skyDark: List<String> = emptyList(),
    val image: String = "",
    val imageDark: String = "",
    val pattern: ThemePattern? = null,
    val patternDark: ThemePattern? = null,
    val layers: List<ThemeLayer> = emptyList(),
)

@Serializable
internal class ThemeLayer(
    val art: String = "",
    val height: Float = 0f,
    /** floor / ground / top / beside，见 [LayerEdge]。 */
    val at: String = "floor",
    val repeat: Boolean = true,
    val x: Float = 0f,
    val stack: Boolean = false,
    val lift: Float = 0f,
    val minSide: Float = 60f,
    val minWidth: Float = 0f,
    val night: Boolean? = null,
)

/** 24×24 的线条图标：[line] 描边，[solid] 填实。 */
@Serializable internal class ThemeIcon(val line: String = "", val solid: String = "", val width: Float = 1.7f)
@Serializable internal class ThemeTiles(val light: List<String> = emptyList(), val dark: List<String> = emptyList())
@Serializable internal class ThemeScene(
    val back: String = "",
    val ground: String = "",
    val figure: String = "",
    val alert: String = "",
    val bleed: Boolean = false,
    val layers: List<ThemeLayer> = emptyList(),
)
@Serializable internal class ThemeCard(val outline: Float = 0f, val chipRadius: Float = 16f)
@Serializable internal class ThemeStates(val loading: ThemeLoader? = null, val empty: String = "", val error: String = "", val closed: String = "")
@Serializable internal class ThemeLoader(val still: String = "", val spin: String = "", val center: List<Float> = emptyList(), val spinWidth: Float = 0f, val travel: Float = 0f)
@Serializable internal class ThemeControls(val perch: String = "", val progressTip: String = "", val switchOn: String = "", val switchOff: String = "")
@Serializable internal class ThemeCopy(
    val loading: String = "",
    val freeDay: String = "",
    val greeting: Map<String, String> = emptyMap(),
    val chatter: List<String> = emptyList(),
)
@Serializable internal class ThemeFonts(val text: String = "", val title: String = "", val number: String = "")

private val ThemeJson = Json { ignoreUnknownKeys = true }

/**
 * 读一个主题包。[read] 按包内路径取文件，没有就给 null。读不了抛 [ThemeFormatException]，一次把问题都列出来。
 *
 * [thorough] 时连每条路径都试着解析一遍，装主题的时候用；平时启动不做，路径等到画的时候才解析。
 */
fun readTheme(json: String, thorough: Boolean = true, read: (path: String) -> ByteArray? = { null }): BoxSkin {
    val strings = CommonStrings.current
    val file = try {
        ThemeJson.decodeFromString(ThemeFile.serializer(), json)
    } catch (e: SerializationException) {
        throw ThemeFormatException(listOf(strings.themeJsonParseError(e.message?.lineSequence()?.firstOrNull().orEmpty())))
    }
    if (file.themeApi > THEME_API) throw ThemeFormatException(listOf(strings.themeApiUnsupported(file.themeApi, THEME_API)))
    return ThemeReader(file, thorough, read).build()
}

private class ThemeReader(private val file: ThemeFile, private val thorough: Boolean, private val read: (String) -> ByteArray?) {
    private val strings = CommonStrings.current
    private val problems = mutableListOf<String>()
    private val arts = mutableMapOf<String, SkinArt?>()
    private val images = mutableMapOf<String, SkinImage?>()

    fun build(): BoxSkin {
        if (file.themeApi < 1) problem("themeApi", strings.themeApiMissing(THEME_API))
        if (!THEME_ID.matches(file.id)) problem("id", strings.themeIdInvalid)
        if (file.name.isBlank() || file.name.length > MAX_NAME) problem("name", strings.themeNameInvalid(MAX_NAME))
        limits()
        val light = seed("colors.light", file.colors.light)
        val dark = seed("colors.dark", file.colors.dark)
        val parts = file.parts.mapValues { (key, shapes) -> shapes.flatMapIndexed { i, s -> shape("parts.$key[$i]", s, emptyMap()) } }
        for ((key, art) in file.art) arts[key] = art("art.$key", art, parts)
        val look = AppSkin(
            id = file.id,
            name = file.name,
            light = light,
            dark = dark,
            hero = file.hero?.let(::hero),
            wallpaper = file.wallpaper?.let(::wallpaper),
            icons = file.icons.mapValues { (key, icon) ->
                path("icons.$key.line", icon.line, optional = true)
                path("icons.$key.solid", icon.solid, optional = true)
                if (icon.line.isEmpty() && icon.solid.isEmpty()) problem("icons.$key", strings.themeIconEmpty)
                runCatching { skinIcon(key, icon.line, icon.solid, icon.width) }.getOrElse { problem("icons.$key", strings.themeIconInvalid); null }
            }.filterValuesNotNull(),
            tiles = file.tiles?.let { SkinTiles(five("tiles.light", it.light), five("tiles.dark", it.dark)) },
            scenes = file.scenes.mapValues { (key, scene) -> scene("scenes.$key", scene) },
            card = SkinCard(file.card.outline.dp, file.card.chipRadius.dp),
            perch = artOrNull("controls.perch", file.controls.perch),
            loader = file.states.loading?.let(::loader),
            empty = artOrNull("states.empty", file.states.empty),
            error = artOrNull("states.error", file.states.error),
            closed = artOrNull("states.closed", file.states.closed),
            progressTip = artOrNull("controls.progressTip", file.controls.progressTip),
            switchThumb = switch(),
            loadingText = line("copy.loading", file.copy.loading, MAX_LINE),
        )
        val skin = BoxSkin(look, pidai = file.pidai, copy = copy(), fonts = fonts())
        if (problems.isNotEmpty()) throw ThemeFormatException(problems)
        return skin
    }

    private fun problem(where: String, what: String) {
        // 一处写错常常带出一串，列太多反而看不过来
        if (problems.size < MAX_PROBLEMS) problems += "$where：$what"
    }

    /** 数量封顶：首页一屏同时画二三十张卡，笔画堆太多会卡。 */
    private fun limits() {
        val shapes = file.parts.values.sumOf { it.size } + file.art.values.sumOf { it.shapes.size }
        if (shapes > MAX_SHAPES) problem("art", strings.themeArtTooManyShapes(shapes, MAX_SHAPES))
        val chars = (file.parts.values.flatten() + file.art.values.flatMap { it.shapes }).sumOf { it.d.length }
        if (chars > MAX_PATH_CHARS) problem("art", strings.themeArtPathTooLong(chars, MAX_PATH_CHARS))
    }

    private fun seed(where: String, seed: ThemeSeed) = SkinSeed(color("$where.accent", seed.accent), color("$where.background", seed.background))

    private fun color(where: String, hex: String): Color = parseColor(hex) ?: run {
        problem(where, if (hex.isEmpty()) strings.themeColorMissing else strings.themeColorInvalid(hex))
        Color.Gray
    }

    private fun colors(where: String, list: List<String>): List<Color> = list.mapIndexed { i, c -> color("$where[$i]", c) }

    private fun five(where: String, list: List<String>): List<Color> {
        if (list.size != TILE_GROUPS) problem(where, strings.themeTilesCount(TILE_GROUPS))
        return colors(where, list)
    }

    /** 渐变至少两个颜色；只写一个就当纯色。 */
    private fun sky(where: String, list: List<String>, hasImage: Boolean): List<Color> {
        if (list.isEmpty() && !hasImage) problem(where, strings.themeSkyEmpty)
        return colors(where, list).let { if (it.size == 1) it + it else it }
    }

    private fun path(where: String, d: String, optional: Boolean = false) {
        if (d.isBlank()) {
            if (!optional) problem(where, strings.themePathMissing)
        } else if (thorough && runCatching { PathParser().parsePathString(d).toNodes() }.getOrNull().isNullOrEmpty()) problem(where, strings.themePathInvalid)
    }

    private fun point(where: String, list: List<Float>): Offset = when (list.size) {
        0 -> Offset.Zero
        2 -> Offset(list[0], list[1])
        else -> { problem(where, strings.themePointInvalid); Offset.Zero }
    }

    private fun shape(where: String, s: ThemeShape, parts: Map<String, List<SkinShape>>): List<SkinShape> {
        val at = point("$where.at", s.at)
        if (s.scale <= 0f) problem("$where.scale", strings.themeMustBePositive)
        if (s.use.isNotEmpty()) {
            val part = parts[s.use]
            if (part == null) problem("$where.use", strings.themePartNotFound(s.use))
            return part.orEmpty().placed(at.x, at.y, s.scale)
        }
        path("$where.d", s.d)
        if (s.fill.isEmpty() && s.stroke.isEmpty()) problem(where, strings.themeShapeInvisible)
        return listOf(
            SkinShape(
                s.d,
                fill = s.fill.takeIf { it.isNotEmpty() }?.let { color("$where.fill", it) },
                stroke = s.stroke.takeIf { it.isNotEmpty() }?.let { color("$where.stroke", it) },
                width = s.width, alpha = s.alpha.coerceIn(0f, 1f), dx = at.x, dy = at.y, scale = s.scale,
            ),
        )
    }

    private fun art(where: String, art: ThemeArt, parts: Map<String, List<SkinShape>>): SkinArt? {
        val b = art.box
        if (b.size != 4 || b[2] <= b[0] || b[3] <= b[1]) {
            problem("$where.box", strings.themeArtBoxInvalid)
            return null
        }
        if (art.shapes.isEmpty()) problem("$where.shapes", strings.themeArtNoShapes)
        return SkinArt(Rect(b[0], b[1], b[2], b[3]), art.shapes.flatMapIndexed { i, s -> shape("$where.shapes[$i]", s, parts) })
    }

    private fun artOrNull(where: String, key: String): SkinArt? {
        if (key.isEmpty()) return null
        if (key !in file.art) problem(where, strings.themeArtNotFound(key))
        return arts[key]
    }

    private fun artAt(where: String, key: String): SkinArt {
        if (key.isEmpty()) problem(where, strings.themeArtMissing)
        return artOrNull(where, key) ?: Blank
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun image(where: String, path: String): SkinImage? {
        if (path.isEmpty()) return null
        return images.getOrPut(path) {
            val bytes = read(path)
            val size = bytes?.takeIf { it.size <= MAX_IMAGE_BYTES }?.let(::decodeImageSize)
            when {
                bytes == null -> problem(where, strings.themeAssetNotFound(path))
                bytes.size > MAX_IMAGE_BYTES -> problem(where, strings.themeImageTooLarge(path, MAX_IMAGE_BYTES / 1024 / 1024))
                size == null -> problem(where, strings.themeImageInvalid(path))
                maxOf(size.width, size.height) > MAX_IMAGE_SIDE -> problem(where, strings.themeImageSideTooLarge(path, maxOf(size.width, size.height), MAX_IMAGE_SIDE))
                else -> return@getOrPut SkinImage(Base64.Default.encode(bytes))
            }
            null
        }
    }

    private fun pattern(where: String, p: ThemePattern?): SkinPattern? {
        if (p == null) return null
        if (p.size <= 0f || p.gapX < MIN_PATTERN_GAP || p.gapY < MIN_PATTERN_GAP) problem(where, strings.themePatternInvalid(MIN_PATTERN_GAP.toInt()))
        return SkinPattern(artAt("$where.art", p.art), p.size.dp, p.gapX.coerceAtLeast(MIN_PATTERN_GAP).dp, p.gapY.coerceAtLeast(MIN_PATTERN_GAP).dp)
    }

    private fun hero(h: ThemeHero): SkinHero {
        val image = image("hero.image", h.image)
        val imageDark = image("hero.imageDark", h.imageDark) ?: image
        val sky = sky("hero.sky", h.sky, h.image.isNotEmpty())
        val subject = artOrNull("hero.subject", h.subject)
        val pattern = pattern("hero.pattern", h.pattern)
        return SkinHero(
            sky = sky,
            skyDark = if (h.skyDark.isEmpty()) sky else sky("hero.skyDark", h.skyDark, true),
            subject = subject,
            subjectDark = artOrNull("hero.subjectDark", h.subjectDark) ?: subject,
            subjectWidth = h.subjectWidth.dp, subjectEnd = h.subjectEnd.dp, sink = h.sink.dp,
            pattern = pattern, patternDark = pattern("hero.patternDark", h.patternDark) ?: pattern,
            image = image, imageDark = imageDark, lightText = h.lightText,
        )
    }

    private fun wallpaper(w: ThemeWallpaper): SkinWallpaper {
        val image = image("wallpaper.image", w.image)
        val sky = sky("wallpaper.sky", w.sky, w.image.isNotEmpty())
        val pattern = pattern("wallpaper.pattern", w.pattern)
        return SkinWallpaper(
            sky = sky,
            skyDark = if (w.skyDark.isEmpty()) sky else sky("wallpaper.skyDark", w.skyDark, true),
            pattern = pattern, patternDark = pattern("wallpaper.patternDark", w.patternDark) ?: pattern,
            layers = w.layers.mapIndexed { i, l -> layer("wallpaper.layers[$i]", l) },
            image = image, imageDark = image("wallpaper.imageDark", w.imageDark) ?: image,
        )
    }

    private fun layer(where: String, l: ThemeLayer): SkinLayer {
        val edge = LayerEdge.entries.firstOrNull { it.name.equals(l.at, ignoreCase = true) }
        if (edge == null) problem("$where.at", strings.themeLayerEdgeInvalid(l.at))
        // 高度太小又横着铺满时，一屏要画上千份
        if (l.height < MIN_LAYER_HEIGHT) problem("$where.height", strings.themeLayerHeightTooSmall(MIN_LAYER_HEIGHT.toInt()))
        return SkinLayer(
            artAt("$where.art", l.art), l.height.coerceAtLeast(MIN_LAYER_HEIGHT), edge ?: LayerEdge.FLOOR,
            l.repeat, l.x, l.stack, l.lift, l.minSide, l.minWidth, l.night,
        )
    }

    private fun scene(where: String, s: ThemeScene) = SkinScene(
        back = color("$where.back", s.back), ground = color("$where.ground", s.ground),
        figure = artAt("$where.figure", s.figure), alert = artOrNull("$where.alert", s.alert), bleed = s.bleed,
        layers = s.layers.mapIndexed { i, l -> layer("$where.layers[$i]", l) },
    )

    private fun loader(l: ThemeLoader): SkinLoader {
        if (l.spinWidth <= 0f) problem("states.loading.spinWidth", strings.themeMustBePositive)
        return SkinLoader(artAt("states.loading.still", l.still), artAt("states.loading.spin", l.spin), point("states.loading.center", l.center), l.spinWidth, l.travel)
    }

    private fun switch(): SkinThumb? {
        val c = file.controls
        if (c.switchOn.isEmpty() && c.switchOff.isEmpty()) return null
        return SkinThumb(artAt("controls.switchOn", c.switchOn), artAt("controls.switchOff", c.switchOff))
    }

    private fun line(where: String, text: String, max: Int): String? = text.trim().takeIf { it.isNotEmpty() }?.also {
        if (it.length > max || '\n' in it) problem(where, strings.themeTextTooLongOrMultiline(max))
    }

    /** 只开放这几句：报错、考试、缴费这些要准确的话不给改。 */
    private fun copy(): SkinCopy {
        val c = file.copy
        for (key in c.greeting.keys) if (GreetingPeriod.entries.none { it.key == key }) {
            problem("copy.greeting.$key", strings.themeGreetingPeriodInvalid(GreetingPeriod.entries.joinToString(strings.listSeparator) { it.key }))
        }
        if (c.chatter.size > MAX_CHATTER) problem("copy.chatter", strings.themeChatterTooMany(MAX_CHATTER))
        return SkinCopy(
            freeDay = line("copy.freeDay", c.freeDay, MAX_LINE),
            greeting = c.greeting.mapNotNull { (k, v) -> line("copy.greeting.$k", v, MAX_GREETING)?.let { k to it } }.toMap(),
            chatter = c.chatter.mapIndexedNotNull { i, v -> line("copy.chatter[$i]", v, MAX_CHATTER_LINE) },
        )
    }

    /** 字体先只认下来，还没有地方用；留着位置，以后接上时格式不用改。 */
    private fun fonts(): SkinFonts {
        fun font(where: String, path: String): String? = path.takeIf { it.isNotEmpty() }?.also {
            if (it.substringAfterLast('.').lowercase() !in setOf("ttf", "otf")) problem(where, strings.themeFontFormatUnsupported)
            else if (read(it) == null) problem(where, strings.themeAssetNotFound(it))
        }
        return SkinFonts(font("fonts.text", file.fonts.text), font("fonts.title", file.fonts.title), font("fonts.number", file.fonts.number))
    }

    private fun <K, V : Any> Map<K, V?>.filterValuesNotNull(): Map<K, V> = buildMap { for ((k, v) in this@filterValuesNotNull) if (v != null) put(k, v) }

    private companion object {
        val Blank = SkinArt(Rect(0f, 0f, 1f, 1f), emptyList())
        val THEME_ID = Regex("[a-z][a-z0-9_.]{1,31}")
        const val MAX_NAME = 14
        const val MAX_PROBLEMS = 20
        const val MAX_SHAPES = 6000
        const val MAX_PATH_CHARS = 800_000
        const val MAX_IMAGE_BYTES = 3 * 1024 * 1024
        const val MAX_IMAGE_SIDE = 4096
        const val MIN_PATTERN_GAP = 12f
        const val MIN_LAYER_HEIGHT = 4f
        const val TILE_GROUPS = 5
        const val MAX_LINE = 20
        const val MAX_GREETING = 6
        const val MAX_CHATTER = 40
        /** 和 `ChatterPool.MAX_CHARS` 一致：气泡里放不下更长的。 */
        const val MAX_CHATTER_LINE = 14
    }
}

/** `#RRGGBB` 或 `#AARRGGBB`。 */
private fun parseColor(hex: String): Color? {
    val digits = hex.removePrefix("#")
    if (digits.length == hex.length || digits.length != 6 && digits.length != 8) return null
    val value = digits.toLongOrNull(16) ?: return null
    return Color(if (digits.length == 6) value or 0xFF000000 else value)
}
