package com.xjtu.toolbox.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.anim.folmeSpring

/** 组与组之间的间距（每组自带标题行，间距比组内组件缝隙大一档）。 */
internal val GROUP_GAP = 20.dp

/** 第一组与上方头卡之间的间距。 */
internal val FIRST_GROUP_GAP = 20.dp

/** 宽屏下卡片组并排两列时的列间距。 */
internal val BOARD_COLUMN_GAP = 24.dp

/** 内容区宽度达到这一档时，卡片组拆成两列并排（macOS 全屏 / 平板横屏）。 */
internal val WIDE_TWO_COL_MIN_WIDTH = 760.dp

/** 单列首页内容区最大宽度（超过后居中，防止半屏桌面窗口把 1×1 方块拉成巨块）。 */
internal val SINGLE_COL_MAX_WIDTH = 520.dp

/** 双列宽屏首页内容区最大宽度（两列各约 460dp，单格保持手机级比例）。 */
internal val WIDE_CONTENT_MAX_WIDTH = 980.dp

/** 自由拖拽模式的边界联动容差（格）：离邻居的边不到这个距离就吸过去。 */
private const val EDGE_LINK_CELLS = 0.28f

/** 卡片收缩、压暗这些跟着编辑进度走的效果最多按这么多算（整页缩放不受限）。 */
private const val EDIT_PROGRESS_CAP = 1.15f

/**
 * 步进弹簧一帧最多走这么久（秒）。只为吃掉偶发的长卡顿（两三百毫秒那种）；定得太小的话帧率一低，
 * 弹簧每帧都走不满真实时间，整段动画就成了慢动作。
 */
private const val SPRING_FRAME_CAP = 0.064f

/** 装饰出场 / 退场的弹簧（原 HomeChromeMotion 的参数）。 */
private const val CHROME_RESPONSE = 0.55f
private const val CHROME_DAMPING = 0.9f

/** 捏合松手后回弹的弹簧：响应（秒）与阻尼比。阻尼小，会冲过目标再荡回来一两下。 */
private const val PINCH_SETTLE_RESPONSE = 0.38f
private const val PINCH_SETTLE_DAMPING = 0.55f
private const val PINCH_SETTLE_DAMPING_FAR = 0.72f

/** 版面里用到的像素常量（按当前密度折算），几何表与滚动补偿共用。 */
internal data class BoardMetrics(
    val tileGapPx: Float,
    val groupGapPx: Float,
    val headerPx: Float,
    val firstGapPx: Float,
    val handlePx: Float,
    val removePx: Float,
    val columns: Int = 1,
    val colGapPx: Float = 0f,
)

internal fun Density.boardMetrics(columns: Int = 1) = BoardMetrics(
    tileGapPx = HomeTileGap.toPx(),
    groupGapPx = GROUP_GAP.toPx(),
    headerPx = GROUP_HEADER_HEIGHT.toPx(),
    firstGapPx = FIRST_GROUP_GAP.toPx(),
    handlePx = RESIZE_HANDLE_TOUCH.toPx(),
    removePx = REMOVE_TOUCH.toPx(),
    columns = columns.coerceAtLeast(1),
    colGapPx = if (columns > 1) BOARD_COLUMN_GAP.toPx() else 0f,
)

/** 标题为空的组：标题区随编辑态进度展开，几何表按进度折算它们的高度。 */
private fun blankTitled(groups: List<HomeGroup>): Set<String> =
    groups.filter { it.title.isBlank() }.mapTo(mutableSetOf()) { it.id }

/**
 * 按帧步进的弹簧：每帧最多算 20 毫秒。主线程卡住时它原地等，恢复后接着走；按真实时间走的弹簧
 * 会在卡顿里走完大半程，画面一恢复动画已经快演完了。
 */
private suspend fun Animatable<Float, androidx.compose.animation.core.AnimationVector1D>.springStepped(
    target: Float,
    response: Float,
    damping: Float,
    velocity: Float,
    onFrame: (Float) -> Unit = {},
) {
    val omega = (2 * kotlin.math.PI / response).toFloat()
    var value = this.value
    var speed = velocity
    var last = -1L
    while (abs(value - target) > 0.001f || abs(speed) > 0.02f) {
        val now = withFrameNanos { it }
        var left = com.xjtu.toolbox.nav.SystemMotion.scaled(if (last < 0L) 0.008f else ((now - last) / 1e9f).coerceIn(0f, SPRING_FRAME_CAP))
        last = now
        while (left > 0f) {
            val step = minOf(left, 0.004f)
            speed += (-omega * omega * (value - target) - 2f * damping * omega * speed) * step
            value += speed * step
            left -= step
        }
        snapTo(value)
        onFrame(value)
    }
    snapTo(target)
    onFrame(target)
}

/**
 * 编辑态的动效进度，都只在绘制阶段读：[editProgress] 管卡片收一圈、刊头压暗（捏合时跟手），
 * [chromeProgress] 管角标、把手、组头按钮、无名组标题区（不跟手，编辑态一切换就自己走完）。
 */
@Stable
internal class EditMotion(on: Boolean) {
    // 编辑态进度（0 常规 → 1 编辑），只在绘制阶段读：卡片收一圈、刊头压暗都按它走。
    // 捏合中直接等于手指给的进度（pinch，NaN = 没在捏），其余时候是切换动画的值
    val editAnim = Animatable(if (on) 1f else 0f)
    var pinch by mutableFloatStateOf(Float.NaN)
    // 捏合可以捏得比编辑态小得多（进度远大于 1），那一截只给整页缩放用；卡片、压暗最多按略过头算
    val boardProgress: () -> Float = { if (pinch.isNaN()) editAnim.value else pinch }
    val editProgress: () -> Float = { boardProgress().coerceIn(0f, EDIT_PROGRESS_CAP) }
    // 装饰进度（角标、把手、组头按钮、无名组标题区）：不跟手，编辑态一切换就自己走完
    val chromeAnim = Animatable(if (on) 1f else 0f)
    val chromeProgress: () -> Float = { chromeAnim.value }
    // 捏合松手已经自己起了整页那根弹簧（带手指速度）：切换编辑态时别再重起一遍
    val pinchSettling = booleanArrayOf(false)
    // 捏合回弹的代次：新的一次回弹或别的切换动画起来时，旧的那次自己停下
    val editSettleEpoch = intArrayOf(0)

    // 预备态：两指一落下就先把编辑态的界面组合好（几十张卡片同一帧重组，会卡一两帧，这时画面
    // 静止、看不出来），但对外还不算进了编辑态——装饰、标题行、空组、顶栏都等松手才出场。
    // 松手时就只剩起动画，不再有重活。没捏成就悄悄撤掉
    var armed by mutableStateOf(false)

