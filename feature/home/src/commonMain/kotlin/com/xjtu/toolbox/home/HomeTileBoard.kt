package com.xjtu.toolbox.home

import com.xjtu.toolbox.ui.skin.propSize
import com.xjtu.toolbox.ui.skin.sceneLayout
import com.xjtu.toolbox.ui.skin.drawSkinScene
import com.xjtu.toolbox.ui.skin.LocalSkinTone
import com.xjtu.toolbox.ui.skin.AppSkins
import com.xjtu.toolbox.ui.input.appSinkFeedback
import com.xjtu.toolbox.ui.input.appCombinedClickable
import com.xjtu.toolbox.ui.components.LocalWallpaperGlass
import com.xjtu.toolbox.ui.components.liquidGlass
import com.xjtu.toolbox.ui.components.liquidGlassFill
import androidx.compose.ui.text.TextStyle
import com.xjtu.toolbox.ui.components.rememberWallpaperGlassLight
import com.xjtu.toolbox.ui.components.softGlass
import androidx.compose.ui.graphics.luminance
import com.xjtu.toolbox.ui.components.wallpaperGlassFill
import com.xjtu.toolbox.ui.components.wallpaperGlassRimAlpha
import com.xjtu.toolbox.ui.components.wallpaperGlassSupported
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.foundation.border
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.ui.sensitive
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.ExpandOrigins
import com.xjtu.toolbox.nav.ZoomPress
import com.xjtu.toolbox.nav.rememberZoomOrigin
import com.xjtu.toolbox.nav.zoomOrigin
import com.xjtu.toolbox.platform.qrCodeModules
import com.xjtu.toolbox.schedule.CourseColors
import com.xjtu.toolbox.ui.components.CodeMatrixView
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.ui.components.LocalEnterAnimations
import com.xjtu.toolbox.ui.components.rememberRevealProgress
import com.xjtu.toolbox.ui.components.appCardShadow
import com.xjtu.toolbox.ui.rememberCampusNow
import com.xjtu.toolbox.ui.theme.CompactTypography
import com.xjtu.toolbox.ui.theme.Editorial
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.anim.folmeSpring
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.settings.HomeSettingsOverlay

/**
 * 网格是**正方格**：一格的高恒等于一格的宽（=「组宽 + 缝」÷ 列数），一组的高度因此是
 * `格数 × 一格边长 − 缝`。
 *
 * 这里曾经有两档单元高度——「留出文字空间」的 88dp 高长方形与「紧凑」的 46dp 方块，靠设置
 * 里一个开关切换。后来发现那等于同一页卡片有两套尺寸设计：开着像小组件，关掉就只剩图标，
 * 2×1 里连名称都塞不下。现在统一成正方格，1×1 永远是个放得下「图标 + 名称」的正方形，
 * 2×1 / 1×2 / 2×2 也都是正方形拼出来的，尺寸与内容的对应关系只有一套。
 */

/**
 * 组件之间、以及组件与组边界之间的标准缝隙。
 *
 * 这个缝隙是**渲染时**保证的：每个块都在自己的格矩形里四面各内缩一半，
 * 所以两块在格坐标上紧挨着，画出来也一定隔着一条 [HomeTileGap]，
 * 不会出现「拖到一起挤成一条线」。
 */
internal val HomeTileGap = 8.dp

/** 首页卡片入场、松开回弹的时长。 */
internal const val HOME_TILE_MOTION_MS = 400

/** 起步快、收尾很长的减速曲线。 */
internal val HomeTileMotion = tween<Float>(HOME_TILE_MOTION_MS, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))

/** 五次减速：同 Launcher3 Interpolators.DECELERATE_QUINT（落点指示的淡入淡出）。 */
private val DecelerateQuint = Easing { val r = 1f - it; 1f - r * r * r * r * r }

/*
 * 首页编辑态的动效一律走 Folme 式弹簧（阻尼比 + 响应秒数，HyperOS 的调法，miuix 自带 [folmeSpring]）：
 * 目标中途变了带着当前速度接着走；阻尼比略小于 1，收尾有一点过冲再落稳，不是匀速推到位。
 * 数值参照 miuix 自己的面板（0.9 / 0.38）、对话框（0.82 / 0.30）、开关（0.6 / 0.35）。
 */

/** 其它卡片让位、落点占位跟位、组高伸缩（单位：格）。 */
internal val HomeReorderMotion = folmeSpring(damping = 0.86f, response = 0.55f, visibilityThreshold = 0.002f)

/**
 * 别的卡片给被拖的那张让位（单位：格，x / y 一根弹簧一起走）。
 * 比落点占位（[HomeReorderMotion]，0.55）还快一档、几乎不过冲：让位要先于落点到位，手指停下时周围已经让开。
 * 原来 0.8 秒带过冲，再叠错峰，最远的卡要将近 1 秒才落稳，拖动时周围一直在晃。
 */
private val HomeAvoidMotion = folmeSpring(damping = 0.9f, response = 0.42f, visibilityThreshold = Offset(0.002f, 0.002f))

/**
 * 被拖的卡片挨近时，旁边的卡片先被「推」开一点：推多远按距离的平方衰减（贴得越近推得越狠，
 * 稍远就几乎不动），最多推开 [AVOID_PUSH_CELLS] 格。这是真正换位之前的预兆，也是换位之后的余波。
 * 推移的弹簧略欠阻尼：手指掠过时卡片轻晃一下就回正，不来回摆好几下。
 */
private const val AVOID_PUSH_CELLS = 0.19f
private const val AVOID_PUSH_REACH = 1.2f
private val HomeNudgeMotion = folmeSpring(damping = 0.72f, response = 0.5f, visibilityThreshold = Offset(0.001f, 0.001f))

/** 被推到最远时卡片自己再缩这么多：让开的同时往后退一点。 */
private const val AVOID_PUSH_SHRINK = 0.03f

/**
 * 卡片移动时身子往后仰的角度：每格每秒的速度折多少度，封顶 [AVOID_LEAN_MAX]；[AVOID_SQUEEZE_PER_SPEED] 同理折成收缩。
 * 让位弹簧快了一倍，峰值速度也翻倍：这两个系数跟着减半，后仰、收缩的幅度和原来一样，不会每次都顶到封顶。
 */
private const val AVOID_LEAN_PER_SPEED = 0.45f
private const val AVOID_LEAN_MAX = 3f
private const val AVOID_SQUEEZE_PER_SPEED = 0.006f

/**
 * 让位的错峰：离空位每远一格晚这么多毫秒起步（封顶 [AVOID_STAGGER_MAX_MS]），从空位旁边一圈圈荡开。
 * 只看得出先后、不显得在等：原来每格 45ms、最多 240ms，远处的卡明显慢一拍。
 * 只在卡片从静止起步时错峰；已经在让位途中的卡直接改道（见 [rememberTileSlide]）。
 */
private const val AVOID_STAGGER_MS = 18f
private const val AVOID_STAGGER_MAX_MS = 90L

/** 进出编辑态的整体过渡（0..1）；起步有初速度（见 [EDIT_KICK]），捏合松手时接手指的速度。 */
internal val HomeEditMotion = folmeSpring(damping = 0.88f, response = 0.45f, visibilityThreshold = 0.001f)

/** 编辑态装饰（角标、把手、组头按钮、标题区）出场：比整页收拢慢一档，跟在后面到位。 */
internal val HomeChromeMotion = folmeSpring(damping = 0.9f, response = 0.55f, visibilityThreshold = 0.001f)

/**
 * 从静止切换编辑态时给弹簧的初速度（进度 / 秒）。弹簧从零速起步要先加速，头几帧几乎不动，
 * 看着像「愣了一下」；带着初速度出发，第一帧就在走，后面再减速落稳。
 */
internal const val EDIT_KICK = 4.5f

/** 组排序：其它组让位（px），软一点、到位前过冲一下；挨近被推开的那一下阻尼更小。 */
private val HomeGroupAvoidMotion = folmeSpring(damping = 0.72f, response = 0.5f, visibilityThreshold = 0.5f)
private val HomeGroupNudgeMotion = folmeSpring(damping = 0.5f, response = 0.42f, visibilityThreshold = 0.001f)

/** 组排序：被拿起的组放大多少；其余的组退后时缩多少、淡多少；挨近时最多被推开多远。 */
private const val GROUP_LIFT_SCALE = 0.035f
private const val GROUP_RECEDE_SCALE = 0.04f
private const val GROUP_RECEDE_FADE = 0.45f
private val GROUP_PUSH = 14.dp

/** 松手落位（px）。 */
internal val HomeDropMotion = folmeSpring(damping = 0.8f, response = 0.36f, visibilityThreshold = 0.5f)

/** 拿起：快一点、弹一下。 */
internal val HomeGrabMotion = folmeSpring(damping = 0.7f, response = 0.3f, visibilityThreshold = 0.001f)

/**
 * 把整体编辑进度里的一段 [from, to] 拉成 0..1。角标、把手、组头按钮、每张卡片各取一段：
 * 它们先后错开，却都挂在同一个进度上——不各自计时，所以捏合时跟手、松手后没有空等的间隙。
 */
private fun stage(progress: Float, from: Float, to: Float): Float =
    ((progress - from) / (to - from)).coerceIn(0f, 1f)

/** 回弹缓出：先冲过头约 6% 再落回 1。小记号到位时用它，带一点「弹到位」的劲。 */
private fun backOut(t: Float): Float {
    val u = t - 1f
    return 1f + 2.2f * u * u * u + 1.2f * u * u
}

/** 手指停稳这么久，占着位置的卡片才让开（Launcher3 文件夹内是 250ms，这里更短，跟手优先）。目标格本来空着不用等。 */
internal const val REORDER_HOVER_MS = 70L

/** 落点指示淡入淡出：同 Launcher3 config_dragOutlineFadeTime + DECELERATE_QUINT。 */
private val DropSlotFade = tween<Float>(500, easing = DecelerateQuint)

/**
 * 按下的进度只跟「按了多久」走，起步慢：轻点一下（几十毫秒）几乎不缩也不暗，按住了才沉到底。
 * 内缩和压暗是同一个进度的两种表现；松手时走到哪，打开的转场就从哪接手。
 */
private val TilePressIn = tween<Float>(240, easing = CubicBezierEasing(0.4f, 0f, 0.7f, 1f))

/** 按到底时缩多少、暗多少。 */
private const val TILE_PRESS_SHRINK = 0.035f
private const val TILE_PRESS_DIM = 0.1f

/**
 * 果冻（#745）：松手走欠阻尼弹簧，按压深度冲过 0 再来回晃几下；按下时竖向压得比横向多，
 * 回弹冲过头时反过来竖向拉长，读起来是 Q 弹而不是均匀缩放。只在绘制阶段读，不重组不重排。
 */
private val TileJellyOut = folmeSpring(damping = 0.42f, response = 0.42f, visibilityThreshold = 0.001f)
private const val TILE_JELLY_SQUASH = 0.35f

/** 卡面明细行默认不可点（拖拽幽灵、转场里画的那张）。 */
private val NeverInteractive: () -> Boolean = { false }

/** 编辑态每张卡片自己再收一点，让出一圈空隙给角标与把手。 */
internal const val EDIT_TILE_SCALE = 0.96f

/**
 * 编辑态整块卡片区收拢到的比例：所有卡片当一个整体往屏幕中部缩，而不是各缩各的。
 * HyperOS 桌面实测约 0.91；首页卡片本来就大，缩到那么小显得空，这里收得浅一些。
 */
internal const val EDIT_BOARD_SCALE = 0.92f


/** 移除角标弹出 / 收回。 */

/**
 * 右下角缩放把手的热区边长，从格子边界（含格间距）往里量。格间距那一截占掉了一部分，
 * 30dp 时卡面上实际只剩二十来 dp，很难按准；44dp 是常规触控尺寸，卡面中部仍归移动。
 */
internal val RESIZE_HANDLE_TOUCH = 44.dp

/**
 * 缩放把手的图示：位置照 HyperOS 桌面小部件右下角那一笔——一段弧**骑在卡片圆角的轮廓线上**
 * （与圆角同心同半径），两头圆帽；颜色用这张卡自己的字色（和卡面上的图标、小标题同一个色），
 * 像是卡片边缘加粗了一小段，而不是另贴上去的白色零件。方角卡片至少留 [RESIZE_GRIP_MIN_ARC] 的弧。
 */
private val RESIZE_GRIP_MIN_ARC = 12.dp

/** 括线本身的粗细。 */
private val RESIZE_GRIP_STROKE = 4.dp

/** 把手那段弧张开的角度（居中在圆角 45° 处）。 */
private const val RESIZE_GRIP_SWEEP = 62f

/** 左上角移除按钮的热区边长：视觉只有 18dp，热区放大到 32dp，点偏一点也点得到。 */
internal val REMOVE_TOUCH = 32.dp

