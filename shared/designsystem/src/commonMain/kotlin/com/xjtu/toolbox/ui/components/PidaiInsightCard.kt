package com.xjtu.toolbox.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.AgentInsightHub
import com.xjtu.toolbox.agent.InsightOutcome
import com.xjtu.toolbox.agent.InsightSpec
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.util.safeStringOrNull
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 一块小岱卡的状态：先画缓存，再按需调模型；跑的时候 [progress] 报小岱在做什么。 */
@Stable
class InsightState internal constructor(
    internal var spec: InsightSpec,
    private val scope: CoroutineScope,
) {
    var outcome by mutableStateOf<InsightOutcome?>(null)
        internal set
    var loading by mutableStateOf(false)
        private set
    var progress by mutableStateOf("")
        private set

    /** 这次交给小岱的输入（追问时一并带过去）。 */
    var input: String? by mutableStateOf(null)
        internal set

    fun refresh(force: Boolean = true) {
        val data = input ?: return
        if (loading) return
        loading = true
        val started = Clock.System.now().toEpochMilliseconds()
        var step = 0
        var doing = spec.busyHint
        fun show() {
            val sec = (Clock.System.now().toEpochMilliseconds() - started) / 1000
            progress = buildString {
                if (step > 0) append("第 $step 步 · ")
                append("小岱").append(doing)
                if (sec >= 2) append(" · ${sec} 秒")
            }
        }
        show()
        scope.launch {
            // 每秒刷新一次已用时间：慢的时候让人知道它还在干活
            val ticker = launch { while (true) { kotlinx.coroutines.delay(1000); show() } }
            try {
                outcome = AgentInsightHub.insights.run(spec, data, force) { label ->
                    // 工具调用算一步；「思考中 / 整理结果」只换说法不加步数
                    if ("在$label" != doing) {
                        if (!label.startsWith("思考") && !label.startsWith("整理")) step++
                        doing = "在$label"
                        show()
                    }
                }
            } finally {
                ticker.cancel()
                loading = false
            }
        }
    }
}

/**
 * [input] 为 null 表示页面数据还没好，先不动；变了就（在 TTL 允许时用缓存）重算。
 * [auto] 为 false 时只画缓存，等用户点了才调模型（花钱或要用户先说话的面板用）。
 */
@Composable
fun rememberInsight(spec: InsightSpec, input: String?, auto: Boolean = true): InsightState {
    val scope = rememberCoroutineScope()
    // 缓存在第一帧就画上：等副作用再读的话面板先画一帧空壳、下一帧才撑开
    val state = remember(spec.id) {
        InsightState(spec, scope).also {
            if (input != null) {
                it.input = input
                it.outcome = AgentInsightHub.insights.cached(spec, input)
            }
        }
    }
    state.spec = spec
    LaunchedEffect(spec.id, input) {
        state.input = input
        if (input == null) return@LaunchedEffect
        val hit = AgentInsightHub.insights.cached(spec, input)
        state.outcome = hit
        val fresh = hit != null && Clock.System.now().toEpochMilliseconds() - hit.at < spec.ttlMs
        if (auto && !fresh) state.refresh(force = false)
    }
    return state
}

/**
 * 小岱球在这一页弹出的专属面板的正文：头部（徽标、标题、多久前 / 进度、重新生成、[trailing]）→
 * [controls]（条件行、输入）→ 结果 → [primary]。外面的大半屏负责滚动和底部的「问小岱」输入框；
 * 这里把这次的数据和结果交给它（[PidaiPageContext.panelChat]），用户一开口就带进对话。
 */