    /** 捏合松手：[exiting] 为真表示编辑态向外张；[commit] 为真就切换状态，否则弹回原状态。 */
    suspend fun settlePinch(
        exiting: Boolean,
        commit: Boolean,
        progress: Float,
        velocity: Float,
        editing: HomeEditState,
        stored: HomeLayout,
        onSaveAndQuit: () -> Unit,
    ) {
        // 动画值先接到手指松开的位置，再交还给它：中间没有一帧跳变
        editAnim.snapTo(progress)
        pinch = Float.NaN
        val toEdit = if (exiting) !commit else commit
        val target = if (toEdit) 1f else 0f
        // 回弹的初速度：已经越过目标就从零起步、直接往回弹；没拉满的才带一点手上的速度。
        // 不然快捏/快张时弹簧会顺着手势再往外冲一大截，松手反而先跑过头再弹回
        val start = if (toEdit) {
            if (progress >= 1f) 0f else velocity.coerceIn(0f, 3f)
        } else {
            if (progress <= 0f) 0f else velocity.coerceIn(-3f, 0f)
        }
        if (commit) {
            pinchSettling[0] = true
            if (exiting) {
                onSaveAndQuit()
            } else {
                // 编辑态的重组在两指落下时就做完了（见 onArm），这里只是把装饰放出来：
                // 回弹和装饰同一帧起步，松手这一刻没有重活
                if (!editing.on) editing.begin(stored)
                armed = false
            }
        }
        // 回弹按帧步进、每帧最多算 20 毫秒：进/出编辑态后主线程还会连卡几帧，按真实时间走的
        // 弹簧会在卡顿里走完大半程，画面一恢复就一步跨到头、再弹回来——看着就是跳一下。
        // 步进的弹簧卡住时原地等，恢复后接着走
        val epoch = ++editSettleEpoch[0]
        val omega = (2 * kotlin.math.PI / PINCH_SETTLE_RESPONSE).toFloat()
        // 从捏得很深的地方弹回来路程长，同样的阻尼会往回冲过头一大截：路远就压稳些
        val damping = if (abs(progress - target) > 1.5f) PINCH_SETTLE_DAMPING_FAR else PINCH_SETTLE_DAMPING
        var value = editAnim.value
        var speed = start
        // 松手后的第一帧就要动：还没有上一帧的时间可比，先按半帧算
        var last = -1L
        while (editSettleEpoch[0] == epoch && (abs(value - target) > 0.001f || abs(speed) > 0.02f)) {
            val now = withFrameNanos { it }
            var left = com.xjtu.toolbox.nav.SystemMotion.scaled(if (last < 0L) 0.008f else ((now - last) / 1e9f).coerceIn(0f, SPRING_FRAME_CAP))
            last = now
            while (left > 0f) {
                val step = minOf(left, 0.004f)
                speed += (-omega * omega * (value - target) - 2f * damping * omega * speed) * step
                value += speed * step
                left -= step
            }
            if (editSettleEpoch[0] == epoch) editAnim.snapTo(value)
        }
        if (editSettleEpoch[0] == epoch) {
            editAnim.snapTo(target)
            // 没捏够、弹回去了：把预备好的编辑态撤掉（画面已经停住，这一下看不出来）
            if (!commit && armed) {
                editing.cancel()
                armed = false
            }
        }
    }
}

/**
 * 滚动锚点：切换编辑态会在视口之上补标题行、显出空组，内容一变画面就整体错位。
 * 这里记下各组顶边、预测并补回位移，等布局量完再按实测逐帧收尾。
 */
