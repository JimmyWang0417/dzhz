@file:OptIn(ExperimentalFoundationApi::class)

package com.xjtu.toolbox.agent

import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.surface.floatingSurface
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.controls.PillButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatTwoDigits
import kotlin.time.Clock

/**
 * 窄屏的历史对话：从顶栏「历史」按钮右下方长出来的一张卡片菜单。放在按钮旁边（同一个父布局里）才锚得住。
 * 点外面、按返回收起；长按一条交给 [onLongPress]（改名 / 删除）。
 */
@Composable
internal fun SessionMenu(
    expanded: Boolean,
    sessions: List<AgentSession>,
    currentId: String?,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onLongPress: (AgentSession) -> Unit,
    onNewChat: () -> Unit,
) {
    val state = remember { MutableTransitionState(false) }
    state.targetState = expanded
    if (!state.currentState && !state.targetState) return
    val density = LocalDensity.current
    val provider = remember(density) { with(density) { BelowEnd(gap = 6.dp.roundToPx(), margin = 12.dp.roundToPx()) } }
    Popup(popupPositionProvider = provider, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        AnimatedVisibility(
            visibleState = state,
            enter = fadeIn(tween(150)) + scaleIn(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.8f, transformOrigin = TransformOrigin(1f, 0f)),
            exit = fadeOut(tween(120)) + scaleOut(tween(140), targetScale = 0.92f, transformOrigin = TransformOrigin(1f, 0f)),
        ) {
            val shape = ContinuousRoundedShape(Corners.Card)
            Column(
                Modifier
                    .widthIn(max = 304.dp)
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .floatingSurface(shape, elevation = 20.dp).clip(shape),
            ) {
                MenuHeader(count = sessions.count { it.id != AgentPushFocus.SESSION_ID }, onNewChat = onNewChat)
                // 每一行依次淡入上浮，像从按钮那儿一条条落下来
                val appear = remember { Animatable(0f) }
                LaunchedEffect(Unit) { appear.animateTo(1f, tween(420)) }
                LazyColumn(contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 10.dp)) {
                    sessionItems(sessions, currentId, onSelect, onLongPress, stagger = { appear.value })
                }
            }
        }
    }
}

/** 宽屏常驻左栏：同一份列表，不弹出。 */
@Composable
internal fun SessionListPane(
    sessions: List<AgentSession>,
    currentId: String?,
    onSelect: (String) -> Unit,
    onLongPress: (AgentSession) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().navigationBarsPadding().padding(top = 8.dp)) {
        Text(
            "历史对话",
            modifier = Modifier.padding(start = 18.dp, top = 6.dp, bottom = 8.dp),
            style = DzhzTheme.type.title,
            fontWeight = FontWeight.Bold,
        )
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            sessionItems(sessions, currentId, onSelect, onLongPress, stagger = null)
        }
    }
}

/** 按顶栏按钮右对齐、贴在它下面；夹在窗口左右 [margin] 以内。 */
private class BelowEnd(private val gap: Int, private val margin: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = (anchorBounds.right - popupContentSize.width)
            .coerceAtMost(windowSize.width - popupContentSize.width - margin)
            .coerceAtLeast(margin)
        return IntOffset(x, anchorBounds.bottom + gap)
    }
}

@Composable
private fun MenuHeader(count: Int, onNewChat: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("历史对话", style = DzhzTheme.type.title, fontWeight = FontWeight.Bold)
            Text(
                if (count == 0) "还没有对话" else "$count 个对话",
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
        }
        PillButton("新对话", onNewChat, small = true, tonal = true, icon = Icons.Default.Add)
    }
}

/** 置顶的推送记录 + 按日期分组的会话。[stagger] 给出入场进度时各行错峰淡入，null 不演。 */
private fun LazyListScope.sessionItems(
    sessions: List<AgentSession>,
    currentId: String?,
    onSelect: (String) -> Unit,
    onLongPress: (AgentSession) -> Unit,
    stagger: (() -> Float)?,
) {
    val model = buildSessionList(sessions, Clock.System.now().toEpochMilliseconds())
    if (model.isEmpty) {
        item(key = "empty") {
            EmptyState("还没有对话", compact = true)
        }
        return
    }
    var row = 0
    fun Modifier.enter(i: Int): Modifier = if (stagger == null) this else graphicsLayer {
        val p = ((stagger() - minOf(i, 8) * 0.07f) / 0.45f).coerceIn(0f, 1f)
        alpha = p
        translationY = (1f - p) * 10.dp.toPx()
    }
    model.pinned?.let { pinned ->
        val i = row++
        item(key = pinned.id) {
            SessionRow(pinned, pinned.id == currentId, onSelect = { onSelect(pinned.id) }, icon = Icons.Default.Notifications, modifier = Modifier.enter(i))
        }
    }
    model.sections.forEach { section ->
        val i = row++
        item(key = "group-${section.group.name}") {
            Text(
                section.group.label,
                modifier = Modifier.enter(i).padding(start = 12.dp, top = 10.dp, bottom = 4.dp),
                style = DzhzTheme.type.note,
                fontWeight = FontWeight.Medium,
                color = DzhzTheme.colors.muted,
            )
        }
        section.sessions.forEach { session ->
            val j = row++
            item(key = session.id) {
                SessionRow(
                    session,
                    session.id == currentId,
                    onSelect = { onSelect(session.id) },
                    onLongClick = { onLongPress(session) },
                    modifier = Modifier.enter(j),
                )
            }
        }
    }
}

/** 一条会话：标题和时间，正开着的那条垫一层淡底。没有 [onLongClick] 就不响应长按。 */
@Composable
private fun SessionRow(
    session: AgentSession,
    isCurrent: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    icon: ImageVector? = null,
) {
    val fill by animateColorAsState(if (isCurrent) DzhzTheme.colors.fill else Color.Transparent, tween(200), label = "sessionRow")
    ListRow(
        session.title,
        modifier.clip(ContinuousRoundedShape(Corners.Menu)).background(fill),
        note = formatSessionTime(session.updatedAt),
        leading = icon?.let { { Icon(it, null, Modifier.size(20.dp), tint = DzhzTheme.colors.muted) } },
        titleWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
        titleLines = 1,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        onClick = onSelect,
        onLongClick = onLongClick,
    )
}

internal fun formatSessionTime(ts: Long): String =
    // `SimpleDateFormat("MM-dd HH:mm")` 的跨端等价（commonMain 没有 `java.text`）
    campusDateTimeOf(ts)
        .let { "${formatTwoDigits(it.monthNumber)}-${formatTwoDigits(it.dayOfMonth)} " +
            "${formatTwoDigits(it.hour)}:${formatTwoDigits(it.minute)}" }
