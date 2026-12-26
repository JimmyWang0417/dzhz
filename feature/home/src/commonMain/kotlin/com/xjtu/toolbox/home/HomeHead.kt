// 首页头部（两种首页布局共用）：铺满顶端的头图、问好那一行、大卡加小行、点开的「接下来」弹层。
// 显示什么由 HomeHeadline.kt 的规则定，这里只管画。
package com.xjtu.toolbox.home

import androidx.compose.runtime.collectAsState
import com.xjtu.toolbox.ui.rememberCampusNow
import com.xjtu.toolbox.weather.CampusWeatherStore
import kotlin.time.Clock

import com.xjtu.toolbox.ui.effect.BlurRevealText
import com.xjtu.toolbox.ui.skin.AppSkins
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.outlined.Place
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.xjtu.toolbox.bulletin.BulletinNoticePanel
import com.xjtu.toolbox.bulletin.bulletinLevelLabel
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.tips.HomeTipPanel
import com.xjtu.toolbox.tips.Tip
import com.xjtu.toolbox.ui.LocalShellChromeHidden
import com.xjtu.toolbox.ui.components.HeroFrame
import com.xjtu.toolbox.ui.components.HeroFrames
import com.xjtu.toolbox.ui.components.HeroPicture
import com.xjtu.toolbox.ui.components.LiquidMood
import com.xjtu.toolbox.ui.components.heroFadeMask
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.ui.components.LocalWallpaperGlass
import com.xjtu.toolbox.ui.components.TextLink
import com.xjtu.toolbox.ui.components.WallpaperGlass
import com.xjtu.toolbox.ui.components.cardFrostRadius
import com.xjtu.toolbox.ui.components.liquidGlass
import com.xjtu.toolbox.ui.components.liquidGlassFill
import com.xjtu.toolbox.ui.components.rememberLiquidMood
import com.xjtu.toolbox.ui.components.rememberWallpaperGlass
import com.xjtu.toolbox.ui.components.rememberWallpaperGlassLight
import com.xjtu.toolbox.ui.components.softGlass
import com.xjtu.toolbox.ui.components.tabTitleSwipe
import com.xjtu.toolbox.ui.components.wallpaperGlassRimAlpha
import com.xjtu.toolbox.ui.components.wallpaperGlassSupported
import com.xjtu.toolbox.ui.input.appCombinedClickable
import com.xjtu.toolbox.ui.input.appSinkFeedback
import com.xjtu.toolbox.ui.overlay.MorphSheet
import com.xjtu.toolbox.ui.overlay.morphSource
import com.xjtu.toolbox.ui.overlay.rememberElementAnchor
import com.xjtu.toolbox.ui.skin.skinHeroSubject
import com.xjtu.toolbox.ui.theme.AppFontFamily
import com.xjtu.toolbox.ui.theme.Editorial
import com.xjtu.toolbox.ui.theme.LightStatusBarIcons
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.util.WEEKDAY_NAMES_ZH
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.LocalDateTime
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 头图从大卡底下继续往下铺多远：盖过第一组的标题，在第一排功能卡后面淡完。
 * 图靠铺得远变大，不靠在内容之间留空。
 */
private val HEAD_REACH = 168.dp

/** 大卡底下这一截还是完整的头图，第一组的标题落在里面，之后才开始变淡。 */
private val HEAD_SOLID = 62.dp

/** 大卡离问好多远。 */
private val HEAD_GAP = 14.dp

/** 压在头图上的那一组（每列的第一组）：标题用 [ink]，卡片底铺成不透明的，不让头图从卡片里透出来。 */
internal class HeadOverlap(val ink: Color)

internal val LocalHeadOverlap = staticCompositionLocalOf<HeadOverlap?> { null }

/** 会动的头图糊多少：液体的折痕、像素的格子透过来像脏东西，要糊到只剩颜色。 */
private val HEAD_LIVE_BLUR = 20.dp

private val HEAD_CARD_RADIUS = 24.dp

/** 大卡、小行右端的箭头离卡边都是这么远。 */
private val HEAD_CARD_END = 14.dp

/**
 * 头部的共享状态：头图画在滚动内容**后面**，靠这里的量跟着内容走——
 * 往上滑时一起滚走；下拉时从顶边中点等比放大，正好补上内容让出来的那一截。
 */
