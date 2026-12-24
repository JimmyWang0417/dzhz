package com.xjtu.toolbox.agent

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback

/**
 * 小岱主动提醒：定时用本地缓存算一条提醒塞进 [ProactiveBubbleHost]，不发请求。
 * 节流由 [ProactiveRules.pick] 的冷却负责。[account] 变了（换号、登录状态变了）就从头来。
 */
@Composable
fun ProactiveReminderLoop(source: ProactiveSource, account: Any?) {
    val current by rememberUpdatedState(source)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(account, lifecycle) {
        // 首屏那句是按上一个账号的档案挑的（可能是生日、年级）：换了账号就作废，让新账号的首屏自己挑
        ProactiveBubbleHost.heroLine = null
        // 只在前台时评估：退到后台还在跑的话，「这个时段第一次打开」那句会冒在没人看的时候，
        // 回到前台再弹出一句早已过时的话。每次回到前台从头等 FIRST_DELAY_MS 再评估。
        lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.RESUMED) }.distinctUntilChanged().collectLatest { front ->
            if (!front) return@collectLatest
            delay(ProactiveRules.FIRST_DELAY_MS)
            while (true) {
                evaluate(current)
                delay(ProactiveRules.EVAL_INTERVAL_MS)
            }
        }
    }
}

private suspend fun evaluate(source: ProactiveSource) {
    val message = ProactiveRules.pick(source)
    Log.d("Proactive", "evaluate -> ${message?.id ?: "无"}")
    if (message == null || ProactiveBubbleHost.message != null || ProactiveBubbleHost.autoSuppressed) return
    ProactiveRules.markShown(message)
    source.consumed(message.id)
    ProactiveBubbleHost.message = message
}

/** 设置里的「主动提醒」三选一。[summary] 写这一端每一档实际管什么；选了之后调 [onPicked]。 */
@Composable
fun ProactiveLevelPicker(summary: (ProactiveLevel) -> String, onPicked: () -> Unit = {}) {
    val current = ProactiveRules.proactiveLevel
    LaunchedEffect(Unit) { ProactiveRules.loadProactiveLevel() }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "主动提醒",
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 4.dp),
        )
        // 三选一，不给用户填分钟数——普通人不会去算冷却时长该设多少。
        for ((level, title) in listOf(ProactiveLevel.OFF to "关", ProactiveLevel.LOW to "少", ProactiveLevel.STANDARD to "标准")) {
            ProactiveLevelRow(title, summary(level), selected = current == level) {
                ProactiveRules.setProactiveLevel(level)
                onPicked()
            }
        }
    }
}

/** 「主动提醒」三选一里的一行：单选样式，选中态是一个实心圆点。 */
@Composable
private fun ProactiveLevelRow(
    title: String,
    summary: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = SinkFeedback(),
                onClick = onClick,
            )
            .semantics { this.selected = selected; contentDescription = "主动提醒：$title" }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ringColor = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.outline
        Box(
            Modifier
                .size(18.dp)
                .squircleBorder(width = { 1.5.dp }, color = { ringColor }, cornerRadius = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(MiuixTheme.colorScheme.primary)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MiuixTheme.textStyles.body2, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
            Text(summary, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}
