package com.xjtu.toolbox.ui.skin

import com.xjtu.toolbox.ui.skin.BoxSkin
import io.github.dzhz.ui.skin.AppSkin
import io.github.dzhz.ui.skin.SkinArt
import io.github.dzhz.ui.skin.SkinCard
import io.github.dzhz.ui.skin.SkinHero
import io.github.dzhz.ui.skin.SkinLayer
import io.github.dzhz.ui.skin.SkinLoader
import io.github.dzhz.ui.skin.SkinPattern
import io.github.dzhz.ui.skin.SkinSeed
import io.github.dzhz.ui.skin.SkinShape
import io.github.dzhz.ui.skin.SkinThumb
import io.github.dzhz.ui.skin.SkinTiles
import io.github.dzhz.ui.skin.SkinWallpaper
import io.github.dzhz.ui.skin.placed
import io.github.dzhz.ui.skin.skinIcon
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.AppRoute

// 内置主题「小猫」：橘猫、奶油底。只有数据——颜色、路径和几个尺寸，画法都在各控件自己那里。

/** 主题主色，比猫毛浅一点。 */
private val Apricot = Color(0xFFF3A85C)
private val ApricotDark = Color(0xFFDB8138)
private val Cream = Color(0xFFFFF6EA)
private val Yarn = Color(0xFFE58A7B)
private val YarnLine = Color(0xFFC96A5C)

/** 椭圆写成路径。 */
private fun oval(cx: Float, cy: Float, rx: Float, ry: Float): String =
    "M${cx - rx} ${cy}a$rx $ry 0 1 0 ${rx * 2} 0a$rx $ry 0 1 0 ${-rx * 2} 0Z"

private val FaceBox = Rect(-44f, -49f, 44f, 34f)
private val CatHappy = SkinArt(FaceBox, catHead())

/** 夜里的猫闭着眼，头顶飘着 z。 */
private val CatAsleep = SkinArt(
    Rect(-44f, -49f, 66f, 34f),
    catHead(Look.ASLEEP) + listOf(
        SkinShape("M46 -32h8l-8 10h8", stroke = Cream, width = 2.4f, alpha = 0.75f),
        SkinShape("M58 -46h6l-6 7h6", stroke = Cream, width = 2f, alpha = 0.45f),
    ),
)

/** 只有一对耳朵，底边平：贴在底栏选中块、搜索框的上沿。 */
private val Ears = run {
    val outline = "M9 1C12 -8 16 -17 20 -25C22.500 -30 27.500 -30 29.500 -26C33 -17 35.500 -8 36 1M-9 1C-12 -8 -16 -17 -20 -25C-22.500 -30 -27.500 -30 -29.500 -26C-33 -17 -35.500 -8 -36 1"
    SkinArt(
        Rect(-38f, -31f, 38f, 1f),
        listOf(
            SkinShape(outline, fill = Coat.ORANGE.fur),
            SkinShape("M25.500 -22C22 -19 17.500 -9 15.500 1H31.500C31.500 -8 29 -16 25.500 -22ZM-25.500 -22C-22 -19 -17.500 -9 -15.500 1H-31.500C-31.500 -8 -29 -16 -25.500 -22Z", fill = EarPink),
            SkinShape(outline, stroke = Coat.ORANGE.edge, width = 1.6f),
        ),
    )
}

/** 爪印，中心在原点。 */
private fun paw(color: Color, alpha: Float = 1f): List<SkinShape> = listOf(
    oval(0f, 4f, 6.2f, 5f), oval(-7f, -2.5f, 2.3f, 3f), oval(-2.7f, -6f, 2.3f, 3f), oval(2.7f, -6f, 2.3f, 3f), oval(7f, -2.5f, 2.3f, 3f),
).map { SkinShape(it, fill = color, alpha = alpha) }

private val PawBox = Rect(-10f, -10f, 10f, 10f)

private val YarnBall = SkinArt(
    Rect(-14f, -14f, 14f, 14f),
    listOf(
        SkinShape(oval(0f, 0f, 13f, 13f), fill = Yarn),
        SkinShape("M-11 -6c8 -3 16 0 22 9M-12 1c8 -2 14 1 18 10M-2 -13c5 5 7 14 4 25", stroke = YarnLine, width = 1.6f),
    ),
)

