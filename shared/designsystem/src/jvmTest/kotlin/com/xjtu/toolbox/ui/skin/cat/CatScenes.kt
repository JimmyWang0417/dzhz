package com.xjtu.toolbox.ui.skin

import io.github.dzhz.ui.skin.LayerEdge
import io.github.dzhz.ui.skin.SkinArt
import io.github.dzhz.ui.skin.SkinLayer
import io.github.dzhz.ui.skin.SkinScene
import io.github.dzhz.ui.skin.SkinShape
import io.github.dzhz.ui.skin.placed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.nav.AppRoute

// 「小猫」每个功能的卡片画面。画布一律 100×100，脚踩 y=100；猫头、爪子、尾巴是公用零件，
// 每张只另画一两件道具。

private val Orange = Coat.ORANGE.fur
private val OrangeDark = Coat.ORANGE.stripe
private val Pink = Color(0xFFF5A8A0)
private val Muzzle = Color(0xFFFFF6EA)
private val Line = Color(0xFF4B3529)
private val Red = Color(0xFFD9685F)
private val Rose = Color(0xFFE58A7B)
private val Paper = Color(0xFFFFFDF8)
private val PaperEdge = Color(0xFFE2CDB4)
private val Wood = Color(0xFFD9A66C)
private val WoodDark = Color(0xFFBF8547)
private val Blue = Color(0xFF7FA9BF)
private val BlueDark = Color(0xFF56809A)
private val Green = Color(0xFF7DB89E)
private val GreenDark = Color(0xFF4F8F75)
private val Gold = Color(0xFFF2C14E)

private fun oval(cx: Float, cy: Float, rx: Float, ry: Float = rx): String =
    "M${cx - rx} ${cy}a$rx $ry 0 1 0 ${rx * 2} 0a$rx $ry 0 1 0 ${-rx * 2} 0Z"

private fun rect(x: Float, y: Float, w: Float, h: Float, r: Float = 0f): String =
    if (r <= 0f) "M$x ${y}h${w}v${h}h${-w}Z"
    else "M${x + r} ${y}h${w - 2 * r}a$r $r 0 0 1 $r ${r}v${h - 2 * r}a$r $r 0 0 1 ${-r} ${r}h${-(w - 2 * r)}a$r $r 0 0 1 ${-r} ${-r}v${-(h - 2 * r)}a$r $r 0 0 1 $r ${-r}Z"

private fun fill(d: String, color: Color, alpha: Float = 1f) = SkinShape(d, fill = color, alpha = alpha)
private fun line(d: String, color: Color, width: Float, alpha: Float = 1f) = SkinShape(d, stroke = color, width = width, alpha = alpha)

/** 猫头，中心 ([x], [y])，[s]=1 时宽约 84。 */
private fun cat(x: Float, y: Float, s: Float, look: Look = Look.HAPPY, coat: Coat = Coat.ORANGE): List<SkinShape> =
    catHead(look, coat).placed(x, y, s)

/** 搭在东西边上的两只前爪。 */
private fun paws(x1: Float, x2: Float, y: Float, coat: Coat = Coat.ORANGE): List<SkinShape> =
    catFoot(x1, y, 7f, 5f, coat) + catFoot(x2, y, 7f, 5f, coat)

private fun print(x: Float, y: Float, s: Float, color: Color, alpha: Float = 1f): List<SkinShape> = listOf(
    fill(oval(0f, 4f, 6.2f, 5f) + oval(-7f, -2.5f, 2.3f, 3f) + oval(-2.7f, -6f, 2.3f, 3f) + oval(2.7f, -6f, 2.3f, 3f) + oval(7f, -2.5f, 2.3f, 3f), color, alpha),
).placed(x, y, s)

private val Sheet = Rect(0f, 0f, 100f, 100f)
private fun art(vararg parts: List<SkinShape>) = SkinArt(Sheet, parts.toList().flatten())
private operator fun SkinShape.unaryPlus() = listOf(this)

// 底色与地面的几组搭配，同一类功能里换着用，整页不至于一个色
private class Mat(val back: Color, val ground: Color)

/** 场所层用的淡色：比底色深一点点，字压在上面照样清楚。 */
private fun box(w: Float, h: Float, vararg parts: List<SkinShape>) = SkinArt(Rect(0f, 0f, w, h), parts.toList().flatten())

private val Peach = Mat(Color(0xFFFFE8D2), Color(0xFFF2BE8C))
private val Blush = Mat(Color(0xFFFBE0DC), Color(0xFFE98F86))
private val Mint = Mat(Color(0xFFDCEFE6), Color(0xFF8CC2AF))
private val Sky = Mat(Color(0xFFD7EBEE), Color(0xFF8CC0BF))
private val Butter = Mat(Color(0xFFFFF1CC), Color(0xFFEBC77A))
private val Lilac = Mat(Color(0xFFEBE3F4), Color(0xFFBBA4D6))
private val Haze = Mat(Color(0xFFDDE6F5), Color(0xFF9FB4D8))
private val Latte = Mat(Color(0xFFF1E6DA), Color(0xFFCDB299))

internal val CatScenes: Map<String, SkinScene> by lazy {
    mapOf(
        AppRoute.Library.id to LibraryScene,
        AppRoute.CampusCard.id to CanteenScene,
        AppRoute.CampusBus.id to BusScene,
        AppRoute.Schedule.id to ScheduleScene,
        AppRoute.Lms().id to HomeworkScene,
        AppRoute.SchoolCourse.id to CourseSearchScene,
        AppRoute.Attendance.id to AttendanceScene,
        AppRoute.JwappScore.id to ScoreScene,
        AppRoute.Judge.id to JudgeScene,
        AppRoute.DegreeProgress.id to DegreeScene,
        AppRoute.Transcript.id to TranscriptScene,
        AppRoute.Certificates.id to CertificateScene,
        AppRoute.StudentInfo.id to ProfileScene,
        AppRoute.EmptyRoom.id to EmptyRoomScene,
        AppRoute.Jiaocai.id to TextbookScene,
        AppRoute.Zyxf.id to PastPapersScene,
        AppRoute.Faculty.id to FacultyScene,
        AppRoute.Notification.id to NoticeScene,
        AppRoute.PaymentCode.id to PayScene,
        AppRoute.Coupon.id to CouponScene,
        AppRoute.SchoolCalendar.id to CalendarScene,
        AppRoute.Venue.id to VenueScene,
        AppRoute.Fitness.id to SportsScene,
        AppRoute.YellowPage.id to PhoneScene,
        AppRoute.Agent.id to PidaiScene,
        AppRoute.WebVpnConverter.id to VpnScene,
        "xjtu_links" to WebsitesScene,
        AppRoute.OfficialServices().id to HallScene,
        AppRoute.SchoolLinks.id to LinksScene,
        AppRoute.Community.id to CommunityScene,
        AppRoute.Games.id to GamesScene,
        AppRoute.Match.id to MatchScene,
        AppRoute.SsActivity.id to ActivityScene,
        AppRoute.TermReport.id to JournalScene,
    )
}

// ── 场景 ──
// 主体仍画在 100×100 里、脚踩 y=100；场所是另外几层，由 App 横着接、往上摞。

/** 图书馆：一层层书架，猫坐在台灯下看书。 */
private val LibraryScene: SkinScene = run {
    val shelf = Color(0xFFC3E0D3)
    val spines = listOf(4f to 22f, 12f to 17f, 19f to 24f, 29f to 20f, 36f to 25f, 52f to 21f, 60f to 24f, 68f to 18f, 84f to 23f, 92f to 19f)
    SkinScene(
        back = Mint.back, ground = Color(0xFFC98F55),
        layers = listOf(
            SkinLayer(
                box(
                    104f, 34f,
                    +fill(spines.joinToString("") { (x, h) -> rect(x, 30f - h, 6.4f, h, 1f) }, shelf),
                    +fill("M43 30L47 9L52 10L49 30Z", shelf), +fill(rect(0f, 30f, 104f, 2.6f), Color(0xFFB2D6C6)),
                ),
                height = 27f, stack = true, lift = 4f,
            ),
            SkinLayer(box(60f, 10f, +line("M6 5h20M36 7h16", Color(0xFFB57B43), 1.4f)), height = 10f, at = LayerEdge.GROUND),
            // 桌上一摞书和一杯热茶
            SkinLayer(
                box(
                    70f, 62f,
                    +fill(rect(2f, 48f, 62f, 14f, 3f), Rose), +fill(rect(8f, 35f, 56f, 13f, 3f), Blue), +fill(rect(4f, 24f, 50f, 11f, 3f), Gold),
                    +fill(rect(54f, 50.5f, 10f, 9f, 1f) + rect(54f, 37f, 10f, 9f, 1f) + rect(45f, 26f, 9f, 7f, 1f), Paper), +line("M9 52v6M14 39v5M10 27.500v4", Color.White, 1.8f, .7f),
                    +line("M40 12q7 0 6 5t-7 4", Paper, 2.6f), +fill("M20 9H41L39 22Q38 24 36 24H25Q23 24 22 22Z", Paper), print(30.5f, 16.5f, .5f, Rose), +line("M27 5q-2 -2 0 -5M34 5q2 -2 0 -5", Color.White, 1.8f, .8f),
                ),
                height = 46f, at = LayerEdge.BESIDE, repeat = false, x = .09f, minSide = 130f,
            ),
        ),
        figure = art(
            // 台灯与光
            +fill("M6 34L30 34L46 92H-8Z", Color(0xFFFFE9A8), .5f), +line("M18 98V52Q18 36 22 34", Line, 3f), +fill("M6 36Q8 20 20 20T34 36Z", Gold), +fill(rect(9f, 95f, 18f, 5f, 2f), Line),
            // 身子
            catTail("M88 97C102 98 100 82 95 80", "M94.500 95.500l2.500 -2M98.500 90l0 -4", Coat.ORANGE, 6f),
            +catBody("M36 100C31 74 44 52 63 52S95 74 90 100Z"), +fill("M35.600 80C41 78 45 79 48 83C43 83 39 84 35 86ZM90.400 80C85 78 81 79 78 83C83 83 87 84 91 86Z", OrangeDark),
            cat(63f, 42f, .6f, Look.OPEN),
            // 摊开的书
            +fill("M63 84C54 77 42 76 32 79V98C42 95 54 96 63 100C72 96 84 95 94 98V79C84 76 72 77 63 84Z", Paper), +fill("M63 84C72 77 84 76 94 79V98C84 95 72 96 63 100Z", Color(0xFFF6ECDD)),
            +line("M63 84V100M39 84q9 -1 18 4M39 90q9 -1 18 4M87 84q-9 -1 -18 4M87 90q-9 -1 -18 4", PaperEdge, 1.6f), paws(36f, 90f, 82f),
        ),
    )
}