@Stable
internal class ScrollAnchor(
    private val scroll: ScrollState,
    private val session: HomeDragSession,
    private val motion: EditMotion,
) {
    // 滚动列自己的坐标（在整页缩放的里面）：组顶按它量，量到的是没缩放的版面位置
    val viewportCoords = arrayOfNulls<LayoutCoordinates>(1)

    /**
     * 各组在**页面坐标**里的顶边（组 id → y），由每组外框的 `onGloballyPositioned` 每帧刷新。
     * 只服务「进编辑态不跳」这一件事：拿它当滚动锚点（见下面的 `LaunchedEffect(editing.on)`）。
     */
    val groupTops = mutableMapOf<String, Float>()

    /**
     * 「**上一种**编辑状态的布局帧里」各组的位置（组 id → 页面 y）。
     *
     * 进/出编辑态都要把滚动位置保住：进的时候每组补标题行、空组显现，出的时候反过来，内容在
     * 视口之上长高/变矮，画面就会错位。这里按状态各记一份实测值，切换时拿它当锚点。
     */
    val idleTops = mutableMapOf<String, Float>()
    val editTops = mutableMapOf<String, Float>()

    /**
     * 两种状态各自**真正渲染出来的那一份组列表**（引用级快照，不复制数据）。
     *
     * 切换的头一帧要用它算出「视口之上会多出/少掉多少高度」，好在布局之前就把滚动补好——
     * 等布局量完再补，那一帧的错位就已经被画出来了（就是「闪一下」）。
     */
    var idleGroups by mutableStateOf<List<HomeGroup>>(emptyList())
    var editGroups by mutableStateOf<List<HomeGroup>>(emptyList())

    fun noteGroups(editShown: Boolean, visibleGroups: List<HomeGroup>) {
        if (!editShown) {
            // 内容相等时不会触发重组（List / Set 按结构比较），所以这里每帧赋值是安全的
            idleGroups = visibleGroups
        } else {
            editGroups = visibleGroups
        }
    }

    /**
     * 编辑态进度每走 1，视口里最靠上那一组的顶边会被上面展开的标题区推下去多少（px）。
     * 进度一动就按它同步补滚动：那一组原地不动，它下面的卡片平滑让位。
     */
    internal fun headerGrowthAboveAnchor(groups: List<HomeGroup>, metrics: BoardMetrics): Float {
        val anchor = groups.indices.minByOrNull { abs(groupTops[groups[it].id] ?: Float.MAX_VALUE) } ?: return 0f
        val column = boardColumn(anchor, metrics.columns)
        // 另一列的标题展开不影响锚点所在列的高度。
        return (0 until anchor).count {
            boardColumn(it, metrics.columns) == column && groups[it].title.isBlank()
        } * metrics.headerPx
    }

    // 滚动补偿里被滚动上限截掉的部分：页面滚在最底下时内容还没长高，上限是旧的，这一下补不满，
    // 眼前的内容就会先被顶下去一截、下一帧才拉回来（页底进编辑态「跳一下」）。没补上的先记成欠账，
    // 这一帧由滚动内容的摆放位置直接垫上（见 verticalScroll 后面那个 layout），画面当帧就是对的；
    // 下一帧上限跟着长了，再把欠账还进滚动值，两边同时改、画面不动
    var scrollDebt by mutableFloatStateOf(0f)

    fun payScrollDebt() {
        val debt = scrollDebt
        if (debt == 0f) return
        scroll.dispatchRawDelta(debt)
        // 布局过一轮还是还不上，说明内容本来就滚不了那么远（不满一屏）：不留着，免得整页悬在半空
        scrollDebt = 0f
    }
    // [0] 每单位进度要补的滚动，[1] 上次补到的进度
    private val headerScroll = floatArrayOf(0f, 0f)
    fun followHeaders(progress: Float) {
        // 标题区只在 0..1 之间展开，捏过头、回弹过冲的那一截不算
        val p = progress.coerceIn(0f, 1f)
        payScrollDebt()
        val want = headerScroll[0] * (p - headerScroll[1])
        scrollDebt += want - scroll.dispatchRawDelta(want)
        headerScroll[1] = p
    }

    /**
     * 预测「切换编辑态会让视口之上的内容长高（进）或变矮（出）多少」（px，正数 = 内容下移）。
     *
     * 编辑态会给每一组补标题行、把空组与「组件都打不开」的组也显示出来，退出时反过来——
     * 这些都在视口之上，内容一变，画面就整体错位。等布局量完再补，那一帧的错位已经被画出来
     * （闪一下），所以这里用**同一套几何函数**（[buildBoardGeometry]）把「切换前 / 切换后」
     * 锚点组的顶边差算出来，在布局之前就补进滚动。
     *
     * 锚点 = 切换前视口里最靠上的那一组；只比它的顶边，因为插入都发生在它之上（它自己的标题行
     * 在顶边之下，不影响顶边）。万一预测有误差，后面那条逐帧锚点循环会兜底修正。
     */
    private fun predictAnchorFix(editShown: Boolean, visibleGroups: List<HomeGroup>, m: BoardMetrics): Float {
        val entering = editShown
        val beforeGroups = if (entering) idleGroups else editGroups
        if (beforeGroups.isEmpty()) return 0f
        // 标题区的展开是连续的、另有逐帧补偿（followHeaders）；这里只补切换那一刻就位的部分
        // （空组显现 / 消失），所以前后两份按同一个进度折算标题区
        val scale = motion.chromeProgress().coerceIn(0f, 1f)
        val beforeTops = if (entering) idleTops else editTops
        val anchor = beforeTops.entries
            .filter { entry -> beforeGroups.any { it.id == entry.key } }
            .minByOrNull { abs(it.value) }
            ?: return 0f
        fun topOf(groups: List<HomeGroup>): Float? = buildBoardGeometry(
            groups = groups,
            left = 0f,
            top = 0f,
            width = session.boardWidth,
            gapPx = m.tileGapPx,
            headerPx = m.headerPx,
            groupGapPx = m.groupGapPx,
            firstGapPx = m.firstGapPx,
            headerlessIds = blankTitled(groups),
            headerScale = scale,
            columns = m.columns,
            colGapPx = m.colGapPx,
        ).slot(anchor.key)?.top
        val before = topOf(beforeGroups) ?: return 0f
        val after = topOf(visibleGroups) ?: return 0f
        return after - before
    }

    /**
     * 待应用的「切换编辑态预测补偿」（px）。用普通数组当一次性槽位（不是 State）：组合期写它、
     * [SideEffect] 读它，两处都不需要订阅——用 State 反而会在组合期写状态、引起一次额外重组。
     */
    private val anchorFixSlot = floatArrayOf(0f)

    /** 编辑态切换的那一次组合里、布局之前调用：把预测补偿记进一次性槽位。 */
    fun planFix(editShown: Boolean, visibleGroups: List<HomeGroup>, m: BoardMetrics) {
        anchorFixSlot[0] = predictAnchorFix(editShown, visibleGroups, m)
    }

    /** 「组合已提交、这一帧还没布局」时调用：现在改 scroll，布局与绘制用的就是补好的位置，中间不会有一帧错位被画出来。 */
    fun applyFix() {
        val fix = anchorFixSlot[0]
        if (fix != 0f) {
            anchorFixSlot[0] = 0f
            scrollDebt += fix - scroll.dispatchRawDelta(fix)
        }
    }

    /** 编辑态切换：装饰弹簧一边走一边按标题区的展开补滚动，整页收拢弹簧同一时刻起步。 */
    suspend fun animateSwitch(editShown: Boolean, visibleGroups: List<HomeGroup>, metrics: BoardMetrics): Unit = coroutineScope {
        val target = if (editShown) 1f else 0f
        // 从静止出发的给一脚初速度，第一帧就在动
        fun kick(from: Float) = if (from == target) 0f else if (editShown) EDIT_KICK else -EDIT_KICK
        headerScroll[0] = headerGrowthAboveAnchor(visibleGroups, metrics)
        headerScroll[1] = motion.chromeAnim.value.coerceIn(0f, 1f)
        launch {
            // 按帧步进：切换这一刻主线程要是卡了几帧，装饰原地等着、恢复后从头演，不会一步跳到快演完
            motion.chromeAnim.springStepped(target, CHROME_RESPONSE, CHROME_DAMPING, kick(motion.chromeAnim.value)) { followHeaders(it) }
            // 最后一帧欠下的那一点
            withFrameNanos { }
            payScrollDebt()
        }
        if (motion.pinchSettling[0]) {
            motion.pinchSettling[0] = false
        } else {
            // 顶掉还在走的捏合回弹
            motion.editSettleEpoch[0]++
            motion.editAnim.animateTo(target, HomeEditMotion, kick(motion.editAnim.value))
        }
    }

    /**
     * 切换编辑态保住滚动位置（进、出都要）：编辑态会给每组补标题行、把空组与「组件都打不开」
     * 的组显示出来，退出时反过来——这些都在**当前视口之上**，内容一变，画面就整体错位。
     * 光记住 scroll.value 补不回来（内容高度变了、scroll 值没变）。
     *
     * 上面 [planFix] + [applyFix] 已经在**布局之前**把预测的差值补好了；这里按实测
     * 的锚点组（切换前视口里最靠上的那一组）逐帧把残差补掉——组高带弹簧动画，一次补到位
     * 剩下的部分还会接着漂；残差归零三帧收工。
     */
    suspend fun holdAnchor(editShown: Boolean, visibleGroups: List<HomeGroup>) {
        val entering = editShown
        val beforeTops = if (entering) idleTops else editTops
        val beforeGroups = if (entering) idleGroups else editGroups
        val alive = visibleGroups.mapTo(mutableSetOf()) { it.id }
        val anchor = beforeTops.entries
            .filter { it.key in alive && beforeGroups.any { group -> group.id == it.key } }
            .minByOrNull { abs(it.value) }
            ?: return
        val targetY = anchor.value
        var stable = 0
        repeat(40) {
            withFrameNanos { }
            val y = groupTops[anchor.key] ?: return
            val delta = (y - targetY).roundToInt()
            if (delta == 0) {
                if (++stable >= 3) return
            } else {
                stable = 0
                val target = (scroll.value + delta).coerceIn(0, scroll.maxValue)
                if (target != scroll.value) scroll.scrollTo(target)
            }
        }
    }
}

/**
 * 卡片组的编辑与拖拽编排：几何表、落点、让位、松手结算、组排序，以及布局的保存。
 * 根基见 [HomeDragSession] 类头：快照几何 → 每帧幂等重算 → 松手固化一次。
 *
 * 布局、网格开关、可见组、像素常量这几项每次组合都经 [sync] 刷新：派生量读的是状态里的最新值，
 * 事件回调读的是最近一次组合的值。
 */
