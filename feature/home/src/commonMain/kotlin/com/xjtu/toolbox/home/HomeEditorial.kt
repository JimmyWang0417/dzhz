// 两种首页（经典布局 HomeClassicScreen、卡片组 HomeCardGroupScreen）共用的部分：
// 刊头（EditorialMasthead）、头卡（HeroBriefing / HeroWallpaper / HeroLook）、入口行（HomeServiceRow）、
// 配色与几个尺寸常量。经典布局独有的版面在 HomeClassicScreen.kt。
package com.xjtu.toolbox.home

import com.xjtu.toolbox.ui.theme.AppFontFamily
import com.xjtu.toolbox.ui.input.appSinkFeedback
import com.xjtu.toolbox.ui.input.appCombinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.components.HeroAppearance
import com.xjtu.toolbox.ui.components.HeroAppearanceDialog
import com.xjtu.toolbox.ui.components.HeroAppearanceRevision
import com.xjtu.toolbox.ui.components.HeroCustomBackground
import com.xjtu.toolbox.ui.components.HeroCustomScrim
import com.xjtu.toolbox.ui.components.HeroForestBackground
import com.xjtu.toolbox.ui.components.HeroForestScrim
import com.xjtu.toolbox.ui.components.HeroPixelBackground
import com.xjtu.toolbox.ui.components.HeroPixelScrim
import com.xjtu.toolbox.ui.components.LiquidBackground
import com.xjtu.toolbox.ui.components.tabTitleSwipe
import com.xjtu.toolbox.ui.theme.Editorial
import com.xjtu.toolbox.bulletin.HeroRowInk
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.ui.theme.serviceColor
import com.xjtu.toolbox.ui.theme.serviceColorOverride
import kotlinx.datetime.LocalDateTime
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 首页头卡的液体底：只留圆角裁切，不描边也不投影。
 * 着色器本体由 [LiquidBackground] 画，这一层只负责形状。
 */
@Composable
internal fun Modifier.liquidPaper(radius: Dp = EDITORIAL_RADIUS): Modifier =

    squircleClip(radius)

/** 刊头：问候与名字合成一行大字（与操作钮同高），下行日期、教学周与连接状态。 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun EditorialMasthead(
    greeting: String,
    name: String,
    dateLabel: String,
    weekNumber: Int,
    status: HomeStatusLine?,
    /** 预览频道版本 Badge（副标题那颗）；null = 不画。 */
    channelBadge: HomeChannelBadge?,
    onChannelBadgeTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ink = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val headline = if (name.isBlank()) greeting else "$greeting，$name"
    Row(
        modifier.fillMaxWidth()
            // 首页没有顶栏，整页唯一像「标题」的就是这行问候：左右划换模块落在它身上
            // （内容区里那些横划各有各的主人，见 `Modifier.tabTitleSwipe` 的说明）。
            // 走统一入口：只有首页作为底栏上的一格时才挂
            .tabTitleSwipe()
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            // 40dp 是 30sp/38sp 刊头在 1x 下的行高；字号放大后行高要跟着长，
            // 否则「晚上好」的顶会被这一行切掉（#622）
            Row(
                Modifier.fillMaxWidth().heightIn(min = 40.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    headline,
                    style = Editorial.masthead.copy(fontSize = 30.sp, lineHeight = 38.sp),
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
            // 右侧状态行先分宽度（固定在首行），左侧日期 / 教学周 / Badge 用剩余宽度自动换行：
            // 大字号窄屏下状态不再被挤成 0 宽（#723 讨论）
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 20.dp),
                verticalAlignment = Alignment.Top,
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(dateLabel, fontSize = 12.sp, color = muted, maxLines = 1)
                    if (weekNumber in 1..MAX_TEACHING_WEEK) {
                        Text(
                            "第 $weekNumber 周",
                            fontSize = 12.sp,
                            color = if (LocalIsDarkTheme.current) lerp(MASTHEAD_WEEK_RED, ink, 0.35f) else MASTHEAD_WEEK_RED,
                            maxLines = 1,
                        )
                    }
                    if (channelBadge != null) {
                        // 和日期文字同一条中线：FlowRow 默认顶对齐，胶囊自带内边距会看着往下沉
                        HomeChannelBadgePill(channelBadge, onChannelBadgeTap, Modifier.align(Alignment.CenterVertically))
                    }
                }
                if (status != null) {
                    Spacer(Modifier.width(12.dp))
                    Box(
                        modifier = Modifier.heightIn(min = 20.dp).align(Alignment.Top),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        HeroStatusLine(status)
                    }
                }
            }
        }
    }
}