/** 食堂餐桌：格子桌布，猫捧着碗等饭；余额不多时碗里只剩水。 */
private val CanteenScene: SkinScene = run {
    fun seated(look: Look, full: Boolean) = art(
        +catBody("M20 100C16 74 30 58 50 58S84 74 80 100Z"), +fill("M20 80C26 78 30 79 33 83C28 83 24 84 19.500 86ZM80 80C74 78 70 79 67 83C72 83 76 84 80.500 86Z", OrangeDark),
        cat(50f, 40f, .78f, look),
        // 围兜
        +fill("M36 62Q50 72 64 62L60 78Q50 86 40 78Z", Paper), print(50f, 71f, .42f, Red),
        bowl(full), paws(17f, 83f, 84f),
    )
    SkinScene(
        back = Peach.back, ground = Color(0xFFE98F86),
        layers = listOf(
            // 墙上一排小吊灯
            SkinLayer(box(70f, 30f, +line("M35 0V12", Color(0xFFE8BE97), 1.6f), +fill("M26 21Q27 12 35 12T44 21Z", Color(0xFFF3CBA2)), +fill(oval(35f, 22.5f, 3f, 2.4f), Color(0xFFFFF7DC))), height = 26f, at = LayerEdge.TOP, x = .42f, minSide = 130f),
            // 墙裙：一圈木条
            SkinLayer(box(16f, 40f, +fill(rect(0f, 0f, 16f, 40f), Color(0xFFFBDCBE)), +fill(rect(0f, 0f, 16f, 3f), Color(0xFFF3CBA2)), +line("M8 8V40", Color(0xFFF3CBA2), 1.2f)), height = 34f),
            SkinLayer(box(20f, 20f, +fill(rect(0f, 0f, 10f, 10f) + rect(10f, 10f, 10f, 10f), Color(0xFFF3ACA4))), height = 22f, at = LayerEdge.GROUND),
            // 筷子筒和酱油瓶
            SkinLayer(
                box(
                    62f, 64f,
                    +line("M12 26L8 4M19 26L20 1M26 26L31 5", WoodDark, 2.8f), +fill("M4 24H34L31 62Q31 64 28 64H10Q7 64 7 62Z", Blue), +fill("M4 24H34L33.500 30H4.500Z", BlueDark), print(19f, 46f, .8f, Muzzle),
                    +fill("M44 34V26H52V34Q58 38 58 46V61Q58 64 55 64H41Q38 64 38 61V46Q38 38 44 34Z", Color(0xFF7A4A34)), +fill(rect(43f, 20f, 10f, 7f, 2f), Red), +fill(rect(38f, 46f, 20f, 11f), Paper), +line("M43 51.500h10", Red, 2.2f),
                ),
                height = 50f, at = LayerEdge.BESIDE, repeat = false, x = .1f, minSide = 130f,
            ),
        ),
        figure = seated(Look.HAPPY, full = true),
        alert = seated(Look.SAD, full = false),
    )
}

/** 山坡公路：纸箱车载着两只猫。 */
private val BusScene: SkinScene = SkinScene(
    back = Sky.back, ground = Color(0xFF6F9F92),
    layers = listOf(
        SkinLayer(box(80f, 26f, +fill(oval(22f, 16f, 11f, 6f) + oval(32f, 12f, 11f, 8f) + oval(43f, 16f, 10f, 6f), Color(0xFFF2FAFB))), height = 24f, at = LayerEdge.TOP, repeat = false, x = .62f, lift = 12f, minSide = 130f, night = false),
        SkinLayer(box(90f, 40f, +fill("M66 4a13 13 0 1 0 12 19a11 11 0 0 1 -12 -19Z", Color(0xFFF6DF9B)), +fill(oval(12f, 14f, 1.4f) + oval(34f, 7f, 1f) + oval(44f, 24f, 1.4f) + oval(86f, 36f, 1f) + oval(24f, 32f, 1f), Color(0xFFF6EBCB))), height = 36f, at = LayerEdge.TOP, repeat = false, x = .46f, lift = 6f, minSide = 130f, night = true),
        SkinLayer(box(150f, 40f, +fill("M0 22C20 8 40 8 62 20S118 38 150 22V40H0Z", Color(0xFFBFDFD6))), height = 36f),
        SkinLayer(box(110f, 26f, +fill("M0 14C20 4 44 6 62 14S94 22 110 14V26H0Z", Color(0xFFA3CDBF)), +fill("M20 10l4 -9l4 9ZM30 10l3.500 -8l3.500 8Z", Color(0xFF86B9A8))), height = 22f),
        SkinLayer(box(26f, 4f, +fill(rect(4f, 1f, 14f, 2.2f, 1f), Color(0xFFE9F3EF))), height = 4f, at = LayerEdge.GROUND, lift = 1f),
        // 站牌
        SkinLayer(
            box(34f, 90f, +line("M17 88V30", Color(0xFF9A8573), 3.4f), +fill(rect(9f, 85f, 16f, 5f, 2f), Color(0xFF9A8573)), +fill(oval(17f, 16f, 15f), Rose), +fill(oval(17f, 16f, 11.5f), Paper), print(17f, 17f, .95f, Rose), +fill(rect(5f, 38f, 24f, 22f, 3f), Paper), +line("M10 44.500h14M10 49h14M10 53.500h9", Blue, 1.8f)),
            height = 82f, at = LayerEdge.BESIDE, repeat = false, x = .12f, minSide = 130f,
        ),
    ),
    figure = art(
        // 尾气
        +fill(oval(4f, 86f, 4f) + oval(-4f, 82f, 3f), Color.White, .75f),
        cat(34f, 46f, .42f), cat(66f, 47f, .42f, Look.OPEN, Coat.GRAY),
        +fill("M8 58H94L90 90H13Z", Wood), +fill("M8 58H94L93 65H9Z", WoodDark), +fill("M46 58h13l-1.200 32h-10.600Z", Color(0xFFEBCB9C)),
        +fill("M90 66l6 1v8l-7 -1Z", Gold), +line("M20 74h16M20 80h11", WoodDark, 2f), print(75f, 78f, .7f, WoodDark, .85f), paws(24f, 44f, 58f), paws(58f, 76f, 58f, Coat.GRAY),
        +fill(oval(29f, 90f, 10f) + oval(73f, 90f, 10f), Line), +fill(oval(29f, 90f, 4.6f) + oval(73f, 90f, 4.6f), Muzzle), +line("M29 86v8M25 90h8M73 86v8M69 90h8", Line, 1.4f),
    ),
)

/** 窗边的墙：猫扒着挂历荡来荡去。 */
private val ScheduleScene: SkinScene = SkinScene(
    back = Butter.back, ground = Butter.ground,
    layers = listOf(
        SkinLayer(box(64f, 14f, +line("M0 2Q32 16 64 2", Color(0xFFE9CF93), 1.4f), +fill("M10 6l8 2l-5 7ZM40 9l8 -2l-3 8Z", Color(0xFFF5C7A6)), +fill("M25 9l9 1l-5 7Z", Color(0xFFBFDCCB))), height = 18f, at = LayerEdge.TOP, x = .4f, minSide = 130f),
        SkinLayer(box(40f, 40f, +line("M8 0V40M28 0V40", Color(0xFFF8E6B4), 3f)), height = 34f, stack = true),
        // 一盆猫草
        SkinLayer(
            box(
                50f, 64f,
                +line("M25 44C24 30 20 22 10 16M25 44C25 26 25 16 27 6M25 44C27 32 33 24 42 20M25 44C22 36 14 32 6 32M25 44C30 36 38 34 45 35", Green, 4.4f), +line("M25 44C25 34 20 24 16 9M25 44C27 30 32 20 36 11", GreenDark, 3.6f),
                +fill("M10 42H40L37 61Q36 64 33 64H17Q14 64 13 61Z", Rose), +fill(rect(7f, 38f, 36f, 8f, 3f), Color(0xFFD0705F)), print(25f, 55f, .7f, Muzzle),
            ),
            height = 56f, at = LayerEdge.BESIDE, repeat = false, x = .11f, minSide = 130f,
        ),
    ),
    figure = art(
        catTail("M84 50C98 56 98 74 86 76", "M90 54.200l2.200 2.600M94.800 63v4M92 73.200l-3 2", Coat.ORANGE, 6f),
        +fill(rect(18f, 36f, 64f, 64f, 7f), Color(0xFFE2C48B), .55f), +fill(rect(16f, 33f, 64f, 64f, 7f), Paper), +fill("M23 33h50a7 7 0 0 1 7 7v9H16v-9a7 7 0 0 1 7 -7Z", Rose),
        +line("M22 29v8M74 29v8", Line, 3f),
        +fill((0..2).joinToString("") { row -> (0..4).joinToString("") { col -> rect(22f + col * 11f, 56f + row * 12f, 8f, 8f, 2f) } }, Color(0xFFF3E7D6)),
        +fill(rect(44f, 68f, 8f, 8f, 2f), Rose), print(48f, 72.5f, .38f, Color.White),
        cat(48f, 20f, .5f), paws(30f, 66f, 34f),
    ),
)

