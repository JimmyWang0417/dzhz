package com.xjtu.toolbox.home

import io.github.dzhz.ui.board.CardColors
import com.xjtu.toolbox.ui.skin.AppSkins
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.xjtu.toolbox.nav.AppRoute

private data class VividPair(val light: Color, val dark: Color, val labelLight: Color)

/** 按功能配色，同组相邻错开色相。 */
private val VIVID_PALETTE: Map<String, VividPair> = mapOf(
    // ── 教务与课程 ──
    AppRoute.Schedule.id to VividPair(Color(0xFF2B76FF), Color(0xFF60A5FA), Color(0xFF1D56C8)),
    AppRoute.Lms().id to VividPair(Color(0xFF5B5FEF), Color(0xFF818CF8), Color(0xFF4346C4)),
    AppRoute.SchoolCourse.id to VividPair(Color(0xFF06B6D4), Color(0xFF22D3EE), Color(0xFF0E7490)),
    AppRoute.Attendance.id to VividPair(Color(0xFF10B981), Color(0xFF34D399), Color(0xFF047857)),
    AppRoute.Iclassface.id to VividPair(Color(0xFF14B8A6), Color(0xFF2DD4BF), Color(0xFF0F766E)),
    AppRoute.JwappScore.id to VividPair(Color(0xFFF59E0B), Color(0xFFFBBF24), Color(0xFFB45309)),
    AppRoute.Judge.id to VividPair(Color(0xFF9333EA), Color(0xFFC084FC), Color(0xFF7E22CE)),
    AppRoute.DegreeProgress.id to VividPair(Color(0xFF0EA5E9), Color(0xFF38BDF8), Color(0xFF0369A1)),
    AppRoute.Transcript.id to VividPair(Color(0xFFF43F5E), Color(0xFFFB7185), Color(0xFFBE123C)),
    AppRoute.TermReport.id to VividPair(Color(0xFFFB923C), Color(0xFFFDBA74), Color(0xFFC2410C)),
    AppRoute.SsActivity.id to VividPair(Color(0xFFEC4899), Color(0xFFF472B6), Color(0xFFBE185D)),

    // ── 资料与自习 ──
    AppRoute.EmptyRoom.id to VividPair(Color(0xFF0891B2), Color(0xFF22D3EE), Color(0xFF0E7490)),
    AppRoute.Jiaocai.id to VividPair(Color(0xFFF97316), Color(0xFFFB923C), Color(0xFFC2410C)),
    AppRoute.Jiaocai1.id to VividPair(Color(0xFF8B5CF6), Color(0xFFA78BFA), Color(0xFF6D28D9)),
    AppRoute.Library.id to VividPair(Color(0xFF059669), Color(0xFF34D399), Color(0xFF047857)),
    AppRoute.Zyxf.id to VividPair(Color(0xFFE11D48), Color(0xFFFB7185), Color(0xFFBE123C)),

    // ── 校园生活 ──
    AppRoute.CampusCard.id to VividPair(Color(0xFF16A34A), Color(0xFF4ADE80), Color(0xFF15803D)),
    AppRoute.PaymentCode.id to VividPair(Color(0xFF0D9488), Color(0xFF2DD4BF), Color(0xFF0F766E)),
    AppRoute.Coupon.id to VividPair(Color(0xFFEA580C), Color(0xFFFB923C), Color(0xFFC2410C)),
    AppRoute.Notification.id to VividPair(Color(0xFFEF4444), Color(0xFFF87171), Color(0xFFDC2626)),
    AppRoute.CampusMap().id to VividPair(Color(0xFF0F9D8A), Color(0xFF45C9B5), Color(0xFF0B7668)),
    AppRoute.CampusBus.id to VividPair(Color(0xFF2563EB), Color(0xFF60A5FA), Color(0xFF1D4ED8)),
    AppRoute.SchoolCalendar.id to VividPair(Color(0xFFD946EF), Color(0xFFE879F9), Color(0xFFA21CAF)),
    AppRoute.Venue.id to VividPair(Color(0xFF4F46E5), Color(0xFF818CF8), Color(0xFF4338CA)),
    AppRoute.Fitness.id to VividPair(Color(0xFF65A30D), Color(0xFFA3E635), Color(0xFF4D7C0F)),
    AppRoute.YellowPage.id to VividPair(Color(0xFFD97706), Color(0xFFFBBF24), Color(0xFFB45309)),
    AppRoute.Faculty.id to VividPair(Color(0xFF0284C7), Color(0xFF38BDF8), Color(0xFF0369A1)),

    // ── 工具与娱乐 ──
    AppRoute.Agent.id to VividPair(Color(0xFF7C3AED), Color(0xFFA78BFA), Color(0xFF6D28D9)),
    AppRoute.Community.id to VividPair(Color(0xFFCA8A04), Color(0xFFFACC15), Color(0xFFA16207)),
    AppRoute.WebVpnConverter.id to VividPair(Color(0xFF64748B), Color(0xFF94A3B8), Color(0xFF475569)),
    // 学校链接：亮青 #24F0EA——深浅色都用原色（原来深色提亮成 #5CF5F0 偏白偏绿，已弃用）；浅色标签取深青保对比
    AppRoute.SchoolLinks.id to VividPair(Color(0xFF24F0EA), Color(0xFF24F0EA), Color(0xFF086E6A)),
    // 官方服务：紫 #5D4EA8——深浅色都用原色（原来深色提亮成 #A99BE8 发灰，已弃用）
    AppRoute.OfficialServices().id to VividPair(Color(0xFF5D4EA8), Color(0xFF5D4EA8), Color(0xFF4C3F8E)),
    AppRoute.Match.id to VividPair(Color(0xFFDB2777), Color(0xFFF9A8D4), Color(0xFF9D174D)),
    AppRoute.Games.id to VividPair(Color(0xFFFF5722), Color(0xFFFF8A65), Color(0xFFD84315)),
    AppRoute.GameXiangqi.id to VividPair(Color(0xFFDC2626), Color(0xFFF87171), Color(0xFFB91C1C)),
)

