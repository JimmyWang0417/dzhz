package com.xjtu.toolbox.ui.components

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.lists.InsightHint
import io.github.dzhz.ui.lists.InsightPanel
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import com.xjtu.toolbox.agent.AgentInsightHub
import com.xjtu.toolbox.agent.InsightOutcome
import com.xjtu.toolbox.agent.InsightSpec
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.ui.l10n.CommonStrings
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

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
            val strings = CommonStrings.current
            val sec = (Clock.System.now().toEpochMilliseconds() - started) / 1000
            progress = buildString {
                if (step > 0) append(strings.insightStepPrefix(step))
                append(strings.insightAgentDoing(doing))
                if (sec >= 2) append(strings.insightElapsedSeconds(sec))
            }
        }
        show()
        scope.launch {
            // 每秒刷新一次已用时间：慢的时候让人知道它还在干活
            val ticker = launch { while (true) { kotlinx.coroutines.delay(1000); show() } }
            try {
                outcome = AgentInsightHub.insights.run(spec, data, force) { label ->
                    // 工具调用算一步；「思考中 / 整理结果」只换说法不加步数
                    val strings = CommonStrings.current
                    val zh = CommonStrings.of(ResolvedLanguage.ZH_CN)
                    val nextDoing = strings.insightDoing(label)
                    if (nextDoing != doing) {
                        val isMeta = label.startsWith(strings.insightThinkingPrefix) ||
                            label.startsWith(strings.insightSummarizingPrefix) ||
                            label.startsWith(zh.insightThinkingPrefix) ||
                            label.startsWith(zh.insightSummarizingPrefix)
                        if (!isMeta) step++
                        doing = nextDoing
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
    // 「几分钟前」每半分钟重算一次：面板开着不动，这行字也得往前走
    val now by androidx.compose.runtime.produceState(Clock.System.now().toEpochMilliseconds()) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            value = Clock.System.now().toEpochMilliseconds()
        }
    }
    val failed = state.outcome as? InsightOutcome.Failed
    InsightPanel(
        title, modifier,
        status = if (state.loading) state.progress else if (ok != null) insightAge(ok.at, now) else "",
        busy = state.loading,
        onRefresh = if (ok != null || failed != null) ({ state.refresh() }) else null,
        trailing = trailing,
        controls = controls,
        primary = if (ok != null && primary != null) ({ primary(ok.json) }) else null,
        content = when {
            ok != null -> { { content(ok.json) } }
            // 在跑又没有旧结果：留空，由面板画骨架
            state.loading -> null
            else -> { { InsightFallback(state, hint, idleAction) } }
        },
    )
}

/** 没有结果时画什么：没配模型、出错重试，或者还没开始。 */
@Composable
private fun InsightFallback(state: InsightState, hint: String, idleAction: String?) {
    val failed = state.outcome as? InsightOutcome.Failed
    val strings = CommonStrings.current
    when {
        state.outcome is InsightOutcome.Unavailable -> PidaiSetupHint()
        failed != null -> {
            InsightHint(strings.insightFailed(failed.message))
            PillButton(strings.insightRetry, icon = Icons.Filled.Refresh, onClick = { state.refresh() }, small = true, tonal = true)
        }
        else -> {
            if (hint.isNotBlank()) InsightHint(hint)
            if (idleAction != null) PillButton(idleAction, icon = Icons.Filled.AutoAwesome, onClick = { state.refresh(force = false) }, small = true, primary = true)
        }
    }
}

/** 带进对话的快照：这张卡看了什么、查到了什么、给了什么，小岱接着聊时直接用，不用再查。 */
private fun insightSnapshot(title: String, input: String?, ok: InsightOutcome.Ok): String = buildString {
    val strings = CommonStrings.current
    val minutes = ((Clock.System.now().toEpochMilliseconds() - ok.at) / 60_000).coerceAtLeast(0)
    val ageDesc = if (minutes < 1) {
        strings.insightSnapshotJustGenerated
    } else {
        strings.insightSnapshotMinutesAgo(minutes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    }
    append(strings.insightSnapshotIntro(title, ageDesc))
    if (!input.isNullOrBlank()) append(strings.insightSnapshotCardData).append(input.trim()).append('\n')
    if (ok.toolLog.isNotBlank()) append(strings.insightSnapshotToolLog).append(ok.toolLog.trim()).append('\n')
    append(strings.insightSnapshotOutput).append(ok.json.toString())
}

/** 还没配 API Key 的那句：结尾的半句是链接，点开壳接的小岱设置页（#728）；壳没接口子时退回纯文本。 */
@Composable
private fun PidaiSetupHint() {
    val open = com.xjtu.toolbox.nav.LocalOpenAgentSettings.current
    val strings = CommonStrings.current
    if (open == null) {
        InsightHint(strings.insightSetupHint)
        return
    }
    Text(
        buildAnnotatedString {
            append(strings.insightSetupHintPrefix)
            withLink(
                LinkAnnotation.Clickable(
                    tag = "pidai_settings",
                    styles = TextLinkStyles(
                        SpanStyle(color = DzhzTheme.colors.accent, fontWeight = FontWeight.Medium),
                    ),
                    linkInteractionListener = { open() },
                ),
            ) { append(strings.insightSetupHintLink) }
            append(strings.insightSetupHintSuffix)
        },
        style = DzhzTheme.type.note,
        color = DzhzTheme.colors.muted,
    )
}

private fun insightAge(at: Long, now: Long): String =
    L10nFormat.relativeMinutesAgo((now - at) / 60_000)