/** 移除角标里那个叉：半臂长与线宽（对齐 Material Close 在 11dp 里的比例）。 */
private val REMOVE_CROSS_ARM = 3.2.dp
private val REMOVE_CROSS_STROKE = 1.1.dp

/** 组标题行本身的高度：固定值，组的高度因此是数据的纯函数（组排序的让位几何靠它）。 */
internal val GROUP_HEADER_ROW = 34.dp

/** 组标题行 + 它与网格之间的间距：首页算几何表用的「标题区总高」。 */
internal val GROUP_HEADER_HEIGHT = 42.dp

/** 前几组参与入场；再往下的组首屏看不到，直接就位。 */
private const val GROUP_ENTER_MAX = 4

/** 第 [index] 组整组顺延的入场延迟：上一组第一排起跳后再接下一组，整页从上到下连成一串。 */
private fun groupEnterDelay(index: Int): Long = index.coerceIn(0, GROUP_ENTER_MAX) * 60L

/**
 * 一个卡片组：标题行 + 组件网格。
 *
 * 组本身**不再是一张白卡**（「常用功能」没有特殊样式，所有组平级），
 * 所以这里只画一行标题和一片毛玻璃组件；标题为空串时整行都不画。
 *
 * **渲染的输入是实时布局**（拖拽中 = 首页每帧按快照重算的那份，见 [HomeScreen]）：
 * - 被拖的那一块不画真身，改画一个弹簧跟随数据位置的**落点占位框**（[DropSlot]）；
 *   跟手的是首页顶层那一只幽灵块（[HomeDragGhost]）。
 * - 其余块弹簧补位到各自的数据格。
 *
 * [budgetRows] 是拖动中这一组的**行数锁**（= 起手快照的行数）：有了它，组高在整场拖拽里
 * 恒定，于是「命中用的几何」和「画出来的几何」永远严格相等——这是落点不飘的物理保证
 * （详见 [HomeLayout.moveTile] 的 rowBudget 说明）。非拖动时为 null，组高跟随实时数据。
 *
 * 组排序（拖标题行左侧的把手）走的是另一套：被拖组跟手浮起（[reorderLift]）、其它组按
 * 「越过中线」纯函数让位（[reorderShift]），松手才落盘。那套几何也是纯函数、按快照算，
 * 与卡片拖拽共用同一个 [HomeBoardGeometry]，坐标一律内容坐标（见 [HomeDragSession]）。
 */
@Composable
internal fun HomeGroupSection(
    group: HomeGroup,
    faces: Map<String, HomeServiceRow>,
    editing: Boolean,
    /** 标题行按不按编辑态画。捏合预备期间卡片已经按编辑态组合好了，标题行等松手才换。 */
    headerEditing: Boolean = editing,
    liquid: Boolean,
    /** 液态玻璃是否带折射；关掉只少一层 `lens`，模糊 / 活力 / 高光 / 投影都不动。 */
    refraction: Boolean,
    backdrop: Backdrop?,
    session: HomeDragSession,
    /** 拖动中锁定的行数；null = 跟随实时数据。 */
    budgetRows: Float?,
    /** 手指当前把这一组当成落点（且不是拖拽源组）：画接收高亮。派生量，由首页算。 */
    receiving: Boolean,
    /** 被拖组的跟手位移（含松手后的归位补偿），只在绘制阶段读，逐帧变化不触发重组；null = 这一组不在被拖。 */
    reorderLift: (() -> Float)?,
    /** 组排序中这一组的让位目标（px）：被拖组抽走后它该往哪挪。 */
    reorderShift: Float,
    /**
     * 组排序中被拿起的那一组挨得有多近（−1..1，正 = 它在上面、把这一组往下推），只在绘制阶段读。
     * 真正换位之前先被推开一点，手一掠过又弹回来。
     */
    reorderPush: () -> Float = { 0f },
    /** 编辑态进度（0 常规 → 1 编辑），只在绘制阶段读：捏合时跟手，卡片按它收一圈。 */
    editProgress: () -> Float,
    /**
     * 编辑态「装饰」的进度：角标、把手、组头按钮、无名组的标题区。它不跟手——捏合途中只有整页在缩，
     * 真正进了编辑态（松手那一刻）这些才依次出来。
     */
    chromeProgress: () -> Float,
    /** 被拖卡片（含松手后飞向落点途中）的中心，换算成这一组的格坐标；没在拖为 null。只在绘制阶段读。 */
    ghostCell: () -> Offset? = { null },
    onOpen: (HomeServiceRow) -> Unit,
    onStartEdit: () -> Unit,
    /**
     * 付款码取数（付款码 2×2 以上的大卡直接画二维码）。
     *
     * 这条是原「小组件」那套的能力，合并进卡片组后保留：只在用餐时段 + 页面可见时取，取不到就
     * 照常画大卡内容。默认返回 null = 这一端拿不到（桌面 / Web 就靠这个默认值什么都不画）。
     */
    paymentCode: suspend () -> String? = { null },
    /**
     * 卡片能不能糊（只有卡片吃「没有可糊的细节就不糊」这条规则；按钮照旧模糊）。
     *
     * 「没有细节」有两种：纯色 / 渐变背景（压根没有壁纸），以及壁纸自己已经被「模糊程度」糊到
     * 看不出细节（`SettingsStore.HOME_WALLPAPER_BLUR_HIDES_GLASS` 及以上）。两种都由调用方算成
     * 一个布尔传进来，见 [HomeTileFaceBox] 的同名参数。
     */
    blurGlass: Boolean = true,
    /** 卡片圆角（主页设置里那条滑条），实际还会被「边长 × 12」夹住，见 [HomeTileFaceBox]。 */
    cardCorner: Dp = 22.dp,
    /** 被缩放那一块此刻跟手的连续尺寸（格）。 */
    resizeSpan: (HomeTile) -> Offset? = { null },
    /** 编辑态原地改组名：打一个字回调一次。 */
    onRename: (String) -> Unit,
    /** 编辑态往这一组加功能（组头的「+」、空组占位都走它）。 */
    onAddTile: () -> Unit,
    /** 添加功能的菜单，从组头的「+」展开。 */
    addTileMenu: @Composable () -> Unit,
    onDeleteGroup: () -> Unit,
    onRemoveTile: (tileId: String) -> Unit,
    /** 这一组在页面上排第几（从 0 起）：入场按它整组顺延，组头与卡片从上到下依次弹入。 */
    enterIndex: Int = 0,
    /** 卡片区宽度（px），由页面量好往下传；在组合里读，宽度变了只有各组重组。 */
    boardWidthPx: () -> Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val gapPx = with(density) { HomeTileGap.toPx() }
    val tiles = group.tiles
    val contentRows = HomeGridMath.contentBottom(tiles).coerceAtLeast(1f)
    // 拖动中用锁定的行数，否则用实时行数；组高据此弹簧伸缩
    val rows = budgetRows ?: contentRows
    val animRows = animateFloatAsState(targetValue = rows, animationSpec = HomeReorderMotion, label = "groupRows")

    // 一拿起东西（卡片或组）就收掉组名输入框的焦点和键盘：正在改名时也能直接长按标题拖走
    val focusManager = LocalFocusManager.current
    val dragging = session.mode != HomeDragMode.IDLE
    LaunchedEffect(dragging) { if (dragging) focusManager.clearFocus() }
    val motion = rememberGroupReorderMotion(session, group.id, reorderShift, lifted = reorderLift != null, reorderPush)

    Box(
        modifier
            .fillMaxWidth()
            .zIndex(if (reorderLift != null) 6f else 0f)
            .groupReorderMotion(motion, reorderLift),
    ) {
    Column(Modifier.fillMaxWidth()) {
        GroupHeaderBlock(
            group = group,
            editing = editing,
            headerEditing = headerEditing,
            liquid = liquid,
            refraction = refraction,
            backdrop = backdrop,
            enterIndex = enterIndex,
            chromeProgress = chromeProgress,
            onRename = onRename,
            onAddTile = onAddTile,
            addTileMenu = addTileMenu,
            onDeleteGroup = onDeleteGroup,
        )

        // 一格是正方形，「一格边长」从卡片区宽度推，宽度由页面量一次往下传：每组各套一层
        // BoxWithConstraints 的话，十几组就是十几个子组合，而且只能在测量时一次做完、没法分段预组合。
        run {
            val colUnit = (boardWidthPx() + gapPx) / HomeGridMath.COLUMNS
            // 正方格：一格的高 = 一格的宽（见文件头那段「网格是正方格」）
            val rowUnit = colUnit
            Box(
                Modifier
                    .fillMaxWidth()
                    .layout { measurable, constraints ->
                        val height = (animRows.value * rowUnit - gapPx).roundToInt()
                            .coerceIn(constraints.minHeight, constraints.maxHeight)
                        val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                    },
            ) {
                // 手指当前认定的目标组画一圈接收高亮：松手会落到哪，按下那一刻就看得见
                if (receiving) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.06f), RoundedCornerShape(14.dp)),
                    )
                }

                if (tiles.isEmpty() && editing) EmptyGroupHint(onAddTile)

                // 入场只给跟着这一组一起出生的卡片演：拖完换回真身、后来才加进来的卡片是重新组合的，
                // 再演一遍就是松手后先消失、再淡入上浮
                val bornWithGroup = remember { booleanArrayOf(true) }
                LaunchedEffect(Unit) {
                    androidx.compose.runtime.withFrameNanos { }
                    bornWithGroup[0] = false
                }
                val dragId = session.tileId
                // 被拖那张此刻占的空位中心（格）：别的卡片让位时按离它的远近错峰
                val avoidFrom = tiles.firstOrNull { it.id == dragId }
                    ?.takeIf { session.draggingTile }
                    ?.let { Offset(it.x + it.w / 2f, it.y + it.h / 2f) }
                // 拖动中与**结算中**都画占位框：松手后幽灵从手指位置飞向落点，落点这一块先留成
                // 占位框；幽灵飞到与它重合才 finish() 切回真实块——外观一样，切换无感。
                // 只判 draggingTile 的话，结算期它会立刻变成落点处的真实块，和还在飞的幽灵重影。
                val ghosted = session.draggingTile || session.settling
                tiles.forEach { tile ->
                    val face = faces[tile.routeId] ?: return@forEach
                    key(tile.id) {
                        if (ghosted && tile.id == dragId) {
                            // 被拖块：不画真身，画一个弹簧跟随数据位置的落点占位框。
                            // 真身由顶层的幽灵块画（跟手），松手时幽灵吸附到这里、占位框渐隐。
                            DropSlot(tile, colUnit, rowUnit, gapPx, settling = session.settling, cardCorner = cardCorner)
                        } else {
                            HomeTileItem(
                                tile = tile,
                                face = face,
                                editing = editing,
                                liquid = liquid,
                                refraction = refraction,
                                backdrop = backdrop,
                                blurGlass = blurGlass,
                                cardCorner = cardCorner,
                                colUnit = colUnit,
                                rowUnit = rowUnit,
                                gapPx = gapPx,
                                avoidFrom = avoidFrom,
                                ghostCell = ghostCell,
                                editProgress = editProgress,
                                chromeProgress = chromeProgress,
                                paymentCode = paymentCode,
                                resizeSpan = {
                                    if (session.mode == HomeDragMode.RESIZE && tile.id == dragId) resizeSpan(tile) else null
                                },
                                resizing = session.mode == HomeDragMode.RESIZE && tile.id == dragId,
                                onOpen = { onOpen(face) },
                                onStartEdit = onStartEdit,
                                onRemoveTile = onRemoveTile,
                                onPlacedCoords = { session.tileCoords[tile.id] = it },
                                enterIndex = if (bornWithGroup[0]) enterIndex else GROUP_ENTER_MAX,
                            )
                        }
                    }
                }
            }
        }
    }
    }
}


/** 组排序时这一组的动效：让位（[shift]）、被拿起浮起（[lift]）、其余组退后（[recede]）、挨近被推开（[push]）。 */
private class GroupReorderMotion(
    val shift: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    val lift: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    val recede: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    val push: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
)