/** 猫饭碗：有钱时两条鱼，没钱时只剩一层水。 */
private fun bowl(full: Boolean): List<SkinShape> = buildList {
    if (full) {
        add(fill("M26 84C34 74 52 74 60 83L68 76V90L60 87C52 92 34 94 26 84Z", BlueDark))
        add(fill("M38 83C46 72 62 72 70 81L80 75V89L70 85C62 90 46 92 38 83Z", Blue))
        add(fill(oval(46f, 80f, 1.8f), Line))
        add(line("M54 78q3 3 0 6", BlueDark, 1.4f))
    } else add(fill(oval(50f, 85f, 25f, 3.4f), Color(0xFFB9D9E0)))
    add(fill("M22 85H78L73 98C72 100 71 100 69 100H31C29 100 28 100 27 98Z", Muzzle))
    add(fill("M22 85H78L77 88.500H23Z", Color(0xFFEFDCC4)))
    addAll(print(50f, 94f, .62f, Pink))
}

// ── 猫的几种姿势 ──
// 都以脚下正中为原点，[s]=1 时约 100 高。

private fun sit(x: Float, foot: Float, s: Float, look: Look = Look.HAPPY, coat: Coat = Coat.ORANGE) = catSit(look, coat).placed(x, foot, s)
private fun back(x: Float, foot: Float, s: Float, coat: Coat) = catBack(coat).placed(x, foot, s)
private fun walk(x: Float, foot: Float, s: Float, look: Look = Look.HAPPY, coat: Coat = Coat.ORANGE, run: Boolean = false) = catWalk(look, coat, run).placed(x, foot, s)
private fun lie(x: Float, foot: Float, s: Float, look: Look = Look.ASLEEP, coat: Coat = Coat.ORANGE) = catLie(look, coat).placed(x, foot, s)
private fun arm(d: String, px: Float, py: Float, coat: Coat = Coat.ORANGE, w: Float = 8f) = catArm(d, px, py, coat, w)

// ── 场所 ──

private fun scene(mat: Mat, vararg layers: Any, figure: SkinArt, alert: SkinArt? = null, ground: Color = mat.ground, bleed: Boolean = false) =
    SkinScene(mat.back, ground, figure, alert, bleed, layers.flatMap { if (it is SkinLayer) listOf(it) else (it as List<*>).filterIsInstance<SkinLayer>() })

/** 站在主体旁边的摆件，只有大卡画。 */
private fun prop(height: Float, art: SkinArt, x: Float = .1f) = SkinLayer(art, height, LayerEdge.BESIDE, repeat = false, x = x, minSide = 130f)

/** 墙裙。 */
private fun panels(face: Color, edge: Color, height: Float = 34f) =
    SkinLayer(box(16f, 40f, +fill(rect(0f, 0f, 16f, 40f), face), +fill(rect(0f, 0f, 16f, 3f), edge), +line("M8 8V40", edge, 1.2f)), height)

/** 整面墙的花纹，接着铺、往上摞。 */
private fun wall(height: Float, art: SkinArt) = SkinLayer(art, height, stack = true)

private fun floor(height: Float, art: SkinArt) = SkinLayer(art, height, LayerEdge.GROUND)

/** 右上角挂一样东西。 */
private fun hang(height: Float, art: SkinArt, x: Float = .58f, lift: Float = 0f) = SkinLayer(art, height, LayerEdge.TOP, repeat = false, x = x, lift = lift, minSide = 130f)

private fun hills(far: Color, near: Color) = listOf(
    SkinLayer(box(150f, 40f, +fill("M0 22C20 8 40 8 62 20S118 38 150 22V40H0Z", far)), 36f),
    SkinLayer(box(110f, 26f, +fill("M0 14C20 4 44 6 62 14S94 22 110 14V26H0Z", near)), 22f),
)

/** 一排圆树。 */
private fun trees(leaf: Color, trunk: Color, height: Float = 44f) = SkinLayer(
    box(74f, 50f, +line("M18 50V28M52 50V32", trunk, 3f), +fill(oval(18f, 19f, 14f, 16f) + oval(52f, 26f, 12f, 13f), leaf), +fill(oval(0f, 47f, 16f, 8f) + oval(36f, 48f, 14f, 7f) + oval(74f, 47f, 16f, 8f), leaf)), height,
)

/** 白天一朵云，夜里换成月亮和星星。 */
private fun sky(cloud: Color, x: Float = .62f) = listOf(
    SkinLayer(box(80f, 26f, +fill(oval(22f, 16f, 11f, 6f) + oval(32f, 12f, 11f, 8f) + oval(43f, 16f, 10f, 6f), cloud)), 24f, LayerEdge.TOP, repeat = false, x = x, lift = 12f, minSide = 130f, night = false),
    SkinLayer(box(90f, 40f, +fill("M66 4a13 13 0 1 0 12 19a11 11 0 0 1 -12 -19Z", Color(0xFFF6DF9B)), +fill(oval(12f, 14f, 1.4f) + oval(34f, 7f, 1f) + oval(44f, 24f, 1.4f) + oval(86f, 36f, 1f) + oval(24f, 32f, 1f), Color(0xFFF6EBCB))), 36f, LayerEdge.TOP, repeat = false, x = x - .16f, lift = 6f, minSide = 130f, night = true),
)

/** 一扇窗。 */
private fun window(frame: Color, glass: Color, x: Float = .66f) = hang(
    45f, box(66f, 54f, +fill(rect(0f, 0f, 60f, 48f, 5f), frame), +fill(rect(4f, 4f, 24.5f, 40f, 2f) + rect(31.5f, 4f, 24.5f, 40f, 2f), glass), +fill(rect(-3f, 47f, 66f, 5f, 2f), frame), +line("M9 24l9 -12M13 28l6 -8M37 24l9 -12", Color.White, 2f, .7f)), x, 14f,
)

private val Planks = floor(10f, box(60f, 10f, +line("M6 5h20M36 7h16", Color(0xFF8A5A2E), 1.3f, .35f)))

// ── 教务 ──

/** 思源：戴学士帽的猫在电脑前写作业。 */
private val HomeworkScene = scene(
    Sky, panels(Color(0xFFC9E2E6), Color(0xFFB3D3D8), 40f), window(Color(0xFFFDFBF4), Color(0xFFBFDDE8)), Planks,
    prop(
        54f, box(
            52f, 58f,
            +line("M18 8V5Q18 1 26 1T34 5V8", BlueDark, 3.4f), +fill("M8 22Q8 7 26 7T44 22V54Q44 58 40 58H12Q8 58 8 54Z", Blue), +fill("M8 24H44V31Q26 39 8 31Z", BlueDark),
            +fill(rect(13f, 38f, 26f, 15f, 4f), Color(0xFF9DC1D2)), print(26f, 46f, .7f, Muzzle), +fill(rect(3f, 36f, 6f, 16f, 3f) + rect(43f, 36f, 6f, 16f, 3f), BlueDark),
        ),
    ),
    ground = Color(0xFFCFA06B),
    figure = art(
        sit(50f, 100f, .84f, Look.OPEN), +fill("M50 5L84 17L50 30L16 17Z", Line), +fill("M33 22v8c8 6 26 6 34 0v-8L50 29Z", Color(0xFF6A4D3C)), +line("M80 18v14", Gold, 2.2f), +fill(oval(80f, 34f, 3f), Gold),
        +fill(rect(23f, 68f, 54f, 30f, 4f), Color(0xFFB9C3CC)), +fill(rect(16f, 95f, 68f, 5f, 2.5f), Color(0xFF93A0AB)), print(50f, 83f, .8f, Color.White), paws(20f, 80f, 92f),
    ),
)

/** 课程查询：举着放大镜，在贴满课表的墙前找课。 */
private val CourseSearchScene = scene(
    Lilac,
    wall(46f, box(84f, 46f, +fill(rect(4f, 5f, 24f, 17f, 2f) + rect(56f, 8f, 22f, 16f, 2f), Color(0xFFDDD0EE)), +fill(rect(32f, 12f, 20f, 26f, 2f), Color(0xFFF3E3EC)), +fill(rect(6f, 28f, 20f, 14f, 2f) + rect(58f, 29f, 21f, 13f, 2f), Color(0xFFE3EBDD)), +line("M8 11h15M8 16h10M36 19h12M36 24h12M36 29h8M10 34h11M61 14h12M61 19h8M62 35h12", Color(0xFFC9B8E0), 1.5f))),
    prop(46f, box(60f, 48f, +fill(rect(2f, 10f, 50f, 38f, 4f), Gold), +fill("M2 14Q2 6 8 6H22L27 12H2Z", Gold), +fill(rect(7f, 3f, 40f, 30f, 2f), Paper), +line("M13 11h26M13 17h20", PaperEdge, 2.4f), +fill("M2 22H56L52 45Q51 48 48 48H6Q2 48 2 44Z", Color(0xFFF7D37A)), print(28f, 36f, .8f, WoodDark, .7f))),
    figure = art(
        sit(44f, 100f, .98f, Look.OPEN), arm("M66 82Q76 78 74 66", 74f, 66f),
        +line("M73 66L69 58", WoodDark, 6f), +fill(oval(59f, 39f, 18f), Color(0xFFE2F2F6), .8f), +fill(oval(58f, 40f, 8f, 9f), Line), +fill(oval(55f, 36f, 3f), Color.White), +line(oval(59f, 39f, 18f), Gold, 4.4f), +line("M48 34q3 -7 9 -8", Color.White, 2.4f, .9f),
    ),
)

/** 考勤：背着书包踩着点往教室走，地上留一串脚印。 */
private val AttendanceScene = scene(
    Blush, panels(Color(0xFFF7D2CC), Color(0xFFEFBDB6), 30f),
    hang(40f, box(44f, 44f, +fill(oval(22f, 22f, 20f), Rose), +fill(oval(22f, 22f, 16f), Paper), +line("M22 22V12M22 22l7 4", Line, 2.6f), +fill(oval(22f, 9f, 1f) + oval(35f, 22f, 1f) + oval(22f, 35f, 1f) + oval(9f, 22f, 1f), Line)), .68f, 14f),
    floor(18f, box(40f, 18f, print(10f, 6f, .55f, Color(0xFFD67A72)), print(28f, 13f, .55f, Color(0xFFD67A72)))),
    prop(60f, box(40f, 60f, +fill(rect(2f, 0f, 36f, 40f, 4f), WoodDark), +fill(rect(5f, 3f, 30f, 34f, 2f), Paper), +line("M10 11l3 3l5 -6M10 21l3 3l5 -6M10 31l3 3l5 -6", GreenDark, 2.4f), +line("M23 12h8M23 22h8M23 32h6", PaperEdge, 2.4f), +line("M10 40L5 60M30 40l5 20", WoodDark, 3.4f)), .1f),
    figure = art(
        walk(48f, 99f, .98f, Look.OPEN), +fill("M20 46Q20 36 30 36H42Q50 36 50 46V66Q50 71 45 71H25Q20 71 20 66Z", Green), +fill("M20 49H50V55Q35 61 20 55Z", GreenDark), print(35f, 64f, .5f, Muzzle), +line("M46 40Q58 48 52 68", GreenDark, 3f),
    ),
)