/** 头卡的外观与配色：设置页与首页各读一份，靠 revision / 深浅模式在别处改完之后重新读盘。 */
internal class HeroLook(
    val store: SettingsStore,
    val dark: Boolean,
    val appearance: HeroAppearance,
    val ink: Color,
    val muted: Color,
    val accent: Color,
    val rule: Color,
)

@Composable
internal fun rememberHeroLook(): HeroLook {
    val store = remember { SettingsStore() }
    val dark = LocalIsDarkTheme.current
    val appearance = remember(HeroAppearanceRevision.current, dark) { HeroAppearance.read(store, dark) }
    // 纯色模式没挑过色时铺的就是主题色，所以字色也得按「实际那个底」算
    val ink = appearance.contentColorOn(MiuixTheme.colorScheme.primary)
    return HeroLook(
        store, dark, appearance, ink,
        muted = ink.copy(alpha = 0.78f),
        accent = if (ink == Color.White) LiquidCardAccent else ink.copy(alpha = 0.8f),
        rule = ink.copy(alpha = 0.18f),
    )
}

/**
 * 头卡里的次要信息合成一行小字：考试和待办各占一段、各自可点（长按设置卡片外观）。
 * 「下一项」才是头卡的主角，这两样以前各占一整行、中间再隔横线，把主角挤小了。
 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun HeroGlanceLine(
    exam: HomeGlanceItem?,
    inbox: HomeInboxSummary?,
    look: HeroLook,
    onExam: () -> Unit,
    onInbox: () -> Unit,
    onLongClick: () -> Unit,
) {
    if (exam == null && inbox == null) return
    // 点待办那段打开收纳页：ROM 支持时从这一段一镜到底
    val origin = com.xjtu.toolbox.nav.rememberSeamlessOrigin(0.dp)
    val small = TextStyle(fontFamily = AppFontFamily, fontSize = com.xjtu.toolbox.ui.theme.AppFontSize.Footnote, lineHeight = 16.sp)
    @Composable
    fun Segment(label: String, text: String, modifier: Modifier, onClick: () -> Unit) = Row(
        modifier
            .appCombinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = appSinkFeedback(),
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = "设置卡片外观",
            )
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = small, color = look.muted)
        Spacer(Modifier.width(6.dp))
        Text(text, style = small, color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        exam?.let {
            Segment(it.label, it.value, Modifier.weight(1f, fill = false), onExam)
        }
        if (exam != null && inbox != null) {
            Text("·", style = small, color = look.muted, modifier = Modifier.padding(horizontal = 8.dp))
        }
        inbox?.let { summary ->
            val text = listOfNotNull(
                summary.nextTodo,
                summary.todoCount.takeIf { it > 0 }?.let { "$it 项" },
            ).joinToString(" · ").ifEmpty { "去收纳里看看" }
            Segment("待办", text, Modifier.weight(1f, fill = false).then(origin.modifier)) {
                origin.open(AppRoute.Inbox, onInbox)
            }
        }
    }
}

/**
 * 头卡正文（经典布局与卡片组布局共用）：要紧公告 → 下一项（放大）→ 考试与待办一行小字 → 普通公告 / 小贴士。
 * 行与行之间用留白分开，不画横线；普通公告多于一条时只露第一条，其余折成「还有 N 条公告」。
 */