/** [lifted]：这一组正被拿起（它自己跟手，不吃让位）。 */
@Composable
private fun rememberGroupReorderMotion(
    session: HomeDragSession,
    groupId: String,
    reorderShift: Float,
    lifted: Boolean,
    reorderPush: () -> Float,
): GroupReorderMotion {
    // 组排序的让位：被拖组跟手（lift），其它组弹簧到让位目标；排序一结束立刻 snap 回 0——
    // 那一刻布局已按新顺序就位，偏移只有立刻归零，视觉位置才连续
    val reordering = session.mode == HomeDragMode.GROUP
    val shiftAnim = remember { Animatable(0f) }
    LaunchedEffect(reorderShift, lifted, reordering) {
        when {
            lifted -> shiftAnim.snapTo(0f)
            !reordering -> shiftAnim.snapTo(0f)
            else -> launch { shiftAnim.animateTo(reorderShift, HomeGroupAvoidMotion) }
        }
    }
    // 被拿起的这一组像一张大卡片那样浮起来；其余的组退后一层（缩一点、变淡），
    // 这样它越过别的组时是「上面一层盖过下面一层」，不是两块内容互相穿过去
    val held = reordering && session.groupId == groupId
    val lift = remember { Animatable(0f) }
    LaunchedEffect(held) { lift.animateTo(if (held) 1f else 0f, if (held) HomeGrabMotion else HomeEditMotion) }
    val recede = remember { Animatable(0f) }
    LaunchedEffect(reordering && !held) { recede.animateTo(if (reordering && !held) 1f else 0f, HomeEditMotion) }
    // 挨近先被推开：弹簧阻尼很小，被拿起的组掠过时这一组晃一下再回正
    val pushAt = rememberUpdatedState(reorderPush)
    val push = remember { Animatable(0f) }
    LaunchedEffect(push) {
        snapshotFlow { pushAt.value() }.collectLatest { push.animateTo(it, HomeGroupNudgeMotion) }
    }
    return GroupReorderMotion(shiftAnim, lift, recede, push)
}

/** 位移与缩放、淡出都在绘制阶段读，逐帧变化不触发重组。 */
private fun Modifier.groupReorderMotion(motion: GroupReorderMotion, reorderLift: (() -> Float)?): Modifier = this
    .graphicsLayer {
        val up = motion.lift.value
        val back = motion.recede.value
        val pushPx = motion.push.value * GROUP_PUSH.toPx()
        translationY = (reorderLift?.invoke() ?: motion.shift.value) + pushPx
        // 让位途中按速度轻轻收一点，停下时回到原大
        val speed = abs(motion.shift.velocity) + abs(motion.push.velocity) * GROUP_PUSH.toPx()
        val squeeze = (speed / 60_000f).coerceAtMost(0.02f)
        val s = (1f + GROUP_LIFT_SCALE * up) * (1f - GROUP_RECEDE_SCALE * back) * (1f - squeeze)
        scaleX = s
        scaleY = s
        alpha = (1f - 0.04f * up - GROUP_RECEDE_FADE * back).coerceIn(0f, 1f)
    }

/** 组标题区（含无名组随编辑态进度展开的那一截）：和本组第一排卡片同一拍弹入。 */
@Composable
private fun GroupHeaderBlock(
    group: HomeGroup,
    editing: Boolean,
    headerEditing: Boolean,
    liquid: Boolean,
    refraction: Boolean,
    backdrop: Backdrop?,
    enterIndex: Int,
    chromeProgress: () -> Float,
    onRename: (String) -> Unit,
    onAddTile: () -> Unit,
    addTileMenu: @Composable () -> Unit,
    onDeleteGroup: () -> Unit,
) {
    // 无名组的标题区常驻组合，高度按编辑态进度从 0 展开（只在布局、绘制阶段读）：
    // 进出编辑态与捏合时卡片是被平滑推开的，不是突然多出一行
    val headerReveal = if (group.title.isNotBlank()) {
        Modifier
    } else {
        Modifier
            .clipToBounds()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val height = (GROUP_HEADER_HEIGHT.toPx() * chromeProgress().coerceIn(0f, 1f)).roundToInt()
                layout(placeable.width, height) { placeable.place(0, 0) }
            }
            .graphicsLayer { alpha = chromeProgress().coerceIn(0f, 1f) }
    }
    Column(headerReveal) {
        // 组头和本组第一排卡片同一拍弹入（同一套缩放 + 上浮 + 淡入），不再在卡片弹入时干杵着
        val headerEntrance = rememberRevealProgress(
            key = group.id,
            delayMillis = groupEnterDelay(enterIndex),
            spec = HomeTileMotion,
            skip = editing || enterIndex >= GROUP_ENTER_MAX || !LocalEnterAnimations.current.peek(),
        )
        Box(
            Modifier.graphicsLayer {
                val entry = headerEntrance.value
                val s = 0.92f + 0.08f * entry
                scaleX = s
                scaleY = s
                transformOrigin = TransformOrigin(0f, 0.5f)
                translationY = 16.dp.toPx() * (1f - entry)
                alpha = entry.coerceIn(0f, 1f)
            },
        ) {
            GroupHeader(
                group = group,
                editing = headerEditing,
                liquid = liquid,
                refraction = refraction,
                backdrop = backdrop,
                onRename = onRename,
                onAddTile = onAddTile,
                addTileMenu = addTileMenu,
                onDeleteGroup = onDeleteGroup,
                editProgress = chromeProgress,
            )
        }
        Spacer(Modifier.height(GROUP_HEADER_HEIGHT - GROUP_HEADER_ROW))
    }
}

/** 空组在编辑态里的占位：整块可点，加第一个功能。 */
@Composable
private fun EmptyGroupHint(onAddTile: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .squircleClip(18.dp)
            .border(
                1.dp,
                MiuixTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                RoundedCornerShape(18.dp),
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = appSinkFeedback(),
                onClick = onAddTile,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "点击添加功能",
            fontSize = 12.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

/** [HomeGroupSection] 静止时的高度（px）：组头 + 「行数 × 边长 − 缝」，只取决于数据和板宽。 */
internal fun Density.groupRestHeightPx(group: HomeGroup, editProgress: Float, boardWidthPx: Int): Int {
    val gapPx = HomeTileGap.toPx()
    val rowUnit = (boardWidthPx + gapPx) / HomeGridMath.COLUMNS
    val rows = HomeGridMath.contentBottom(group.tiles).coerceAtLeast(1f)
    val grid = (rows * rowUnit - gapPx).roundToInt().coerceAtLeast(0)
    // 无名组的标题区随编辑态进度展开（见 HomeGroupSection）
    val header = GROUP_HEADER_HEIGHT.toPx().let { if (group.title.isBlank()) it * editProgress.coerceIn(0f, 1f) else it }.roundToInt()
    return header + grid
}

/** 还没组合的组：按 [groupRestHeightPx] 占住同样的高度，组合进来时下方内容不挪位。 */
@Composable
internal fun HomeGroupPlaceholder(group: HomeGroup, editProgress: () -> Float) {
    Spacer(
        Modifier.fillMaxWidth().layout { measurable, constraints ->
            val height = groupRestHeightPx(group, editProgress(), constraints.maxWidth)
                .coerceIn(constraints.minHeight, constraints.maxHeight)
            val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        },
    )
}

/**
 * 组标题行：编辑态左侧把手（拖动上下排序，手势在 [homeDragLayer] 上）、**点组名**打开
 * 「分组设置」抽屉，右侧一个删除按钮。
 *
 * 把手只画记号、不挂手势：命中与拖动全在手势层按快照几何判定，这里不再回读把手位置
 * （旧实现登记 `handleTops` 再拿它合成手指 y，那正是坐标被污染的一处）。
 */
@Composable
private fun GroupHeader(
    group: HomeGroup,
    editing: Boolean,
    liquid: Boolean,
    refraction: Boolean,
    backdrop: Backdrop?,
    /** 编辑态原地改组名：打一个字回调一次。 */
    onRename: (String) -> Unit,
    onAddTile: () -> Unit,
    addTileMenu: @Composable () -> Unit,
    onDeleteGroup: () -> Unit,
    /** 编辑态进度，见 [HomeGroupSection] 的同名参数。 */
    editProgress: () -> Float,
) {
    val dark = LocalIsDarkTheme.current
    // 压在头图上的那一组跟头图的字色；编辑态头图压暗、标题换成输入框，用回主题字色
    val ink = LocalHeadOverlap.current?.ink?.takeUnless { editing } ?: MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    // 把手、按钮、命名胶囊共用的一层很淡的底：同一行里的可操作件读成一套
    val chip = ink.copy(alpha = if (dark) 0.12f else 0.06f)

    var titleFocused by remember { mutableStateOf(false) }
    // 高度固定（GROUP_HEADER_ROW）：组的总高因此是数据的纯函数，组排序的让位几何不依赖回读
    Row(
        Modifier.fillMaxWidth().height(GROUP_HEADER_ROW).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (editing) {
            // 编辑态这一行只有一条组名输入框：点一下改名，长按整行拖这一组（手势层按几何判定，正在打字也一样），「+」收在框内右端。
            // 无名组这一行常规态高度为 0，看得见时一定在编辑态里
            GroupTitleField(
                group.title, ink, muted, chip, onRename,
                onFocusChange = { titleFocused = it },
                modifier = Modifier.weight(1f),
            ) {
                Box {
                    GroupIconButton(Icons.Default.Add, "往这一组添加功能", muted, Color.Transparent, true, onAddTile)
                    addTileMenu()
                }
            }
            // 删除不常驻：空组，或正在改这一组的名字时才出现
            AnimatedVisibility(
                visible = group.tiles.isEmpty() || titleFocused,
                enter = expandHorizontally(tween(200, easing = FastOutSlowInEasing)) + fadeIn(),
                exit = shrinkHorizontally(tween(140)) + fadeOut(tween(100)),
            ) {
                Box(Modifier.padding(start = 8.dp)) {
                    GroupIconButton(Icons.Default.Close, "删除这一组", muted, chip, true, onDeleteGroup)
                }
            }
        } else {
            Text(
                group.title,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private val GROUP_BUTTON_SIZE = 30.dp

/**
 * 组标题行的添加 / 删除：一层很淡的圆底（框内的「+」不带底）、无投影。
 * 玻璃圆钮只留给顶栏那两颗，组里再用一遍，顶栏的主操作就不显眼了。
 */
@Composable
private fun GroupIconButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    fill: Color,
    /** 非编辑态时按钮仍在组合里（看不见），不接点击、不进无障碍树。 */
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // 键只有文案：同一位置换成别的组时手势不重启，必须调最新的回调，否则删的是原来那一组
    val latestClick by rememberUpdatedState(onClick)
    Box(
        Modifier
            .size(GROUP_BUTTON_SIZE)
            .background(fill, CircleShape)
            .pointerInput(label, enabled) { if (enabled) detectTapGestures(onTap = { latestClick() }) },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = if (enabled) label else null, tint = tint, modifier = Modifier.size(16.dp))
    }
}

/**
 * 卡片按下下沉的深度（只在绘制阶段读）。页面盖上时直接复原、只重画一帧：起点按原尺寸记，
 * 缩回来落在原尺寸上，不会落定后再弹一下。按压与可见性只在这里读，变化时不重组整张卡。
 */
@Composable
private fun TilePressDepth(
    press: MutableInteractionSource,
    editing: Boolean,
    depth: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
) {
    val pressed by press.collectIsPressedAsState()
    val pageVisible = LocalPageVisible.current
    LaunchedEffect(pressed, editing, pageVisible) {
        snapshotFlow { pageVisible.value }.collectLatest { visible ->
            if (visible) {
                val down = pressed && !editing
                // 进编辑态（长按拿起）不晃，免得和拿起动效叠在一起
                val spec = when {
                    down -> TilePressIn
                    editing -> HomeTileMotion
                    else -> TileJellyOut
                }
                depth.animateTo(if (down) 1f else 0f, spec)
            } else {
                depth.snapTo(0f)
            }
        }
    }
}

/**
 * 付款码大卡上的二维码。
 *
 * 只在「用餐时段 + 这一页可见」时去取码（[isMealPaymentTime]，见 `PaymentCodeTime.kt`），取到就
 * 整块盖成二维码并每 30 秒自动刷新；取不到 / 不在时段就什么都不画，底下的大卡内容照旧——所以
 * 绝大多数时候它只花一次「现在是不是饭点」的判断，不发任何请求。
 */
@Composable
private fun PaymentCodeOverlay(
    fetch: suspend () -> String?,
    radius: Dp,
    /** 编辑态为 false：不再刷新，码留着。 */
    active: Boolean,
    /** 淡掉了几成（绘制阶段读）：编辑态里看到的是底下的普通卡面。 */
    fade: () -> Float,
) {
    val now = rememberCampusNow()
    val mealTime = isMealPaymentTime(now.time)
    val visible = LocalPageVisible.current.value && active
    // 页面被盖住只停刷新、不清码：否则点开别的卡片时这块会瞬间缩回普通大卡，回来还要等一次取码
    // [fetch] 按账号换（见 HomeCardGroupScreen）：换了账号立刻不画上一个人的码，不等新码取到
    val code by androidx.compose.runtime.key(fetch) {
        produceState<String?>(null, mealTime, visible) {
            if (!mealTime) value = null
            while (mealTime && visible) {
                value = try {
                    fetch()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // 没登录 / 校园卡没登 / 网络抖一下都走这条：不画码，也不弹错
                    null
                }
                delay(PAYMENT_REFRESH_MS)
            }
        }
    }
    val matrix = remember(code, mealTime) { code?.takeIf { mealTime }?.let { qrCodeModules(it) } } ?: return
    Column(
        Modifier
            .sensitive()
            .fillMaxSize()
            .graphicsLayer { alpha = 1f - fade().coerceIn(0f, 1f) }
            .clip(RoundedCornerShape(radius))
            .background(Color.White)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.weight(1f).aspectRatio(1f),
            contentAlignment = Alignment.Center,
        ) {
            CodeMatrixView(matrix = matrix, quietZoneModules = 1, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "付款码 · 自动刷新",
            fontSize = CompactTypography.fontSize,
            lineHeight = CompactTypography.lineHeight,
            color = Color.Black.copy(alpha = 0.65f),
            maxLines = 1,
        )
    }
}

/** 付款码自动刷新的间隔（与原「小组件」那套一致）。 */
private const val PAYMENT_REFRESH_MS = 30_000L

/**
 * 卡片的点击层：整块点开 + 长按进编辑态，并把「从这一块出发」的矩形交给一镜到底。
 *
 * 和经典屏 `opensRow` 是同一套接线：`zoomOrigin` 登记起点，按下 `open` 先登记放大（Compose 回落
 * 转场用它画放大），再按宿主有没有接 [HomeServiceRow.onSeamlessClick] 决定走 KIT 独立 Activity
 * （金标联盟 SharedViewKit）还是普通跳转。宿主没接就退回 `onOpen`，桌面 / Web 与老 ROM 的行为不变。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.tileOpen(
    face: HomeServiceRow,
    radius: Dp,
    press: MutableInteractionSource,
    /** 此刻按下去的进度（0–1）：打开的转场从这个样子接手。 */
    pressDepth: () -> Float,
    /** 转场里画的那张卡：实时画一张真的，内容一定在。 */
    snapshot: @Composable (Modifier) -> Unit,
    /** 编辑态为 false：不接点击与长按（手势归手势层），但修饰链常驻，进出编辑态不拆建。 */
    enabled: Boolean,
    onOpen: () -> Unit,
    onStartEdit: () -> Unit,
): Modifier {
    val origin = rememberZoomOrigin(radius, face = snapshot)
    val openWhilePressed = rememberOpenWhilePressed(press)
    // 编辑态不挂点击：哪怕 enabled = false，点击节点仍在命中链上，编辑态拖拽层的长按拾起会被它搅掉
    if (!enabled) return this.zoomOrigin(origin)
    return this
        .zoomOrigin(origin)
        .instantPress(press)
        .appCombinedClickable(
            interactionSource = press,
            indication = null,
            onClick = {
                // 上一张卡还在飞：不接第二次点击，两个转场抢同一份状态会互相顶掉
                if (!ExpandOrigins.busy) openWhilePressed {
                    // 回弹途中再点，深度可能还在 0 以下
                    val depth = pressDepth().coerceAtLeast(0f)
                    val pressed = ZoomPress(
                        shrinkX = TILE_PRESS_SHRINK * depth * (1f - TILE_JELLY_SQUASH),
                        shrinkY = TILE_PRESS_SHRINK * depth * (1f + TILE_JELLY_SQUASH),
                        dim = TILE_PRESS_DIM * depth,
                    )
                    origin.open(face.key, pressed, face.onSeamlessClick, fallback = onOpen)
                }
            },
            onLongClick = onStartEdit,
        )
}

/**
 * 手指一碰就算按下：滚动容器里系统要等约 100ms 才发按压，快速点一下根本看不到反馈。
 * 只旁听不消费，滚动开始（事件被消费）就松开。
 */
internal fun Modifier.instantPress(source: MutableInteractionSource): Modifier = pointerInput(source) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val press = PressInteraction.Press(down.position)
        source.tryEmit(press)
        do {
            val event = awaitPointerEvent(PointerEventPass.Final)
        } while (event.changes.any { it.pressed } && event.changes.none { it.isConsumed && it.positionChange() != Offset.Zero })
        source.tryEmit(PressInteraction.Release(press))
    }
}

/**
 * 立刻打开，按下的样子与转场同时演；页面盖上之后才松开，返回时卡片还在按下的状态。
 * 连点只开一次。
 */
@Composable
internal fun rememberOpenWhilePressed(source: MutableInteractionSource): (() -> Unit) -> Unit {
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }
    return { open ->
        if (!opening) {
            opening = true
            val hold = PressInteraction.Press(Offset.Zero)
            source.tryEmit(hold)
            open()
            scope.launch {
                delay(300)
                source.emit(PressInteraction.Release(hold))
                opening = false
            }
        }
    }
}