@Stable
internal class CardGroupBoard(
    private val layoutStore: HomeLayoutStore,
    val editing: HomeEditState,
    val motion: EditMotion,
    val scroll: ScrollState,
    private val scope: CoroutineScope,
    // 这几个只当状态的初值：参数若与属性同名，类体里所有初始化器（包括下面那些 derivedStateOf）
    // 读到的都会是参数——也就是首页第一次组合时的那一份，之后 sync 进来的新布局一概看不见
    initialLayout: HomeLayout,
    initialFitGroups: Boolean,
    initialGrid: Boolean,
    initialMetrics: BoardMetrics,
    var stored: HomeLayout,
    private var shownRoutes: Set<String>,
    private var groupVisible: (HomeGroup) -> Boolean,
) {
    val session = HomeDragSession()
    val anchor = ScrollAnchor(scroll, session, motion)

    /** 已过滤不可用入口的原布局（编辑态是草稿）。手势只能从这份布局起手。 */
    var layout by mutableStateOf(initialLayout)
        private set
    private var fitGroups by mutableStateOf(initialFitGroups)
    private val displayLayout by derivedStateOf { if (fitGroups) layout.fitVisibleGroups() else layout }
    var grid by mutableStateOf(initialGrid)
        private set
    var visibleGroups by mutableStateOf(displayLayout.groups.filter(groupVisible))
        private set
    var metrics by mutableStateOf(initialMetrics)
        private set

    fun sync(
        layout: HomeLayout,
        fitGroups: Boolean,
        grid: Boolean,
        metrics: BoardMetrics,
        stored: HomeLayout,
        shownRoutes: Set<String>,
        groupVisible: (HomeGroup) -> Boolean,
    ) {
        this.layout = layout
        this.fitGroups = fitGroups
        this.grid = grid
        this.visibleGroups = displayLayout.groups.filter(groupVisible)
        this.metrics = metrics
        this.stored = stored
        this.shownRoutes = shownRoutes
        this.groupVisible = groupVisible
    }

    private val tileGapPx get() = metrics.tileGapPx
    private val groupGapPx get() = metrics.groupGapPx
    private val headerPx get() = metrics.headerPx
    private val firstGapPx get() = metrics.firstGapPx
    val handlePx get() = metrics.handlePx
    val removePx get() = metrics.removePx
    private val chromeProgress get() = motion.chromeProgress

    /** 编辑态是否已经「出场」：捏合预备期间（[EditMotion.armed]）还不算。 */
    val editShown get() = editing.on && !motion.armed

    var pageSize by mutableStateOf(Offset.Zero)

    /**
     * 落盘。拖拽和编辑都是在**显示用的布局**上算的，那一份滤掉了这一端不显示的卡片（目录里没有、
     * 这个账号打不开的）；直接存它，这些卡片的分组和尺寸就丢了，以后再看得见时只会被补成默认的一张。
     *
     * 没有改动就不写：存过盘的布局会当成用户自己摆的，默认布局不再随功能目录更新，也不再补位。
     */
    fun save(next: HomeLayout) {
        val merged = next.keepingHidden(stored, shownRoutes)
        if (merged != stored) layoutStore.save(merged)
    }

    /** 改当前布局：编辑态改草稿（点「对勾」才落盘），其余情况直接落盘。 */
    fun update(block: (HomeLayout) -> HomeLayout) {
        if (editing.on) {
            editing.draft = block(editing.draft ?: stored)
        } else {
            save(block(stored))
        }
    }

    /**
     * 退出编辑态并**落盘**：「对勾」、返回键、切到别的页签都走这条。
     *
     * 不落盘就直接退出，用户摆的东西会静悄悄丢掉；反过来，退出时不写盘而是等下次进编辑态
     * 再问一遍，就成了「摆完还得记得点保存」。所以这里一次写清楚：有草稿就存，没有就只是关掉。
     */
    fun saveAndQuitEdit() {
        if (!editing.on) return
        editing.draft?.let { save(it) }
        editing.cancel()
    }

    /**
     * 本场拖拽里**已经给哪一组多开了几行**（组 id → 多出来的行数）。
     *
     * 卡片拖到某一组的最后一个格之外时，要能在那儿新起一行接住它（需求：拖到本组底端可以
     * 再建一行）。做法是「按需长高」而不是「先把预算放宽」——放宽成对**所有**组都多一行的话，
     * 每场拖拽都会凭空多出一整行空行，收起时整页又要跳一下。
     *
     * 只增不减：行数一旦长出来，本场就不再收回去。这一条是防振荡的关键——手指探出组底就
     * 长一行，长完之后手指自然回到组内，若这时又收回去，「长 → 收 → 再长」就成了每帧来回摆。
     * 多出来的行若最终没被占住，松手时由「收空行」（`HomeLayout.finishRows`）统一压掉。
     */
    var extraRows by mutableStateOf<Map<String, Float>>(emptyMap())

    /**
     * 组区几何表：命中与落点的唯一依据。拖拽中按起手快照算，空闲时按当前可见组算。
     */
    val dragGeometry by derivedStateOf {
        geometryFor(session.baseGroups.ifEmpty { visibleGroups }, if (session.active) extraRows else emptyMap())
    }

    private fun geometryFor(groups: List<HomeGroup>, extraRows: Map<String, Float> = emptyMap()) =
        buildBoardGeometry(
            groups = groups,
            left = 0f,
            top = 0f,
            width = session.boardWidth,
            gapPx = tileGapPx,
            headerPx = headerPx,
            groupGapPx = groupGapPx,
            firstGapPx = firstGapPx,
            // 给「已经多开了行」的那几组补上高度，命中区间与渲染才继续相等。
            // 松手后这些行已落进数据、每帧维护循环也停了，再叠一次命中会整体低一行
            extraRows = extraRows,
            // 常规态长按拿起时标题区还在展开：几何表逐帧跟着它，过渡途中落点也准
            headerlessIds = blankTitled(groups),
            headerScale = chromeProgress().coerceIn(0f, 1f),
            columns = metrics.columns,
            colGapPx = metrics.colGapPx,
        )

    /**
     * 手指的**板内坐标** = 页面根局部坐标 − 组区容器左上角。
     *
     * 只做这一处减法，而且减的是**实测**的 `session.boardOrigin`（随滚动一起动），
     * 所以自动滚动时手指不动也能正确换组、缩放尺寸也会自然跟着变大。
     *
     * 旧实现存的是「内容坐标 = 页面坐标 + scrollY」：那条链要求 pageOrigin 已回填、
     * scrollY 恰好同帧，任何一环错位都会让整份几何表整体偏移（表现：一拖就跑到上方老远）。
     */
    val pointerBoard by derivedStateOf { session.toBoard(session.pointer) }

    /**
     * **幽灵左上角**的板内坐标 = 手指板坐标 − 抓取偏移。
     *
     * 落点必须按它算，不能按手指算：手指按在块的中间，用手指所在的格当「块左上角该落的格」
     * 会整体偏掉一格左右（2×1 的块按中心抓，偏半格横向 + 半格纵向，取整后就是一格）。
     * 幽灵画在 `pointer − grab`，所以用它算格才能「所见即所得」。
     * grab 是同一坐标系里的差值，−boardOrigin 会抵消，整条链与滚动无关。
     */
    val ghostBoard by derivedStateOf { session.toBoard(session.pointer - session.grab) }

    /**
     * 目标组：纯函数。组间空隙对半分之后各组的命中区间**首尾相接不重叠**，
     * 所以不需要「记住当前组」的滞回，也就不存在边界上来回切。
     */
    val targetGroup by derivedStateOf {
        if (!session.draggingTile) {
            null
        } else {
            // 用幽灵**中心**判组：2×2 的块上半截还在上一组时，不该判给上一组
            val half = Offset(
                session.sizeCells.x * dragGeometry.colUnit / 2f,
                session.sizeCells.y * dragGeometry.rowUnit / 2f,
            )
            dragGeometry.groupAt(ghostBoard + half, groupGapPx / 2f)
        }
    }

    /**
     * 拖动中的**行数预算**：每组锁死成起手快照的行数（**加上**本场已经给它多开的行）。
     *
     * 这是「落点不飘」的物理保证——有了它，整场拖拽里除了「用户明确要求多开的那几行」以外
     * 没有任何一个组会变高，于是 `dragGeometry`（按快照算的命中区间）与渲染出来的组位置
     * **每一帧都严格相等**。组一变高，下面的组就被推下去，而命中还按快照的旧位置算，手指与
     * 格子的对应关系当场失效，然后落点改布局、布局改高度、高度又改落点——那就是旧实现振荡
     * 的回路。
     *
     * 缩放不吃预算（组跟着变高是用户的明确意图，而且缩放全程不需要命中判定）。
     */
    val rowBudget by derivedStateOf {
        if (!session.draggingTile) {
            null
        } else {
            session.baseGroups.associate { group ->
                val base = HomeGridMath.contentBottom(group.tiles).coerceAtLeast(1f)
                group.id to base + (extraRows[group.id] ?: 0f)
            }
        }
    }

    /** 缩放中的实时尺寸（格）：按「手指内容坐标 − 起手内容坐标」的**绝对差值**重算。 */
    private val resizeCells by derivedStateOf {
        if (session.mode != HomeDragMode.RESIZE) return@derivedStateOf null
        val g = dragGeometry
        if (!g.ready) return@derivedStateOf null
        val delta = pointerBoard - session.resizeStartContent
        Offset(
            HomeGridMath.clampSpan(session.resizeStartCells.x + delta.x / g.colUnit, grid),
            HomeGridMath.clampSpan(session.resizeStartCells.y + delta.y / g.rowUnit, grid),
        )
    }

    /** 组排序：目标下标（所在列内越过相邻组中线才换序，中线按快照算，所以是静止的、不抖）。 */
    private val reorderTarget by derivedStateOf {
        if (session.mode != HomeDragMode.GROUP) return@derivedStateOf -1
        val g = dragGeometry
        val held = g.slots.getOrNull(session.groupIndex) ?: return@derivedStateOf -1
        val colSlots = g.columnSlots(held.column)
        val fromInCol = colSlots.indexOfFirst { it.groupId == held.groupId }
        if (fromInCol < 0) return@derivedStateOf -1
        val offset = pointerBoard.y - session.groupGrabY - held.top
        HomeGridMath.reorderTargetIndex(colSlots.map { it.height + groupGapPx }, fromInCol, offset)
    }

    /** 组排序：同列其它组各自要让位多少（px）。被拖组与其它列不在表里。 */
    val reorderShiftMap by derivedStateOf {
        if (session.mode != HomeDragMode.GROUP || reorderTarget < 0) return@derivedStateOf emptyMap<String, Float>()
        val g = dragGeometry
        val held = g.slots.getOrNull(session.groupIndex) ?: return@derivedStateOf emptyMap<String, Float>()
        val colSlots = g.columnSlots(held.column)
        val fromInCol = colSlots.indexOfFirst { it.groupId == held.groupId }
        if (fromInCol < 0) return@derivedStateOf emptyMap<String, Float>()
        HomeGridMath.reorderShifts(colSlots.map { it.height + groupGapPx }, fromInCol, reorderTarget)
            .mapKeys { (i, _) -> colSlots[i].groupId }
    }

    /**
     * **渲染用的布局**：拖拽中每帧从快照重算，否则就是数据本身。
     *
     * 幂等（同一个手指位置反复算结果不变），而且**拖动中不写草稿**——草稿只在松手那
     * 一次写入。所以手势被系统抢走时不需要「回退临时状态」：草稿根本没被碰过。
     *
     * 组排序不在这里换序：被拖组跟手浮起、其它组按 [reorderShiftMap] 让位，都是画出来的，
     * 松手才 `moveGroupWithin` 落盘一次（Column 不是 Lazy 布局，没有 `animateItem()`
     * 那种自动补位，让位只能自己算——但它算的是纯函数，不回读任何位置）。
     *
     * 移动卡片时这一份只是**候选**：画出来的是下面的 [liveLayout]，占着位置的卡片要等手指停稳才让开。
     */
    private val candidateLayout by derivedStateOf {
        val base = session.base
        val current = displayLayout
        when {
            base == null -> current
            session.mode == HomeDragMode.RESIZE -> {
                val id = session.tileId
                val cells = resizeCells
                if (id == null || cells == null) current else base.resizeTile(id, cells.x, cells.y, grid)
            }
            session.draggingTile -> {
                val id = session.tileId
                val route = session.routeId
                val target = targetGroup
                val cell = if (target == null) null else dragGeometry.cellAt(target, ghostBoard)
                when {
                    id == null || route == null || target == null || cell == null -> base
                    // 网格模式走流式重排（其余卡片依次补位让位），见 HomeFlowReorder
                    else -> base.placeDragged(
                        id, target, cell, session.sizeCells, grid,
                        if (grid) 0f else EDGE_LINK_CELLS, rowBudget,
                    )
                }
            }
            else -> current
        }
    }

    /**
     * 移动卡片时真正画出来的布局：候选布局经过「让位延迟」之后的样子。
     *
     * 同 Launcher3：目标格空着，落点立刻跟过去；要把别的卡片挤开，得在那儿停够 [REORDER_HOVER_MS]
     * （`Folder.REORDER_DELAY`）才动——手指只是路过时，沿途的卡片不会跟着乱跳。候选回到「谁都不用动」
     * 时立刻复原（同 `CellLayout.revertTempState`）。松手不等：落盘按松手那一刻的候选算。
     */
    var heldLayout by mutableStateOf<HomeLayout?>(null)
    val liveLayout by derivedStateOf {
        if (session.draggingTile) heldLayout ?: session.base ?: candidateLayout else candidateLayout
    }

    /** 让位延迟的计时：候选布局变化时判断要不要真的让别的卡片挪位（见 [liveLayout]）。 */
    suspend fun holdReorder(haptic: HapticFeedback) = coroutineScope {
        // 除被拖那块以外的摆法：只有它变了才算「有卡片要让位」
        fun HomeLayout.others(id: String) = groups.map { g -> g.tiles.filter { it.id != id } }
        var pending: List<List<HomeTile>>? = null
        var latest: HomeLayout? = null
        var timer: Job? = null
        // 带上 mode：两场拖拽的候选可能相等，靠它保证每场开头、结尾都各来一次
        snapshotFlow { session.mode to candidateLayout }.collect { (_, candidate) ->
            val base = session.base
            val id = session.tileId
            if (!session.draggingTile || base == null || id == null) {
                timer?.cancel()
                pending = null
                heldLayout = null
                return@collect
            }
            val others = candidate.others(id)
            when {
                others == (heldLayout ?: base).others(id) || others == base.others(id) -> {
                    timer?.cancel()
                    pending = null
                    heldLayout = candidate
                }
                // 还在等的那种摆法没变：只更新被拖块自己的位置，不重新计时
                others == pending -> latest = candidate
                else -> {
                    timer?.cancel()
                    pending = others
                    latest = candidate
                    timer = launch {
                        delay(REORDER_HOVER_MS)
                        // 让位那一下给一记很轻的触感
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        heldLayout = latest
                        pending = null
                    }
                }
            }
        }
    }

    /**
     * 维护「本场拖拽里各组多开了几行」（[extraRows]）。三条规则，都是当前状态的纯函数：
     *
     * 1. **真用到的必须留着**：实时布局里某组已经占到预算之外的行，就把它记下来。不然卡片
     *    明明摆在新行上，预算下一帧一收，它就被挤回去了。
     * 2. **没用到的当帧就收**：反过来说，实时布局已经不占那些行了（让位 / 收空行把卡片提回
     *    原来的行），多出来的行必须立刻消失——否则组底会留一条空行，直到松手才塌下去。
     * 3. **手指探出组底 → 把空位补出来**：幽灵块底边越过该组的预算就补上差的那几行；
     *    **网格模式下取整到整行**（空位随网格一格一格扩展），自由模式按实际差值（半格也行）。
     *
     * 写成幂等函数而不是「只增不减」，是因为第 2 条必须能回收；也不会振荡——cell.y 是相对
     * 组顶算的，组底多出几行不改变它，「有那一行」和「没有那一行」各自都是不动点。
     */
    fun syncExtraRows() {
        if (!session.draggingTile) {
            if (extraRows.isNotEmpty()) extraRows = emptyMap()
            return
        }
        val base = session.baseGroups.associate {
            it.id to HomeGridMath.contentBottom(it.tiles).coerceAtLeast(1f)
        }
        val liveRows = liveLayout.groups.associate {
            it.id to HomeGridMath.contentBottom(it.tiles).coerceAtLeast(1f)
        }
        val next = mutableMapOf<String, Float>()
        base.forEach { (id, rows) ->
            val used = (liveRows[id] ?: rows) - rows
            if (used > 0.01f) next[id] = used
        }
        val group = targetGroup
        if (group != null) {
            val rows = base[group]
            val cell = dragGeometry.cellAt(group, ghostBoard)
            if (rows != null && cell != null) {
                val budget = rows + (next[group] ?: 0f)
                val need = cell.y + session.sizeCells.y
                // 卡片的**中心**越过这一组最后一行的底边才新起一行。只看下沿的话，从下面一组稍微往上
                // 带一点就会在上面一组凭空多出一行、自己独占，下面那组还被整体推下去一行，退都退不回来
                // 网格模式不走这条：流式重排自己决定要几行，真用到的行由上面第 1 条留住
                if (!grid && cell.y + session.sizeCells.y / 2f > budget) {
                    val raw = need - budget
                    val add = if (grid) ceil(raw) else raw
                    next[group] = maxOf(next[group] ?: 0f, add)
                }
            }
        }
        if (next != extraRows) extraRows = next
    }

    // ── 松手结算：幽灵块的吸附/回弹动画，与组排序的归位补偿 ──
    var ghostSettling by mutableStateOf(false)
    var ghostEpoch by mutableIntStateOf(0)
    // 落位：幽灵左上角带着松手速度弹簧滑到落点；ghostPath 是这一趟的起点与终点，缩放按走完的比例补。
    // 都是板内坐标：落位途中页面被滚走，幽灵跟着内容走，不会停在屏幕上原来的位置
    val ghostSettle = Animatable(Offset.Zero, Offset.VectorConverter)
    val ghostPath = arrayOf(Offset.Zero, Offset.Zero)
    // 接到起点之后才认它：上一趟停在旧终点，不拦的话新一趟头一帧会画在那儿
    var ghostArmed by mutableStateOf(false)
    // 幽灵块中心落在某一组的哪个格坐标上（拖动中跟手，松手后跟着飞向落点）：旁边的卡片按它被推开。
    // 松手那段也算，所以卡片落进空位时四周会被轻轻挤一下再回正
    fun ghostCenterIn(groupId: String): Offset? {
        val geometry = dragGeometry
        if ((!session.draggingTile && !ghostSettling) || !geometry.ready) return null
        val topLeft = when {
            !ghostSettling -> session.toBoard(session.ghostOrigin)
            ghostArmed -> ghostSettle.value
            else -> ghostPath[0]
        }
        return geometry.cellAt(groupId, topLeft)
            ?.let { it + Offset(session.sizeCells.x / 2f, session.sizeCells.y / 2f) }
    }

    var reorderSettleId by mutableStateOf<String?>(null)
    var reorderEpoch by mutableIntStateOf(0)
    val reorderSettleAnim = Animatable(0f)

    /**
     * 卡片松手：**这一次**才写草稿，而且放开行数预算（允许在组末尾新增一行）并收掉空行。
     *
     * 幽灵吸附的落点像素按**固化后的布局**重算：收空行会让块整体上移，用拖动中的预览
     * 几何算就会差一截。这一步不是打补丁——固化后的布局确实和预览不同（多了压缩），
     * 而它同样是纯函数，不回读任何节点。
     */
    fun settleTileDrop() {
        val id = session.tileId ?: return
        val base = session.base ?: return
        // 落点必须在**此刻**的布局上算：自动滚动可能刚把页面又挪过一截，而 targetGroup /
        // ghostBoard 都是派生量，喂给它们的原点要是旧值，落点就会整格偏出去（松手落到别的
        // 组、或挤到别的行）。先刷原点，再读派生量——读一次就是新值。
        session.refreshBoardFromCoordinates()
        val route = session.routeId
        val target = targetGroup
        val cell = if (target == null) null else dragGeometry.cellAt(target, ghostBoard)
        val from = session.boardNow(session.ghostOrigin)
        val start = session.startBoard

        // 落盘必须与预览用**同一套行数预算**：预览带着 rowBudget，落盘若不带就会在落位时多
        // 认几行、整组上移，于是「落到的位置和预览看到的不一样、还可能挤在一起」。
        // （空行由 finishRows 两边一起收，所以收空行不会让落盘和预览分叉。）
        val committed = if (target != null && cell != null && route != null) {
            base.placeDragged(id, target, cell, session.sizeCells, grid, if (grid) 0f else EDGE_LINK_CELLS, rowBudget)
        } else {
            null
        }

        // 落点留在板内坐标里（幽灵画在不滚动的覆盖层上，每帧现换到页面上，见 HomeDragGhost）
        // 拖拽中幽灵块被抬高（GhostDragLift），松手时从「抬起位」落回真实格——吸附动画
        // 的起点要跟拖拽中看到的抬起位一致，否则会瞬间下跳。
        val destination = if (committed != null || fitGroups) {
            // 存盘后就是用户摆过的布局，不再补位；没有改动或没落下时仍回到当前展示的位置。
            val settledLayout = committed?.takeIf { !fitGroups || it != layout } ?: displayLayout
            val settled = geometryFor(settledLayout.groups.filter(groupVisible))
            settledLayout.locate(id)?.let { (g, t) -> settled.tileOrigin(g.id, t) }
        } else {
            null
        }

        // 落盘与切结算态同步执行，不进协程、不被 epoch 守卫跳过
        if (committed != null) update { committed }
        session.release()

        // 剩下只是幽灵的吸附/回弹动画（可被打断；打断就交给下一场手势的 finish 清场）。
        val epoch = ++ghostEpoch
        val to = destination ?: start
        ghostPath[0] = from
        ghostPath[1] = to
        ghostArmed = false
        ghostSettling = true
        val release = session.releaseVelocity() / session.boardScale
        scope.launch {
            ghostSettle.snapTo(from)
            ghostArmed = true
            try {
                ghostSettle.animateTo(to, folmeSpring(0.8f, 0.36f, Offset(0.5f, 0.5f)), release)
            } finally {
                if (ghostEpoch == epoch) {
                    ghostSettling = false
                    session.finish()
                }
            }
        }
    }

    /** 缩放松手：固化实时尺寸。没有幽灵，也就没有收尾动画。 */
    fun settleResizeDrop() {
        val id = session.tileId
        val base = session.base
        // 同一个理由：resizeCells 按「手指板坐标 − 起手内容坐标」算，原点过期会让固化下来的
        // 尺寸比预览小/大一截（滚过一段之后尤其明显）
        session.refreshBoardFromCoordinates()
        val cells = resizeCells
        if (id != null && base != null && cells != null) {
            update { base.resizeTile(id, cells.x, cells.y, grid) }
        }
        session.finish()
    }

    /**
     * 手势被系统抢走，或按下后没拖过 slop（其实是点击）：整场作废。
     *
     * 拖动中**从不写草稿**，所以这里不需要恢复任何数据——清掉会话就够了
     * （AOSP Launcher3 要 `revertTempState()` 是因为它拖动中就改了 CellLayout）。
     */
    fun abandonDrag() {
        session.abort()
    }

    /**
     * 组排序被取消（含没拖过 slop 的点击、或落点就是原位）：数据不动，跟手位移弹回原位。
     */
    fun cancelGroupDrop() {
        val id = session.groupId ?: run { session.abort(); return }
        // 跟手位移从指针板坐标来，原点过期会让「弹回原位」的起点偏出去一截
        session.refreshBoardFromCoordinates()
        val g = dragGeometry
        val groupTop = g.slots.getOrNull(session.groupIndex)?.top ?: 0f
        val liftNow = pointerBoard.y - session.groupGrabY - groupTop
        reorderSettleId = id
        val epoch = ++reorderEpoch
        scope.launch {
            reorderSettleAnim.snapTo(liftNow)
            session.release()
            reorderSettleAnim.animateTo(0f, HomeDropMotion)
            if (reorderEpoch == epoch) {
                reorderSettleId = null
                session.finish()
            }
        }
    }

    /**
     * 组排序松手：按目标下标换序，被拖组的跟手位移补成「手指位置 − 新槽位」再弹回 0。
     *
     * 三步（落盘、切成结算动画、值就位）都放在同一个协程步骤里，中间不会插入一帧——
     * 否则会出现「已经换了序、但位移还是旧值」的一帧跳变。
     *
     * 落点无效（没越过任何中线 / 原位）就当作取消，复用 [cancelGroupDrop]。
     */
    fun settleGroupDrop() {
        val id = session.groupId ?: return
        // 同 cancelGroupDrop：目标下标与归位补偿都按指针板坐标算，先刷原点
        session.refreshBoardFromCoordinates()
        val g = dragGeometry
        val held = g.slots.getOrNull(session.groupIndex)
        val colSlots = held?.let { g.columnSlots(it.column) }.orEmpty()
        val from = colSlots.indexOfFirst { it.groupId == id }
        val target = reorderTarget
        val heights = colSlots.map { it.height + groupGapPx }
        val groupTop = held?.top ?: 0f
        val liftNow = pointerBoard.y - session.groupGrabY - groupTop
        if (target < 0 || target == from || from !in heights.indices) {
            cancelGroupDrop()
            return
        }
        val delta = if (target > from) {
            heights.subList(from + 1, target + 1).fold(0f) { a, b -> a + b }
        } else {
            -heights.subList(target, from).fold(0f) { a, b -> a + b }
        }
        // 几何下标是「所在列可见组序列」的；落盘要映射回全量序列（其余列与隐藏组原地不动）
        val order = colSlots.map { it.groupId }
        reorderSettleId = id
        val epoch = ++reorderEpoch
        scope.launch {
            reorderSettleAnim.snapTo(liftNow - delta)
            update { it.moveGroupWithin(id, order, target) }
            session.release()
            reorderSettleAnim.animateTo(0f, HomeDropMotion)
            if (reorderEpoch == epoch) {
                reorderSettleId = null
                session.finish()
            }
        }
    }

    /**
     * 手势落点是拖拽目标：按种类起手（快照、身份、抓取偏移一次定死）。
     *
     * [viewport] 是页面根局部坐标；板内坐标在这里现算一次，交给 session 当缩放/组排序的
     * 基准。几何表没就绪（还没量到组区宽度）时不接手——宁可这一下没反应，也不要拿一份
     * 空几何去起手（那正是「一拖就飞到老远」的来源）。
     */
    fun beginGesture(hit: HomeHit, viewport: Offset, tileOriginOverride: Offset? = null) {
        // 几何表没就绪（组区还没量到宽度）就不接手：宁可这一下没反应，也不要拿空几何起手
        if (!dragGeometry.ready || session.boardWidth <= 0f) return
        // 新的一场：上一场多开的行全部作废（多出来的行在那场松手时就已经被收空行压掉了）
        extraRows = emptyMap()
        // 原点已由手势层在起手那一刻现场刷新过（session.refreshBoardFromCoordinates），
        // 这里直接用，不再做二次猜测。
        val board = session.toBoard(viewport)
        // 新手势顶掉上一场的结算动画
        ghostEpoch++
        reorderEpoch++
        ghostSettling = false
        reorderSettleId = null
        session.finish()

        val ids = visibleGroups.map { it.id }
        when (hit) {
            is HomeHit.Tile -> {
                val tile = layout.tile(hit.tileId) ?: return
                // 常规态长按不进编辑态。起手时绘制与命中一起切回原布局，抓取偏移也按原格位算，
                // 否则补位挪过的卡片即使只轻微移动，松手时也会被当作换了位置。
                val origin = if (fitGroups) {
                    geometryFor(layout.groups.filter(groupVisible)).tileOrigin(hit.groupId, tile)?.let(session::toViewport)
                } else {
                    tileOriginOverride ?: dragGeometry.tileOrigin(hit.groupId, tile)?.let(session::toViewport)
                } ?: return
                session.beginTile(
                    layout, ids, tile, hit.groupId,
                    origin = origin,
                    startPointer = viewport,
                )
            }
            is HomeHit.Resize -> {
                val tile = layout.tile(hit.tileId) ?: return
                val tileOrigin = dragGeometry.tileOrigin(hit.groupId, tile) ?: return
                session.beginResize(
                    layout, ids, tile,
                    origin = session.toViewport(tileOrigin),
                    startPointer = viewport,
                    startContent = board,
                )
            }
            is HomeHit.GroupHandle -> {
                val top = dragGeometry.slot(hit.groupId)?.top ?: return
                session.beginGroup(layout, ids, hit.groupId, hit.index, top, viewport, board)
            }
            HomeHit.Pass -> Unit
        }
    }

    /** 缩放中那一块此刻跟手的连续尺寸（格）；几何表没就绪为 null。 */
    fun resizeSpan(tile: HomeTile): Offset? {
        val g = dragGeometry
        if (!g.ready) return null
        val delta = pointerBoard - session.resizeStartContent
        return Offset(
            (session.resizeStartCells.x + delta.x / g.colUnit)
                .coerceIn(HomeGridMath.MIN_SPAN, minOf(HomeGridMath.MAX_SPAN, HomeGridMath.COLUMNS - tile.x)),
            (session.resizeStartCells.y + delta.y / g.rowUnit)
                .coerceIn(HomeGridMath.MIN_SPAN, HomeGridMath.MAX_SPAN),
        )
    }

    /** 组排序时这一组的跟手位移（含松手后的归位补偿）；不在被拖或归位中为 null。只在绘制阶段读。 */
    fun reorderLift(groupId: String): (() -> Float)? = when {
        session.mode == HomeDragMode.GROUP && session.groupId == groupId -> {
            { pointerBoard.y - session.groupGrabY - (dragGeometry.slot(groupId)?.top ?: 0f) }
        }
        reorderSettleId == groupId -> {
            { reorderSettleAnim.value }
        }
        else -> null
    }

    /** 组排序时被拿起的那一组挨得有多近（−1..1，正 = 它在上面、把这一组往下推）；不在组排序为 0。 */
    fun reorderPush(groupId: String): Float {
        val geometry = dragGeometry
        val mine = geometry.slot(groupId)
        val held = geometry.slots.getOrNull(session.groupIndex)
        if (session.mode != HomeDragMode.GROUP || mine == null || held == null || held.groupId == groupId || mine.column != held.column) return 0f
        // 两组边缘之间还隔多远（已经让位的按让位后的位置算）；三个组间距以内开始推，越近越狠
        val heldCenter = pointerBoard.y - session.groupGrabY + held.height / 2f
        val myCenter = mine.top + (reorderShiftMap[groupId] ?: 0f) + mine.height / 2f
        val gap = abs(myCenter - heldCenter) - (held.height + mine.height) / 2f
        val near = (1f - gap / (groupGapPx * 3f)).coerceIn(0f, 1f)
        return if (myCenter > heldCenter) near * near else -near * near
    }

    /** 拖动中把整页总高钉住：拖走一块源组变矮、页面变短，滚动被夹回上界，视觉上会跳。 */
    fun boardMinHeight(density: Density): Dp =
        if (session.draggingTile || session.mode == HomeDragMode.RESIZE) {
            with(density) { dragGeometry.totalHeight(groupGapPx, firstGapPx).toDp() }
        } else {
            Dp.Unspecified
        }

    /** 每个功能至少留一块：最后一块拦下，不然这个功能就从首页消失了。 */
    fun removeTile(tileId: String, faces: Map<String, HomeServiceRow>) {
        if (layout.isLastOf(tileId)) {
            val name = layout.tile(tileId)?.routeId?.let { faces[it]?.title } ?: "这个功能"
            com.xjtu.toolbox.platform.showBriefMessage("「$name」只剩这一张卡了，每个功能至少留一张")
        } else {
            // 网格模式下删完顺手收空行（空行不该留着，下面的块与组一起上移）
            update { it.removeTile(tileId, grid) }
        }
    }

    // 常规态长按拿起的那一下：哪一次命中、卡片当时在哪（只认同一个对象，别的起手不受影响）
    private val idleGrabHit = arrayOfNulls<HomeHit>(1)
    private val idleGrabOrigin = arrayOfNulls<Offset>(1)

    /** 常规态长按成立：手指底下是卡片就只拿起这一张挪位置（不进编辑态，松手即保存）；不是卡片返回 null，放行。 */
    fun idleGrab(viewport: Offset): HomeHit? =
        session.tileAt(viewport)?.let { (id, origin) ->
            stored.locate(id)?.let { (group, _) ->
                // 只拿起这一张挪位置，不进编辑态：松手即保存。进编辑态走长按空白处或双指捏合
                HomeHit.Tile(id, group.id).also {
                    idleGrabHit[0] = it
                    idleGrabOrigin[0] = origin
                }
            }
        }

    fun onGestureDown(hit: HomeHit, viewport: Offset) {
        val origin = idleGrabOrigin[0].takeIf { idleGrabHit[0] === hit }
        idleGrabHit[0] = null
        idleGrabOrigin[0] = null
        beginGesture(hit, viewport, origin)
    }

    fun onGestureUp() {
        when (session.mode) {
            HomeDragMode.TILE -> settleTileDrop()
            HomeDragMode.RESIZE -> settleResizeDrop()
            HomeDragMode.GROUP -> settleGroupDrop()
            HomeDragMode.IDLE -> Unit
        }
    }

    /** 手势被系统抢走：整场作废（拖动中从不写草稿，所以不用恢复数据）。 */
    fun onGestureCancel() {
        if (session.mode == HomeDragMode.GROUP) cancelGroupDrop() else abandonDrag()
    }

    /** 页面整个被移出组合（宿主直接销毁这一页）：补一次落盘，只写盘、不碰 Compose 状态。 */
    fun saveDraftOnDispose() {
        if (editing.on) editing.draft?.let { save(it) }
    }

    /** 第二根手指落下：先把编辑态的界面组合好（画面静止，这点重活看不出来），但对外还不算进了编辑态。 */
    fun armEdit() {
        if (!editing.on) {
            motion.armed = true
            editing.begin(stored)
        }
    }

    /** 手指都抬起了也没捏成：悄悄撤掉预备的编辑态。 */
    fun disarmEdit() {
        if (motion.armed) {
            editing.cancel()
            motion.armed = false
        }
    }

    fun onPinchProgress(progress: Float) {
        // 捏合接管：手上要是正拿着卡片，放回去（同 Launcher3 捏合时 cancelDrag）
        if (session.active) abandonDrag()
        motion.pinch = progress
    }

    fun onPinchEnd(exiting: Boolean, commit: Boolean, progress: Float, velocity: Float, haptic: HapticFeedback) {
        if (commit) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        // 不经调度、当场起步：松手这一帧整页的弹簧就带着手指的速度在走；
        // 进/出编辑态也在这一刻，装饰从这里开始出场/收起
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            motion.settlePinch(exiting, commit, progress, velocity, editing, stored, ::saveAndQuitEdit)
        }
    }

    /** 进编辑态后版面摆好了没有：摆好才起手，否则拿旧版面算落点会偏。 */
    var editLaidOut by mutableStateOf(false)

    /**
     * 拖拽期间的每帧维护：①组区原点跟住滚动 ②拖到边缘自动滚动 ③探出组底就多开一行。
     * ①是几何表的命门：手指板坐标 = 手指 − boardOrigin，而 boardOrigin 只能靠**现读活坐标**
     * 才准。组区容器上那处 onGloballyPositioned 回填不可靠——页面滚起来之后它不保证每帧都到，
     * 值一停住，落点格 / 目标组 / 组排序中点就整体偏「从起手算起滚过的距离」：表现是拖到一半
     * 页面滚下去、占位框不跟着内容走，松手落到别的组（卡片本身是 Column 排的，照样滚得对，
     * 所以只看画面会觉得「卡片对、网格不对」）。这里每帧刷一次，与回调是否触发无关。
     * ②只改 scroll.value：原点跟着刷新，目标组 / 落点格 / 缩放尺寸 / 组排序目标全部自动重算。
     * ③只在手指探出某一组最后一格时给它加行（见 [syncExtraRows]）。
     */
    suspend fun maintainWhileActive(edgePx: Float, maxStepPx: Float) {
        while (true) {
            withFrameNanos { }
            session.refreshBoardFromCoordinates()
            syncExtraRows()
            val y = session.pointer.y
            val step = when {
                y < edgePx -> -(1f - (y / edgePx).coerceIn(0f, 1f)) * maxStepPx
                y > pageSize.y - edgePx -> ((y - (pageSize.y - edgePx)) / edgePx).coerceIn(0f, 1f) * maxStepPx
                else -> 0f
            }
            if (step != 0f) scroll.scrollBy(step)
        }
    }
}