/** 成绩：格子纸上的柱子一根比一根高，猫坐在最高那根上。 */
private val ScoreScene = scene(
    Peach, wall(18f, box(18f, 18f, +line("M0 9H18M9 0V18", Color(0xFFF8D9BA), 1.2f))),
    prop(58f, box(34f, 62f, +fill("M10 10L17 0L24 10V56H10Z", Gold), +fill("M10 10L17 0L24 10Z", Color(0xFFF3DDBE)), +fill("M14.500 3.500L17 0L19.500 3.500Z", Line), +fill(rect(10f, 50f, 14f, 5f), Color(0xFFB9C3CC)), +fill(rect(10f, 54f, 14f, 8f, 3f), Rose), +line("M17 12V48", Color(0xFFD9A636), 1.6f)), .14f),
    ground = Color(0xFFE8A878),
    figure = art(
        +fill(rect(4f, 78f, 26f, 22f, 4f), Gold), +fill(rect(35f, 66f, 26f, 34f, 4f), Green), +fill(rect(66f, 54f, 30f, 46f, 4f), Rose),
        +fill(rect(4f, 78f, 26f, 5f, 2.5f) + rect(35f, 66f, 26f, 5f, 2.5f) + rect(66f, 54f, 30f, 5f, 2.5f), Color.White, .4f),
        sit(80f, 55f, .5f), +line("M17 78V56", WoodDark, 2.4f), +fill("M17 55l13 5l-13 5Z", Red), +line("M8 44C24 42 38 34 50 22", Rose, 3f), +fill("M54 15l-1.500 11l-8 -7Z", Rose),
    ),
)

/** 评教：抱着一颗大星星，旁边是填好的问卷。 */
private val JudgeScene = scene(
    Butter,
    wall(54f, box(74f, 54f, +fill("M16 10l2.300 4.700l5.200 .700l-3.800 3.600l1 5.200l-4.700 -2.500l-4.700 2.500l1 -5.200l-3.800 -3.600l5.200 -.700ZM54 34l1.800 3.700l4 .600l-2.900 2.800l.700 4l-3.600 -1.900l-3.600 1.900l.700 -4l-2.900 -2.800l4 -.600Z", Color(0xFFF9E3A6)), +fill(oval(52f, 12f, 2f) + oval(24f, 42f, 2f), Color(0xFFF9E3A6)))),
    prop(62f, box(46f, 62f, +fill(rect(2f, 5f, 42f, 57f, 5f), WoodDark), +fill(rect(6f, 11f, 34f, 47f, 2f), Paper), +fill(rect(14f, 1f, 18f, 9f, 3f), Color(0xFF93A0AB)), +line("M11 21l3 3l5 -6M11 34l3 3l5 -6M11 47l3 3l5 -6", GreenDark, 2.6f), +line("M24 22h11M24 35h11M24 48h8", PaperEdge, 2.8f))),
    figure = art(
        sit(50f, 100f, .98f), +fill("M50 52L58.500 69L77 71.500L63.500 84.500L67 100L50 94L33 100L36.500 84.500L23 71.500L41.500 69Z", Gold), +line("M50 52L58.500 69L77 71.500L63.500 84.500L67 100L50 94L33 100L36.500 84.500L23 71.500L41.500 69Z", Color(0xFFD9A636), 2.4f), +fill("M50 58L55.500 72L50 88Z", Color.White, .28f), paws(27f, 73f, 78f),
    ),
)

/** 学业进度：一级级台阶往上走，尽头插着旗。 */
private val DegreeScene = scene(
    Mint, sky(Color(0xFFF6FBF8), .5f), hills(Color(0xFFC6E2D6), Color(0xFFAFD5C5)),
    ground = Color(0xFF7DB89E), bleed = true,
    figure = art(
        +fill("M0 100V86H25V70H50V54H75V38H100V100Z", Wood), +fill("M0 86H25V91H0ZM25 70H50V75H25ZM50 54H75V59H50ZM75 38H100V43H75Z", Color(0xFFEBCB9C)), +line("M25 75V86M50 59V70M75 43V54", WoodDark, 2.4f),
        walk(46f, 70f, .5f, Look.OPEN), +line("M90 38V6", WoodDark, 2.8f), +fill("M90 6L70 12.500L90 19Z", Red), print(83.5f, 12.8f, .34f, Muzzle), print(12f, 95f, .4f, WoodDark, .6f),
    ),
)

/** 成绩单：打印机正往外吐成绩单，猫趴在暖和的机器上睡着了。 */
private val TranscriptScene = scene(
    Haze, panels(Color(0xFFCFDBEF), Color(0xFFBCCBE5)), window(Color(0xFFFDFBF4), Color(0xFFC6DBF0)),
    prop(34f, box(58f, 34f, +fill(rect(2f, 26f, 52f, 8f, 1.5f), Paper), +fill(rect(5f, 18f, 50f, 8f, 1.5f), Color(0xFFF6ECDD)), +fill(rect(1f, 10f, 52f, 8f, 1.5f), Paper), +line("M2 26h52M5 18h50", PaperEdge, 1.2f), +fill("M12 8Q10 0 16 0H30Q36 0 34 8Q34 10 32 10H14Q12 10 12 8Z", Rose), +line("M18 5h10", Color.White, 2f, .7f))),
    figure = art(
        lie(50f, 53f, .84f), +fill(rect(8f, 50f, 84f, 38f, 8f), Color(0xFFF3F1EC)), +fill("M8 66H92V80Q92 88 84 88H16Q8 88 8 80Z", Color(0xFFC3CDDA)), +fill(rect(20f, 66f, 60f, 6f, 3f), Color(0xFF6B7686)),
        +fill("M25 69H75V100H25Z", Paper), +line("M32 77h22M32 83h34M32 89h28", PaperEdge, 2.6f), print(66f, 93f, .6f, Red, .85f), +fill(oval(80f, 58f, 2.6f), Green), +fill(oval(72f, 58f, 2.6f), Gold),
    ),
)

/** 证明材料：盖好红章的证明和一枚印章，不放猫。 */
private val CertificateScene = scene(
    Latte,
    wall(30f, box(44f, 30f, +line("M0 0H44M0 0V30", Color(0xFFE2D2BF), 2.4f), +fill(rect(6f, 14f, 32f, 14f, 1f), Color(0xFFE8DBCB)), +line("M10 18h18M10 22h12", Color(0xFFD9C7B0), 1.6f))),
    prop(26f, box(50f, 26f, +fill(rect(0f, 8f, 48f, 18f, 5f), Line), +fill(rect(5f, 3f, 38f, 12f, 4f), Red), +fill(rect(8f, 5f, 22f, 3f, 1.5f), Color.White, .35f))),
    figure = art(
        +fill(rect(3f, 20f, 68f, 80f, 5f), Gold), +fill(rect(8f, 25f, 58f, 70f, 2f), Paper), +line("M23 36h28", Line, 4f), +line("M16 48h42M16 56h42M16 64h30", PaperEdge, 3.2f),
        +line(oval(48f, 80f, 11f), Red, 2f, .9f), print(48f, 80.5f, .85f, Red, .9f), +line("M15 82h14", PaperEdge, 3.2f),
        +fill(oval(84f, 58f, 9f, 9f), Rose), +fill("M80 64H88L90 82H78Z", Rose), +fill(rect(70f, 81f, 28f, 13f, 4f), WoodDark), +fill(rect(72f, 93f, 24f, 7f, 2f), Red), +line("M80 55q1 -3 4 -3", Color.White, 2f, .6f),
    ),
)

/** 个人档案：在蓝底幕布前举着名牌拍证件照。 */
private val ProfileScene = scene(
    Haze,
    wall(40f, box(28f, 40f, +fill(rect(0f, 0f, 10f, 40f), Color(0xFFD2DEF2)), +line("M10 0V40M20 0V40", Color(0xFFCAD7EE), 1.6f))),
    prop(76f, box(48f, 80f, +line("M24 34L8 79M24 34L40 79M24 34V72", Color(0xFF9A8573), 3f), +fill(rect(3f, 10f, 42f, 27f, 5f), Color(0xFF5E5148)), +fill(rect(16f, 4f, 16f, 8f, 2f), Color(0xFF5E5148)), +fill(oval(24f, 23.5f, 9.5f), Color(0xFFB9C3CC)), +fill(oval(24f, 23.5f, 6.5f), BlueDark), +fill(oval(21.5f, 21f, 2f), Color.White), +fill(oval(39f, 16f, 2f), Red))),
    figure = art(
        sit(50f, 100f, .98f, Look.OPEN), +fill("M50 63l-9 -5v10ZM50 63l9 -5v10Z", Red), +fill(oval(50f, 63f, 2.8f), Color(0xFFB84C46)),
        +fill(rect(24f, 71f, 52f, 25f, 4f), Paper), +fill(rect(24f, 71f, 52f, 6f, 3f), Blue), +fill(rect(29f, 80f, 12f, 12f, 2f), Color(0xFFCFE0EE)), print(35f, 86.5f, .5f, OrangeDark), +line("M46 83h24M46 89h16", PaperEdge, 2.6f), paws(23f, 77f, 84f),
    ),
)

// ── 学习 ──

