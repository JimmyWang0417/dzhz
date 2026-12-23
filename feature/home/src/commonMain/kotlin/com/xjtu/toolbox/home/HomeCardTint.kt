package com.xjtu.toolbox.home

import com.xjtu.toolbox.ui.skin.AppSkins
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.AppRoute
import top.yukonga.miuix.kmp.squircle.squircleClip

/** 首页板块卡片的轻着色与水印图标参数。 */
internal data class HomeCardTintSpec(
    /** 整卡左上角着色透明度。 */
    val tintTopAlpha: Float,
    /** 整卡右下角着色透明度。 */
    val tintBottomAlpha: Float,
    /** 右下角水印图标透明度。 */
    val watermarkAlpha: Float,
    /**
     * 着色按正片叠底画（有色玻璃：只吸收光，背景的明暗细节原样透出来），不是往上盖一层半透明颜色。
     * 盖色越浓越像不透明的塑料片，淡了又发灰；染色可以把颜色给足而不糊住背景。
     */
    val multiply: Boolean = false,
)

/** 实底与壁纸玻璃都铺一层同色渐变；浅色玻璃上按染色画，颜色给足。 */
internal fun homeCardTintSpec(dark: Boolean, glass: Boolean): HomeCardTintSpec = when {
    glass && !dark -> HomeCardTintSpec(tintTopAlpha = 0.14f, tintBottomAlpha = 0.38f, watermarkAlpha = 0.46f, multiply = true)
    glass -> HomeCardTintSpec(tintTopAlpha = 0.09f, tintBottomAlpha = 0.20f, watermarkAlpha = 0.42f)
    dark -> HomeCardTintSpec(tintTopAlpha = 0.08f, tintBottomAlpha = 0.18f, watermarkAlpha = 0.40f)
    else -> HomeCardTintSpec(tintTopAlpha = 0.07f, tintBottomAlpha = 0.16f, watermarkAlpha = 0.34f)
}

/** 实底卡片的描边：统一中性色，不随功能变色。 */
internal fun homeCardHairline(ink: Color, dark: Boolean): Color = ink.copy(alpha = if (dark) 0.10f else 0.07f)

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
    AppRoute.OfficialServices.id to VividPair(Color(0xFF5D4EA8), Color(0xFF5D4EA8), Color(0xFF4C3F8E)),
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
    val tiles = AppSkins.current?.tiles ?: return null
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

/** 水印图标边长（dp）：短边的一半，经典分类卡约 30dp，1×1 约 38dp，大卡封顶 64dp。 */
internal fun homeCardWatermarkSizeDp(widthDp: Float, heightDp: Float): Float {
    val minSide = minOf(widthDp, heightDp)
    if (minSide <= 0f) return 36f
    return (minSide * 0.5f).coerceIn(30f, 64f)
}

/**
 * 卡片基底之上、文字之下的一层：淡同色渐变 + 右下角水印图标（略微探出边缘被裁掉）。
 * 单趟 `drawBehind`，不用 BoxWithConstraints：经典分类卡在 `IntrinsicSize.Min` 的 Row 里，子组合会崩。
 */
@Composable
internal fun HomeCardTintOverlay(
    icon: ImageVector,
    color: Color,
    dark: Boolean,
    glass: Boolean,
    cornerRadius: Dp,
    useSquircle: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val spec = homeCardTintSpec(dark = dark, glass = glass)
    val painter = rememberVectorPainter(icon)
    // 主题的图标是完整的线条画：整枚露出来、不铺同色渐变
    val skinned = AppSkins.current?.tiles != null
    val clipModifier = if (useSquircle) Modifier.squircleClip(cornerRadius) else Modifier.clip(RoundedCornerShape(cornerRadius))
    Spacer(
        modifier = modifier
            .then(clipModifier)
            .drawBehind {
                if (skinned) {
                    val side = (homeCardWatermarkSizeDp(size.width / density, size.height / density) * 0.8f).coerceIn(24f, 46f).dp.toPx()
                    val edge = 9.dp.toPx()
                    translate(left = size.width - side - edge, top = size.height - side - edge) {
                        with(painter) { draw(size = Size(side, side), alpha = 0.92f, colorFilter = ColorFilter.tint(color)) }
                    }
                    return@drawBehind
                }
                if (spec.tintBottomAlpha > 0f) {
                    val top = if (spec.multiply) lerp(Color.White, color, spec.tintTopAlpha) else color.copy(alpha = spec.tintTopAlpha)
                    val bottom = if (spec.multiply) lerp(Color.White, color, spec.tintBottomAlpha) else color.copy(alpha = spec.tintBottomAlpha)
                    drawRect(
                        brush = Brush.linearGradient(0f to top, 1f to bottom, start = Offset.Zero, end = Offset(size.width, size.height)),
                        blendMode = if (spec.multiply) BlendMode.Multiply else BlendMode.SrcOver,
                    )
                    // 染色只会吸光：压在深色背景上的卡再薄薄盖一层同色，颜色才立得住
                    if (spec.multiply) {
                        drawRect(
                            brush = Brush.linearGradient(
                                0f to color.copy(alpha = spec.tintTopAlpha * 0.25f),
                                1f to color.copy(alpha = spec.tintBottomAlpha * 0.25f),
                                start = Offset.Zero,
                                end = Offset(size.width, size.height),
                            ),
                        )
                    }
                }
                val wm = homeCardWatermarkSizeDp(size.width / density, size.height / density).dp.toPx()
                translate(left = size.width - wm * 0.86f, top = size.height - wm * 0.86f) {
                    with(painter) {
                        draw(size = Size(wm, wm), alpha = spec.watermarkAlpha, colorFilter = ColorFilter.tint(color))
                    }
                }
            },
    )
}
