package com.xjtu.toolbox.ui.skin

import io.github.dzhz.ui.skin.SkinShape
import io.github.dzhz.ui.skin.placed
import androidx.compose.ui.graphics.Color

// 「小猫」主题里所有的猫都从这里来：头、几种坐卧走的姿势、爪子。和小岱的橘猫（tools/pidai-rive/make_cat.py）是同一只。
// 脸型、毛色、虎斑改自 MeltyCat（viztopia，MIT，见 THIRD_PARTY_NOTICES.md）。

/** 一种毛色：毛、花纹、描边、浅色的爪尖和肚皮、眼睛。 */
internal enum class Coat(val fur: Color, val stripe: Color, val edge: Color, val sock: Color, val iris: Color) {
    ORANGE(Color(0xFFEC973F), Color(0xFFB35221), Color(0xFFB46A30), Color(0xFFFFD9A0), Color(0xFFBCD972)),
    GRAY(Color(0xFF8C93A3), Color(0xFF5F6678), Color(0xFF5B6172), Color(0xFFDDE0E8), Color(0xFFF2CC56)),
    WHITE(Color(0xFFF7EFE4), Color(0xFFD8C2A8), Color(0xFFBBA088), Color(0xFFFFFBF4), Color(0xFF7DB0D2)),
}

internal enum class Look { HAPPY, OPEN, ASLEEP, SAD }

internal val EarPink = Color(0xFFE8927A)
private val NoseRed = Color(0xFFC4604A)
private val Ink = Color(0xFF3F2A1E)
private val Whisker = Color(0xFFFFE7BE)

private fun fill(d: String, color: Color, edge: Color? = null, width: Float = 1.3f) =
    SkinShape(d, fill = color, stroke = edge, width = if (edge != null) width else 0f)

private fun line(d: String, color: Color, width: Float) = SkinShape(d, stroke = color, width = width)

private fun oval(cx: Float, cy: Float, rx: Float, ry: Float = rx): String =
    "M${cx - rx} ${cy}a$rx $ry 0 1 0 ${rx * 2} 0a$rx $ry 0 1 0 ${-rx * 2} 0Z"