/** 空闲教室：推开一条门缝往里看，里面没人。 */
private val EmptyRoomScene = scene(
    Mint, panels(Color(0xFFC9E3D7), Color(0xFFB4D5C6), 40f), Planks,
    prop(62f, box(46f, 66f, +line("M8 66V6M8 40H40V66M8 6V40", WoodDark, 4f), +fill(rect(6f, 6f, 6f, 26f, 2f), Wood), +fill(rect(6f, 35f, 38f, 7f, 3f), Wood))),
    ground = Color(0xFFCFA06B),
    figure = art(
        +fill(rect(16f, 0f, 74f, 100f, 4f), WoodDark), +fill(rect(23f, 7f, 60f, 93f, 1f), Color(0xFFFFF0C4)), +fill(rect(40f, 16f, 38f, 24f, 2f), GreenDark), +line("M46 23h16M46 29h22", Color.White, 1.8f, .7f), +fill("M23 86H83V100H23Z", Color(0xFFE8C48E)),
        sit(62f, 100f, .62f, Look.OPEN), +fill("M23 7L46 13V100H23Z", Wood), +fill("M28 18L41 21.500V48H28ZM28 56H41V88L28 90Z", WoodDark, .35f), +fill(oval(42f, 54f, 2.4f), Gold), +fill(rect(32f, 1.5f, 42f, 4f, 2f), Color(0xFFEBCB9C)),
    ),
)

/** 教材：窝在一摞课本上打盹。 */
private val TextbookScene = scene(
    Peach, wall(26f, box(52f, 26f, +fill(oval(12f, 8f, 3f) + oval(38f, 20f, 3f), Color(0xFFFADCC0)))), window(Color(0xFFFDFBF4), Color(0xFFCDE4E6)),
    prop(44f, box(42f, 46f, +fill("M21 14C10 6 0 14 2 28C4 42 14 48 21 44C28 48 38 42 40 28C42 14 32 6 21 14Z", Red), +line("M21 14Q21 6 25 2", WoodDark, 3f), +fill("M24 7Q32 0 37 5Q32 12 24 7Z", Green), +line("M9 22q1 -5 5 -6", Color.White, 2.6f, .6f)), .14f),
    ground = Color(0xFFD9A66C),
    figure = art(
        lie(50f, 55f, .92f),
        +fill(rect(8f, 53f, 80f, 15f, 4f), Green), +fill(rect(14f, 68f, 78f, 16f, 4f), Rose), +fill(rect(6f, 84f, 82f, 16f, 4f), Blue),
        +fill(rect(74f, 56f, 14f, 9f, 1f) + rect(14f, 71f, 12f, 10f, 1f) + rect(74f, 87f, 14f, 10f, 1f), Paper), +line("M16 60.500h24M38 76h34M14 92h26", Color.White, 2.6f, .7f), +line("M74 59h14M74 62h14M14 75h12M14 78h12M74 91h14M74 94h14", PaperEdge, 1f),
    ),
)

/** 学辅资料：钻进装满往年卷子的纸箱。 */
private val PastPapersScene = scene(
    Latte,
    wall(46f, box(80f, 46f, +fill(rect(4f, 14f, 32f, 27f, 2f) + rect(44f, 21f, 28f, 20f, 2f), Color(0xFFE6D5C1)), +fill(rect(15f, 14f, 9f, 27f) + rect(54f, 21f, 8f, 20f), Color(0xFFEDE0D0)), +fill(rect(0f, 41f, 80f, 4f), Color(0xFFDCC8B0)))),
    prop(42f, box(58f, 44f, +fill(rect(3f, 8f, 50f, 36f, 3f), Wood), +fill(rect(3f, 8f, 50f, 8f, 3f), WoodDark), +fill(rect(23f, 8f, 10f, 36f), Color(0xFFEBCB9C)), print(43f, 32f, .6f, WoodDark, .8f), +fill(rect(10f, 0f, 34f, 4f, 1f), Paper), +fill(rect(7f, 4f, 38f, 4f, 1f), Color(0xFFF6ECDD)))),
    figure = art(
        +fill("M62 16l22 7l-11 38l-22 -7Z", Paper), +line("M66 26l11 3.500M64 33l11 3.500M62 40l8 2.500", PaperEdge, 2.4f), +fill("M14 24l18 -6l10 34l-18 6Z", Paper), +line("M19 30l10 -3M21 37l10 -3", PaperEdge, 2.4f), +line("M70 22l3 3l5 -4", Red, 2.4f),
        cat(48f, 44f, .66f, Look.OPEN), +fill(rect(8f, 62f, 84f, 38f, 3f), Wood), +fill("M8 62H92L99 73H1Z", WoodDark), +fill(rect(43f, 62f, 14f, 38f), Color(0xFFEBCB9C)), print(75f, 87f, .95f, WoodDark, .8f), +line("M18 84h16M18 91h11", WoodDark, 2.4f), paws(27f, 69f, 62f),
    ),
)

/** 教师主页：戴眼镜的灰猫老师站在黑板前讲课。 */
private val FacultyScene = scene(
    Latte, panels(Color(0xFFE5D6C5), Color(0xFFD7C4AE), 30f),
    SkinLayer(box(150f, 78f, +fill(rect(0f, 0f, 146f, 74f, 4f), Color(0xFFC29A6E)), +fill(rect(5f, 5f, 136f, 64f, 2f), Color(0xFF6FA08C)), +line("M52 24q8 -8 16 0t16 0M52 38h26M52 47h18M14 56h26", Color(0xFFDCEBE3), 2.4f, .85f), +line(oval(28f, 30f, 11f) + "M28 30l9 -7", Color(0xFFDCEBE3), 2.2f, .85f)), 56f, LayerEdge.TOP, repeat = false, x = .6f, lift = 14f, minSide = 130f),
    prop(50f, box(44f, 54f, +fill(oval(22f, 18f, 18f), Blue), +fill("M10 12C16 6 24 9 21 15S10 20 7 17ZM26 5C34 8 38 14 38 19C34 22 28 18 26 14ZM19 25C24 21 32 24 30 29C27 34 20 34 19 31Z", Green), +line("M8 4A22 22 0 1 0 38 33", Gold, 3f), +line("M22 40V48", WoodDark, 4f), +fill(rect(9f, 47f, 26f, 7f, 3f), WoodDark)), .12f),
    figure = art(
        sit(46f, 100f, .98f, Look.OPEN, Coat.GRAY), +line(oval(34.1f, 38.4f, 9.6f) + oval(57.9f, 38.4f, 9.6f) + "M43.700 37.500q2.300 -2 4.600 0", Line, 2.4f), +fill("M46 64l-11 -5.500v11ZM46 64l11 -5.500v11Z", Red), +fill(oval(46f, 64f, 3f), Color(0xFFB84C46)),
        arm("M66 82Q78 82 82 72", 82f, 71f, Coat.GRAY), +line("M80 76L95 28", WoodDark, 2.8f), +fill(oval(95.5f, 26f, 2.6f), Red),
    ),
)

// ── 生活 ──

/** 通知公告：举着喇叭喊一嗓子。 */
private val NoticeScene = scene(
    Butter,
    SkinLayer(box(130f, 60f, +fill(rect(4f, 22f, 32f, 38f) + rect(40f, 34f, 26f, 26f) + rect(70f, 12f, 24f, 48f) + rect(98f, 30f, 30f, 30f) + "M4 22L20 11L36 22ZM70 12h24l-12 -11Z", Color(0xFFF7E1A6)), +fill(rect(10f, 30f, 6f, 7f) + rect(22f, 30f, 6f, 7f) + rect(10f, 43f, 6f, 7f) + rect(22f, 43f, 6f, 7f) + rect(76f, 22f, 5f, 7f) + rect(85f, 22f, 5f, 7f) + rect(76f, 35f, 5f, 7f) + rect(85f, 35f, 5f, 7f) + rect(104f, 38f, 6f, 6f) + rect(115f, 38f, 6f, 6f) + rect(46f, 41f, 5f, 6f) + rect(56f, 41f, 5f, 6f), Color(0xFFFFF4D6))), 56f),
    prop(64f, box(50f, 66f, +line("M9 64V8M41 64V8", WoodDark, 4f), +fill(rect(2f, 10f, 46f, 34f, 3f), Wood), +fill("M0 11L25 0L50 11Z", OrangeDark), +fill(rect(7f, 15f, 16f, 20f, 1f), Paper), +fill(rect(27f, 18f, 15f, 14f, 1f), Color(0xFFCFE6EC)), +line("M10 21h10M10 26h10M30 24h9", PaperEdge, 1.8f), +fill(oval(15f, 15.5f, 1.8f) + oval(34.5f, 18.5f, 1.8f), Red))),
    figure = art(
        sit(58f, 100f, .94f), arm("M38 82Q30 78 33 68", 33f, 68f),
        +fill("M44 52L14 40V78L44 67Z", Rose), +fill(oval(14f, 59f, 5f, 19f), Color(0xFFB84C46)), +fill(rect(42f, 50f, 11f, 19f, 3f), Paper), +line("M30 66l3 12h7l-2 -11", Line, 3f), +line("M4 44L-4 38M2 59H-7M4 74L-4 80", Gold, 3.6f), arm("M40 82L37 76", 37f, 76f),
    ),
)