@Stable
internal class HeadStage(val scroll: ScrollState) {
    /** 头部内容（含状态栏留白）的宽、高。 */
    var widthPx by mutableIntStateOf(0)
    var heightPx by mutableIntStateOf(0)

    /** 大卡在头部里的位置；空的 = 这会儿没有大卡。裁剪头图时要标出来。 */
    var card by mutableStateOf(Rect.Zero)
    internal var headCoords: LayoutCoordinates? = null

    /** 问好两行的高度：下拉的刷新圈从它下面出来。 */
    var greetingPx by mutableIntStateOf(0)

    /** 整页内容此刻被下拉推下去多少。 */
    var pullPx by mutableFloatStateOf(0f)
        private set

    private var root: LayoutCoordinates? = null

    /** 挂在不随下拉移动的外层。 */
    val rootModifier: Modifier = Modifier.onGloballyPositioned { root = it }

    /** 挂在下拉容器里、会被推下去的那一层。 */
    val pulledModifier: Modifier = Modifier.onGloballyPositioned { node ->
        val base = root?.takeIf { it.isAttached && node.isAttached } ?: return@onGloballyPositioned
        val next = base.localPositionOf(node, Offset.Zero).y.coerceAtLeast(0f)
        if (kotlin.math.abs(next - pullPx) > 0.5f || (next == 0f && pullPx != 0f)) pullPx = next
    }
}

/** 头部的外观：字用什么颜色、大卡用哪种玻璃。页面有没有壁纸都一样，头图往下淡进壁纸。 */
internal class HeadLook(
    val hero: HeroLook,
    val ink: Color,
    val muted: Color,
    /** 头图是静止的图片：抓一张快照给玻璃取样。 */
    val still: Boolean,
    /** 头图会动（液体、像素）：快照跟不上，玻璃贴现糊的那一层。 */
    val live: Boolean,
) {
    /** 字是浅色的：状态栏图标也要跟着变浅。 */
    val lightInk: Boolean get() = ink == Color.White

    /** 大卡的玻璃按深色那一档配：头图上是浅色字。 */
    val darkGlass: Boolean get() = ink.luminance() > 0.5f
}

@Composable
private fun rememberHeadLook(): HeadLook {
    val hero = rememberHeroLook()
    return HeadLook(
        hero = hero,
        ink = hero.ink,
        muted = hero.muted,
        still = hero.skin != null || hero.appearance.background in setOf("custom", "forest"),
        live = hero.skin == null && hero.appearance.background !in setOf("custom", "forest", "solid", "none"),
    )
}

/** 大卡玻璃的采样源：静止的头图用快照 [glass]，会动的用糊好的那一层 [frost]；没有头图时 [glass] 是整页背景的；纯色都没有。 */
internal class HeadGlass(val glass: WallpaperGlass?, val frost: Backdrop?, val capture: Modifier, val refraction: Boolean)

@Composable
private fun rememberHeadGlass(look: HeadLook, refraction: Boolean, page: WallpaperGlass?): HeadGlass {
    val layer = rememberGraphicsLayer()
    val glass = rememberWallpaperGlass(layer, enabled = look.still, frostRadius = cardFrostRadius(refraction))
    val source = rememberLayerBackdrop(layer, onDraw = glass.recordBackground).also { it.onRecorded = glass::markDirty }
    val frostLayer = rememberGraphicsLayer()
    val radius = with(LocalDensity.current) { HEAD_LIVE_BLUR.toPx() }
    remember(frostLayer, radius) { frostLayer.renderEffect = BlurEffect(radius, radius, TileMode.Clamp) }
    val frost = rememberLayerBackdrop(frostLayer, onDraw = RecordHead)
    val capture = remember(source, frost, glass, look.still, look.live) {
        when {
            look.still -> Modifier.layerBackdrop(source).onGloballyPositioned { glass.coordinates = it }
            look.live -> Modifier.layerBackdrop(frost)
            else -> Modifier
        }
    }
    return HeadGlass(if (look.hero.none) page else glass.takeIf { look.still }, frost.takeIf { look.live }, capture, refraction)
}

private val RecordHead: ContentDrawScope.() -> Unit = { drawContent() }

/** 一页首页的头部：滚动联动、外观、玻璃，以及「设置首页头图」弹窗开没开。 */
@Stable
internal class HomeHeadState(val stage: HeadStage, val look: HeadLook, val glass: HeadGlass, val mood: LiquidMood, private val appearance: MutableState<Boolean>) {
    var showAppearance by appearance
}