/** 猫头，中心在原点，宽约 84，耳朵尖在 -48。 */
internal fun catHead(look: Look = Look.HAPPY, coat: Coat = Coat.ORANGE): List<SkinShape> = buildList {
    add(
        fill(
            "M0 -23.5C4 -23.8 8 -23.4 13 -22C20 -21 28 -17 31 -12C34 -7 36 -2 36 5C36 14 31.5 21 24 24C15 27.6 8 28 0 28" +
                "C-8 28 -15 27.6 -24 24C-31.5 21 -36 14 -36 5C-36 -2 -34 -7 -31 -12C-28 -17 -20 -21 -13 -22C-8 -23.4 -4 -23.8 0 -23.5Z",
            coat.fur, coat.edge,
        ),
    )
    // 额头四道、脸颊各两道
    add(
        fill(
            "M1.2 -23.2C2.2 -20 3.8 -15.5 3.4 -11C5.4 -14.5 6.7 -19 7.2 -23ZM-1.2 -23.2C-2.2 -20 -3.8 -15.5 -3.4 -11C-5.4 -14.5 -6.7 -19 -7.2 -23Z" +
                "M9 -22.6C10.2 -20 10.3 -16.5 9.4 -12.5C12.5 -15 14.6 -18.5 16.2 -21.2ZM-9 -22.6C-10.2 -20 -10.3 -16.5 -9.4 -12.5C-12.5 -15 -14.6 -18.5 -16.2 -21.2Z" +
                "M35.4 0C32 -3.5 29 -3.5 25.5 -2C29 -1.5 32 0.5 35.7 2.8ZM-35.4 0C-32 -3.5 -29 -3.5 -25.5 -2C-29 -1.5 -32 0.5 -35.7 2.8Z" +
                "M35.8 7.5C32 5.2 29 5.4 25 7.4C28.5 7.8 32 9.6 34.9 12.4ZM-35.8 7.5C-32 5.2 -29 5.4 -25 7.4C-28.5 7.8 -32 9.6 -34.9 12.4Z",
            coat.stripe,
        ),
    )
    // 耳朵盖住额头那段描边，根部和头连成一片
    add(
        fill(
            "M9 -21C11 -27 13.5 -33 17 -38.5C19 -42 22.5 -42 24 -39C26.5 -33 28 -26 28.8 -17.5Q20 -14 9 -21Z" +
                "M-9 -21C-11 -27 -13.5 -33 -17 -38.5C-19 -42 -22.5 -42 -24 -39C-26.5 -33 -28 -26 -28.8 -17.5Q-20 -14 -9 -21Z",
            coat.fur,
        ),
    )
    add(
        line(
            "M9 -21C11 -27 13.5 -33 17 -38.5C19 -42 22.5 -42 24 -39C26.5 -33 28 -26 28.8 -17.5" +
                "M-9 -21C-11 -27 -13.5 -33 -17 -38.5C-19 -42 -22.5 -42 -24 -39C-26.5 -33 -28 -26 -28.8 -17.5",
            coat.edge, 1.3f,
        ),
    )
    add(
        fill(
            "M21.5 -36C19 -35 16 -29 14 -23.5C18 -23 22 -20.5 25 -17.5C25.5 -24 24 -31 21.5 -36Z" +
                "M-21.5 -36C-19 -35 -16 -29 -14 -23.5C-18 -23 -22 -20.5 -25 -17.5C-25.5 -24 -24 -31 -21.5 -36Z",
            EarPink,
        ),
    )
    add(fill("M0 7C5 7 13 10 13 16.5C13 22 6 24 0 24C-6 24 -13 22 -13 16.5C-13 10 -5 7 0 7Z", coat.sock))
    val hair = if (coat == Coat.ORANGE) Whisker else coat.sock
    add(line("M19 10.5Q24 8 31 7.3M19 14Q24 13 31 13M19 17.5Q24 18 31 18.7M-19 10.5Q-24 8 -31 7.3M-19 14Q-24 13 -31 13M-19 17.5Q-24 18 -31 18.7", hair, 0.9f))
    when (look) {
        Look.HAPPY -> add(line("M-20 1Q-14.500 -8 -9 1M9 1Q14.500 -8 20 1", Ink, 2.9f))
        Look.ASLEEP -> add(line("M-20 -2Q-14.500 5 -9 -2M9 -2Q14.500 5 20 -2", Ink, 2.7f))
        Look.OPEN, Look.SAD -> {
            val pupil = if (look == Look.SAD) 6.4f else 4.7f
            add(fill(oval(-14f, -1f, 9.2f, 9f) + oval(14f, -1f, 9.2f, 9f), coat.iris, coat.edge, 0.9f))
            add(fill(oval(-14f, -1f, pupil, 7f) + oval(14f, -1f, pupil, 7f), Ink))
            add(fill(oval(-16f, -4.4f, 2f) + oval(12f, -4.4f, 2f), Color.White))
            if (look == Look.SAD) add(line("M-24 -12l11 -4M24 -12l-11 -4", Ink, 2.2f))
        }
    }
    add(line(if (look == Look.SAD) "M-5 18Q0 12.500 5 18" else "M0 11.700Q-3.500 17 -7 13.500M0 11.700Q3.500 17 7 13.500", Ink, 1.7f))
    add(fill("M-3.700 7.500Q0 6.300 3.700 7.500Q3 11 0 12.300Q-3 11 -3.700 7.500Z", NoseRed))
}.placed(0f, 0f, 1.167f)

/** 尾巴：[d] 是走向，[rings] 是同一条线上的几段环纹。 */
internal fun catTail(d: String, rings: String, coat: Coat, width: Float = 7f): List<SkinShape> =
    listOf(line(d, coat.edge, width + 2f), line(d, coat.fur, width), line(rings, coat.stripe, width))

/** 脚掌，奶油色，两道趾缝。 */
internal fun catFoot(x: Float, y: Float, rx: Float, ry: Float, coat: Coat): List<SkinShape> = listOf(
    fill(oval(x, y, rx, ry), coat.sock, coat.edge, 1.1f),
    line("M${x - rx * .28f} ${y + ry * .1f}v${ry * .6f}M${x + rx * .28f} ${y + ry * .1f}v${ry * .6f}", coat.edge, 1f),
)

/** 正面坐着；脚下正中是原点，约 100 高。 */
internal fun catSit(look: Look, coat: Coat): List<SkinShape> = buildList {
    addAll(catTail("M22 -5C42 -2 45 -22 35 -29", "M33 -5.500l4 -2M40 -14l1 -4M39 -24l-3 -4", coat))
    add(fill("M-26 0C-33 -26 -21 -46 0 -46S33 -26 26 0Z", coat.fur, coat.edge, 1.5f))
    add(fill("M-12 0C-15 -16 -10 -30 0 -30S15 -16 12 0Z", coat.sock))
    add(fill("M-28.500 -20C-24 -21 -20 -19 -16.500 -15.500C-21 -16 -25 -15.500 -28.800 -14ZM28.500 -20C24 -21 20 -19 16.500 -15.500C21 -16 25 -15.500 28.800 -14ZM-27.800 -10C-24 -11 -20 -9.500 -17 -6.500C-21 -7 -24 -6.500 -27 -5ZM27.800 -10C24 -11 20 -9.500 17 -6.500C21 -7 24 -6.500 27 -5Z", coat.stripe))
    addAll(catFoot(-13f, -4f, 9f, 5f, coat))
    addAll(catFoot(13f, -4f, 9f, 5f, coat))
    addAll(catHead(look, coat).placed(0f, -62f, .74f))
}