/** 付款码：小卖部柜台上，猫从手机后面探出头。 */
private val PayScene = scene(
    Mint,
    wall(48f, box(90f, 48f, +fill(rect(8f, 22f, 12f, 20f, 3f) + rect(24f, 16f, 10f, 26f, 3f) + rect(56f, 24f, 18f, 18f, 3f), Color(0xFFC3E0D3)), +fill(oval(45f, 35f, 7f), Color(0xFFCDE5DA)), +fill(rect(0f, 42f, 90f, 3f), Color(0xFFB2D6C6)))),
    SkinLayer(box(32f, 24f, +fill("M0 0H16V16A8 8 0 0 1 0 16Z", Color(0xFFF1B3AA)), +fill("M16 0H32V16A8 8 0 0 1 16 16Z", Color(0xFFFFF8EF))), 22f, LayerEdge.TOP, x = .46f, minSide = 130f),
    prop(48f, box(50f, 50f, +fill("M10 14Q10 10 14 10H36Q40 10 40 14L45 40H5Z", Color(0xFF93A0AB)), +fill(rect(14f, 14f, 22f, 10f, 2f), Color(0xFFDDF0E4)), +fill(rect(12f, 28f, 6f, 5f, 1f) + rect(22f, 28f, 6f, 5f, 1f) + rect(32f, 28f, 6f, 5f, 1f), Paper), +fill(rect(1f, 38f, 48f, 12f, 3f), Color(0xFF6B7686)), +fill(oval(25f, 44f, 2.4f), Gold), +fill(rect(16f, 0f, 16f, 12f, 1f), Paper), +line("M19 4h10M19 7.500h7", PaperEdge, 1.4f))),
    ground = Color(0xFFCFA06B),
    figure = art(
        cat(50f, 20.5f, .58f, Look.OPEN), +fill(rect(22f, 28f, 56f, 72f, 8f), Line), +fill(rect(27f, 33f, 46f, 62f, 4f), Paper), +fill("M31 33H69Q73 33 73 37V44H27V37Q27 33 31 33Z", Green),
        +fill(rect(33f, 50f, 12f, 12f, 2f) + rect(55f, 50f, 12f, 12f, 2f) + rect(33f, 72f, 12f, 12f, 2f) + rect(48f, 51f, 4f, 4f) + rect(48f, 59f, 4f, 4f) + rect(34f, 65f, 4f, 4f) + rect(41f, 65f, 4f, 4f) + rect(63f, 65f, 4f, 4f) + rect(56f, 80f, 4f, 4f) + rect(63f, 76f, 4f, 8f), Line),
        +fill(rect(36.5f, 53.5f, 5f, 5f) + rect(58.5f, 53.5f, 5f, 5f) + rect(36.5f, 75.5f, 5f, 5f), Paper), print(53.5f, 70.5f, .8f, Orange), +line("M43 89.500h14", PaperEdge, 2.6f), paws(24f, 76f, 58f),
    ),
)

/** 加餐券：戴厨师帽的白猫端出一盘大鸡腿。 */
private val CouponScene = scene(
    Blush, wall(22f, box(44f, 22f, +line("M0 0H44M0 11H44M11 0V11M33 11V22", Color(0xFFF5CFC9), 1.4f))),
    prop(48f, box(58f, 50f, +fill(rect(4f, 32f, 48f, 18f, 4f), Wood), +fill(rect(4f, 16f, 48f, 16f, 4f), Color(0xFFE6BD88)), +line("M4 34h48M4 18h48", WoodDark, 2f), +fill("M4 16Q28 2 52 16Z", Wood), +fill(oval(28f, 7f, 4f, 3f), WoodDark), +line("M14 4q-3 -3 0 -6M42 4q3 -3 0 -6", Color.White, 2f, .8f))),
    ground = Color(0xFFE39C8C),
    figure = art(
        sit(50f, 100f, .92f, Look.HAPPY, Coat.WHITE), +fill("M34 22C22 20 24 4 36 7C40 -3 60 -3 64 7C76 4 78 20 66 22Z", Paper), +fill(rect(34f, 16f, 32f, 10f, 2f), Color(0xFFF0E4D4)), +line("M43 10v5M50 8v7M57 10v5", PaperEdge, 1.6f),
        +fill(oval(50f, 90f, 40f, 8f), Paper), +fill(oval(50f, 88.5f, 31f, 5f), Color(0xFFEFE0CC)),
        +fill("M28 86C24 72 42 62 56 72C62 76 66 80 72 82L69 88C60 88 32 94 28 86Z", Color(0xFFC77B3E)), +line("M70 85L82 81", Muzzle, 5f), +fill(oval(83f, 78f, 3.6f) + oval(85f, 83f, 3.6f), Muzzle), +line("M35 77q6 -7 14 -4", Color(0xFFE6A668), 3f), paws(12f, 88f, 88f, Coat.WHITE),
    ),
)

/** 校历：树下睡一觉，一学期就过去了。 */
private val CalendarScene = scene(
    Lilac, hills(Color(0xFFDCD0EC), Color(0xFFCCBCE2)),
    SkinLayer(box(44f, 44f, +fill(oval(22f, 22f, 15f), Color(0xFFFBDCA0))), 42f, LayerEdge.TOP, repeat = false, x = .72f, lift = 10f, minSide = 130f, night = false),
    sky(Color(0xFFF8F4FC), .5f),
    prop(92f, box(56f, 94f, +line("M28 93V50M28 66L18 54M28 60L38 50", WoodDark, 5f), +fill(oval(28f, 26f, 22f) + oval(12f, 40f, 12f) + oval(44f, 40f, 12f), Color(0xFFF0AFA6)), +fill(oval(20f, 18f, 9f) + oval(40f, 32f, 6f), Color(0xFFF7C6BE)), +fill(oval(9f, 70f, 2.4f, 1.6f) + oval(48f, 78f, 2.4f, 1.6f) + oval(14f, 90f, 2.4f, 1.4f), Color(0xFFF0AFA6))), .1f),
    ground = Color(0xFFA9C49B),
    figure = art(
        lie(52f, 100f, 1f), +line("M50 42h9l-9 10h9M64 24h12l-12 13h12", Color(0xFF9A86BE), 3.4f), +fill("M88 62q6 -3 8 2q-5 3 -8 -2Z", Color(0xFFF0AFA6)),
    ),
)

/** 场馆预订：球网前握着球拍。 */
private val VenueScene = scene(
    Mint, trees(Color(0xFFC2E0D2), Color(0xFFB5D3C4), 50f),
    SkinLayer(box(20f, 30f, +line("M0 10H20M0 17H20M0 24H20M5 4V30M15 4V30", Color(0xFFF7FBF8), 1f), +fill(rect(0f, 1f, 20f, 4f), Color.White)), 26f),
    floor(5f, box(20f, 5f, +fill(rect(0f, 1f, 20f, 2.4f), Color.White, .8f))),
    prop(38f, box(54f, 42f, +fill(oval(16f, 12f, 8f) + oval(30f, 9f, 8f) + oval(42f, 13f, 8f), Color(0xFFD6E36B)), +line("M10 9q6 4 12 0M24 6q6 4 12 0M36 10q6 4 12 0", Color.White, 1.6f), +fill("M4 14H54L49 39Q48 42 45 42H13Q10 42 9 39Z", Wood), +line("M5 21h48M7 29h45M9 36h41", WoodDark, 1.8f))),
    ground = Color(0xFF6FAE8F),
    figure = art(
        sit(40f, 100f, .98f, Look.OPEN), +fill("M10 32C20 24 60 24 70 32L69 38C58 31 22 31 11 38Z", Rose),
        arm("M62 82Q74 82 75 72", 75f, 71f), +line("M76 78L80 50", WoodDark, 5f), +fill(oval(83f, 27f, 14f, 19f), Color.White, .35f), +line("M73 18l20 18M71 28l16 14M79 10l15 14M93 18L73 36M95 28L79 42M86 10L71 24", Color.White, 1.4f), +line(oval(83f, 27f, 14f, 19f), Red, 4f), +fill(oval(12f, 93f, 7f), Color(0xFFD6E36B)), +line("M6.500 90q5.500 4 11 0", Color.White, 1.6f),
    ),
)

/** 校园体育：在跑道上撒腿跑。 */
private val SportsScene = scene(
    Sky, sky(Color(0xFFF4FAFB)), trees(Color(0xFFBFDDD4), Color(0xFFABCDC4), 40f),
    floor(26f, box(20f, 26f, +fill(rect(0f, 7f, 20f, 1.6f) + rect(0f, 17f, 20f, 1.6f), Color.White, .7f))),
    prop(44f, box(40f, 46f, +fill("M15 4Q20 -2 25 4L34 40H6Z", Orange), +fill("M12.500 15H27.500L30 25H10Z", Paper), +fill(rect(0f, 39f, 40f, 7f, 3f), OrangeDark)), .12f),
    ground = Color(0xFFD98371),
    figure = art(
        listOf(
            +line("M-6 62H10M-12 74H4M-4 86H12", Color.White, 3.6f, .9f), walk(52f, 98f, .98f, Look.OPEN, run = true),
            +fill("M62 40C70 34 100 34 109 40L108 46C98 40 72 40 63 46Z", Red), +line("M63 43l-11 -6M63 44l-12 2", Red, 4f), +fill("M34 54H56V82Q45 86 34 82Z", Blue), +line("M42 62l5 -3v15", Color.White, 3.2f),
        ).flatten().placed(3f, 8f, .9f),
    ),
)

/** 校园黄页：抱着听筒打电话。 */
private val PhoneScene = scene(
    Butter,
    SkinLayer(box(120f, 70f, +line("M20 70V8M8 16H32M11 25H29", Color(0xFFE9CE8B), 3f), +line("M8 16Q-22 34 -52 16M32 16Q80 38 128 16M29 25Q80 47 131 25M11 25Q-20 47 -51 25", Color(0xFFEDD79E), 1.2f), +fill(oval(74f, 24f, 4.4f, 3.4f) + oval(78f, 21f, 2.6f) + oval(86f, 24.5f, 4f, 3f) + oval(89.5f, 21.5f, 2.4f), Color(0xFFE3C47B))), 66f),
    prop(30f, box(60f, 34f, +fill(rect(2f, 6f, 54f, 28f, 4f), Gold), +fill(rect(8f, 10f, 48f, 20f, 1f), Paper), +line("M8 15h48M8 20h48M8 25h48", PaperEdge, 1.2f), +fill(rect(2f, 6f, 9f, 28f, 4f), Color(0xFFD9A636)), +fill(rect(2f, 2f, 54f, 8f, 4f), Gold), +fill(rect(40f, 0f, 6f, 14f), Rose))),
    ground = Color(0xFFD9A66C),
    figure = art(
        sit(38f, 100f, .94f), arm("M58 84Q68 78 66 62", 66f, 58f),
        +line("M66 34Q76 44 66 58", Color(0xFFB84C46), 7f), +fill(oval(64f, 33f, 7f, 6f) + oval(63f, 60f, 7f, 6f), Red), +line("M68 62q8 4 4 9t4 8", Color(0xFFB84C46), 2.4f),
        +fill("M62 100C62 84 68 78 80 78S98 84 98 100Z", Red), +fill(rect(66f, 74f, 28f, 6f, 3f), Color(0xFFB84C46)), +fill(oval(80f, 90f, 7.5f), Paper), +fill(oval(80f, 85.5f, 1.2f) + oval(84.5f, 90f, 1.2f) + oval(80f, 94.5f, 1.2f) + oval(75.5f, 90f, 1.2f), Line), +fill(oval(80f, 90f, 2.4f), Red),
    ),
)