/**
 * 落点占位框：被拖块在**实时布局**里的位置与尺寸，弹簧跟位。
 * 「松手会落在哪」在拖动全程都看得见；松手时幽灵块飞过来与它重合，预览固化成数据。
 *
 * [settling] 为真（松手结算中）时它**渐隐**：幽灵块正飞过来长成原大，落点会在这段时间里被
 * 盖住，所以淡出不会被看见；而等 `finish()` 那一刻才硬消失的话，边框会「啪」一下没掉。
 */
@Composable
private fun DropSlot(
    tile: HomeTile,
    colUnit: Float,
    rowUnit: Float,
    gapPx: Float,
    settling: Boolean,
    /** 占位框跟着卡片圆角走，松手前看到的「空位」才和真身一个形状。 */
    cardCorner: Dp = 22.dp,
) {
    // 四个弹簧只在布局、绘制阶段读：弹的每一帧只重排这一块，不让占位框所在的整块重组
    val x = animateFloatAsState(targetValue = tile.x, animationSpec = HomeReorderMotion, label = "dropX")
    val y = animateFloatAsState(targetValue = tile.y, animationSpec = HomeReorderMotion, label = "dropY")
    val w = animateFloatAsState(targetValue = tile.w, animationSpec = HomeReorderMotion, label = "dropW")
    val h = animateFloatAsState(targetValue = tile.h, animationSpec = HomeReorderMotion, label = "dropH")
    // 拿起时淡入、松手时淡出；五次减速前快后慢，幽灵飞到之前它已经淡得差不多了
    val fade = remember { Animatable(0f) }
    LaunchedEffect(settling) { fade.animateTo(if (settling) 0f else 1f, DropSlotFade) }
    val fill = MiuixTheme.colorScheme.primary.copy(alpha = 0.13f)
    Box(
        Modifier
            // 占位框必须压在同组其它块**之上**：它是"松手会落到这"的唯一提示，
            // 被邻居盖住就等于没有。层级只有 2，仍然在顶层幽灵块（20）之下。
            .zIndex(2f)
            .layout { measurable, _ ->
                val frame = cellFrame(x.value, y.value, w.value, h.value, colUnit, rowUnit, gapPx)
                val width = frame.widthPx.roundToInt().coerceAtLeast(0)
                val height = frame.heightPx.roundToInt().coerceAtLeast(0)
                val placeable = measurable.measure(Constraints.fixed(width, height))
                layout(width, height) { placeable.place(frame.leftTop) }
            }
            .graphicsLayer { alpha = fade.value }
            // 只铺一层很淡的主题色、不描边：是「这里空着」的提示，不是又一张卡。
            // 圆角跟卡片同一条设置；上限是**短边的一半**，所以滑到顶时占位框也是圆饼
            .drawBehind {
                val r = minOf(cardCorner.toPx(), minOf(size.width, size.height) / 2)
                drawRoundRect(fill, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r))
            },
    )
}

/**
 * 「格 → 像素」的唯一换算入口：块的左上角与尺寸都从这里出。
 *
 * 之前 DropSlot 和 HomeTileItem 各写一遍 `x * colUnit` / `w * colUnit - gap`，两处一旦
 * 有一点不一致，占位框和真身就对不上（这也是「网格不对」最容易复发的地方）。收敛成
 * 纯函数后，两者永远同一个矩形。
 *
 * 注意：块贴在格的左上角、宽高各少一个 gap，所以视觉上缝隙集中在右/下侧——这是既有
 * 视觉，保持一致，不在这次重构里改动。
 */
private class CellFrame(val leftTop: IntOffset, val widthPx: Float, val heightPx: Float)

private fun cellFrame(
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    colUnit: Float,
    rowUnit: Float,
    gapPx: Float,
): CellFrame = CellFrame(
    leftTop = IntOffset((x * colUnit).roundToInt(), (y * rowUnit).roundToInt()),
    widthPx = (w * colUnit - gapPx).coerceAtLeast(1f),
    heightPx = (h * rowUnit - gapPx).coerceAtLeast(1f),
)

/**
 * 一块组件。位置由格矩形算出，**位置变化用弹簧动画**（挤开、重排都要 Q 弹）。
 *
 * 编辑态**不挂任何拖拽手势**——移动、缩放、组排序全部由顶层的 [homeDragLayer] 按快照
 * 几何命中并接管。这里只在两种情况挂手势：
 * - 非编辑态：整块点击打开、长按进编辑态（此时 [homeDragLayer] 根本没挂载，不冲突）；
 * - 编辑态的左上角移除按钮：一个独立的点击热区（手势层对这块放行，见 `HomeBoardGeometry.hit`）。
 *
 * 尺寸与位置一律走弹簧（缩放也一样）：缩放时数据是一格一格跳的，snap 会把这些跳变原样
 * 画出来、看着一顿一顿；走弹簧边缘才连续地挪过去。
 */