@Composable
fun PidaiInsightPanel(
    title: String,
    state: InsightState,
    modifier: Modifier = Modifier,
    /** 没结果也没在跑时的一句说明（缺数据、正在汇总）；平时留空。 */
    hint: String = "",
    /** 还没生成时的按钮（点了才调模型）。 */
    idleAction: String? = null,
    /** 头部最右边（大半屏放「直接聊」）。 */
    trailing: (@Composable () -> Unit)? = null,
    controls: (@Composable ColumnScope.() -> Unit)? = null,
    /** 结果下面唯一的主按钮。 */
    primary: (@Composable (JsonObject) -> Unit)? = null,
    content: @Composable ColumnScope.(JsonObject) -> Unit,
) {
    val ok = state.outcome as? InsightOutcome.Ok
    val latestOk by androidx.compose.runtime.rememberUpdatedState(ok)
    DisposableEffect(state) {
        val mine: () -> String? = { latestOk?.let { insightSnapshot(title, state.input, it) } }
        PidaiPageContext.panelChat = mine
        // 只清自己登的那份：另一个面板（换页、另一个窗口）已经接手时别把它的数据清掉
        onDispose { if (PidaiPageContext.panelChat === mine) PidaiPageContext.panelChat = { null } }
    }
    val primaryColor = MiuixTheme.colorScheme.primary
    // 「几分钟前」每半分钟重算一次：面板开着不动，这行字也得往前走
    val now by androidx.compose.runtime.produceState(Clock.System.now().toEpochMilliseconds()) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            value = Clock.System.now().toEpochMilliseconds()
        }
    }
    Column(modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PidaiBadge(thinking = state.loading)
            Column(Modifier.padding(start = 8.dp).weight(1f)) {
                Text(title, style = MiuixTheme.textStyles.title4, fontWeight = FontWeight.Bold)
                val line = when {
                    state.loading -> state.progress
                    ok != null -> insightAge(ok.at, now)
                    else -> ""
                }
                if (line.isNotBlank()) {
                    AnimatedContent(line, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "status") { s ->
                        Text(
                            s,
                            style = MiuixTheme.textStyles.footnote1,
                            color = if (state.loading) primaryColor else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if ((ok != null || state.outcome is InsightOutcome.Failed) && !state.loading) {
                PidaiIconAction(Icons.Filled.Refresh, "重新生成", onClick = { state.refresh() })
            }
            trailing?.invoke()
        }
        controls?.invoke(this)
        when (val o = state.outcome) {
            is InsightOutcome.Ok -> Column(
                // 重新生成时旧结果变淡，也不再接触摸：这一批马上要被换掉
                Modifier.alpha(if (state.loading) 0.45f else 1f).then(if (state.loading) Modifier.swallowTouches() else Modifier),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) { content(o.json) }
            InsightOutcome.Unavailable -> PidaiSetupHint()
            is InsightOutcome.Failed -> if (!state.loading) {
                PidaiHint("这次没看成：${o.message}")
                PidaiChip("再试一次", icon = Icons.Filled.Refresh, onClick = { state.refresh() })
            }
            null -> if (!state.loading) {
                if (hint.isNotBlank()) PidaiHint(hint)
                if (idleAction != null) {
                    PidaiChip(idleAction, icon = Icons.Filled.AutoAwesome, emphasized = true, onClick = { state.refresh(force = false) })
                }
            }
        }
        if (state.loading && ok == null) InsightShimmer()
        if (ok != null && !state.loading && primary != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { primary(ok.json) }
        }
    }
}

private fun Modifier.swallowTouches(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}

/** 带进对话的快照：这张卡看了什么、查到了什么、给了什么，小岱接着聊时直接用，不用再查。 */
private fun insightSnapshot(title: String, input: String?, ok: InsightOutcome.Ok): String = buildString {
    val minutes = ((Clock.System.now().toEpochMilliseconds() - ok.at) / 60_000).coerceAtLeast(0)
    append("用户从「$title」卡片点进来。下面是这张卡的数据、你当时查到的工具结果和给出的结果，")
    append(if (minutes < 1) "刚生成。" else "约 $minutes 分钟前生成。")
    append("这些足够回答时直接用，不要重复调用同样的工具；用户要最新情况或这里没有的信息时再查。\n")
    if (!input.isNullOrBlank()) append("【卡片数据】\n").append(input.trim()).append('\n')
    if (ok.toolLog.isNotBlank()) append("【当时的工具结果】\n").append(ok.toolLog.trim()).append('\n')
    append("【你给出的结果】\n").append(ok.json.toString())
}

/** 小岱徽标：淡主色底 + 主色星光（实心蓝圆留给发送键，免得徽标看着像按钮）；思考时外圈一道光弧绕着转。外圈位置常留，转起来不挤动标题。 */
@Composable
fun PidaiBadge(thinking: Boolean = false, size: Dp = 26.dp) {
    val primary = MiuixTheme.colorScheme.primary
    val phase = if (thinking) rememberLoopPhase(1200L) else null
    Box(Modifier.size(size + 8.dp), contentAlignment = Alignment.Center) {
        if (phase != null) {
            // 光弧的渐变只随主色变，不必每帧新建
            val arc = remember(primary) { Brush.sweepGradient(listOf(Color.Transparent, primary)) }
            Canvas(Modifier.size(size + 8.dp)) {
                val stroke = 1.6.dp.toPx()
                rotate(phase.value * 360f) {
                    drawArc(
                        arc,
                        startAngle = 0f, sweepAngle = 300f, useCenter = false,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = androidx.compose.ui.geometry.Size(this.size.width - stroke, this.size.height - stroke),
                        style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                }
            }
        }
        Box(
            Modifier.size(size).clip(CircleShape).background(primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = primary, modifier = Modifier.size(size * 0.58f))
        }
    }
}

/** 动作按钮：[emphasized] 实心主色（一张卡只放一个），否则淡主色底。 */
@Composable
fun PidaiChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    emphasized: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
) {
    val primary = MiuixTheme.colorScheme.primary
    val solid = emphasized || selected
    val fg = if (solid) MiuixTheme.colorScheme.onPrimary else primary
    Row(
        modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(if (solid) primary else primary.copy(alpha = 0.12f))
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
        Text(text, style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Medium, color = fg, maxLines = 1)
    }
}

/** 筛选项：没选是细描边灰字，选中是淡主色底 + ✓，和动作按钮一眼分开。 */
@Composable
fun PidaiFilterChip(text: String, selected: Boolean, onClick: () -> Unit, icon: ImageVector? = null) {
    val primary = MiuixTheme.colorScheme.primary
    val fg = if (selected) primary else MiuixTheme.colorScheme.onSurfaceVariantSummary
    val shape = RoundedCornerShape(15.dp)
    Row(
        Modifier.height(30.dp).clip(shape)
            .then(
                if (selected) Modifier.background(primary.copy(alpha = 0.12f))
                else Modifier.border(0.8.dp, MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.3f), shape),
            )
            .clickable(role = Role.Checkbox, onClick = onClick)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val lead = if (selected) Icons.Filled.Check else icon
        if (lead != null) Icon(lead, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        Text(text, style = MiuixTheme.textStyles.footnote1, fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal, color = fg, maxLines = 1)
    }
}

/** 一组会折行的筛选项。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PidaiChipFlow(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

/**
 * 条件一句话：[lead] + 加粗的 [emphasis] + [tail]，例如「二楼南区 · 按 **靠窗 · 安静** 挑」。
 * 给了 [filters] 尾巴就是「调整」，点开在下面原地展开筛选，「完成」收起。
 */
@Composable
fun PidaiContextLine(lead: String, emphasis: String = "", tail: String = "", filters: (@Composable ColumnScope.() -> Unit)? = null) {
    var editing by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                buildAnnotatedString {
                    append(lead)
                    withStyle(SpanStyle(fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurface)) { append(emphasis) }
                    append(tail)
                },
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (filters != null) {
                Text(
                    if (editing) "完成" else "调整",
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { editing = !editing }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }
        if (filters != null && editing) Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = filters)
    }
}

/** 结果的一句总括。 */
@Composable
fun PidaiSummary(text: String?) {
    if (text.isNullOrBlank() || text == "null") return
    Text(text, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
}

/** 结果列表：同一个底上用细线隔开，不再一条一块。行的按压底比文字宽出 [ROW_INSET]，文字仍和上下的正文左右对齐。 */
@Composable
fun <T> PidaiList(items: List<T>, row: @Composable (T) -> Unit) {
    if (items.isEmpty()) return
    Column(Modifier.bleed(ROW_INSET)) {
        items.forEachIndexed { i, item ->
            if (i > 0) Box(Modifier.padding(horizontal = ROW_INSET)) { PidaiDivider() }
            row(item)
        }
    }
}

private val ROW_INSET = 8.dp

/** 两侧各多占 [by]：自己量宽一点、往左挪回去，上报的宽度不变。 */
private fun Modifier.bleed(by: Dp): Modifier = layout { measurable, constraints ->
    val px = by.roundToPx()
    val wide = if (constraints.hasBoundedWidth) constraints.maxWidth + px * 2 else constraints.maxWidth
    val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = wide))
    layout((placeable.width - px * 2).coerceAtLeast(0), placeable.height) { placeable.place(-px, 0) }
}