// ── 工具 ──

/** 小岱：夜里守在电脑边，随时等你开口。 */
private val PidaiScene = scene(
    Lilac,
    wall(58f, box(80f, 58f, +fill("M14 8q1 6 7 7q-6 1 -7 7q-1 -6 -7 -7q6 -1 7 -7ZM58 32q1 5 6 6q-5 1 -6 6q-1 -5 -6 -6q5 -1 6 -6Z", Color(0xFFDCCDEE)), +fill(oval(46f, 12f, 1.8f) + oval(26f, 40f, 1.8f) + oval(72f, 14f, 1.4f), Color(0xFFDCCDEE)))),
    prop(44f, box(44f, 46f, +fill("M4 14H34L32 42Q31 46 27 46H11Q7 46 6 42Z", Color(0xFF9A86BE)), +line("M33 20q9 0 8 8t-10 8", Color(0xFF9A86BE), 4f), print(19f, 30f, .9f, Muzzle), +fill(oval(19f, 14f, 15f, 3f), Color(0xFF6A4D3C)), +line("M14 7q-3 -4 0 -7M24 7q3 -4 0 -7", Color.White, 2.2f, .8f)), .14f),
    ground = Color(0xFFA68CC8),
    figure = art(
        sit(40f, 100f, .92f), +fill(rect(16f, 72f, 48f, 27f, 4f), Color(0xFF4F4A63)), +fill(rect(10f, 95f, 60f, 5f, 2.5f), Color(0xFF6E6886)), +fill("M40 78q1.300 6.700 8 8q-6.700 1.300 -8 8q-1.300 -6.700 -8 -8q6.700 -1.300 8 -8Z", Gold), paws(14f, 66f, 92f),
        +fill(rect(62f, 6f, 38f, 27f, 11f) + "M70 30l-5 12l14 -10Z", Paper), +fill(oval(72.5f, 19.5f, 3f) + oval(81.5f, 19.5f, 3f) + oval(90.5f, 19.5f, 3f), Orange),
    ),
)

/** WebVPN：校外的砖墙边，猫坐在大锁上，手边是钥匙。 */
private val VpnScene = scene(
    Haze, wall(26f, box(48f, 26f, +fill(rect(1f, 1f, 30f, 11f, 2f) + rect(33f, 1f, 14f, 11f, 2f) + rect(1f, 14f, 13f, 11f, 2f) + rect(16f, 14f, 31f, 11f, 2f), Color(0xFFD0DCF0)))),
    prop(34f, box(62f, 34f, +line(oval(15f, 17f, 10f), Gold, 7f), +line("M28 17H56M46 17V27M55 17V26", Gold, 6f), print(15f, 17.5f, .5f, Gold)), .09f),
    figure = art(
        +line("M24 60V34C24 -2 76 -2 76 34V60", Color(0xFF93A0AB), 9f), +line("M27 40V34C27 4 60 2 70 20", Color.White, 2f, .5f), sit(50f, 60f, .56f, Look.OPEN), +fill(rect(12f, 54f, 76f, 46f, 10f), Gold), +fill(rect(12f, 54f, 76f, 9f, 4.5f), Color(0xFFF7D37A)),
        +fill(oval(50f, 78f, 7f), Line), +fill("M47 80H53L55 92H45Z", Line), +line("M20 72v16M80 72v16", Color(0xFFD9A636), 3f),
    ),
)

/** 网站导航：坐纸船出海，举着望远镜找岸。 */
private val WebsitesScene = scene(
    Sky, sky(Color(0xFFF4FAFB), .5f),
    SkinLayer(box(60f, 14f, +fill("M0 6Q7.500 0 15 6T30 6T45 6T60 6V14H0Z", Color(0xFFA9CEDB))), 12f),
    floor(16f, box(56f, 16f, +line("M4 5q5 -4 10 0t10 0M32 12q5 -4 10 0t10 0", Color.White, 1.8f, .6f))),
    prop(90f, box(44f, 92f, +fill("M2 92Q4 78 22 78T42 92Z", Color(0xFF8A8F9C)), +fill("M14 28H30L34 80H10Z", Paper), +fill("M13 40H31L32 52H12ZM11.200 64H32.800L33.800 76H10.200Z", Rose), +fill(rect(11f, 23f, 22f, 6f, 2f), Line), +fill(rect(15f, 10f, 14f, 13f, 1f), Color(0xFFFBE3A0)), +fill("M12 11L22 0L32 11Z", Red)), .12f),
    ground = Color(0xFF6FA6BE),
    figure = art(
        sit(46f, 78f, .74f, Look.OPEN), arm("M62 62Q72 56 70 40", 70f, 40f, w = 6.5f),
        +fill("M54 28L74 22L77 33L57 38Z", Gold), +fill("M74 20L92 14L96 29L78 35Z", Color(0xFFD9A636)), +fill(oval(94f, 21.5f, 3f, 7.6f), Color(0xFFCFE6EC)),
        +fill("M2 64L30 74H66L98 64L82 96H18Z", Paper), +fill("M30 74L50 60L66 74L50 96Z", Color(0xFFF0E4D4)), +fill("M2 64L30 74L18 96Z", Color(0xFFF6ECDD)), +line("M30 74L50 96L66 74", PaperEdge, 1.8f), print(79f, 82f, .7f, Rose),
        +fill("M4 96Q12 88 20 95T36 95T52 95T68 95T84 95T100 95V100H4Z", Color(0xFF8DBDD0)),
    ),
)

/** 官方服务：长着猫耳朵的办事大厅，小猫在门口迎你。 */
private val HallScene = scene(
    Latte, sky(Color(0xFFFBF6F0)), trees(Color(0xFFDDD2B8), Color(0xFFCFC0A4), 46f),
    floor(8f, box(44f, 8f, +line("M0 4H18M24 4H40", Color(0xFFB79A7D), 1.4f))),
    prop(66f, box(40f, 68f, +line("M20 67V40", WoodDark, 4.4f), +fill(oval(20f, 24f, 17f, 21f), Green), +fill(oval(14f, 17f, 7f, 8f), Color(0xFF9CCBB4)), +fill(rect(8f, 60f, 24f, 8f, 3f), WoodDark)), .12f),
    figure = art(
        +fill("M14 38L12 12C12 8 16 7 19 10L36 26ZM86 38L88 12C88 8 84 7 81 10L64 26Z", OrangeDark), +fill("M17 32L16.500 17L27 27ZM83 32L83.500 17L73 27Z", Pink), +fill("M2 42L50 14L98 42Z", Orange), +fill(rect(2f, 40f, 96f, 6f, 2f), OrangeDark), print(50f, 32f, .95f, Muzzle),
        +fill(rect(8f, 46f, 84f, 46f), Paper), +fill(rect(12f, 46f, 9f, 46f, 1f) + rect(27f, 46f, 9f, 46f, 1f) + rect(64f, 46f, 9f, 46f, 1f) + rect(79f, 46f, 9f, 46f, 1f), Color(0xFFEBDCC8)), +fill("M39 92V66C39 52 61 52 61 66V92Z", Color(0xFF6E5342)), +fill("M42 92V67C42 56 58 56 58 67V92Z", Color(0xFFFFE9B0)),
        +fill(rect(4f, 91f, 92f, 5f, 1f), PaperEdge), +fill(rect(0f, 95f, 100f, 5f, 1f), Color(0xFFD0B797)), sit(50f, 93f, .3f),
    ),
)

/** 校园链接：两只猫各牵着毛线一头，把线连起来。 */
private val LinksScene = scene(
    Mint, wall(40f, box(46f, 40f, +line("M0 40L23 0L46 40M0 0L23 40L46 0", Color(0xFFCCE6DA), 1.4f))),
    prop(40f, box(54f, 42f, +fill(oval(18f, 26f, 16f), Blue), +line("M6 18q12 -5 22 7M4 27q12 -5 22 8M14 11q10 5 12 20", BlueDark, 1.8f), +fill(oval(42f, 32f, 10f), Gold), +line("M34 28q8 -3 14 4M34 34q7 -3 12 4", Color(0xFFD9A636), 1.6f))),
    figure = art(
        sit(24f, 100f, .66f), sit(76f, 100f, .66f, Look.HAPPY, Coat.WHITE), +line("M40 81Q50 101 60 81", Rose, 3f), arm("M34 84L40 80", 40f, 80f, w = 6f), arm("M66 84L60 80", 60f, 80f, Coat.WHITE, w = 6f),
        +fill("M50 26C42 16 30 20 32 30C34 38 44 42 50 48C56 42 66 38 68 30C70 20 58 16 50 26Z", Rose), +line("M36 27q8 -4 14 6t14 2M37 33q8 -3 13 5M44 23q8 6 6 20", Color(0xFFC96A5C), 1.6f),
    ),
)

/** 社区：公园里两只猫聊天，旁边立着意见箱。 */
private val CommunityScene = scene(
    Blush, trees(Color(0xFFF5CEC8), Color(0xFFEBBBB4), 50f),
    prop(66f, box(38f, 68f, +line("M19 67V36", WoodDark, 5f), +fill("M3 38V17Q3 3 19 3T35 17V38Q35 41 32 41H6Q3 41 3 38Z", Green), +fill(rect(9f, 17f, 20f, 4.4f, 2f), GreenDark), print(19f, 32f, .65f, Muzzle), +fill("M12 11h14l-2 9h-10Z", Paper), +fill(rect(10f, 63f, 18f, 5f, 2f), WoodDark)), .12f),
    ground = Color(0xFFB7CC9C),
    figure = art(
        sit(26f, 100f, .62f), sit(74f, 100f, .62f, Look.OPEN, Coat.GRAY),
        +fill(rect(2f, 2f, 48f, 28f, 10f) + "M18 28l2 11l10 -11Z", Paper), +line("M12 12h28M12 20h18", PaperEdge, 3.2f), +fill(rect(58f, 10f, 40f, 24f, 9f) + "M82 32l-3 9l-9 -9Z", Gold), +fill("M78 28C72 24 69 21 70 17.500C71.500 14 76.500 14.500 78 18C79.500 14.500 84.500 14 86 17.500C87 21 84 24 78 28Z", Red),
    ),
)