/** 趴着打盹的猫。 */
private val CatLoaf = SkinArt(Rect(-51f, -52f, 51f, 2f), catLie(Look.ASLEEP, Coat.ORANGE))

/** 出错：坐着的猫被毛线缠住，一脸委屈。 */
private val CatTangled = SkinArt(
    Rect(-48f, -104f, 60f, 8f),
    catSit(Look.SAD, Coat.ORANGE) + listOf(
        "M-22.5 -86C-12 -94 10 -78 22.5 -86", "M-24.5 -33C-10 -23 12 -23 24.5 -34",
        "M-27 -19C-10 -9 12 -29 27 -18", "M-26 -8C-10 -16 10 -4 29 -11C37 -13 40 -9 46 -4",
    ).map { SkinShape(it, stroke = Yarn, width = 2.6f) } + YarnBall.shapes.placed(48f, -5f, .8f),
)

/** 还没开放：猫坐在关着的木门前等，门上的钟说明还没到点。 */
private val CatAtDoor = run {
    val wood = Color(0xFFC98A55)
    val woodEdge = Color(0xFF8F5A32)
    val rim = Coat.ORANGE.edge
    SkinArt(
        Rect(-66f, -128f, 66f, 6f),
        listOf(
            // 门框、门板、板缝、地面
            SkinShape("M-60 0V-84C-60 -108 -44 -122 -22 -122S16 -108 16 -84V0Z", fill = wood, stroke = woodEdge, width = 1.8f),
            SkinShape("M-52 0V-83C-52 -102 -39 -114 -22 -114S8 -102 8 -83V0Z", fill = Color(0xFFF3D9B4), stroke = woodEdge, width = 1.3f),
            SkinShape("M-37 0V-109M-22 0V-114M-7 0V-109", stroke = Color(0xFFD9B384), width = 1.4f),
            SkinShape("M-66 0H66", stroke = woodEdge, width = 1.8f),
            // 挂着的钟
            SkinShape("M-22 -99L-34 -82M-22 -99L-10 -82", stroke = woodEdge, width = 1.4f),
            SkinShape(oval(-22f, -99f, 2.4f, 2.4f), fill = woodEdge),
            SkinShape(oval(-22f, -68f, 17f, 17f), fill = Color(0xFFFFFDF8), stroke = rim, width = 2.4f),
            SkinShape("M-22 -81.500v2.500M-22 -57v2.500M-35.500 -68h2.500M-11 -68h2.500", stroke = rim, width = 1.6f),
            SkinShape("M-22 -68V-77M-22 -68L-15.500 -64", stroke = Color(0xFF4A2B1A), width = 2.2f),
            SkinShape(oval(-22f, -68f, 1.8f, 1.8f), fill = Yarn),
            // 门把手
            SkinShape(oval(-46.8f, -40f, 3.2f, 3.2f), fill = Apricot, stroke = woodEdge, width = 1.2f),
        ) + catSit(Look.OPEN, Coat.ORANGE).placed(29f, 2f, 0.8f),
    )
}

/** 趴着拨毛线球的猫：猫和线头不动，球单独滚，滚过来正好碰到伸出去的爪子。 */
private val CatWithThread = SkinArt(
    Rect(-22f, 0f, 114f, 61f),
    catLie(Look.HAPPY, Coat.ORANGE).placed(65f, 56f, 0.98f) +
        catArm("M36 50Q26 55 17 51", 15f, 50f, Coat.ORANGE, 8f) +
        SkinShape("M0 57Q30 62 60 58T108 58", stroke = Yarn, width = 1.8f),
)

// ── 整屏背景：黄昏的屋顶，两只猫背对着你坐在屋脊上 ──
// 只用比底色深一两档的同色，字压在上面照样清楚。

private val Far = Color(0xFFF9E8D2)
private val Roof = Color(0xFFF5DDBF)
private val RoofLine = Color(0xFFECCDA6)