/** [refraction] 是用户的「液态折射」开关；[pageGlass] 是整页背景的玻璃源，没有头图时大卡用它。 */
@Composable
internal fun rememberHomeHead(host: HomeHost, scroll: ScrollState, refraction: Boolean, pageGlass: WallpaperGlass? = null): HomeHeadState {
    val stage = remember(scroll) { HeadStage(scroll) }
    val look = rememberHeadLook()
    val glass = rememberHeadGlass(look, refraction, pageGlass)
    val mood = rememberLiquidMood(host.nextUp?.startAt, examSoon = host.exam != null, appearance = look.hero.appearance)
    return HomeHeadState(stage, look, glass, mood, remember { mutableStateOf(false) })
}

/** 「设置首页头图」弹窗，长按大卡打开。 */
@Composable
internal fun HomeHeadAppearance(host: HomeHost, head: HomeHeadState) {
    if (!head.showAppearance) return
    HeroAppearanceDialogHost(
        host, head.look.hero, host.nextUp?.startAt, examSoon = host.exam != null,
        onDismiss = { head.showAppearance = false },
    )
}

/** 头图：铺满顶端，往下淡进页面背景。放在滚动容器后面，撑满同一块区域。 */
@Composable
internal fun HeadPicture(head: HomeHeadState, alpha: () -> Float = { 1f }) {
    val stage = head.stage
    val look = head.look
    val glass = head.glass
    val covered by remember(stage) { derivedStateOf { stage.scroll.value > stage.heightPx / 3 } }
    LightStatusBarIcons(look.lightInk && !covered && LocalPageVisible.current.value && LocalShellChromeHidden.current?.value != true)
    if (stage.heightPx == 0) return
    val density = LocalDensity.current
    val height = with(density) { stage.heightPx.toDp() } + HEAD_REACH
    val frame = with(density) {
        HeroFrame.of(
            Size(stage.widthPx.toFloat(), height.toPx()), stage.card,
            fade = (HEAD_REACH - HEAD_SOLID).toPx(), width = stage.widthPx.toDp(),
        )
    }
    // 没有头图时也照样报：从「无」改选图片，裁剪框要用
    LaunchedEffect(frame) { if (frame != null) HeroFrames.current = frame }
    if (look.hero.none) return
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer {
                this.alpha = alpha()
                val pull = stage.pullPx
                transformOrigin = TransformOrigin(0.5f, 0f)
                val s = if (size.height > 0f) (size.height + pull) / size.height else 1f
                scaleX = s
                scaleY = s
                translationY = -stage.scroll.value.toFloat()
                // 底部的渐隐要把头图连同罩层一起擦淡
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithCache {
                val fade = heroFadeMask(size.height - (HEAD_REACH - HEAD_SOLID).toPx(), size.height)
                onDrawWithContent {
                    drawContent()
                    drawRect(fade, blendMode = BlendMode.DstIn)
                }
            },
    ) {
        HeroPicture(
            look.hero.appearance, head.mood, Modifier.matchParentSize().then(glass.capture),
            animated = !head.showAppearance, skin = look.hero.skin,
        )
    }
}

/**
 * 周次与网络一行小字，下面是问好大字。小字和右上角按钮同一排，大字落在头图上。
 *
 * 有顶栏时画两份：顶栏里那份只管看（[touchable] = false），下拉时不动；滚动内容里同一位置放一份透明的，
 * 只管摸——从问好上起手照样能下拉、能滚，左右划切页、点网络状态也由它接。
 */