@Composable
private fun HomeTileItem(
    tile: HomeTile,
    face: HomeServiceRow,
    editing: Boolean,
    liquid: Boolean,
    refraction: Boolean,
    backdrop: Backdrop?,
    colUnit: Float,
    rowUnit: Float,
    gapPx: Float,
    /** 拖动中被拖那张的空位中心（格）；不在拖动为 null。让位的错峰按离它的距离算。 */
    avoidFrom: Offset? = null,
    /** 见 [HomeGroupSection] 的同名参数。 */
    ghostCell: () -> Offset? = { null },
    /** 编辑态进度与装饰进度，见 [HomeGroupSection] 的同名参数。 */
    editProgress: () -> Float,
    chromeProgress: () -> Float,
    /** 付款码取数；null 的语义见 [HomeGroupSection] 的同名参数。 */
    paymentCode: suspend () -> String? = { null },
    /** 这张卡能不能糊；见 [HomeTileFaceBox] 的同名参数。 */
    blurGlass: Boolean = true,
    /** 卡片圆角；见 [HomeGroupSection] 的同名参数。 */
    cardCorner: Dp = 22.dp,
    /** 这一块正被缩放时手指对应的连续尺寸（格），其余时候 null。 */
    resizeSpan: () -> Offset? = { null },
    resizing: Boolean = false,
    onOpen: () -> Unit,
    onStartEdit: () -> Unit,
    onRemoveTile: (tileId: String) -> Unit,
    /** 摆放时把这张卡的活坐标交出去（常规态长按拿起时定位用）。 */
    onPlacedCoords: (LayoutCoordinates) -> Unit = {},
    /** 所在组的页面序号，见 [HomeGroupSection] 的同名参数。 */
    enterIndex: Int = 0,
) {
    val density = LocalDensity.current
    val (pos, nudge) = rememberTileSlide(tile, avoidFrom, ghostCell)
    val liveSpan = rememberTileSpan(tile, resizeSpan)
    val large by remember { derivedStateOf { liveSpan().let { it.x >= 1.5f && it.y >= 1.5f } } }

    // 非编辑态：整块点击打开、长按进编辑态。编辑态这块不挂手势（交给手势层）。
    // 点击走「一镜到底」那套接线，和卡片圆角用同一个半径，转场时放大出来的形状才对得上。
    //
    // 圆角按目标短边截断，不随尺寸动画逐帧改材质参数。绘制时还会按实际大小限幅。
    val target = cellFrame(0f, 0f, tile.w, tile.h, colUnit, rowUnit, gapPx)
    val radius = cardCorner.coerceAtMost(
        with(density) { minOf(target.widthPx, target.heightPx).toDp() } / 2,
    )
    val press = remember { MutableInteractionSource() }
    val pressDepth = remember { Animatable(0f) }
    val editingNow = rememberUpdatedState(editing)
    val interactiveNow = remember { { !editingNow.value } }
    // 叠加层在别处组合，拿不到卡片区的玻璃快照，这里带过去
    val glass = LocalWallpaperGlass.current
    val tap = Modifier.tileOpen(
        face = face,
        radius = radius,
        press = press,
        pressDepth = { pressDepth.value },
        snapshot = { m ->
            // 和原卡完全同一种材质，连背景采样也带上：采样按这张卡在屏幕上的实际位置取，
            // 落回原位时取到的就是原卡那一块，换手那一帧两张逐像素一致（少了采样会透出没糊的壁纸、亮度一跳）
            CompositionLocalProvider(LocalWallpaperGlass provides glass) {
                HomeTileFaceBox(
                    face = face, w = tile.w, h = tile.h, liquid = liquid, refraction = refraction, backdrop = backdrop,
                    blurGlass = blurGlass, cornerRadius = radius, modifier = m,
                    contentSize = IntSize(target.widthPx.roundToInt(), target.heightPx.roundToInt()),
                )
            }
        },
        enabled = !editing,
        onOpen = onOpen,
        onStartEdit = onStartEdit,
    )

    // 动效全在绘制阶段读：按下下沉、编辑态整体收一圈
    TilePressDepth(press, editing, pressDepth)
    // 从上到下、从左到右依次起跳；下方未露面的行不入场，编辑中新建 / 拖回的卡片直接就位。
    val entrance = rememberRevealProgress(
        key = tile.id,
        delayMillis = groupEnterDelay(enterIndex) + (tile.y.toInt().coerceIn(0, 2) * 24 + tile.x.toInt().coerceIn(0, 3) * 12).toLong(),
        spec = HomeTileMotion,
        skip = editing || tile.y >= 3f || enterIndex >= GROUP_ENTER_MAX || !LocalEnterAnimations.current.peek(),
    )

    Box(
        Modifier
            // 正在缩放的这一块压在邻居上面：它按手指走，邻居按网格让位，中途会有交叠
            .zIndex(if (resizing) 1f else 0f)
            .offset { IntOffset((pos.value.x * colUnit).roundToInt(), (pos.value.y * rowUnit).roundToInt()) }
            .layout { measurable, constraints ->
                val span = liveSpan()
                val frame = cellFrame(0f, 0f, span.x, span.y, colUnit, rowUnit, gapPx)
                val width = frame.widthPx.roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)
                val height = frame.heightPx.roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
                val placeable = measurable.measure(
                    constraints.copy(minWidth = width, maxWidth = width, minHeight = height, maxHeight = height),
                )
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
            .onPlaced(onPlacedCoords)
            // 点击层在缩放层外面：起点矩形不含按压缩放
            .then(tap)
            .graphicsLayer {
                val entry = entrance.value
                val depth = pressDepth.value
                // 每张卡自己那一点收缩按位置错开：左上的先动、右下的后动，整板像被一道波扫过
                val wave = stage(editProgress(), ((tile.x + tile.y) * 0.05f).coerceAtMost(0.3f), 1f)
                val settle = 1f - (1f - wave) * (1f - wave) * (1f - wave)
                // 让位途中按速度轻轻收一点、停下时回弹到原大：有「被挤了一下」的劲
                pos.value
                val push = nudge.value
                val speed = pos.velocity + nudge.velocity
                val squeeze = (speed.getDistance() * AVOID_SQUEEZE_PER_SPEED).coerceAtMost(0.04f)
                // 往哪边走，身子就往后仰一点，停下时摆回正
                rotationZ = (-speed.x * AVOID_LEAN_PER_SPEED).coerceIn(-AVOID_LEAN_MAX, AVOID_LEAN_MAX)
                translationX = push.x * colUnit
                val pushed = (push.getDistance() / AVOID_PUSH_CELLS).coerceAtMost(1f)
                val s = (0.86f + 0.14f * entry) * (1f - (1f - EDIT_TILE_SCALE) * settle) * (1f - squeeze) *
                    (1f - AVOID_PUSH_SHRINK * pushed)
                scaleX = s * (1f - TILE_PRESS_SHRINK * depth * (1f - TILE_JELLY_SQUASH))
                scaleY = s * (1f - TILE_PRESS_SHRINK * depth * (1f + TILE_JELLY_SQUASH))
                translationY = 16.dp.toPx() * (1f - entry) + push.y * rowUnit
                alpha = entry.coerceIn(0f, 1f)
            }
            .drawWithContent {
                drawContent()
                val dim = TILE_PRESS_DIM * pressDepth.value
                if (dim > 0f) drawRoundRect(Color.Black.copy(alpha = dim), cornerRadius = CornerRadius(radius.toPx()))
            },
    ) {
        // 柔光玻璃已没有每卡的采样层，圆角和材质可以原地更新，保住卡面组合身份。
        HomeTileFaceBox(
            face = face,
            w = tile.w,
            h = tile.h,
            liquid = liquid,
            refraction = refraction,
            backdrop = backdrop,
            blurGlass = blurGlass,
            cornerRadius = radius,
            interactive = interactiveNow,
            modifier = Modifier.fillMaxSize(),
            liveSpan = liveSpan,
        )

        // 付款码的 2×2 大卡：用餐时段直接把码画在这块上。取不到码 / 不在时段就什么都不画，
        // 下面的卡面照旧。校园卡那块只管余额与消费，不盖码。
        // 进编辑态不拆掉它：一拆就是二维码当场切成普通卡面。留着、跟着编辑态的进度淡掉，退出时再淡回来
        if (large && face.key == AppRoute.PaymentCode.id) {
            PaymentCodeOverlay(
                fetch = paymentCode,
                radius = radius,
                active = !editing,
                fade = { stage(editProgress(), 0f, 0.6f) },
            )
        }

        // 编辑态的两枚记号常驻组合，显隐只在绘制阶段读：进出编辑态时不给每张卡插拔子树和过渡，
        // 几十张卡同一帧切换也只是改一个动画目标
        TileRemoveBadge(tile.id, face.title, editing, chromeProgress, onRemoveTile)
        TileResizeGrip(face, radius, chromeProgress)
    }
}

/** 编辑态左上角的移除记号：热区 [REMOVE_TOUCH]，显隐按装饰进度在绘制阶段算。 */
@Composable
private fun BoxScope.TileRemoveBadge(
    tileId: String,
    title: String,
    editing: Boolean,
    chromeProgress: () -> Float,
    onRemove: (tileId: String) -> Unit,
) {
    // 移除热区的手势按 tileId 只起一次，回调闭包里的网格开关等会变：经 rememberUpdatedState 读最新值
    // 左上角：移除这一块。热区 32dp，视觉只有 18dp；手势层对这个热区放行（HomeHit.Pass）
    val latestRemove by rememberUpdatedState(onRemove)
    // 一个叉，画成小图再贴（见 rememberMark）
    val badgeFill = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.5f)
    val cross = MiuixTheme.colorScheme.surface
    val badge = rememberMark(18.dp, 18.dp, 0.dp, badgeFill, cross) {
        drawCircle(badgeFill)
        val arm = REMOVE_CROSS_ARM.toPx()
        val stroke = REMOVE_CROSS_STROKE.toPx()
        drawLine(cross, center + Offset(-arm, -arm), center + Offset(arm, arm), stroke, StrokeCap.Round)
        drawLine(cross, center + Offset(-arm, arm), center + Offset(arm, -arm), stroke, StrokeCap.Round)
    }
    // 进场的位移、缩放、透明度直接在画的时候算，不给每张卡多开一个图层：
    // 整页内容每帧要被各处玻璃的取样引用好几遍，页面里每多一个图层，渲染线程同步时就多走一个节点
    Box(
        Modifier
            .align(Alignment.TopStart)
            .size(REMOVE_TOUCH)
            .semantics { if (editing) contentDescription = "移除$title" }
            .drawBehind {
                // 第二批：从左上角外斜着滑进来，边滑边长大
                val t = stage(chromeProgress(), 0.2f, 0.85f)
                if (t <= 0f) return@drawBehind
                val p = backOut(t)
                val shift = -7.dp.toPx() * (1f - p)
                val inset = 2.dp.toPx()
                val side = 18.dp.toPx()
                withTransform({
                    translate(shift, shift)
                    // 绕整个热区的中心缩，和原来图层的轴心一致
                    scale(0.5f + 0.5f * p, pivot = center)
                }) {
                    drawImage(
                        badge,
                        dstOffset = IntOffset(inset.roundToInt(), inset.roundToInt()),
                        dstSize = IntSize(side.roundToInt(), side.roundToInt()),
                        alpha = (t * 2f).coerceAtMost(1f),
                    )
                }
            }
            .pointerInput(tileId, editing) {
                if (editing) detectTapGestures(onTap = { latestRemove(tileId) })
            },
    )
}

/** 编辑态右下角缩放把手的视觉：只画记号，手势在手势层。 */
@Composable
private fun BoxScope.TileResizeGrip(face: HomeServiceRow, radius: Dp, chromeProgress: () -> Float) {
    // 右下角：缩放把手的视觉，只画记号、手势在手势层。标的是这一格的右下角，
    // 括线画在卡片外面、探进卡片间的缝里（这一层不裁剪）
    val gripColor = homeCardLabelColor(face.key, face.color, LocalIsDarkTheme.current)
    // 进场演完后的样子存成小图：弧线探到这块画布外面半条线宽，四周多留一圈
    val gripRest = rememberMark(RESIZE_HANDLE_TOUCH, RESIZE_HANDLE_TOUCH, RESIZE_GRIP_STROKE, gripColor, radius) {
        val arc = radius.toPx().coerceAtLeast(RESIZE_GRIP_MIN_ARC.toPx())
        drawArc(
            color = gripColor,
            startAngle = 45f - RESIZE_GRIP_SWEEP / 2f,
            sweepAngle = RESIZE_GRIP_SWEEP,
            useCenter = false,
            topLeft = Offset(size.width - arc * 2, size.height - arc * 2),
            size = Size(arc * 2, arc * 2),
            style = Stroke(width = RESIZE_GRIP_STROKE.toPx(), cap = StrokeCap.Round),
        )
    }
    Canvas(Modifier.align(Alignment.BottomEnd).size(RESIZE_HANDLE_TOUCH)) {
        // 最后一批。不是整段弧一起冒出来：从圆角正中一个点向两头**画开**，同时由细变粗、
        // 从角外贴回轮廓线，到头弹一下
        val t = stage(chromeProgress(), 0.35f, 1f)
        if (t <= 0f) return@Canvas
        if (t >= 1f) {
            val pad = RESIZE_GRIP_STROKE.toPx()
            drawImage(gripRest, topLeft = Offset(-pad, -pad))
            return@Canvas
        }
        val p = backOut(t)
        val arc = radius.toPx().coerceAtLeast(RESIZE_GRIP_MIN_ARC.toPx())
        val fly = 5.dp.toPx() * (1f - p)
        val cx = size.width - arc + fly
        val cy = size.height - arc + fly
        val sweep = RESIZE_GRIP_SWEEP * p
        drawArc(
            color = gripColor,
            startAngle = 45f - sweep / 2f,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(cx - arc, cy - arc),
            size = Size(arc * 2, arc * 2),
            alpha = (t * 2f).coerceAtMost(1f),
            style = Stroke(width = RESIZE_GRIP_STROKE.toPx() * (0.4f + 0.6f * p.coerceAtMost(1f)), cap = StrokeCap.Round),
        )
    }
}

/** 一块卡的位置与让位推开量（格）：都是弹簧，只在布局、绘制阶段读。 */
private data class TileSlide(
    val pos: Animatable<Offset, androidx.compose.animation.core.AnimationVector2D>,
    val nudge: Animatable<Offset, androidx.compose.animation.core.AnimationVector2D>,
)

@Composable
private fun rememberTileSlide(tile: HomeTile, avoidFrom: Offset?, ghostCell: () -> Offset?): TileSlide {
    // 位置：跟数据弹簧（拖动中被挤开的块平滑补位）。只在 offset 的布局阶段读，补位动画不逐帧重组卡面
    val pos = remember { Animatable(Offset(tile.x, tile.y), Offset.VectorConverter) }
    val avoid = rememberUpdatedState(avoidFrom)
    // 挨近就被推开：目标按离被拖卡片的距离现算，弹簧带着惯性追它
    val ghostAt = rememberUpdatedState(ghostCell)
    val self = rememberUpdatedState(tile)
    val nudge = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    LaunchedEffect(nudge) {
        snapshotFlow {
            val ghost = ghostAt.value() ?: return@snapshotFlow Offset.Zero
            val me = self.value
            val away = Offset(me.x + me.w / 2f, me.y + me.h / 2f) - ghost
            val distance = away.getDistance()
            val near = (1f - distance / ((me.w + me.h) / 4f + AVOID_PUSH_REACH)).coerceIn(0f, 1f)
            // 平滑阶梯：远处先有一点点动静，越近推得越快，贴上时趋于平缓——不是到跟前才猛地一躲
            val force = near * near * (3f - 2f * near)
            if (distance < 0.01f) Offset.Zero else away / distance * (AVOID_PUSH_CELLS * force)
        }.collectLatest { nudge.animateTo(it, HomeNudgeMotion) }
    }
    // 目标格一变就改道。不用 LaunchedEffect(tile.x, tile.y)：它每变一次就整个重启，正在走的那段被取消、
    // 速度清零，再重新等一次错峰，手指快速掠过几格时周围的卡一顿一顿地跟
    LaunchedEffect(pos) {
        // 还在错峰等待、没起步的那一次：目标又变了就作废。已经起步的不取消，由下一次 animateTo 接手
        var waiting: Job? = null
        snapshotFlow { self.value.let { Offset(it.x, it.y) } }.collect { target ->
            waiting?.cancel()
            waiting = null
            if (pos.targetValue == target) return@collect
            val from = avoid.value
            // 已经在让位途中：直接改道，带着此刻的速度接着走。只有从静止起步才按离空位的远近错峰
            if (from == null || pos.isRunning) {
                val velocity = pos.velocity
                launch { pos.animateTo(target, HomeAvoidMotion, initialVelocity = velocity) }
            } else {
                val me = self.value
                val away = (target + Offset(me.w / 2f, me.h / 2f) - from).getDistance()
                val stagger = (away * AVOID_STAGGER_MS).toLong().coerceAtMost(AVOID_STAGGER_MAX_MS)
                waiting = launch {
                    delay(stagger)
                    waiting = null
                    pos.animateTo(target, HomeAvoidMotion)
                }
            }
        }
    }
    return TileSlide(pos, nudge)
}