/** 散在背景上的线描小物：爪印、小鱼、毛线球、铃铛。 */
private fun doodles(color: Color, alpha: Float): SkinArt {
    fun line(d: String) = SkinShape(d, stroke = color, width = 1.5f, alpha = alpha)
    return SkinArt(
        Rect(0f, 0f, 150f, 150f),
        paw(color, alpha).placed(26f, 24f, 1.05f) +
            listOf(line("M-11 0C-6 -7 4 -7 9 0C4 7 -6 7 -11 0ZM9 0L16 -5V5ZM-6 -1.5h.1M-1 -4.500q2.500 4.500 0 9")).placed(104f, 40f) +
            listOf(line(oval(0f, 0f, 9f, 9f) + "M-8 -4c6 -2 11 0 15 6M-8.500 2c5 -1 9 1 12 6M-1 -9c3 4 4 10 2 17M7 6q6 5 12 1")).placed(44f, 104f) +
            listOf(line("M-8 5C-6 2 -6 -1 -6 -3A6 6 0 0 1 6 -3C6 -1 6 2 8 5ZM-2 5.500a2 2 0 0 0 4 0M0 -9v-2")).placed(118f, 118f),
    )
}

private val Town = "M0 110V62H22V46L36 34L50 46V110ZM54 110V72L72 58L90 72V110ZM96 110V84H126V110ZM206 110V70H232V110ZM236 110V52L250 40L264 52V110Z" +
    // 塔：一层层往上收
    "M140 110L143 90H140L146 85H183L189 90H186L189 110ZM147 85L149 69H146L152 64H177L183 69H180L182 85ZM153 64L155 50H152L158 45H171L177 50H174L176 64ZM160 45L164.500 28L169 45Z"

/** 屋脊上的两只猫，只有身子和花纹两种颜色。 */
private fun roofCats(body: Color, marks: Color): SkinArt {
    fun List<SkinShape>.shaded() = map {
        val stripe = it.fill == Coat.ORANGE.stripe || it.stroke == Coat.ORANGE.stripe
        SkinShape(it.d, it.fill?.let { if (stripe) marks else body }, it.stroke?.let { if (stripe) marks else body }, it.width, it.alpha, it.dx, it.dy, it.scale)
    }
    return SkinArt(
        Rect(0f, 0f, 120f, 96f),
        (
            catBack(Coat.ORANGE).placed(36f, 74f, .62f) + catBack(Coat.ORANGE).placed(80f, 74f, .54f) +
                catTail("M46 71C62 72 58 84 62 92", "M55 74l3 2M59 85l1 4", Coat.ORANGE, 5f) +
                catTail("M90 71C104 71 108 60 102 52", "M99 70l3 -2M105.500 61l0 -4", Coat.ORANGE, 4.6f)
        ).shaded(),
    )
}

private val CatWallpaper = SkinWallpaper(
    sky = listOf(Color(0xFFFFE9D3), Color(0xFFFCF3E7), Color(0xFFFBF4EA), Color(0xFFFCEFDD)),
    skyDark = listOf(Color(0xFF2A201B), Color(0xFF1F1915), Color(0xFF1C1713), Color(0xFF261D18)),
    pattern = SkinPattern(doodles(Color(0xFFEFC697), 0.40f), size = 150.dp, gapX = 150.dp, gapY = 150.dp),
    patternDark = SkinPattern(doodles(Apricot, 0.08f), size = 150.dp, gapX = 150.dp, gapY = 150.dp),
    layers = listOf(
        // 白天飘两朵云，夜里换成月亮和星星
        SkinLayer(
            SkinArt(Rect(0f, 0f, 120f, 50f), listOf(SkinShape(oval(24f, 34f, 14f, 8f) + oval(38f, 28f, 14f, 11f) + oval(53f, 34f, 13f, 8f) + oval(92f, 16f, 9f, 5f) + oval(101f, 12f, 9f, 7f) + oval(110f, 16f, 8f, 5f), fill = Color.White, alpha = 0.75f))),
            height = 50f, repeat = false, x = .08f, lift = 196f, night = false,
        ),
        SkinLayer(
            SkinArt(
                Rect(0f, 0f, 120f, 60f),
                listOf(
                    SkinShape("M44 8a19 19 0 1 0 17 28a16 16 0 0 1 -17 -28Z", fill = Color(0xFFF6DF9B), alpha = 0.46f),
                    SkinShape(oval(12f, 14f, 1.4f, 1.4f) + oval(78f, 10f, 1.2f, 1.2f) + oval(96f, 34f, 1.6f, 1.6f) + oval(112f, 16f, 1f, 1f) + oval(8f, 46f, 1f, 1f), fill = Color(0xFFF6EBCB), alpha = 0.44f),
                ),
            ),
            height = 60f, repeat = false, x = .08f, lift = 190f, night = true,
        ),
        SkinLayer(SkinArt(Rect(0f, 20f, 270f, 110f), listOf(SkinShape(Town, fill = Far))), height = 96f, lift = 78f),
        // 夜里窗户亮着灯
        SkinLayer(
            SkinArt(Rect(0f, 20f, 270f, 110f), listOf(SkinShape("M8 70h5v6h-5ZM33 52h5v6h-5ZM68 74h6v6h-6ZM106 90h5v5h-5ZM216 76h5v6h-5ZM247 58h5v6h-5ZM162 73h5v6h-5Z", fill = Color(0xFFF6CF7C), alpha = 0.42f))),
            height = 96f, lift = 78f, night = true,
        ),
        SkinLayer(
            SkinArt(
                Rect(0f, 0f, 48f, 90f),
                listOf(
                    SkinShape("M0 6H48V90H0Z", fill = Roof),
                    SkinShape("M0 26a12 12 0 0 0 24 0a12 12 0 0 0 24 0M-12 46a12 12 0 0 0 24 0a12 12 0 0 0 24 0a12 12 0 0 0 24 0M0 66a12 12 0 0 0 24 0a12 12 0 0 0 24 0M-12 86a12 12 0 0 0 24 0a12 12 0 0 0 24 0a12 12 0 0 0 24 0", stroke = RoofLine, width = 1.4f),
                    SkinShape("M0 4H48V12H0Z", fill = RoofLine),
                ),
            ),
            height = 90f,
        ),
        SkinLayer(roofCats(Color(0xFFEBC79C), Color(0xFFDFB07C)), height = 96f, repeat = false, x = .62f, lift = 62f, night = false),
        SkinLayer(roofCats(Color(0xFF6B513B), Color(0xFF503B2B)), height = 96f, repeat = false, x = .62f, lift = 62f, night = true),
    ),
)