// ── 娱乐 ──

/** 小游戏：抱着手柄，身后是落下来的方块。 */
private val GamesScene = scene(
    Lilac,
    wall(48f, box(72f, 48f, +fill(rect(4f, 4f, 11f, 11f, 2f) + rect(16f, 4f, 11f, 11f, 2f) + rect(16f, 16f, 11f, 11f, 2f) + rect(28f, 16f, 11f, 11f, 2f), Color(0xFFDCCDEE)), +fill(rect(48f, 22f, 11f, 11f, 2f) + rect(48f, 34f, 11f, 11f, 2f) + rect(60f, 34f, 11f, 11f, 2f), Color(0xFFE3D6F1)))),
    prop(52f, box(52f, 54f, +fill(rect(0f, 28f, 26f, 26f, 4f), Rose), +fill(rect(27f, 28f, 25f, 26f, 4f), Gold), +fill(rect(12f, 1f, 26f, 26f, 4f), Green), +fill(rect(3f, 31f, 20f, 4f, 2f) + rect(30f, 31f, 19f, 4f, 2f) + rect(15f, 4f, 20f, 4f, 2f), Color.White, .4f), print(13f, 43f, .7f, Muzzle), print(39.5f, 43f, .7f, Muzzle), print(25f, 16f, .7f, Muzzle))),
    ground = Color(0xFFA68CC8),
    figure = art(
        sit(50f, 100f, .98f, Look.OPEN), +fill("M30 70H70C82 70 88 82 85 91C82 99 72 97 67 90H33C28 97 18 99 15 91C12 82 18 70 30 70Z", Color(0xFF4F4A63)), +fill("M30 70H70C76 70 80 73 82 77H18C20 73 24 70 30 70Z", Color(0xFF6E6886)),
        +line("M31 77v9M26.500 81.500h9", Color.White, 3.2f), +fill(oval(67f, 78f, 2.8f), Red), +fill(oval(73f, 83f, 2.8f), Gold), +fill(oval(50f, 80f, 2.6f), Color(0xFF9A86BE)), paws(19f, 81f, 78f),
    ),
)

/** 匹配交友：两只猫并肩看天，尾巴勾成一颗心。 */
private val MatchScene = scene(
    Blush, hills(Color(0xFFF7D0CB), Color(0xFFF1BDB6)),
    SkinLayer(box(60f, 60f, +fill(oval(30f, 30f, 24f), Color(0xFFFFEDD0)), +fill(oval(30f, 30f, 18f), Color(0xFFFFE0AE))), 56f, LayerEdge.TOP, repeat = false, x = .58f, lift = 8f, minSide = 130f, night = false),
    sky(Color(0xFFFFF4EE), .6f).drop(1),
    prop(48f, box(46f, 50f, +line("M14 48V26M23 48V16M33 48V28", GreenDark, 2.6f), +fill("M14 40Q4 38 4 30Q13 31 14 40ZM23 38Q33 34 34 26Q24 28 23 38Z", Green), +fill(oval(14f, 14f, 4.6f) + oval(7f, 20f, 4.6f) + oval(21f, 20f, 4.6f) + oval(10f, 27f, 4.6f) + oval(18f, 27f, 4.6f), Rose), +fill(oval(23f, 4f, 4f) + oval(17f, 9f, 4f) + oval(29f, 9f, 4f) + oval(20f, 15f, 4f) + oval(27f, 15f, 4f), Gold), +fill(oval(33f, 20f, 3.8f) + oval(27.500f, 25f, 3.8f) + oval(39f, 25f, 3.8f) + oval(30f, 31f, 3.8f) + oval(37f, 31f, 3.8f), Paper), +fill(oval(14f, 21f, 3f), Gold), +fill(oval(23f, 10.500f, 2.6f) + oval(33f, 26f, 2.6f), OrangeDark)), .12f),
    ground = Color(0xFFB7CC9C),
    figure = art(
        back(23f, 98f, .7f, Coat.ORANGE), back(77f, 98f, .7f, Coat.GRAY),
        catTail("M36 94C52 96 47.500 76 47.500 58C47.500 40 27 32 29 16C31 3 46 4 49 16", "M47.500 66v-5M39 38.200l-3 -3.900M29 19l0 -4", Coat.ORANGE, 5.4f),
        catTail("M64 94C48 96 52.500 76 52.500 58C52.500 40 73 32 71 16C69 3 54 4 51 16", "M52.500 66v-5M61 38.200l3 -3.900M71 19l0 -4", Coat.GRAY, 5.4f),
    ),
)

/** 活动报名：拉开幕布，戴派对帽的猫拿着话筒上台。 */
private val ActivityScene = scene(
    Butter,
    wall(44f, box(26f, 44f, +fill(rect(0f, 0f, 13f, 44f), Color(0xFFFCE8B4)), +line("M13 0V44M0 0V44", Color(0xFFF7DE9E), 1.6f))),
    SkinLayer(box(36f, 26f, +fill("M0 0H36Q32 23 18 23T0 0Z", Color(0xFFEDA79D)), +line("M2 6Q6 23 18 23T34 6", Gold, 2f), +line("M12 0q0 10 3 17M24 0q0 10 -3 17", Color(0xFFDD8F84), 1.6f)), 26f, LayerEdge.TOP, x = .46f, minSide = 130f),
    prop(80f, box(48f, 84f, +line("M14 32Q18 60 24 83M34 36Q30 62 24 83M25 24V83", PaperEdge, 1.6f), +fill(oval(12f, 20f, 11f, 13.5f), Rose), +fill(oval(36f, 23f, 11f, 13.5f), Blue), +fill(oval(25f, 14f, 11f, 13.5f), Green), +line("M19 9q1 -4 4 -5M7 15q1 -4 4 -5M31 18q1 -4 4 -5", Color.White, 2.2f, .7f), +fill(rect(16f, 78f, 16f, 6f, 2f), Gold)), .12f),
    ground = Color(0xFFC96A5C),
    figure = art(
        sit(46f, 100f, .92f), +fill("M34 20L47 -4L60 20Q47 25 34 20Z", BlueDark), +line("M40 10l10 4M37 16l15 5", Gold, 2.8f), +fill(oval(47f, -3f, 4f), Red),
        arm("M66 84Q76 80 73 68", 73f, 68f), +line("M74 74L68 56", Line, 5f), +fill(oval(66.5f, 51f, 6.6f, 7.4f), Color(0xFF93A0AB)), +line("M61 49l10 -3M62 54l10 -3", Color(0xFF6B7686), 1.4f), +fill(rect(8f, 22f, 4f, 4f), Rose), +fill(rect(84f, 30f, 4f, 4f), Green), +fill(oval(12f, 48f, 2f) + oval(90f, 52f, 2f) + oval(78f, 14f, 2f), Red),
    ),
)

/** 学期手账：摊着的手账贴满照片，只在照片里有猫。 */
private val JournalScene = scene(
    Peach,
    SkinLayer(box(70f, 44f, +line("M0 3Q35 15 70 3", Color(0xFFEBC4A0), 1.4f), +fill("M12 8l19 3l-3 22l-19 -3Z", Paper), +fill("M13.500 11l14 2.200l-2 13l-14 -2.200Z", Color(0xFFBFDDE8)), +fill("M42 11l19 -3l3 22l-19 3Z", Paper), +fill("M44 13.500l14 -2.200l2 13l-14 2.200Z", Color(0xFFF7D37A)), +fill(rect(20f, 6f, 4f, 7f, 1f) + rect(49f, 6f, 4f, 7f, 1f), WoodDark)), 42f, LayerEdge.TOP, x = .5f, minSide = 130f),
    panels(Color(0xFFFBDCBE), Color(0xFFF3CBA2), 30f), Planks,
    prop(40f, box(56f, 42f, +fill(rect(2f, 9f, 50f, 33f, 6f), Color(0xFF5E5148)), +fill(rect(2f, 15f, 50f, 9f), Color(0xFFEFE0CC)), +fill(rect(16f, 3f, 22f, 9f, 3f), Color(0xFF5E5148)), +fill(oval(27f, 25f, 12f), Color(0xFFB9C3CC)), +fill(oval(27f, 25f, 8.5f), BlueDark), +fill(oval(24f, 22f, 2.6f), Color.White), +fill(oval(45f, 12f, 2.4f), Red), +fill(rect(6f, 11f, 7f, 4f, 1f), Gold))),
    ground = Color(0xFFD9A66C),
    figure = art(
        +fill(rect(0f, 26f, 100f, 74f, 6f), Rose), +fill("M4 30Q28 24 50 33V96Q28 88 4 94Z", Paper), +fill("M96 30Q72 24 50 33V96Q72 88 96 94Z", Color(0xFFFBF3E6)), +line("M50 33V96", PaperEdge, 2f),
        +fill("M10 38L39 35L42 66L13 69Z", Color.White), +fill("M13 41L36.500 38.500L38.500 59L15 61.500Z", Color(0xFFCFE6EC)), cat(26f, 52f, .27f), +fill(rect(18f, 33f, 14f, 6f), Gold, .85f), +line("M12 76h28M12 83h20", PaperEdge, 2.8f),
        +line("M59 41h28M59 49h22", PaperEdge, 2.8f), +fill("M60 58L86 56L88 80L62 82Z", Color.White), +fill("M63 61L83.500 59.500L85 74L64.500 75.500Z", Color(0xFFF7D9A0)), +fill("M64.300 73C70 64 75 70 78 66L84.500 70L85 74L64.500 75.500Z", Green), +fill(oval(78f, 63.5f, 2.6f), Red), +fill(rect(69f, 53.5f, 12f, 5f), Pink, .9f),
        +line("M40 100L88 12", Gold, 6f), +line("M85 17L88 12", Red, 6f), print(16f, 90f, .4f, Rose),
    ),
)