/** 这一块此刻的连续尺寸（格）：缩放中等于手指，其余时候跟数据走弹簧。 */
@Composable
private fun rememberTileSpan(tile: HomeTile, resizeSpan: () -> Offset?): () -> Offset {
    // 尺寸：缩放中直接等于手指（不经过网格），松手再缓缓落到网格；其它情况跟数据走同一条过渡。
    val resizeSpanState = rememberUpdatedState(resizeSpan)
    val targetSpan = rememberUpdatedState(Offset(tile.w, tile.h))
    val spanAnimation = remember { Animatable(Offset(tile.w, tile.h), Offset.VectorConverter) }
    LaunchedEffect(spanAnimation) {
        snapshotFlow { resizeSpanState.value() to targetSpan.value }.collectLatest { (finger, target) ->
            if (finger != null) spanAnimation.snapTo(finger)
            else spanAnimation.animateTo(target, folmeSpring(0.86f, 0.32f, Offset(0.002f, 0.002f)))
        }
    }
    // 连续尺寸只在测量、绘制和形态阈值判断里读取，不让指针每动一像素就重组整张卡面。
    return remember { { resizeSpanState.value() ?: spanAnimation.value } }
}

/**
 * 把一小块固定的记号（删除叉、缩放把手）画成小图，之后每帧只贴图。
 * 圆头线、圆头弧每画一次都要先在 CPU 上把描边展开成路径；编辑态每张卡各有一份，
 * 而整页内容每帧还要被各处玻璃的取样重放好几遍，逐帧现画是编辑态滚动时渲染线程上实测的一大块。
 * 图比 [width]×[height] 四周各大出 [pad]，画的时候坐标原点在留白以内。
 */
@Composable
private fun rememberMark(width: Dp, height: Dp, pad: Dp, vararg keys: Any?, draw: DrawScope.() -> Unit): ImageBitmap {
    val density = LocalDensity.current
    return remember(density, width, height, pad, *keys) {
        with(density) {
            val p = pad.toPx()
            val size = Size(width.toPx(), height.toPx())
            val image = ImageBitmap((size.width + p * 2).roundToInt().coerceAtLeast(1), (size.height + p * 2).roundToInt().coerceAtLeast(1))
            CanvasDrawScope().draw(this, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(image), size) {
                drawContext.transform.translate(p, p)
                draw()
            }
            image
        }
    }
}

/**
 * 组件的材质与内容：尺寸决定排版，材质由「主页卡片液态玻璃」开关决定。
 *
 * 排版这一套是从「小组件模式」的首页（`dev` 的 `HomeWidgetGrid`）搬过来的逐档设计：
 * 1×1 是「图标 + 名称」，横条是「图标 + 小号名称 + 主要数据 + 一行说明」，竖条是
 * 「小号名称 + 大字数据 + 说明」，大方块再压一枚水印图标、字号也大一档。各档共用同一条
 * 「大字 / 一句话」判定（见 [FIGURE_MAX_CHARS] 与 [LIST_TILES]），所以同一个功能在任何
 * 尺寸下强调的都是同一件事。
 *
 * 与那一套唯一的差别：**1×1 一律画图标**，不拿状态数字顶替（小方块上认图标比读数字快）。
 * 网格统一是正方格，1×1 永远放得下图标与名称，所以这里没有任何「窄了就只剩图标」的降级档。
 *
 * 液态玻璃直接复用 App 里已有的那套 `drawBackdrop`（底栏、玻璃顶栏用的同一个），
 * 采样源是首页自己那一层背景，所以透出来的是壁纸而不是组件自己（会成环）。
 */
@OptIn(androidx.compose.animation.ExperimentalAnimationApi::class)
@Composable
internal fun HomeTileFaceBox(
    face: HomeServiceRow,
    w: Float,
    h: Float,
    liquid: Boolean,
    refraction: Boolean,
    backdrop: Backdrop?,
    /**
     * 这一张卡**采不采背景**：只有「自定义图片、且没被模糊程度糊平」才值得采。
     *
     * 纯色 / 渐变背景上模糊采到的就是那片纯色，`lens` 也没东西可折，`vibrancy` 更是无事可做；
     * 壁纸糊到 5dp 以上同理（壁纸已经是一片色块）。这三种情况走 `sampling = false`：**不采样、
     * 不建离屏层、`effects` 一概不跑**，但高光与投影仍由库自己画（同一份 [Highlight] / [Shadow]），
     * 所以观感与采样版一模一样——这一档本来就是为省性能（开关在 vendored 的 
     * `thirdparty/backdrop` 里，见它的 README）。**不铺白**：铺白就像蒙了一层白；卡片只叠一层很淡的功能色（[HomeCardTintOverlay]）。
     *
     * 这条只管「背景上有没有细节」——没有用户可拨的开关，渲染侧自己判断（见下）。
     */
    blurGlass: Boolean = true,
    /**
     * 卡片圆角（dp），**已由调用方按「短边的一半」截断**（见 [HomeTileItem]）。
     *
     * 之所以在这里直接收现成值：本层只看得到「占几格」，看不到一格实际多少 dp，
     * 算不出「拖到顶就是圆饼」需要的那个上限。
     */
    cornerRadius: Dp = 22.dp,
    /**
     * 明细行此刻能不能点：只有常规态的真身可以（编辑态、拖拽幽灵不行）。点的那一刻才问，
     * 进出编辑态时卡面不必跟着重组。
     */
    interactive: () -> Boolean = NeverInteractive,
    modifier: Modifier = Modifier,
    /** 实时尺寸用于切换卡面形态；只在跨越形态阈值时重组。 */
    liveSpan: (() -> Offset)? = null,
    /**
     * 转场里用：文字内容固定按这个尺寸（px）排在左上，不随外框变。外框逐帧变大时只有材质和右下角水印
     * 跟着延出去，内容不重排、不重组——内容区里有按可用宽高取舍的排版，尺寸一变就整张重建。
     */
    contentSize: IntSize? = null,
) {
    val ink = MiuixTheme.colorScheme.onSurface
    val dark = LocalIsDarkTheme.current
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val tintColor = homeCardVividColor(face.key, face.color, dark)
    // 画面有自己的底色，分类色压上去看不清：小标题改用次要字色
    val iconColor = if (AppSkins.scene(face.key) != null) LocalSkinTone.current?.summaryOnScene ?: muted else homeCardLabelColor(face.key, face.color, dark)
    val glassFrame = rememberTileGlassFrame(liquid, refraction, backdrop, blurGlass, cornerRadius)

    // 明细第一条和状态是同一句（通知的状态就是最新一条标题）时，状态让给明细列表，免得一句话画两遍
    val stat = face.stat?.takeIf { s -> s.isNotBlank() && face.lines.none { it.text == s } }
    val lines = face.lines
    val onLink = face.onLink
    val onLine: ((String) -> Unit)? = if (onLink == null) null else { link -> if (interactive()) onLink(link) }
    // 状态短到 8 个字以内、又不是「一句话型」的功能，才当大字数据排（¥128.50、12 周、3 门）；
    // 其余是一句话（「今日暂无空教室」），压成大字就只剩个糊字
    val figure = stat != null && stat.length <= FIGURE_MAX_CHARS && face.key !in LIST_TILES
    // 数据的颜色：只有「出事了」才换色，其余一律跟正文走——大字本身已经够抢眼了
    val statColor = when (face.tone) {
        HomeTone.ALERT -> if (dark) Color(0xFFFFB4AB) else MiuixTheme.colorScheme.error
        HomeTone.ACCENT -> face.color
        HomeTone.NORMAL, HomeTone.MUTED -> ink
    }
    val input = TileFaceInput(stat, lines, onLine, figure, statColor, ink, muted, iconColor)

    Box(modifier.then(glassFrame.material)) {
        // 玻璃单独一层：位置一变它要重画，卡面的文字图标不跟着重录
        val backing = glassFrame.backing
        if (backing != null) Spacer(Modifier.matchParentSize().graphicsLayer().then(backing))
        // 同色渐变 + 右下角水印。裁切形状跟底下材质一致：玻璃按普通圆角画，套 squircle 角上会漏出一条
        val scene = AppSkins.scene(face.key)
        val tone = LocalSkinTone.current
        // 主题给这张卡画了画面：底色、地面、主体铺满整张，替掉渐变和水印图标
        val crowded = lines.isNotEmpty()
        if (scene != null && tone != null) Spacer(
            Modifier
                .matchParentSize()
                .then(if (liquid) Modifier.clip(RoundedCornerShape(cornerRadius)) else Modifier.squircleClip(cornerRadius))
                .drawBehind {
                    drawSkinScene(
                        scene, tone,
                        layout = sceneLayout(size.width, size.height, density, crowded, scene.bleed, fontScale, scene.propSize),
                        alert = face.tone == HomeTone.ALERT,
                        solid = !liquid,
                    )
                },
        ) else HomeCardTintOverlay(
            icon = face.icon,
            color = tintColor,
            dark = dark,
            glass = liquid,
            cornerRadius = cornerRadius,
            useSquircle = !liquid,
            modifier = Modifier.matchParentSize(),
        )
        // 形态按**实时**格数选：拖动把手缩放时逐帧判断，不等松手才重排。
        val shape by remember(w, h, liveSpan) {
            derivedStateOf { tileShapeOf(liveSpan?.invoke() ?: Offset(w, h)) }
        }
        // 字让开画面：横卡往左收，竖的、方的往上收。逐帧按实际大小算，拖着改尺寸时一起动
        val yieldToScene = if (scene == null || tone == null) Modifier else Modifier.layout { measurable, constraints ->
            val room = sceneLayout(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), density, crowded, scene.bleed, fontScale, scene.propSize)
            val placeable = measurable.measure(
                Constraints.fixed(
                    (constraints.maxWidth - room.endReserve).roundToInt().coerceAtLeast(0),
                    (constraints.maxHeight - room.bottomReserve).roundToInt().coerceAtLeast(0),
                ),
            )
            layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, 0) }
        }
        // 形态或内容变了都淡入淡出：旧层画的是当时的内容，数字刷新不会瞬间跳变
        androidx.compose.animation.core.updateTransition(shape to face, label = "tileFace").Crossfade(
            modifier = (if (contentSize == null) Modifier else Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(Constraints.fixed(contentSize.width, contentSize.height))
                layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, 0) }
            }).then(yieldToScene),
            animationSpec = tween(240),
            contentKey = { (s, f) -> listOf(s, f.stat, f.statDetail, f.lines) },
        ) { (now, face) ->
            input.FaceOfShape(now, face, w)
        }
    }
}

/** 卡面材质：[material] 是外层修饰，[backing] 是画在卡面背后单独一层的玻璃（null = 没有）。 */
private class TileGlassFrame(val material: Modifier, val backing: Modifier?)

@Composable
private fun rememberTileGlassFrame(
    liquid: Boolean,
    refraction: Boolean,
    backdrop: Backdrop?,
    blurGlass: Boolean,
    radius: Dp,
): TileGlassFrame {
    val ink = MiuixTheme.colorScheme.onSurface
    val dark = LocalIsDarkTheme.current
    val fill = (if (dark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.72f))
        // 压在头图上的那几张铺成不透明的：颜色和下面的卡一样，头图不从里面透出来
        .let { if (LocalHeadOverlap.current != null) it.compositeOver(MiuixTheme.colorScheme.surface) else it }
    val hairline = homeCardHairline(ink, dark)
    val hairlineWidth = with(LocalDensity.current) { 1f.toDp() }
    // 液态玻璃的白要比毛玻璃更薄：折射与高光是主角，填浓了就只剩一张白卡。
    // 只给采样档用；不采样那一档不铺白（铺白像蒙了一层白），颜色由 HomeCardTintOverlay 叠。
    val liquidFill = wallpaperGlassFill(dark)
    val softLight = rememberWallpaperGlassLight(dark)
    // 玻璃都不开离屏层，画在卡面背后单独的一层（[backing]）：卡片一动只重画那一层，不连带卡面文字重录。
    // - 液态折射：背景快照 + 单趟着色器（折射、边缘清晰、色散、饱和度、轮廓高光，见 WallpaperGlass）；
    //   卡面不透明，投影用系统原生阴影。快照没到、设备跑不了着色器时退回柔光玻璃；
    // - 柔光玻璃：贴模糊快照（快照没到时贴糊好的背景层）+ 白光 + 细描边；
    // - 没有壁纸细节（纯色 / 渐变 / 壁纸已被糊平）：不贴背景，卡片是透的。
    val tone = LocalSkinTone.current
    val sample = backdrop?.takeIf { blurGlass }
    val glass = LocalWallpaperGlass.current
    val glassReady = liquid && refraction && sample != null && glass != null && glass.ready && wallpaperGlassSupported
    val material = when {
        // 不带投影：卡片打开 / 收回的连续转场里没有它，首尾会跳一下
        glassReady -> Modifier
        liquid -> Modifier
        tone != null -> Modifier
            .squircleClip(radius)
            .background(tone.card)
            .squircleBorder(AppSkins.current?.card?.outlineWidth?.takeIf { it > 0.dp } ?: hairlineWidth, tone.outline, radius)
        else -> Modifier
            .squircleClip(radius)
            .background(fill)
            .squircleBorder(hairlineWidth, hairline, radius)
    }
    val backing: Modifier? = when {
        glassReady -> remember(glass, radius, dark) {
            Modifier.liquidGlass(requireNotNull(glass), radius, tint = liquidGlassFill(dark), rimAlpha = wallpaperGlassRimAlpha(dark))
        }
        liquid -> Modifier.softGlass(sample, radius, fill = if (sample != null) liquidFill else Color.Transparent, softLight = softLight, dark = dark)
        else -> null
    }
    return TileGlassFrame(material, backing)
}