@Composable
internal fun HomeGreeting(
    host: HomeHost,
    look: HeadLook,
    modifier: Modifier = Modifier,
    touchable: Boolean = true,
    /** 小字那一排的高度，和顶栏等高才对得上按钮的中线。 */
    lineHeight: Dp = BAR_HEIGHT,
    /** 小字那一排右边让给按钮的宽度。 */
    lineEnd: Dp = 0.dp,
    /** 只占位置、不画出来的那一份传 false，不白跑出场。 */
    drawn: Boolean = true,
) {
    val name = host.greetingName
    val weatherLabel = if (host.showsCampusWeather) {
        val weather by CampusWeatherStore.snapshots.collectAsState()
        val minute = rememberCampusNow()
        remember(weather, minute) {
            weather?.takeIf { it.isUsable(Clock.System.now()) }?.current?.label
        }
    } else null
    val greeting = AppSkins.greeting()
    val bright = look.lightInk || LocalIsDarkTheme.current
    Column(modifier.then(if (touchable) Modifier.tabTitleSwipe() else Modifier.clearAndSetSemantics {})) {
        Row(Modifier.heightIn(min = lineHeight).padding(end = lineEnd), verticalAlignment = Alignment.CenterVertically) {
            val today = todayOnCampus()
            val week = host.weekNumber.takeIf { HomeCard.WEEK_NUMBER in host.honoredCards && it in 1..MAX_TEACHING_WEEK }
            Text(
                listOfNotNull(
                    if (week != null) "第 $week 周 · ${WEEKDAY_NAMES_ZH[today.dayOfWeek.ordinal]}" else host.dateLabel,
                    weatherLabel,
                    SolarTerms.today(),
                ).joinToString(" · "),
                fontSize = 13.sp,
                color = look.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // 字号大、放不下时先省日期：网络状态能点开看明细，不能被挤没
                modifier = Modifier.weight(1f, fill = false),
            )
            host.statusLine?.let {
                Spacer(Modifier.width(10.dp))
                HeroStatusLine(it, look.muted, bright = bright, busy = host.pullRefreshing, touchable = touchable)
            }
            host.channelBadge?.let {
                Spacer(Modifier.width(8.dp))
                HomeChannelBadgePill(it, host.onChannelBadgeTap.takeIf { touchable }, compact = true, dark = bright)
            }
        }
        val hello = if (name.isBlank()) greeting else "$greeting，$name"
        val style = Editorial.masthead.copy(fontSize = 30.sp, lineHeight = 38.sp)
        if (drawn) BlurRevealText(hello, style = style, color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        else Text(hello, style = style, color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 滚动内容最上面那一段：让出状态栏和问好那一行，下面是大卡。 */
@Composable
internal fun HeadSection(
    host: HomeHost,
    state: HomeHeadState,
    contentTopPadding: Dp,
    /** 有折叠顶栏：问好画在顶栏里，这里只留出一栏的高度；没有顶栏的端问好就画在这里。 */
    hasBar: Boolean,
    contentMaxWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val stage = state.stage
    val look = state.look
    val headline = rememberHeadline(host)
    Box(Modifier.fillMaxWidth().onSizeChanged { stage.widthPx = it.width; stage.heightPx = it.height }.onGloballyPositioned { stage.headCoords = it }, contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = contentMaxWidth).fillMaxWidth().then(modifier)) {
            Spacer(Modifier.height(contentTopPadding))
            when {
                HomeCard.GREETING !in host.honoredCards -> if (hasBar) Spacer(Modifier.height(BAR_HEIGHT))
                hasBar -> HomeGreeting(
                    host, look,
                    Modifier.fillMaxWidth().onSizeChanged { stage.greetingPx = it.height }.padding(horizontal = 20.dp)
                        // 只是不画。用透明度的话读屏会把它当成隐藏的，而画出来的那份又不给读屏，结果两份都读不到
                        .drawWithContent { },
                    lineEnd = GREETING_END - 20.dp,
                    drawn = false,
                )
                else -> HomeGreeting(host, look, Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 10.dp), lineHeight = 26.dp)
            }
            val head = headline.head
            if (head.lead != null || head.line != null) {
                DisposableEffect(stage) { onDispose { stage.card = Rect.Zero } }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = HEAD_GAP)
                        .skinHeroSubject(look.hero.skin, look.hero.dark)
                        .onGloballyPositioned { card ->
                            stage.headCoords?.takeIf { it.isAttached }?.let { stage.card = it.localBoundingBoxOf(card, clipBounds = false) }
                        },
                ) { HeadCard(host, head, headline.tip, headline.now, look, state.glass, onConfigure = { state.showAppearance = true }) }
            }
        }
    }
}

private class HeadContent(val head: HomeHeadline, val tip: Tip?, val now: LocalDateTime)