// 手势层作为**页面根 Box 的修饰符**挂载，而不是盖在上面的兄弟覆盖层。
// 兄弟覆盖层一旦带 pointerInput 就会独占整条命中路径，把下面的滚动列 / 顶栏 / 卡片
// 全挡掉。挂在根 Box 上则是「祖先」：子节点照样先收到 Main pass，我们只在 Initial pass
// 抢真正属于拖拽的那一下 down。
@Composable
internal fun CardGroupBoard.gestureModifier(
    searching: Boolean,
    collapsible: Boolean,
    barBottomPx: Float,
    haptic: HapticFeedback,
): Modifier {
    // 进编辑态后等两帧：组标题行、卡片缩放都摆好了，常规态长按拿起的那张卡才起手
    LaunchedEffect(editing.on) {
        editLaidOut = false
        if (editing.on) {
            repeat(2) { withFrameNanos { } }
            editLaidOut = true
        }
    }
    return Modifier.homeDragLayer(
        session = session,
        geometry = { dragGeometry },
        handlePx = handlePx,
        removePx = removePx,
        editing = { editing.on },
        // 顶栏盖着的那一带归顶栏：滚上去的卡片还在它底下，按几何算会命中它们的缩放把手，
        // 把按下吃掉，「对勾」「设置」就点不动了
        // 搜索层盖着首页时整页都不归拖拽层：它靠消费按下来隔开首页，而长按识别不看按下有没有被消费，
        // 不拦的话在搜索页空白处长按能拿起底下看不见的卡片
        passAbove = { if (searching) Float.MAX_VALUE else if (collapsible || editShown) barBottomPx else 0f },
        idleGrab = this::idleGrab,
        grabReady = { editing.on && editLaidOut },
        onDown = this::onGestureDown,
        // 移动卡片 / 组排序要长按：拿起那一刻给一次触感，和系统桌面「拾起图标」同一手感
        onPickUp = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
        onMove = { viewport -> session.move(viewport) },
        onUp = this::onGestureUp,
        onCancel = this::onGestureCancel,
    ).pinchToToggleEdit(
        enabled = !searching,
        editing = editShown,
        currentProgress = motion.boardProgress,
        onArm = this::armEdit,
        onDisarm = this::disarmEdit,
        onProgress = this::onPinchProgress,
        onEnd = { exiting, commit, progress, velocity -> onPinchEnd(exiting, commit, progress, velocity, haptic) },
    )
}