/**
 * 判据就是「几格宽 × 几格高」，阈值取半格（1.5）：一格见方是小块，一格高是横条，
 * 一格宽是竖条，两格都到是大方块——弹簧动画经过阈值也不会来回抖。
 */
private fun tileShapeOf(span: Offset): HomeTileShape = when {
    span.x < 1.5f && span.y < 1.5f -> HomeTileShape.Icon
    span.y < 1.5f -> if (span.x >= 2.5f) HomeTileShape.WideXL else HomeTileShape.Wide
    span.x < 1.5f -> HomeTileShape.Tall
    span.x < 2.5f && span.y < 2.5f -> HomeTileShape.Large
    span.y < 2.5f -> HomeTileShape.Panorama
    span.x < 2.5f -> HomeTileShape.Tower
    else -> HomeTileShape.Board
}

/** 各形态排版共用的输入：状态文案、明细、配色（由 [HomeTileFaceBox] 按当前卡面算好）。 */
private class TileFaceInput(
    val stat: String?,
    val lines: List<HomeLine>,
    val onLine: ((String) -> Unit)?,
    /** 状态够短、当大字数据排；否则是一句话。 */
    val figure: Boolean,
    val statColor: Color,
    val ink: Color,
    val muted: Color,
    val iconColor: Color,
)

private val FIGURE_SIZES = listOf(19)
private val SCENE_FIGURE_SIZES = listOf(19, 17, 15, 14)

/** 按形态分派到各档排版。[face] 是淡入淡出里这一层自己的卡面，[w] 是落定的格宽。 */
@Composable
private fun TileFaceInput.FaceOfShape(shape: HomeTileShape, face: HomeServiceRow, w: Float) {
    when (shape) {
        HomeTileShape.Icon -> IconFace(face)
        HomeTileShape.Wide -> WideFace(face)
        HomeTileShape.Tall -> TallFace(face)
        HomeTileShape.Large -> LargeFace(face)
        HomeTileShape.WideXL -> WideXLFace(face)
        HomeTileShape.Panorama -> PanoramaFace(face)
        HomeTileShape.Tower -> TowerFace(face)
        HomeTileShape.Board -> BoardFace(face, w)
    }
}