@Composable
private fun rememberHeadline(host: HomeHost): HeadContent {
    val honored = host.honoredCards
    // 倒计时按分钟走：跨过截止、开课的那一刻自己换下一件
    val now = com.xjtu.toolbox.ui.rememberCampusNow()
    val notices = host.bulletins.takeIf { HomeCard.BULLETIN_BAR in honored }.orEmpty()
    val tip = if (HomeCard.TIPS in honored) {
        remember(com.xjtu.toolbox.tips.TipsStore.revision, host.openableRouteIds) {
            com.xjtu.toolbox.tips.TipsStore.today(openableRouteIds = host.openableRouteIds)
        }
    } else null
    val scheduled = host.nextUp.takeIf { HomeCard.NEXT_UP in honored }
    val todos = host.inbox.takeIf { HomeCard.INBOX in honored }?.todos.orEmpty()
    // 冷启动先用上次存的那场，可能已经考完了
    val exam = host.exam?.takeIf { HomeCard.GLANCE in honored && it.startAt.date >= now.date }
    val hint = host.hint
    val seat = remember(com.xjtu.toolbox.emptyroom.StudySeatStore.revision, host.studySeatAccount, now) {
        com.xjtu.toolbox.emptyroom.StudySeatStore.current(host.studySeatAccount, now)
    }
    val head = remember(scheduled, todos, exam, notices, hint, tip, now, seat) {
        HomeHeadlines.of(scheduled, todos, exam, notices, hint, hasTip = tip != null, now = now, seat = seat)
    }
    return HeadContent(head, tip, now)
}

/** 大卡加小行：同一块玻璃，小行没有内容时不占高度。 */
@Composable
private fun HeadCard(
    host: HomeHost,
    head: HomeHeadline,
    tip: Tip?,
    now: LocalDateTime,
    look: HeadLook,
    glass: HeadGlass,
    onConfigure: () -> Unit,
) {
    val anchor = rememberElementAnchor()
    var sheet by remember { mutableStateOf(false) }
    var sheetShown by remember { mutableStateOf(false) }
    val openSheet = { sheet = true; sheetShown = true }
    Box(Modifier.fillMaxWidth()) {
        CompositionLocalProvider(LocalWallpaperGlass provides glass.glass) {
            Box(Modifier.matchParentSize().headGlass(look, glass))
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(HEAD_CARD_RADIUS))) {
            head.lead?.let { lead ->
                HeadLead(lead, look, onLongClick = onConfigure) { lead.route?.let(host::onRoute) ?: host.onProfile() }
            }
            val solo = head.line?.takeIf { head.lead == null }
            if (solo != null) {
                HeadSolo(
                    solo, head.more, tip, now, look,
                    modifier = Modifier.morphSource(anchor),
                    onLongClick = onConfigure,
                    onClick = when (solo) {
                        is HeadItem.Todo -> ({ host.openTodo(solo) })
                        is HeadItem.Notice, HeadItem.Tip -> openSheet
                        else -> ({ host.onRoute(AppRoute.Schedule) })
                    },
                    onMore = openSheet,
                )
            }
            head.line?.takeIf { head.lead != null }?.let { line ->
                run {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(0.7.dp).background(look.ink.copy(alpha = 0.18f)))
                }
                HeadLine(
                    line, head.more, tip, now, look,
                    modifier = Modifier.morphSource(anchor),
                    onClick = when (line) {
                        is HeadItem.Todo -> ({ host.openTodo(line) })
                        is HeadItem.Exam -> ({ host.onRoute(AppRoute.Schedule) })
                        // 公告、小贴士要看正文、要能关掉，都在弹层里做
                        is HeadItem.Notice, HeadItem.Tip -> openSheet
                        is HeadItem.Hint, HeadItem.Empty -> null
                    },
                    onMore = openSheet,
                )
            }
        }
    }
    if (sheetShown) {
        HeadSheet(
            host, head, tip, now,
            visible = sheet,
            anchor = anchor,
            onClose = { sheet = false },
            onGone = { sheetShown = false },
        )
    }
}

private fun HomeHost.openTodo(todo: HeadItem.Todo) {
    val target = todo.item.route?.let(::appRouteOf)?.takeIf { openableRouteIds?.contains(it.id) != false }
    onRoute(target ?: AppRoute.Inbox)
}

/**
 * 大卡的玻璃，和首页卡片同一套：头图是静止图片时贴它的快照（设备支持且开了折射就带折射），
 * 头图会动时贴现糊的那一层，纯色头图只铺薄色。
 */