@Composable
fun PidaiDivider() {
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.18f)))
}

/**
 * 列表的一行：[overline] 小字归属（[marker] 给了就在它前面点一颗色点，[overlineAccent] 接在后面用警示色）
 * → 标题 → [detail] 说明 → [footer]；尾部放图标动作。
 */
@Composable
fun PidaiListRow(
    title: String,
    modifier: Modifier = Modifier,
    overline: String = "",
    overlineAccent: String = "",
    marker: Color? = null,
    detail: String = "",
    titleWeight: FontWeight = FontWeight.Medium,
    onClick: (() -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = ROW_INSET, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (overline.isNotBlank() || overlineAccent.isNotBlank() || marker != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (marker != null) Box(Modifier.size(6.dp).clip(CircleShape).background(marker))
                    Text(
                        buildAnnotatedString {
                            append(overline)
                            if (overlineAccent.isNotBlank()) {
                                if (overline.isNotBlank()) append(" · ")
                                withStyle(SpanStyle(color = MiuixTheme.colorScheme.error, fontWeight = FontWeight.Medium)) { append(overlineAccent) }
                            }
                        },
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(title, style = MiuixTheme.textStyles.body2, fontWeight = titleWeight, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            footer?.invoke()
        }
        trailing?.invoke(this)
    }
}

/** 行尾的图标动作；[done] 后变 ✓ 且不能再点。 */
@Composable
fun PidaiIconAction(icon: ImageVector, contentDescription: String, onClick: () -> Unit, emphasized: Boolean = false, done: Boolean = false) {
    val tint = when {
        done -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f)
        emphasized -> MiuixTheme.colorScheme.primary
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    Box(
        Modifier.size(36.dp).clip(CircleShape)
            .clickable(enabled = !done, role = Role.Button, onClickLabel = contentDescription, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (done) Icons.Filled.Check else icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** 小岱的提醒：灯泡 + 一句话。 */
@Composable
fun PidaiTip(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Outlined.Lightbulb, contentDescription = null, tint = PidaiAmber, modifier = Modifier.padding(top = 1.dp).size(16.dp))
        Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

private val PidaiAmber = Color(0xFFE9A23B)

/**
 * 对小岱说一句：圆角的一体输入，[leading] 放内嵌标记（如日期），右侧是发送键，跑的时候呼吸。
 * 发送键画什么、念什么由 [submitIcon]、[submitLabel] 定：让小岱生成的用 ✦，转进对话的用箭头，一眼分得开。
 * 空着时在下面浮出 [suggestions]，点一下填进去；[showSuggestions] 为假时要聚焦才出。
 */
@Composable
fun PidaiComposer(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onSubmit: () -> Unit,
    busy: Boolean = false,
    suggestions: List<String> = emptyList(),
    showSuggestions: Boolean = false,
    submitIcon: ImageVector = Icons.Filled.AutoAwesome,
    submitLabel: String = "发送",
    /** 为假时发送键变淡、点不动（空着不该发的输入框用）。 */
    submitEnabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    val primary = MiuixTheme.colorScheme.primary
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            // 面板本身是页面底色：输入框用卡片色才看得出边界
            Modifier.fillMaxWidth().clip(shape).background(AppCardColor)
                .border(1.dp, if (focused) primary.copy(alpha = 0.35f) else Color.Transparent, shape)
                .padding(5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            leading?.invoke()
            Box(Modifier.weight(1f).padding(start = if (leading == null) 11.dp else 0.dp)) {
                if (value.isEmpty()) {
                    // 占位会轮换：淡入淡出着换，不硬切
                    AnimatedContent(placeholder, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "placeholder") { text ->
                        Text(text, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = MiuixTheme.textStyles.body2.copy(color = MiuixTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (!busy && submitEnabled) onSubmit() }),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
                )
            }
            val phase = if (busy) rememberLoopPhase() else null
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(primary)
                    .graphicsLayer { alpha = phase?.let { breath(it.value, low = 0.5f) } ?: if (submitEnabled) 1f else 0.38f }
                    .clickable(enabled = !busy && submitEnabled, role = Role.Button, onClickLabel = submitLabel, onClick = onSubmit),
                contentAlignment = Alignment.Center,
            ) {
                Icon(submitIcon, contentDescription = submitLabel, tint = MiuixTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
            }
        }
        if ((focused || showSuggestions) && value.isBlank() && suggestions.isNotEmpty()) {
            PidaiChipFlow {
                suggestions.forEach { s -> PidaiFilterChip(s, selected = false, onClick = { onValueChange(s) }) }
            }
        }
    }
}

/** 输入框里的内嵌标记：内嵌色底、主色字 + ▾。 */
@Composable
fun PidaiToken(text: String, onClick: () -> Unit) {
    Row(
        Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(AppInsetColor)
            .clickable(role = Role.DropdownList, onClick = onClick).padding(start = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(text, style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.primary, maxLines = 1)
        Icon(Icons.Filled.ExpandMore, contentDescription = null, tint = MiuixTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun PidaiHint(text: String) {
    Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

/** 还没配 API Key 的那句：结尾的半句是链接，点开壳接的小岱设置页（#728）；壳没接口子时退回纯文本。 */
@Composable
private fun PidaiSetupHint() {
    val open = com.xjtu.toolbox.nav.LocalOpenAgentSettings.current
    if (open == null) {
        PidaiHint("在小岱页配好 API Key 后，这里由小岱帮你挑重点。")
        return
    }
    Text(
        buildAnnotatedString {
            append("在小岱页配好 API Key 后，")
            withLink(
                LinkAnnotation.Clickable(
                    tag = "pidai_settings",
                    styles = TextLinkStyles(
                        SpanStyle(color = MiuixTheme.colorScheme.primary, fontWeight = FontWeight.Medium),
                    ),
                    linkInteractionListener = { open() },
                ),
            ) { append("这里由小岱帮你挑重点") }
            append("。")
        },
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}

/** 加载骨架：三行长短不一的 [SkeletonBlock]。 */
@Composable
private fun InsightShimmer() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(1f, 0.86f, 0.62f).forEach { w ->
            SkeletonBlock(Modifier.fillMaxWidth(w).height(14.dp), cornerRadius = 7.dp)
        }
    }
}

private fun insightAge(at: Long, now: Long): String {
    val min = (now - at) / 60_000
    return when {
        min < 1 -> "刚刚"
        min < 60 -> "$min 分钟前"
        min < 24 * 60 -> "${min / 60} 小时前"
        else -> "${min / (24 * 60)} 天前"
    }
}