/** 可能在几张图里重复出现的笔画：整只猫的几种姿势和猫头，导出时抽成公用零件。 */
internal val CatParts: Map<String, List<SkinShape>> = buildMap {
    for (coat in Coat.entries) {
        val name = coat.name.lowercase()
        for (look in Look.entries) {
            val face = look.name.lowercase()
            put("head-$face-$name", catHead(look, coat))
            put("sit-$face-$name", catSit(look, coat))
            put("lie-$face-$name", catLie(look, coat))
            put("walk-$face-$name", catWalk(look, coat, run = false))
            put("run-$face-$name", catWalk(look, coat, run = true))
        }
        put("back-$name", catBack(coat))
    }
}

internal val CatSkin: BoxSkin by lazy { BoxSkin(CatLook, pidai = "kitten", copy = CatCopy) }

private val CatLook: AppSkin by lazy { AppSkin(
    id = "cat",
    name = "小猫",
    light = SkinSeed(accent = Apricot, background = Color(0xFFFBF4EA)),
    dark = SkinSeed(accent = Apricot, background = Color(0xFF1C1713)),
    hero = SkinHero(
        sky = listOf(Color(0xFFFFDDB8), Color(0xFFFFE6CC), Color(0xFFFFEAD4)),
        skyDark = listOf(Color(0xFF2A1F1A), Color(0xFF3A2A21), Color(0xFF2E221B)),
        subject = CatHappy,
        subjectDark = CatAsleep,
        subjectWidth = 78.dp,
        subjectEnd = 60.dp,
        sink = 13.dp,
        pattern = SkinPattern(SkinArt(PawBox, paw(Color(0xFFF6C38E), alpha = 0.55f)), size = 15.dp, gapX = 58.dp, gapY = 46.dp),
        patternDark = SkinPattern(SkinArt(PawBox, paw(Apricot, alpha = 0.10f)), size = 15.dp, gapX = 58.dp, gapY = 46.dp),
    ),
    wallpaper = CatWallpaper,
    icons = CatIconPaths.mapValues { (key, art) -> skinIcon(key, art.first, art.second) },
    scenes = CatScenes,
    tiles = SkinTiles(
        light = listOf(Color(0xFFC46A1B), Color(0xFF2F8573), Color(0xFFC25565), Color(0xFF7A5A46), Color(0xFF8A5FB0)),
        dark = listOf(Color(0xFFF3A85C), Color(0xFF7CC9B6), Color(0xFFF09AA4), Color(0xFFCDB09B), Color(0xFFC3A2E3)),
    ),
    card = SkinCard(outlineWidth = 1.4.dp, chipRadius = 16.dp),
    perch = Ears,
    loader = SkinLoader(still = CatWithThread, spin = YarnBall, center = Offset(-1f, 44f), spinWidth = 27f, travel = 7f),
    empty = CatLoaf,
    error = CatTangled,
    closed = CatAtDoor,
    progressTip = CatHappy,
    switchThumb = SkinThumb(on = SkinArt(PawBox, paw(ApricotDark)), off = SkinArt(PawBox, paw(Color(0xFFBFAE9C)))),
    loadingText = "毛线球滚过来了…",
) }