@Composable
private fun Modifier.headGlass(look: HeadLook, glass: HeadGlass): Modifier {
    val source = glass.glass
    // 头图上的字恒为浅色时玻璃按深色那一档配，不然白字压在白玻璃上
    val dark = look.darkGlass
    val light = rememberWallpaperGlassLight(dark)
    return if (source != null && source.ready && glass.refraction && wallpaperGlassSupported) {
        liquidGlass(source, HEAD_CARD_RADIUS, tint = liquidGlassFill(dark), rimAlpha = wallpaperGlassRimAlpha(dark))
    } else {
        val fill = when {
            source != null && source.ready -> Color.White.copy(alpha = if (dark) 0.08f else 0.34f)
            dark -> Color.White.copy(alpha = 0.12f)
            else -> Color.White.copy(alpha = 0.62f)
        }
        // 没有快照可贴时 softGlass 只画薄色、柔光和细边
        softGlass(source?.takeIf { it.ready }?.let { SnapshotOnly } ?: glass.frost, HEAD_CARD_RADIUS, fill = fill, softLight = light, dark = dark)
    }
}

/** 只用快照、没有现糊的背景层可退：快照没到时 [softGlass] 不会走到它。 */
private val SnapshotOnly = com.kyant.backdrop.backdrops.emptyBackdrop()

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun HeadLead(lead: HomeNextUp, look: HeadLook, onLongClick: () -> Unit, onClick: () -> Unit) {
    val ink = look.ink
    val muted = look.muted
    Row(
        Modifier
            .fillMaxWidth()
            .appCombinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = appSinkFeedback(),
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = "设置首页头图",
            )
            .heightIn(min = if (lead.timeLabel == null) 68.dp else 84.dp)
            .padding(start = 18.dp, end = HEAD_CARD_END, top = 13.dp, bottom = 13.dp)
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val time = lead.timeLabel
        if (time != null) {
            Column {
                Text(
                    time,
                    style = Editorial.figure.copy(fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Light),
                    color = ink,
                    maxLines = 1,
                    softWrap = false,
                )
                lead.timeCaption?.takeIf { it.isNotBlank() }?.let {
                    Text(it, fontSize = 12.sp, lineHeight = 16.sp, color = muted, maxLines = 1, softWrap = false)
                }
            }
            Box(
                Modifier.padding(horizontal = 14.dp).width(0.7.dp).fillMaxHeight().padding(vertical = 5.dp)
                    .background(ink.copy(alpha = 0.2f)),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                lead.title,
                style = TextStyle(fontFamily = AppFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 23.sp),
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val detail = lead.detail?.takeIf { it.isNotBlank() }
            val eta = lead.eta?.takeIf { it.isNotBlank() }
            if (detail != null || eta != null || lead.quiet) {
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (detail != null) {
                        if (time != null && lead.route == AppRoute.Schedule) {
                            Icon(Icons.Outlined.Place, contentDescription = null, tint = muted, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(3.dp))
                        }
                        Text(
                            detail,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            color = muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (lead.quiet) {
                        Spacer(Modifier.width(5.dp))
                        Icon(Icons.Default.DarkMode, contentDescription = "上课勿扰已开", tint = muted, modifier = Modifier.size(12.dp))
                    }
                    if (eta != null) {
                        Text(
                            if (detail != null) " · $eta" else eta,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ink,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
        if (time == null && lead.route != null) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = muted, modifier = Modifier.size(16.dp))
        }
    }
}

/** 没有带时间的事时，最要紧的那件自己当主角：标题加一句来源；提示、贴士、「什么都没有」只占一行。 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun HeadSolo(
    item: HeadItem,
    more: Int,
    tip: Tip?,
    now: LocalDateTime,
    look: HeadLook,
    modifier: Modifier,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    val from = item.from(now)
    Row(modifier.fillMaxWidth().heightIn(min = if (from != null) 68.dp else 46.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .appCombinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = appSinkFeedback(),
                    onClick = onClick,
                    onLongClick = onLongClick,
                    onLongClickLabel = "设置首页头图",
                )
                .padding(start = if (item.urgentAt(now)) 9.dp else 18.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (item.urgentAt(now)) UrgentBar(look, if (from != null) 30.dp else 13.dp)
            Column {
                Text(
                    if (from != null) item.title() else item.text(tip, now),
                    style = TextStyle(
                        fontFamily = AppFontFamily,
                        fontWeight = if (from != null) FontWeight.SemiBold else FontWeight.Medium,
                        fontSize = if (from != null) 16.sp else 14.sp,
                        lineHeight = 22.sp,
                    ),
                    color = look.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (from != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(from, fontSize = 12.5.sp, lineHeight = 17.sp, color = look.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        MoreButton(more, look, onClick = if (more > 0) onMore else onClick)
    }
}

/** 今天就到点、重要公告前面那道暖色；它站在字的左边，字仍和别处对齐。 */
@Composable
private fun UrgentBar(look: HeadLook, height: Dp) {
    Box(Modifier.size(3.dp, height).clip(RoundedCornerShape(2.dp)).background(if (look.lightInk) LiquidCardAccent else MiuixTheme.colorScheme.error))
    Spacer(Modifier.width(6.dp))
}

/** 右端的「还有 N 件 ›」；没有更多时只剩箭头。 */
@Composable
private fun MoreButton(more: Int, look: HeadLook, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxHeight()
            .clickable(remember { MutableInteractionSource() }, appSinkFeedback(), onClick = onClick)
            .padding(start = 6.dp, end = HEAD_CARD_END),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (more > 0) Text("还有 $more 件", fontSize = 12.5.sp, lineHeight = 18.sp, color = look.muted, maxLines = 1, softWrap = false)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = look.muted, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun HeadLine(
    line: HeadItem,
    more: Int,
    tip: Tip?,
    now: LocalDateTime,
    look: HeadLook,
    modifier: Modifier,
    onClick: (() -> Unit)?,
    onMore: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 40.dp).height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .then(
                    if (onClick == null) Modifier
                    else Modifier.clickable(remember { MutableInteractionSource() }, appSinkFeedback(), onClick = onClick),
                )
                // 暖色条站在字的左边，字仍和上面的时间、标题对齐
                .padding(start = if (line.urgentAt(now)) 9.dp else 18.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (line.urgentAt(now)) UrgentBar(look, 13.dp)
            Text(
                line.text(tip, now),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = look.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (more > 0 || onClick != null) MoreButton(more, look, onClick = if (more > 0) onMore else onClick ?: onMore)
    }
}

/** 小行前面画不画那道暖色：重要公告、今天就到点的事。 */
private fun HeadItem.urgentAt(now: LocalDateTime): Boolean = when (this) {
    is HeadItem.Notice -> urgent
    is HeadItem.Todo -> at != null && at.date <= now.date
    is HeadItem.Exam -> exam.startAt.date.toEpochDays() - now.date.toEpochDays() <= 1
    else -> false
}

private fun HeadItem.text(tip: Tip?, now: LocalDateTime): String = when (this) {
    is HeadItem.Todo -> {
        val prefix = when {
            at == null -> "待办"
            at <= now -> "已逾期"
            at.date == now.date -> if (at.hour >= 18) "今晚截止" else "今天截止"
            else -> HomeHero.dateLabel(at.date, now.date) + "截止"
        }
        "$prefix：${item.title}"
    }
    is HeadItem.Exam -> when (val days = (exam.startAt.date.toEpochDays() - now.date.toEpochDays()).toInt()) {
        0, 1, 2 -> HomeHero.dateLabel(exam.startAt.date, now.date)
        else -> "$days 天后"
    } + "考${exam.title}"
    is HeadItem.Notice -> (if (bulletin.isPoll) "调查" else if (urgent) bulletinLevelLabel(bulletin.level) else "公告") + "：${bulletin.title}"
    is HeadItem.Hint -> text
    HeadItem.Tip -> "小贴士：${tip?.title.orEmpty()}"
    HeadItem.Empty -> "这两周没课，也没有待办"
}

/** 自己当主角时的标题：不带「公告：」「今晚截止：」这类前缀，那些写在下一行。 */
private fun HeadItem.title(): String = when (this) {
    is HeadItem.Todo -> item.title
    is HeadItem.Exam -> exam.title
    is HeadItem.Notice -> bulletin.title
    is HeadItem.Hint -> text
    HeadItem.Tip, HeadItem.Empty -> ""
}

/** 正在考的那场还没结束，不能说「已逾期」：当天的用考试自己的说法。 */
private fun HomeExam.whenText(now: LocalDateTime): String? =
    if (startAt.date <= now.date) label else HomeHeadlines.whenText(startAt, now, hasClock)

/** 自己当主角时标题下面那句：从哪来、什么时候。null = 这一条只占一行。 */
private fun HeadItem.from(now: LocalDateTime): String? = when (this) {
    is HeadItem.Todo -> listOfNotNull(
        item.source.takeIf { it.isNotBlank() },
        HomeHeadlines.whenText(at, now)?.let { if (at != null && at <= now) it else "$it 截止" } ?: "没设截止时间",
    ).joinToString(" · ")
    is HeadItem.Exam -> listOfNotNull("考试", exam.whenText(now), exam.place).joinToString(" · ")
    is HeadItem.Notice -> when {
        bulletin.isPoll -> "调查"
        urgent -> bulletinLevelLabel(bulletin.level) + "公告"
        else -> "公告"
    }
    is HeadItem.Hint, HeadItem.Tip, HeadItem.Empty -> null
}

/** 「还有 N 件」点开的弹层：待办和考试按时间排，公告在它们后面（重要的在最前），最后进收纳。 */
@Composable
private fun HeadSheet(
    host: HomeHost,
    head: HomeHeadline,
    tip: Tip?,
    now: LocalDateTime,
    visible: Boolean,
    anchor: com.xjtu.toolbox.ui.overlay.ElementAnchor,
    onClose: () -> Unit,
    onGone: () -> Unit,
) {
    val leave: (() -> Unit) -> Unit = { action -> onGone(); action() }
    val notices = head.rest.filterIsInstance<HeadItem.Notice>()
    val dated = head.rest.filter { it is HeadItem.Todo || it is HeadItem.Exam }
    val panel: @Composable (List<HeadItem.Notice>) -> Unit = { list ->
        BulletinNoticePanel(
            bulletins = list.map { it.bulletin },
            onTap = { leave { host.onBulletinTap(it) } },
            onDetail = { bulletin, _ -> leave { host.onBulletinDetail(bulletin, null) } },
            onDismiss = host::onBulletinDismiss,
        )
    }
    MorphSheet(
        visible = visible,
        onDismissRequest = onClose,
        onDismissed = onGone,
        anchor = anchor,
        title = if (head.rest.isEmpty()) "小贴士" else "接下来 ${head.rest.size} 件",
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            notices.filter { it.urgent }.takeIf { it.isNotEmpty() }?.let { panel(it) }
            if (dated.isNotEmpty()) {
                Column(Modifier.fillMaxWidth()) {
                    dated.forEach { item ->
                        DatedRow(item, now) {
                            leave {
                                if (item is HeadItem.Todo) host.openTodo(item) else host.onRoute(AppRoute.Schedule)
                            }
                        }
                    }
                }
            }
            notices.filterNot { it.urgent }.takeIf { it.isNotEmpty() }?.let { panel(it) }
            if (head.line == HeadItem.Tip && tip != null) {
                HomeTipPanel(onRoute = { leave { host.onRoute(it) } }, bottomGap = 0.dp, openableRouteIds = host.openableRouteIds)
            }
            if (HomeCard.INBOX in host.honoredCards) {
                TextLink(
                    text = "打开收纳",
                    chevron = true,
                    onClick = { leave { host.onRoute(AppRoute.Inbox) } },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
        }
    }
}

@Composable
private fun DatedRow(item: HeadItem, now: LocalDateTime, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val bar: Color
    val title: String
    val from: String
    val time: String?
    when (item) {
        is HeadItem.Todo -> {
            bar = Color(item.item.colorArgb ?: InboxCategories.argb(item.item.category))
            title = item.item.title
            from = item.item.source
            time = HomeHeadlines.whenText(item.at, now)
        }
        is HeadItem.Exam -> {
            bar = colors.error
            title = item.exam.title
            from = listOfNotNull("考试", item.exam.place).joinToString(" · ")
            time = item.exam.whenText(now)
        }
        else -> return
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(remember { MutableInteractionSource() }, appSinkFeedback(), onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(3.dp, 26.dp).clip(RoundedCornerShape(2.dp)).background(bar))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (from.isNotBlank()) {
                Text(from, style = MiuixTheme.textStyles.footnote1, color = colors.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (time != null) {
            Spacer(Modifier.width(10.dp))
            Text(
                time,
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = if (item.urgentAt(now)) FontWeight.SemiBold else FontWeight.Normal,
                color = if (item.urgentAt(now)) colors.error else colors.onSurfaceVariantSummary,
                maxLines = 1,
            )
        }
    }
}