@Composable
internal fun HeroBriefing(
    host: HomeHost,
    look: HeroLook,
    nextUp: HomeNextUp?,
    exam: HomeGlanceItem?,
    inbox: HomeInboxSummary?,
    onConfigure: () -> Unit,
    urgent: List<com.xjtu.toolbox.bulletin.Bulletin> = emptyList(),
    routine: List<com.xjtu.toolbox.bulletin.Bulletin> = emptyList(),
    tip: (@Composable () -> Unit)? = null,
) {
    val rowInk = remember(look.ink, look.muted, look.rule) { HeroRowInk(look.ink, look.muted, look.rule) }
    val notices: @Composable (List<com.xjtu.toolbox.bulletin.Bulletin>) -> Unit = { list ->
        com.xjtu.toolbox.bulletin.BulletinNoticePanel(
            bulletins = list,
            onTap = host::onBulletinTap,
            // 「查看详情」走一镜到底：面板自己登记起点矩形，宿主决定走 KIT 还是 Compose 放大
            onDetail = host::onBulletinDetail,
            onDismiss = host::onBulletinDismiss,
            embedded = rowInk,
        )
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        if (urgent.isNotEmpty()) notices(urgent)
        nextUp?.let {
            EditorialNextUpLead(it, look.ink, look.muted, look.accent, onLongClick = onConfigure) {
                it.route?.let(host::onRoute) ?: host.onProfile()
            }
        }
        HeroGlanceLine(
            exam, inbox, look,
            onExam = { host.onRoute(AppRoute.Schedule) },
            onInbox = { host.onRoute(AppRoute.Inbox) },
            onLongClick = onConfigure,
        )
        when {
            routine.size > 1 -> {
                var all by remember { mutableStateOf(false) }
                notices(if (all) routine else routine.take(1))
                if (!all) {
                    Text(
                        "还有 ${routine.size - 1} 条公告",
                        style = TextStyle(fontFamily = AppFontFamily, fontSize = com.xjtu.toolbox.ui.theme.AppFontSize.Footnote, lineHeight = 16.sp),
                        color = look.muted,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = appSinkFeedback(),
                            ) { all = true }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
            }
            routine.isNotEmpty() -> notices(routine)
            tip != null -> tip()
        }
    }
}

/** 头卡「设置卡片外观」弹窗：应用后落盘，并可转去主页设置。 */
@Composable
internal fun HeroAppearanceDialogHost(
    host: HomeHost,
    look: HeroLook,
    nextStartAt: LocalDateTime?,
    examSoon: Boolean,
    onDismiss: () -> Unit,
) {
    HeroAppearanceDialog(
        current = look.appearance,
        nextStartAt = nextStartAt,
        examSoon = examSoon,
        onDismiss = onDismiss,
        onApply = {
            it.save(look.store, look.dark)
            onDismiss()
        },
        // 经典布局没有长按进主页设置的入口，从这里转过去（#434）：这边立刻关，那边立刻开
        onOpenHomeSettings = if (host.hasHomeSettings) {
            {
                onDismiss()
                host.onOpenHomeSettings()
            }
        } else {
            null
        },
    )
}

/** 头卡的背景（含承字的暗色罩）；小组件的玻璃壁纸也用它，两处始终同款。 */
@Composable
internal fun HeroWallpaper(
    appearance: HeroAppearance,
    mood: com.xjtu.toolbox.ui.components.LiquidMood,
    animated: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        when (appearance.background) {
            "solid" -> Box(Modifier.matchParentSize().background(appearance.solidColorOn(MiuixTheme.colorScheme.primary)))
            "forest" -> {
                HeroForestBackground(Modifier.matchParentSize())
                Box(Modifier.matchParentSize().background(HeroForestScrim))
            }
            "pixel" -> {
                HeroPixelBackground(Modifier.matchParentSize(), animated = animated)
                Box(Modifier.matchParentSize().background(HeroPixelScrim))
            }
            "custom" -> {
                HeroCustomBackground(
                    imageData = appearance.imageData,
                    modifier = Modifier.matchParentSize(),
                    blur = appearance.imageBlur,
                    brightness = appearance.imageBrightness,
                )
                Box(Modifier.matchParentSize().background(HeroCustomScrim))
            }
            else -> {
                LiquidBackground(
                    colors = mood.colors, seed = mood.seed, speed = mood.speed, crease = mood.crease,
                    animated = mood.animated && animated,
                    modifier = Modifier.matchParentSize(),
                )
                Box(Modifier.matchParentSize().background(LiquidCardScrim))
            }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun EditorialNextUpLead(
    nextUp: HomeNextUp,
    ink: Color,
    muted: Color,
    accent: Color,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
) {
    val timeLabel = nextUp.timeLabel

    Column(
        Modifier
            .fillMaxWidth()
            .appCombinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = appSinkFeedback(),
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = "设置卡片外观",
            )
            .padding(horizontal = 16.dp, vertical = 15.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(5.dp)
                    .background(
                        if (timeLabel != null) accent else muted.copy(alpha = 0.45f),
                        CircleShape,
                    )
            )
            Spacer(Modifier.width(7.dp))
            Text(
                if (timeLabel != null) "接下来" else "我的日程",
                style = Editorial.kicker.copy(fontSize = 11.sp, letterSpacing = 1.6.sp),
                color = muted,
                modifier = Modifier.weight(1f),
            )
            if (!nextUp.eta.isNullOrBlank()) {
                Text(
                    nextUp.eta,
                    style = TextStyle(fontFamily = AppFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        letterSpacing = 0.5.sp,
                    ),
                    color = ink,
                    modifier = Modifier
                        .background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = muted.copy(alpha = 0.6f),
                modifier = Modifier.size(16.dp),
            )
        }

        Spacer(Modifier.height(10.dp))

        if (timeLabel != null) {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(horizontalAlignment = Alignment.Start) {
                    Text(
                        timeLabel,
                        style = Editorial.figure.copy(
                            fontSize = com.xjtu.toolbox.ui.theme.AppFontSize.Display,
                            lineHeight = 38.sp,
                            fontWeight = FontWeight.Normal,
                        ),
                        color = ink,
                    )
                    if (!nextUp.timeCaption.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            nextUp.timeCaption,
                            style = MiuixTheme.textStyles.footnote2,
                            color = muted,
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
                Box(
                    Modifier
                        .width(0.6.dp)
                        .fillMaxHeight()
                        .padding(vertical = 2.dp)
                        .background(ink.copy(alpha = 0.18f))
                )
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        nextUp.title,
                        style = TextStyle(fontFamily = AppFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = com.xjtu.toolbox.ui.theme.AppFontSize.Title,
                            lineHeight = 26.sp,
                            letterSpacing = 0.4.sp,
                        ),
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!nextUp.detail.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            nextUp.detail,
                            style = MiuixTheme.textStyles.footnote1,
                            color = muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    nextUp.icon,
                    contentDescription = null,
                    tint = muted.copy(alpha = 0.85f),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        nextUp.title,
                        style = TextStyle(fontFamily = AppFontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 16.sp,
                            lineHeight = 22.sp,
                            letterSpacing = 0.4.sp,
                        ),
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!nextUp.detail.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            nextUp.detail,
                            style = MiuixTheme.textStyles.footnote2,
                            color = muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** 首页服务条目。 */
@androidx.compose.runtime.Immutable
internal data class HomeServiceRow(
    val key: String,
    val icon: ImageVector,
    val title: String,
    val subtitle: String = "",
    val color: Color,
    val onClick: () -> Unit,
    /** 这一块的几何起点交给宿主：ROM 支持 SharedViewKit 时走独立 Activity 的系统转场。 */
    val onSeamlessClick: ((SeamlessCardSource) -> Unit)? = null,
    val stat: String? = null,
    val statDetail: String? = null,
    val tone: HomeTone = HomeTone.NORMAL,
    /** 大尺寸小组件里列的明细（最近几笔、今天的课……）。 */
    val lines: List<HomeLine> = emptyList(),
    /** 点明细里带链接的一条（网址、`tel:`、`app:`、`agent:`）；null = 明细不可点。 */
    val onLink: ((String) -> Unit)? = null,
    /**
     * 卡片上那行大字用 [title] 而不是 [subtitle]。
     *
     * 内置功能是「小字名字 + 大字状态/说明」；插件页没有状态可给，大字就该是**页面标题**，
     * 小字写插件名（见 `HomeTileBoard` 的 TileHero）。
     */
    val heroIsTitle: Boolean = false,
) {
    /**
     * 卡片上那行小字。内置功能放名字；插件页放插件名——大字已经让给页面标题了，
     * 小字再写一遍页面名就成了「文字与样式 / 文字与样式」。
     */
    val labelText: String get() = if (heroIsTitle) subtitle else title
}

/**
 * 一个入口的配色：插件页自己声明了 `iconColor` 就用它，否则按路由取默认
 * （插件 dex 橙 / web 蓝，内置功能各有一色）。
 */
@Composable
internal fun serviceTint(service: AppService): Color =

    serviceColorOverride(service.colorHex) ?: serviceColor(service.route.id)

/** 首页各卡之间统一的间距。 */
internal val SECTION_GAP = 14.dp

/** 液体卡上承托白字的暗色罩：顶部稍重、中间最透、底部再压回来。 */
internal val LiquidCardScrim = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = 0.34f),
    0.45f to Color.Black.copy(alpha = 0.22f),
    1f to Color.Black.copy(alpha = 0.38f),
)

/** 液体卡上的发丝线：白线，比主题描边亮一档。 */

/** 液体卡上的暖色点缀，只用在小圆点和考试图标上，不承字。 */
internal val LiquidCardAccent = Color(0xFFFFB4A6)

/** 杂志版式的卡片圆角。 */
internal val EDITORIAL_RADIUS = 24.dp

/** 教学周超过这个数就不显示（假期或学期没对上）。 */
internal const val MAX_TEACHING_WEEK = 25

/** 刊头「第 N 周」的朱砂红；深色模式在调用处向正文色混白提亮。 */
private val MASTHEAD_WEEK_RED = Color(0xFFB2362B)

/** `¥42.50` —— 自己拼两位小数。 */
internal fun yuanText(value: Float): String {
    val cents = (value * 100 + 0.5).toLong()
    return "¥${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
}