private val CatCopy = SkinCopy(
    freeDay = "去晒会儿太阳吧",
    greeting = mapOf(
        "lateNight" to "猫都睡了", "dawn" to "天快亮了", "morning" to "早呀",
        "forenoon" to "上午好喵", "noon" to "开饭啦", "siesta" to "眯一会儿",
        "afternoon" to "下午好喵", "evening" to "晚上好喵", "night" to "晚安喵",
    ),
    chatter = listOf("毛线球又滚远了", "今天适合晒太阳", "窗台上有只猫", "打个盹再学也行", "小鱼干藏好了"),
)

private const val BOOK = "M12 7c-2 -1.7 -5 -2.3 -8.5 -2v13.5c3.500 -.3 6.500 .3 8.500 2 2 -1.7 5 -2.300 8.500 -2V5C17 4.700 14 5.300 12 7zM12 7v13.500"
private const val CALENDAR = "M4.500 6h15v14h-15zM4.500 10h15M8.500 3.500v4M15.500 3.500v4"

/** 小爪印，画在 24 格图标里，中心 ([x], [y])。 */
private fun smallPaw(x: Float, y: Float): String =
    oval(x, y + 1.4f, 2.1f, 1.7f) + oval(x - 2.4f, y - .7f, .8f, 1f) + oval(x - .9f, y - 1.9f, .8f, 1f) + oval(x + .9f, y - 1.9f, .8f, 1f) + oval(x + 2.4f, y - .7f, .8f, 1f)