/** 1×1：左上角名称，图标由右下角水印承担；系统字号 1.5x 时最多两行不裁切（#622）。 */
@Composable
private fun TileFaceInput.IconFace(face: HomeServiceRow) {
    Box(
        Modifier.fillMaxSize().padding(horizontal = 9.dp, vertical = 9.dp),
        contentAlignment = Alignment.TopStart,
    ) {
        Text(
            face.title,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 横条（2×1 起）：主题色名称 + 主要数据 + 一行说明。系统字号放大后按重要程度从上往下留（#622）。 */
@Composable
private fun TileFaceInput.WideFace(face: HomeServiceRow) {
    BoxWithConstraints(
        Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        val fontScale = LocalDensity.current.fontScale
        val labelHeight = HomeTileType.line(13f, fontScale)
        val detailHeight = with(LocalDensity.current) { CompactTypography.lineHeight.toDp() }
        val statText = face.stat?.takeIf { it.isNotBlank() } ?: lines.firstOrNull()?.text ?: face.heroText
        // 去掉左侧小图标后可用宽度更宽，长一点的数据也不容易过早退回正文；
        // 主题的画面占掉一截宽度时先缩一两号，还放不下才退回正文
        val measurer = rememberTextMeasurer()
        val widthLimit = with(LocalDensity.current) { (maxWidth - 4.dp).toPx() }
        val fit = (if (AppSkins.scene(face.key) != null) SCENE_FIGURE_SIZES else FIGURE_SIZES).firstOrNull { size ->
            val style = Editorial.figure.copy(fontSize = size.sp, lineHeight = 23.sp)
            measurer.measure(AnnotatedString(statText), style, maxLines = 1).size.width <= widthLimit
        }
        val figureStyle = Editorial.figure.copy(fontSize = (fit ?: 19).sp, lineHeight = 23.sp)
        val useFigure = figure && fit != null
        val statHeight = HomeTileType.line(if (useFigure) 23f else 16f, fontScale)
        val wideDetail = face.statDetail?.takeIf { it.isNotBlank() } ?: lines.firstOrNull()?.text
        val titled = face.isTitled
        val showDetail = (useFigure || titled) && wideDetail != null &&
            labelHeight + statHeight + detailHeight + 3.dp <= maxHeight
        val showLabel = labelHeight + statHeight + 3.dp +
            (if (showDetail) detailHeight else 0.dp) <= maxHeight
        val sentenceLines = if (!titled && labelHeight + 3.dp + statHeight * 2f <= maxHeight) 2 else 1
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
        ) {
            if (showLabel) {
                Text(
                    face.labelText,
                    fontSize = CompactTypography.fontSize,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = iconColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
            }
            Text(
                statText,
                style = if (useFigure) {
                    figureStyle
                } else {
                    MiuixTheme.textStyles.body2.copy(fontSize = 12.5.sp, lineHeight = 16.sp)
                },
                color = statColor,
                maxLines = if (useFigure) 1 else sentenceLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (showDetail) {
                TileDetail(face, wideDetail, CompactTypography.fontSize, CompactTypography.lineHeight, muted, maxLines = 1)
            }
        }
    }
}

/** 竖条（1×2 起）：去掉重复小图标，名称用主题色置顶、数据放大，剩下的高度列明细。 */
@Composable
private fun TileFaceInput.TallFace(face: HomeServiceRow) {
    if (!figure && (lines.isEmpty() || lines.any { it.text.length > TALL_LINE_MAX_CHARS })) {
        HomeTileEntry(face, iconColor, ink, muted, count = lines.size)
    } else {
        Column(Modifier.fillMaxSize().padding(10.dp)) {
            Text(
                face.title,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = iconColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (stat != null) {
                Spacer(Modifier.height(7.dp))
                Text(
                    stat,
                    style = if (figure) {
                        Editorial.figure.copy(fontSize = 19.sp, lineHeight = 24.sp)
                    } else {
                        MiuixTheme.textStyles.body2.copy(fontSize = 12.sp, lineHeight = 16.sp)
                    },
                    color = statColor,
                    maxLines = if (figure) 1 else 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!face.statDetail.isNullOrBlank()) {
                    Text(
                        face.statDetail,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        color = muted,
                        maxLines = if (figure && lines.isEmpty()) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (lines.isNotEmpty() && lines.none { it.text.length > TALL_LINE_MAX_CHARS }) {
                Spacer(Modifier.height(6.dp))
                TileLines(lines, ink, muted, onLine, compact = true, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** 大方块（2×2 起）：名称抬头 + 大字数据 + 明细 */
@Composable
private fun TileFaceInput.LargeFace(face: HomeServiceRow) {
    if (stat == null && lines.isEmpty()) {
        HomeTileCentered(face, iconColor, ink, muted)
    } else {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(14.dp)) {
                TileHeader(face, iconColor, ink)
                if (stat != null) {
                    Spacer(Modifier.height(7.dp))
                    Text(
                        stat,
                        style = if (figure) {
                            Editorial.figure.copy(fontSize = 26.sp, lineHeight = 31.sp)
                        } else {
                            MiuixTheme.textStyles.body2.copy(fontSize = 13.sp, lineHeight = 17.sp)
                        },
                        color = statColor,
                        maxLines = if (figure || lines.isNotEmpty()) 1 else 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!face.statDetail.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        TileDetail(face, face.statDetail, 10.5.sp, 14.sp, muted, maxLines = if (figure || lines.isNotEmpty()) 1 else 2)
                    }
                }
                if (lines.isNotEmpty()) {
                    Spacer(Modifier.height(if (stat != null) 8.dp else 6.dp))
                    TileLines(lines, ink, muted, onLine, compact = false, brief = true, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/** 长横条（3×1 起）：去掉重复小图标，把宽度更充分留给标题、大字数据与明细 */
@Composable
private fun TileFaceInput.WideXLFace(face: HomeServiceRow) {
    if (!figure && lines.isNotEmpty()) Row(
        Modifier.fillMaxSize().padding(start = 13.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(62.dp), verticalArrangement = Arrangement.Center) {
            Box(Modifier.width(18.dp).height(3.dp).background(iconColor, RoundedCornerShape(2.dp)))
            Spacer(Modifier.height(5.dp))
            Text(
                face.title,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        TileLines(lines, ink, muted, onLine, compact = false, modifier = Modifier.weight(1f).fillMaxHeight())
    } else BoxWithConstraints(
        Modifier.fillMaxSize().padding(horizontal = 13.dp, vertical = 8.dp),
    ) {
        val fontScale = LocalDensity.current.fontScale
        val labelHeight = HomeTileType.line(13f, fontScale)
        val heroHeight = HomeTileType.line(if (figure) 24f else 17f, fontScale)
        val detailHeight = if (!face.statDetail.isNullOrBlank()) {
            HomeTileType.line(14f, fontScale) + 3.dp
        } else {
            0.dp
        }
        val showLabel = labelHeight + 2.dp + heroHeight + detailHeight <= maxHeight
        Row(
            Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                if (showLabel) {
                    Text(
                        face.labelText,
                        fontSize = CompactTypography.fontSize,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = iconColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                }
                TileHero(face, stat ?: face.heroText.takeIf { it.isNotBlank() }, figure, statColor, muted, figureSize = 20, bodySize = 12.5f, bodyLines = 2, detailLines = 1)
            }
            if (lines.isNotEmpty()) {
                TileDivider(vertical = true, color = muted)
                TileLines(lines, ink, muted, onLine, compact = true, modifier = Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

/** 宽卡（3×2 起）：左半边大字数据 + 说明，右半边明细带说明 */
@Composable
private fun TileFaceInput.PanoramaFace(face: HomeServiceRow) {
    if (stat == null && lines.isEmpty()) {
        HomeTileCentered(face, iconColor, ink, muted)
    } else {
        Row(Modifier.fillMaxSize().padding(16.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                TileHeader(face, iconColor, ink)
                Spacer(Modifier.weight(1f))
                TileHero(face, stat, figure, statColor, muted, figureSize = 30, bodySize = 14f, bodyLines = 3, detailLines = 2)
            }
            if (lines.isNotEmpty()) {
                TileDivider(vertical = true, color = muted)
                TileLinesRich(lines, ink, muted, onLine, columns = 1, modifier = Modifier.weight(1.2f).fillMaxHeight())
            }
        }
    }
}

/** 高卡（2×3 起）：数据再大一号，下面两行一条的明细铺满剩下的高度 */
@Composable
private fun TileFaceInput.TowerFace(face: HomeServiceRow) {
    if (stat == null && lines.isEmpty()) {
        HomeTileCentered(face, iconColor, ink, muted)
    } else {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            TileHeader(face, iconColor, ink)
            Spacer(Modifier.height(12.dp))
            TileHero(face, stat, figure, statColor, muted, figureSize = 32, bodySize = 14f, bodyLines = 3, detailLines = 2)
            if (lines.isNotEmpty()) {
                TileDivider(vertical = false, color = muted)
                TileLinesRich(lines, ink, muted, onLine, columns = 1, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** 大板（3×3 起）：数据最大，明细收在内嵌底色里；四格宽时分两栏 */
@Composable
private fun TileFaceInput.BoardFace(face: HomeServiceRow, w: Float) {
    if (stat == null && lines.isEmpty()) {
        HomeTileCentered(face, iconColor, ink, muted)
    } else {
        // 按落定的格数分栏（拖动缩放时不逐帧重组）
        val wideBoard = w >= 3.5f
        Column(Modifier.fillMaxSize().padding(18.dp)) {
            TileHeader(face, iconColor, ink)
            Spacer(Modifier.height(14.dp))
            TileHero(face, stat, figure, statColor, muted, figureSize = 40, bodySize = 15f, bodyLines = 3, detailLines = 2)
            if (lines.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                TileLinesRich(
                    lines, ink, muted, onLine,
                    columns = if (wideBoard) 2 else 1,
                    modifier = Modifier.weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(ink.copy(alpha = 0.04f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}


/**
 * 大卡里的明细列表（今天的课、最近几笔、常用电话……）：按剩余高度能放几行就放几行，
 * 不画半截。带链接的一行可点（编辑态与幽灵块上 [onLine] 为 null）。
 */
@Composable
private fun TileLines(
    lines: List<HomeLine>,
    ink: Color,
    muted: Color,
    onLine: ((String) -> Unit)?,
    compact: Boolean,
    /** 窄卡（2×2）：有 [HomeLine.badge] 的只显示它，把宽度让给标题。 */
    brief: Boolean = false,
    modifier: Modifier = Modifier,
) {
    // 行高按字号算：13sp 的行在 1.25x 下要 16.25dp，还按原来的 16dp 排就会被切掉（#622）。
    // 行高随字号一起长，FitRows 也就自然少放几行，不会摆出半截。
    val rowHeight = HomeTileType.row(
        lineHeightSp = if (compact) 13f else 15f,
        paddingDp = if (compact) 3f else 5f,
        fontScale = LocalDensity.current.fontScale,
    )
    FitRows(rowHeight, modifier) {
        lines.take(MAX_TILE_LINE_ROWS).forEach { line -> TileLineRow(line, rowHeight, ink, muted, onLine, compact, brief) }
    }
}

/** [TileLines] 的一行：圆点 + 正文 + 右侧说明，带链接的整行可点。 */
@Composable
private fun TileLineRow(
    line: HomeLine,
    rowHeight: Dp,
    ink: Color,
    muted: Color,
    onLine: ((String) -> Unit)?,
    compact: Boolean,
    brief: Boolean,
) {
    val link = line.link
    Row(
        Modifier
            .fillMaxWidth()
            .height(rowHeight)
            .lineLink(link, onLine, 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(4.dp).background(muted.copy(alpha = 0.55f), CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(
            line.text,
            fontSize = if (compact) CompactTypography.fontSize else 11.5.sp,
            lineHeight = if (compact) 13.sp else 15.sp,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val detail = if (brief) line.badge ?: line.detail else line.detail
        if (!compact && !detail.isNullOrBlank()) {
            Spacer(Modifier.width(6.dp))
            Text(
                detail,
                fontSize = CompactTypography.fontSize,
                lineHeight = 13.sp,
                color = muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // 说明不设上限时 Row 先量它，长作者名会把标题挤成省略号。上限是整行宽的 45%：
                // Row 先量不带权重的子项，轮到它时剩下的宽 = 整行 − 圆点 4dp − 两道间隔各 6dp
                modifier = Modifier.layout { measurable, constraints ->
                    val rowWidth = constraints.maxWidth + LINE_FIXED_WIDTH.roundToPx()
                    val cap = (rowWidth * 0.45f).toInt().coerceIn(constraints.minWidth, constraints.maxWidth)
                    val placeable = measurable.measure(constraints.copy(maxWidth = cap))
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                },
            )
        }
    }
}

/** 带链接的明细行整行可点；[onLine] 为 null（编辑态、幽灵块）时不可点。 */
@Composable
private fun Modifier.lineLink(link: String?, onLine: ((String) -> Unit)?, radius: Dp): Modifier =
    if (link != null && onLine != null) {
        clip(RoundedCornerShape(radius)).clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = appSinkFeedback(),
            onClick = { onLine(link) },
        )
    } else {
        this
    }

/** 明细一行里不带权重的固定宽度（圆点 + 两道间隔），见 [TileLines] 里说明文字的上限。 */
private val LINE_FIXED_WIDTH = 16.dp

/** 卡片明细最多组合这么多行（四格高的大板按最矮的行高也放不下更多）。 */
private const val MAX_TILE_LINE_ROWS = 24

/**
 * 一列等高的行：按可用高度能放几行就摆几行，放不下的整行不摆（不画半截）。
 * 行都组合，只在测量时按高度取舍——不用 BoxWithConstraints，免得每张卡一个子组合。
 */
@Composable
private fun FitRows(rowHeight: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier.fillMaxWidth()) { measurables, constraints ->
        val h = rowHeight.roundToPx()
        val fit = if (constraints.hasBoundedHeight && h > 0) constraints.maxHeight / h else measurables.size
        val count = minOf(fit, measurables.size)
        val row = Constraints.fixed(constraints.maxWidth, h)
        val placeables = measurables.take(count).map { it.measure(row) }
        layout(constraints.maxWidth, (count * h).coerceIn(constraints.minHeight, constraints.maxHeight)) {
            placeables.forEachIndexed { i, p -> p.place(0, i * h) }
        }
    }
}

/** 大卡的抬头：主题色短竖条 + 名称（图标已在右下角放大铺底，不再重复画小图标）。 */
@Composable
private fun TileHeader(face: HomeServiceRow, iconColor: Color, ink: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).height(14.dp).background(iconColor, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(7.dp))
        Text(
            face.title,
            fontSize = 13.5.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 主数据 + 说明。短数据（[figure]）按 [figureSize] 的大字排，一句话型按 [bodySize] 正文排，
 * 和小卡同一条判据，所以同一个功能在任何尺寸下强调的都是同一件事。
 */
@Composable
private fun TileHero(
    face: HomeServiceRow,
    stat: String?,
    figure: Boolean,
    statColor: Color,
    muted: Color,
    figureSize: Int,
    bodySize: Float,
    bodyLines: Int,
    detailLines: Int,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        if (stat != null) {
            Text(
                stat,
                style = if (figure) {
                    Editorial.figure.copy(fontSize = figureSize.sp, lineHeight = (figureSize * 1.2f).sp)
                } else {
                    MiuixTheme.textStyles.body2.copy(fontSize = bodySize.sp, lineHeight = (bodySize * 1.35f).sp)
                },
                fontWeight = if (figure) null else FontWeight.Medium,
                color = statColor,
                maxLines = if (figure || face.isTitled) 1 else bodyLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!face.statDetail.isNullOrBlank()) {
            Spacer(Modifier.height(3.dp))
            TileDetail(face, face.statDetail, 11.5.sp, 15.sp, muted, detailLines)
        }
    }
}

/** 大字是标题的卡（[TITLED_TILES]）：标题只占一行，说明一定要露出来。 */
private val HomeServiceRow.isTitled: Boolean get() = key in TITLED_TILES && !statDetail.isNullOrBlank()

/** 大字下面的说明。标题型的卡写的是「课程 · 截止时间」：只排一行，放不下时截课程名，截止时间总能看全。 */
@Composable
internal fun TileDetail(face: HomeServiceRow, text: String, fontSize: TextUnit, lineHeight: TextUnit, color: Color, maxLines: Int) {
    val cut = if (face.isTitled) text.lastIndexOf(" · ") else -1
    if (cut <= 0) {
        Text(text, fontSize = fontSize, lineHeight = lineHeight, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    } else {
        Row {
            Text(
                text.substring(0, cut), fontSize = fontSize, lineHeight = lineHeight, color = color,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
            Text(text.substring(cut), fontSize = fontSize, lineHeight = lineHeight, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 卡片上那一行大字：内置功能取副标题（状态/说明），插件页取页面标题。 */
private val HomeServiceRow.heroText: String get() = if (heroIsTitle) title else subtitle

/** 数据区和明细区之间的一道细线。 */
@Composable
private fun TileDivider(vertical: Boolean, color: Color) {
    if (vertical) {
        Box(Modifier.padding(horizontal = 12.dp).fillMaxHeight().width(0.5.dp).background(color.copy(alpha = 0.22f)))
    } else {
        Box(Modifier.padding(vertical = 12.dp).fillMaxWidth().height(0.5.dp).background(color.copy(alpha = 0.22f)))
    }
}

/**
 * 大卡的明细：一条两行（正文 + 说明），按剩余高度能放几行放几行，不画半截。
 * [columns] 为 2 时按行两两排开（四格宽的大板）。带链接的一条可点。
 */
@Composable
private fun TileLinesRich(
    lines: List<HomeLine>,
    ink: Color,
    muted: Color,
    onLine: ((String) -> Unit)?,
    columns: Int,
    modifier: Modifier = Modifier,
) {
    val anyDetail = lines.any { !it.detail.isNullOrBlank() }
    // 一条两行（正文 16sp + 说明 14sp）时两行都得按字号放出来，原来写死 40dp / 26dp（#622）。
    val fontScale = LocalDensity.current.fontScale
    val rowHeight = if (anyDetail) {
        HomeTileType.line(16f, fontScale) + HomeTileType.line(14f, fontScale) + 10.dp
    } else {
        HomeTileType.row(16f, 10f, fontScale)
    }
    FitRows(rowHeight, modifier) {
        lines.take(MAX_TILE_LINE_ROWS * columns).chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth().height(rowHeight), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { line ->
                    val link = line.link
                    Row(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .lineLink(link, onLine, 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(5.dp).background(muted.copy(alpha = 0.55f), CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(line.text, fontSize = 12.5.sp, lineHeight = 16.sp, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!line.detail.isNullOrBlank()) {
                                Text(line.detail, fontSize = 10.5.sp, lineHeight = 14.sp, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                // 最后一行不满时补位，别让单条撑满两栏
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}


/**
 * 卡片内容的形态，由**实时**格数决定（见 [HomeTileFaceBox] 里的判据）。
 *
 * - [Icon] 1×1、[Wide] 2×1、[Tall] 1×2 起、[Large] 2×2：小组件模式那四档；
 * - [WideXL] 3×1 起：横条右边再列两条明细；
 * - [Panorama] 3×2 起：左边大字数据，右边明细带说明；
 * - [Tower] 2×3 起：数据再大一号，下面两行一条的明细铺满；
 * - [Board] 3×3 起：数据最大，明细在内嵌底色里，四格宽时分两栏。
 */
private enum class HomeTileShape { Icon, Wide, WideXL, Tall, Large, Panorama, Tower, Board }

/**
 * 没有状态的功能（社区、黄页这类）：左上主题色短竖条 + 名称 + 说明，
 * 视觉主体交给右下角的放大裁切图标与辐射晕染，不再重复绘制小图标。
 */
@Composable
private fun HomeTileCentered(
    face: HomeServiceRow,
    iconColor: Color,
    ink: Color,
    muted: Color,
) {
    Column(
        Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.Top,
    ) {
        Box(Modifier.width(20.dp).height(3.dp).background(iconColor, RoundedCornerShape(2.dp)))
        Spacer(Modifier.height(8.dp))
        Text(
            face.title,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
            color = ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (face.subtitle.isNotBlank()) {
            Spacer(Modifier.height(5.dp))
            Text(
                face.subtitle,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                color = muted,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 一格宽的竖条当入口用：左上名称 + 徽章/说明，右下角由放大裁切图标与辐射晕染承接视觉。
 */
@Composable
private fun HomeTileEntry(face: HomeServiceRow, iconColor: Color, ink: Color, muted: Color, count: Int) {
    Column(
        Modifier.fillMaxSize().padding(10.dp),
        verticalArrangement = Arrangement.Top,
    ) {
        Text(
            face.title,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (count > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                "$count 条",
                fontSize = CompactTypography.fontSize,
                lineHeight = CompactTypography.lineHeight,
                fontWeight = FontWeight.SemiBold,
                color = iconColor,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(iconColor.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        } else if (face.subtitle.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                face.subtitle,
                fontSize = CompactTypography.fontSize,
                lineHeight = 13.sp,
                color = muted,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 一格宽的竖条里一行明细最多放这么多字，再长就只剩省略号，竖条改当入口（见 [HomeTileEntry]）。 */
private const val TALL_LINE_MAX_CHARS = 6

/** 状态不超过这么多字才当大号数字排（¥128.50、12 周、3 门），再长就是一句话。 */
private const val FIGURE_MAX_CHARS = 8

/**
 * 状态天生是一句话、不适合当大字数字排的功能（空教室「今日暂无空教室」、通知「3 条未读」）。
 *
 * 名单与「小组件模式」那一套保持一致；用路由 id 而不是字符串字面量，改名时会一起变。
 */
private val LIST_TILES = setOf(
    AppRoute.Lms().id,
    AppRoute.Community.id,
    AppRoute.Games.id,
    AppRoute.Agent.id,
    AppRoute.Notification.id,
    AppRoute.YellowPage.id,
)

/** 大字是一条标题、说明写它属于谁和什么时候截止的功能。 */
private val TITLED_TILES = setOf(AppRoute.Lms().id)