/** 卡片着色与水印用色。内置路由取色板；插件声明的颜色原样保留（深色下提亮）。 */
internal fun homeCardVividColor(key: String, fallback: Color, dark: Boolean): Color {
    skinTileColor(key, dark)?.let { return it }
    val preset = VIVID_PALETTE[key] ?: return if (dark) lerp(fallback, Color.White, 0.22f) else fallback
    return if (dark) preset.dark else preset.light
}

/** 主题只给五类颜色：同一类功能一个色，整页不再是三十多种颜色。插件不在目录里，保留它自己声明的。 */
private fun skinTileColor(key: String, dark: Boolean): Color? {
    val tiles = AppSkins.current?.look?.tiles ?: return null
    val category = CATEGORY_OF[key] ?: return null
    return (if (dark) tiles.dark else tiles.light).getOrNull(
        when (category) {
            ServiceCategory.CLASS -> 0
            ServiceCategory.STUDY -> 1
            ServiceCategory.LIFE -> 2
            ServiceCategory.TOOL -> 3
            ServiceCategory.PLAY -> 4
        },
    )
}

private val CATEGORY_OF: Map<String, ServiceCategory> by lazy { AppServices.all.associate { it.route.id to it.category } }

/** 卡片内小标题用色：浅色下取更深一档保对比。 */
internal fun homeCardLabelColor(key: String, fallback: Color, dark: Boolean): Color {
    skinTileColor(key, dark)?.let { return it }
    val preset = VIVID_PALETTE[key] ?: return if (dark) lerp(fallback, Color.White, 0.30f) else fallback
    return if (dark) preset.dark else preset.labelLight
}

/** 卡片组用的颜色，明暗各一份。 */
internal fun homeCardColors(key: String, fallback: Color): CardColors = CardColors(
    light = homeCardVividColor(key, fallback, dark = false),
    dark = homeCardVividColor(key, fallback, dark = true),
    label = homeCardLabelColor(key, fallback, dark = false),
    labelDark = homeCardLabelColor(key, fallback, dark = true),
)