/** 功能图标：统一 1.7 粗的圆头线条，几处换成猫的样子（家、我的、日程、公告、小岱）。 */
internal val CatIconPaths: Map<String, Pair<String, String>> = run {
    fun dot(x: Float, y: Float, r: Float = 1.1f) = oval(x, y, r, r)
    val catFaceLine = "M4.500 13L5.500 4L10 7.500h4L18.500 4l1 9a7.500 6.800 0 0 1 -15 0z"
    mapOf(
        "HOME" to ("M4 11L5.500 4L10 7.500h4L18.500 4L20 11v9H4zM10 20v-4a2 2 0 0 1 4 0v4" to ""),
        "PROFILE" to ("$catFaceLine M10.800 15.600l1.200 .9l1.200 -.9" to dot(9.2f, 12.4f, 1f) + dot(14.8f, 12.4f, 1f)),
        "PIDAI" to ("M7 18c-2.500 0 -4 -1.600 -4 -3.700c0 -1.900 1.300 -3.200 3 -3.500C6 7.500 8 5.500 10.700 5.500c1.300 0 2.400 .5 3.200 1.300c3 -.6 5 1.300 4.800 3.900c1.500 .5 2.300 1.800 2.300 3.400c0 2.300 -1.700 3.900 -4 3.900c-1.500 1 -3.300 1 -5 .3c-1.700 .7 -3.500 .6 -5 -.3zM10 11v2M14 11v2" to ""),
        // 教务
        AppRoute.Schedule.id to (CALENDAR to smallPaw(12f, 15.2f)),
        AppRoute.Lms().id to ("M2.500 9.500L12 5l9.500 4.500L12 14zM6.500 11.500v5c1.500 1.500 3.300 2.200 5.500 2.200s4 -.7 5.500 -2.200v-5M21.500 9.500v5" to ""),
        AppRoute.SchoolCourse.id to ("M4 6h9M4 11h4.500M4 16h5M20.500 20.500l-3.200 -3.200M18.500 13.500a4.500 4.500 0 1 1 -9 0a4.500 4.500 0 0 1 9 0z" to ""),
        AppRoute.Attendance.id to ("M6.500 4.500h11a2 2 0 0 1 2 2v11a2 2 0 0 1 -2 2h-11a2 2 0 0 1 -2 -2v-11a2 2 0 0 1 2 -2zM8.500 12l2.500 2.500l4.800 -5" to ""),
        AppRoute.Iclassface.id to (catFaceLine to dot(9.2f, 12.4f, 1f) + dot(14.8f, 12.4f, 1f)),
        AppRoute.JwappScore.id to ("M4 20.500h16M6.500 20v-6M12 20V7.500M17.500 20v-9" to dot(17.5f, 7.6f)),
        AppRoute.Judge.id to ("M4 5h16v11h-9l-4 3.500V16H4zM9 10.500h6" to ""),
        AppRoute.DegreeProgress.id to ("M3.500 18.500L9 12l4 3.500l7 -9" to dot(20.3f, 6.1f, 1.3f)),
        AppRoute.Transcript.id to ("M6 3.500h9l3.500 3.500v13.500H6zM15 3.500V7h3.500M9 12h6M9 16h3" to ""),
        AppRoute.Certificates.id to ("M4.500 5h15v11h-15zM8 9h8M8 12h4M14 16v4.500l2 -1.500l2 1.500V16" to ""),
        AppRoute.StudentInfo.id to ("M5.500 5h13a1.500 1.500 0 0 1 1.500 1.500v12a1.500 1.500 0 0 1 -1.500 1.500h-13A1.500 1.500 0 0 1 4 18.500v-12A1.500 1.500 0 0 1 5.500 5zM10 3.500h4M12 12.500a2.200 2.200 0 1 0 0 -4.400a2.200 2.200 0 0 0 0 4.400zM8 17c.4 -1.700 2 -2.500 4 -2.500s3.600 .8 4 2.500" to ""),
        AppRoute.TermReport.id to ("M6 4h12v16H6zM9 4v16M13 9c1 -1.500 3 0 1.500 1.700L13 12l-1.500 -1.300C10 9 12 7.500 13 9z" to ""),
        AppRoute.SsActivity.id to ("M5 20l3.500 -10l6.500 6.500zM14 5c0 2 1 3 3 3M18 12c1 -1 2 -1 3 0M10.500 4v2" to dot(18.5f, 4.5f, 1f)),
        // 学习
        AppRoute.EmptyRoom.id to ("M6 20.500V4.500l9 -1.500v17.500M3 20.500h18M15 6h3.500v14.500" to dot(12f, 12.4f, 1f)),
        AppRoute.Jiaocai.id to (BOOK to ""),
        AppRoute.Jiaocai1.id to (BOOK to ""),
        AppRoute.Library.id to ("$BOOK M15 9.500h2.500M15 12.500h2.500" to ""),
        AppRoute.Zyxf.id to ("M4 5.500h5v14H4zM9 5.500h4.500v14H9zM14.500 7l4 -1.200l3 13l-4 1.200z" to ""),
        AppRoute.Faculty.id to ("M10 11.500a3.500 3.500 0 1 0 0 -7a3.500 3.500 0 0 0 0 7zM3.500 19.500c.5 -3.200 3 -4.800 6.500 -4.800M20.500 20.500l-2 -2M19 16.300a2.900 2.900 0 1 1 -5.800 0a2.900 2.900 0 0 1 5.800 0z" to ""),
        // 生活
        AppRoute.Notification.id to ("M12 3.500c-3.400 0 -5.300 2.500 -5.300 5.700c0 5 -2.200 6.300 -2.200 7.800h15c0 -1.500 -2.200 -2.800 -2.200 -7.800c0 -3.200 -1.900 -5.700 -5.300 -5.700zM10.500 20.300h3" to ""),
        AppRoute.CampusCard.id to ("M5.200 5.800h13.600c1 0 1.700 .8 1.700 1.700v9c0 1 -.8 1.700 -1.700 1.700H5.200c-1 0 -1.700 -.8 -1.700 -1.700v-9c0 -1 .8 -1.700 1.700 -1.700zM3.500 10.200h17M15 14.500h2.500" to ""),
        AppRoute.PaymentCode.id to ("M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14v2.500M20 14v6M14 20h2.500" to dot(17.2f, 17.2f, 1f)),
        AppRoute.Coupon.id to ("M3.500 11h17c0 5 -3.500 8.500 -8.500 8.500S3.500 16 3.500 11zM9 7.500c0 -1.500 1.500 -1.500 1.500 -3M13.500 7.500c0 -1.500 1.500 -1.500 1.500 -3" to ""),
        AppRoute.SchoolCalendar.id to ("$CALENDAR M8 13.500h3M8 16.700h6.500" to ""),
        AppRoute.Venue.id to ("M12 20a8 8 0 1 0 0 -16a8 8 0 0 0 0 16zM6.300 6.500c3.500 3 3.500 8 0 11M17.700 6.500c-3.500 3 -3.500 8 0 11" to ""),
        AppRoute.Fitness.id to ("M8 9.500l4 -2.500l3.500 3h3M12 7l-1.500 6l4 2.500V20.500M10.500 13L7 16.500H4" to dot(14.2f, 4.4f, 1.6f)),
        AppRoute.YellowPage.id to ("M5 4.500h3.500l1.500 4l-2 1.500c1 2.500 2.800 4.300 5.500 5.500l1.500 -2l4 1.500V19c0 1 -.8 1.600 -1.700 1.500C10.500 20 4 13.500 3.500 6.200C3.400 5.300 4 4.500 5 4.500z" to ""),
        AppRoute.CampusBus.id to ("M6.500 4.500h11a2 2 0 0 1 2 2V17h-15V6.500a2 2 0 0 1 2 -2zM4.500 11.500h15M6.500 17v2.500M17.500 17v2.500" to dot(8f, 14.3f, 1f) + dot(16f, 14.3f, 1f)),
        // 工具
        AppRoute.Agent.id to ("M7 18c-2.500 0 -4 -1.600 -4 -3.700c0 -1.900 1.300 -3.200 3 -3.500C6 7.500 8 5.500 10.700 5.500c1.300 0 2.400 .5 3.200 1.300c3 -.6 5 1.300 4.800 3.900c1.500 .5 2.300 1.800 2.300 3.400c0 2.300 -1.700 3.900 -4 3.900c-1.500 1 -3.300 1 -5 .3c-1.700 .7 -3.500 .6 -5 -.3zM10 11v2M14 11v2" to ""),
        AppRoute.WebVpnConverter.id to ("M6 11h12v9H6zM8.500 11V8a3.500 3.500 0 0 1 7 0v3M12 14.500v2" to ""),
        AppRoute.SchoolLinks.id to ("M10 14a3.800 3.800 0 0 0 5.400 0l3.200 -3.200a3.800 3.800 0 0 0 -5.400 -5.400L12 6.600M14 10a3.800 3.800 0 0 0 -5.400 0l-3.200 3.200a3.800 3.800 0 0 0 5.400 5.400l1.200 -1.200" to ""),
        AppRoute.OfficialServices().id to ("M3.500 9.500L12 4l8.500 5.500zM5.500 12.500v5M10 12.500v5M14 12.500v5M18.500 12.500v5M3.500 20.500h17" to ""),
        "xjtu_links" to ("M12 20.500a8.500 8.500 0 1 0 0 -17a8.500 8.500 0 0 0 0 17zM15.500 8.500l-2 5l-5 2l2 -5z" to ""),
        AppRoute.Community.id to ("M3.500 5h12v8.500H9l-3 2.500v-2.500H3.500zM18 9h2.500v8.500H18V20l-3 -2.500h-4.500" to ""),
        AppRoute.Settings.id to ("M12 15a3 3 0 1 0 0 -6a3 3 0 0 0 0 6zM12 3.500v2.500M12 18v2.500M3.500 12H6M18 12h2.500M6 6l1.800 1.800M16.200 16.200L18 18M18 6l-1.800 1.800M7.800 16.200L6 18" to ""),
        // 娱乐
        AppRoute.Games.id to ("M8 7.500h8a5 5 0 0 1 5 5c0 5 -3.500 6 -5 3h-8c-1.500 3 -5 2 -5 -3a5 5 0 0 1 5 -5zM8.500 10.500v3M7 12h3" to dot(15.3f, 11f, .9f) + dot(17f, 13f, .9f)),
        AppRoute.Match.id to ("M12 19.500C5 15 3.500 11.500 3.500 9a4.300 4.300 0 0 1 8.500 -1.200A4.300 4.300 0 0 1 20.500 9c0 2.500 -1.500 6 -8.500 10.500z" to ""),
    )
}