/** 背影坐着；尾巴各画各的。 */
internal fun catBack(coat: Coat): List<SkinShape> = listOf(
    fill("M-27 0C-33 -28 -20 -46 0 -46S33 -28 27 0Z", coat.fur, coat.edge, 1.8f),
    fill("M-25 -70C-25 -80 -24 -90 -21 -95C-19 -99 -16 -98 -14 -95C-11 -90 -8 -84 -6 -78ZM25 -70C25 -80 24 -90 21 -95C19 -99 16 -98 14 -95C11 -90 8 -84 6 -78Z", coat.fur, coat.edge, 1.8f),
    fill(oval(0f, -61f, 31f, 23f), coat.fur, coat.edge, 1.8f),
    fill("M-26 -70L-9 -79L9 -79L26 -70Z", coat.fur),
    fill("M-4 -83L0 -70L4 -83ZM-13 -82L-9 -71L-6.500 -83ZM13 -82L9 -71L6.500 -83ZM-31 -62L-20 -59L-30.500 -56ZM31 -62L20 -59L30.500 -56Z", coat.stripe),
    line("M-6 -33Q0 -30 6 -33M-7 -24Q0 -21 7 -24M-7 -15Q0 -12 7 -15", coat.stripe, 3.2f),
)

/** 侧着往右走；[run] 时四腿撒开。 */
internal fun catWalk(look: Look, coat: Coat, run: Boolean): List<SkinShape> = buildList {
    if (run) addAll(catTail("M-36 -38C-52 -40 -58 -54 -68 -50", "M-46 -40l-3 -2M-55 -47l-3 -2M-64 -51l-4 1", coat))
    else addAll(catTail("M-36 -36C-52 -42 -52 -62 -42 -70", "M-45 -41l-3 -3M-50 -52l0 -4M-46 -66l4 -4", coat))
    val far = if (run) "M-24 -20L-44 -8M18 -20L38 -7" else "M-22 -18V-6M22 -18V-6"
    val near = if (run) "M-28 -20L-36 -5M26 -20L46 -16" else "M-32 -20V-6M12 -18V-6"
    fun legs(d: String, fur: Color) = listOf(line(d, coat.edge, 11.5f), line(d, fur, 9.5f))
    addAll(legs(far, coat.stripe))
    add(fill("M-40 -32C-40 -46 -26 -48 0 -47S36 -46 36 -30S26 -13 0 -13S-40 -16 -40 -32Z", coat.fur, coat.edge, 1.5f))
    add(fill("M-28 -46.500L-22 -32L-20 -47ZM-16 -47.300L-9 -31L-7 -47.300ZM-3 -47.300L4 -32L6 -47Z", coat.stripe))
    add(line(near, coat.fur, 9.5f))
    val feet = if (run) listOf(-46f to -6f, -37f to -2.5f, 40f to -5.5f, 49f to -15f) else listOf(-21f to -3.5f, 23f to -3.5f, -31f to -3.5f, 13f to -3.5f)
    feet.forEach { (fx, fy) -> addAll(catFoot(fx, fy, 7f, 4.2f, coat)) }
    addAll(catHead(look, coat).placed(34f, -50f, .56f))
}

/** 趴着，头枕在左边，尾巴绕到身前。 */
internal fun catLie(look: Look, coat: Coat): List<SkinShape> = buildList {
    add(fill("M-38 0C-43 0 -43 -4 -42 -8C-40 -32 -18 -41 8 -40C36 -39 47 -22 48.500 -8C49 -3 46 0 42 0Z", coat.fur, coat.edge, 1.5f))
    add(fill("M-2 -40L4 -24L8 -40.500ZM12 -40L17 -23L22 -38.500ZM26 -37L29 -21L35 -33ZM40 -28L39 -14L46.500 -18Z", coat.stripe))
    addAll(catTail("M44 -5C34 1 24 -2 12 -4", "M36 -2.500l-4 .5M27 -3l-4 -.5M16 -3.600l-4 -.4", coat, 7.5f))
    addAll(catHead(look, coat).placed(-24f, -21f, .6f))
    addAll(catFoot(-34f, -2.5f, 7.5f, 4.4f, coat))
    addAll(catFoot(-15f, -2.5f, 7.5f, 4.4f, coat))
}

/** 从身上伸出来的一条胳膊，头上是爪子。 */
internal fun catArm(d: String, px: Float, py: Float, coat: Coat, w: Float): List<SkinShape> =
    listOf(line(d, coat.edge, w + 1.8f), line(d, coat.fur, w)) + catFoot(px, py, w * .74f, w * .62f, coat)

/** 露着半截的身子：毛色加描边。 */
internal fun catBody(d: String, coat: Coat = Coat.ORANGE): SkinShape = fill(d, coat.fur, coat.edge, 1.4f)
