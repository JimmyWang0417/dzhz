package com.xjtu.toolbox.bulletin


import com.xjtu.toolbox.ui.input.appSinkFeedback
import androidx.compose.animation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import com.xjtu.toolbox.ui.overlay.MorphSheet
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import com.xjtu.toolbox.ui.markdown.GithubMarkdown
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.nav.rememberZoomOrigin
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.ChoiceList
import com.xjtu.toolbox.ui.components.rememberChoiceState
import com.xjtu.toolbox.ui.theme.SemanticColors
import kotlin.time.Clock

@Composable
internal fun bulletinAccent(level: BulletinLevel): Color {
    val colors = SemanticColors.current
    return when (level) {
        BulletinLevel.WARN -> colors.warning.foreground
        BulletinLevel.CRITICAL, BulletinLevel.FORCE_UPDATE -> colors.danger.foreground
        BulletinLevel.INFO, BulletinLevel.UPDATE -> colors.info.foreground
    }
}

internal fun bulletinLevelLabel(level: BulletinLevel) = when (level) {
    BulletinLevel.FORCE_UPDATE -> "必须更新"
    BulletinLevel.UPDATE -> "可更新"
    BulletinLevel.CRITICAL -> "重要"
    BulletinLevel.WARN -> "提醒"
    BulletinLevel.INFO -> "通知"
}

private val NOTICE_PANEL_RADIUS = 18.dp

/** 通知、小贴士嵌进首页头卡当一行时用的颜色（跟头卡的字色走）。 */
class HeroRowInk(val ink: Color, val muted: Color, val rule: Color)

/**
 * [embedded] 非 null = 嵌在头卡里：不画自己的卡面，颜色跟头卡，默认收起只占一行。
 */
@Composable
fun BulletinNoticePanel(
    bulletins: List<Bulletin>,
    onTap: (Bulletin) -> Unit,
    onDetail: (Bulletin, SeamlessCardSource?) -> Unit,
    onDismiss: (Bulletin) -> Unit,
    embedded: HeroRowInk? = null,
) {
    if (bulletins.isEmpty()) return
    var expandedId by remember { mutableStateOf(if (embedded != null) null else bulletins.first().id) }
    val titleColor = embedded?.ink ?: MiuixTheme.colorScheme.onSurface
    val mutedColor = embedded?.muted ?: MiuixTheme.colorScheme.onSurfaceVariantSummary
    val edge = if (embedded != null) 18.dp else 14.dp
    LaunchedEffect(bulletins.map { it.id }) {
        if (expandedId != null && bulletins.none { it.id == expandedId }) {
            expandedId = bulletins.first().id
        }
    }

    // 「卡片 → 公告详情」的起点：KIT 走 Bitmap 源要矩形，Compose 回落的放大转场也要它。
    val origin = rememberZoomOrigin(NOTICE_PANEL_RADIUS)

    val rows: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth()) {
            bulletins.forEachIndexed { index, bulletin ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = edge),
                        color = embedded?.rule ?: MiuixTheme.colorScheme.outline.copy(alpha = 0.18f),
                    )
                }
                val dot = bulletinAccent(bulletin.level)
                // 头卡是深色花底，级别色压上去看不清：圆点留级别色，字用头卡的字色
                val accent = embedded?.ink ?: dot
                val expanded = expandedId == bulletin.id
                // 返回转场的源元素快照：缩回时画在原位，和卡面同一套内容与底色。
                val snapshot: @Composable (Modifier) -> Unit = { m -> NoticePanelSnapshot(bulletin, m) }
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = appSinkFeedback(),
                                onClick = {
                                    expandedId = if (expanded) null else bulletin.id
                                },
                            )
                            .padding(start = edge, end = 8.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(dot),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (bulletin.isPoll) "调查" else bulletinLevelLabel(bulletin.level),
                                style = MiuixTheme.textStyles.footnote2,
                                color = accent,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                bulletin.title,
                                style = MiuixTheme.textStyles.body2,
                                fontWeight = FontWeight.Bold,
                                color = titleColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (expanded) "收起" else "展开",
                            tint = mutedColor,
                            modifier = Modifier.size(22.dp),
                        )
                        if (!bulletin.isPoll && (
                            bulletin.level == BulletinLevel.INFO ||
                                bulletin.level == BulletinLevel.WARN ||
                                bulletin.level == BulletinLevel.UPDATE
                            )
                        ) {
                            IconButton(onClick = { onDismiss(bulletin) }) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "关闭",
                                    tint = mutedColor,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                    AnimatedVisibility(visible = expanded) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = edge + 18.dp, end = edge, bottom = 14.dp)
                        ) {
                            if (bulletin.body.isNotBlank()) {
                                GithubMarkdown(
                                    bulletin.body,
                                    color = mutedColor,
                                    textStyle = MiuixTheme.textStyles.footnote1,
                                )
                                Spacer(Modifier.height(12.dp))
                            }
                            if (bulletin.isPoll) {
                                Text(
                                    "去答题",
                                    style = MiuixTheme.textStyles.body2,
                                    fontWeight = FontWeight.Bold,
                                    color = accent,
                                    modifier = Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = appSinkFeedback(),
                                        onClick = { onTap(bulletin) },
                                    ),
                                )
                                return@AnimatedVisibility
                            }
                            when (bulletin.level) {
                                BulletinLevel.FORCE_UPDATE -> {
                                    Text(
                                        "立即更新",
                                        style = MiuixTheme.textStyles.body2,
                                        fontWeight = FontWeight.Bold,
                                        color = accent,
                                        modifier = Modifier.clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = appSinkFeedback(),
                                            onClick = { onTap(bulletin) },
                                        ),
                                    )
                                }
                                BulletinLevel.UPDATE -> {
                                    Text(
                                        "去更新",
                                        style = MiuixTheme.textStyles.body2,
                                        fontWeight = FontWeight.Bold,
                                        color = accent,
                                        modifier = Modifier.clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = appSinkFeedback(),
                                            onClick = { onTap(bulletin) },
                                        ),
                                    )
                                }
                                BulletinLevel.CRITICAL -> {
                                    Text(
                                        "知道了",
                                        style = MiuixTheme.textStyles.body2,
                                        fontWeight = FontWeight.Bold,
                                        color = accent,
                                        modifier = Modifier.clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = appSinkFeedback(),
                                            onClick = { onDismiss(bulletin) },
                                        ),
                                    )
                                }
                                BulletinLevel.INFO, BulletinLevel.WARN -> {
                                    if (!bulletin.url.isNullOrBlank() || bulletin.body.isNotBlank()) {
                                        Text(
                                            "查看详情",
                                            style = MiuixTheme.textStyles.body2,
                                            fontWeight = FontWeight.Bold,
                                            color = accent,
                                            modifier = Modifier.clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = appSinkFeedback(),
                                                onClick = {
                                                    // 先登记起点再跳：ROM 支持 KIT 时起点给 Bitmap 源用，
                                                    // 不支持时 AppNavigator 压栈会消费它，走 Compose 转场。
                                                    origin.open(
                                                        AppRoute.NoticeDetail.of(bulletin).id,
                                                        seamless = { onDetail(bulletin, it) },
                                                        face = snapshot,
                                                    ) { onDetail(bulletin, null) }
                                                },
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (embedded != null) {
        Box(Modifier.fillMaxWidth().then(origin.modifier)) { rows() }
    } else {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .then(origin.modifier),
            cornerRadius = NOTICE_PANEL_RADIUS,
            colors = top.yukonga.miuix.kmp.basic.CardDefaults.defaultColors(color = AppCardColor),
        ) { rows() }
    }
}

@Composable
private fun NoticePanelSnapshot(bulletin: Bulletin, modifier: Modifier) {
    val accent = bulletinAccent(bulletin.level)
    Card(
        modifier = modifier.fillMaxSize(),
        cornerRadius = NOTICE_PANEL_RADIUS,
        colors = top.yukonga.miuix.kmp.basic.CardDefaults.defaultColors(color = AppCardColor),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (bulletin.isPoll) "调查" else bulletinLevelLabel(bulletin.level),
                    style = MiuixTheme.textStyles.footnote2,
                    color = accent,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    bulletin.title,
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 投票标题下的一行：单选 / 可多选，以及截止倒计时。 */
@Composable
private fun PollMeta(bulletin: Bulletin) {
    val colors = MiuixTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (bulletin.allowMultiple) "可多选" else "单选",
            style = MiuixTheme.textStyles.footnote2,
            fontWeight = FontWeight.Medium,
            color = colors.primary,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(colors.primary.copy(alpha = 0.12f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
        bulletin.remainingText(Clock.System.now())?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, style = MiuixTheme.textStyles.footnote1, color = colors.onSurfaceVariantSummary)
        }
    }
}

@Composable
fun BulletinLaunchDialog(
    bulletin: Bulletin,
    show: MutableState<Boolean>,
    onDismiss: () -> Unit,
    onPrimary: () -> Unit,
    onSubmitPoll: (List<String>) -> Unit = {},
) {
    // 投票且 mustAck 时真正不可跳过：返回键、手势下拉、点外部都关不掉（allowDismiss=false）。
    // mustAck 以外的普通通知/更新提示保留原来"能关掉，只是关了首页还会再看见"的行为，不动它。
    val forceAnswer = bulletin.isPoll && bulletin.mustAck
    // 关掉（稍后 / 知道了 / 提交 / 立即更新）都先演完滑出，再把这一下交给调用方：
    // 调用方一收到就把这一层移出组合，来不及演
    var pending by remember(bulletin.id) { mutableStateOf<(() -> Unit)?>(null) }
    fun closeThen(action: () -> Unit) {
        if (pending == null) pending = action
    }
    val isForceUpdate = bulletin.level == BulletinLevel.FORCE_UPDATE
    val title = when {
        bulletin.isPoll -> "小调查"
        bulletin.level == BulletinLevel.UPDATE -> "发现新版本"
        bulletin.level == BulletinLevel.CRITICAL -> "重要通知"
        else -> bulletinLevelLabel(bulletin.level)
    }
    val choice = rememberChoiceState(bulletin.id, bulletin.options, bulletin.allowMultiple)
    // 画在主窗口根部的同窗口覆盖层里（MorphSheet）：启动时弹，没有触发它的元素，从底边滑上来。
    // 正文的滚动、导航条避让由弹层自己做
    MorphSheet(
        visible = show.value && pending == null,
        onDismissRequest = { closeThen(onDismiss) },
        onDismissed = {
            val action = pending
            pending = null
            action?.invoke()
        },
        anchor = null,
        title = title,
        allowDismiss = !forceAnswer,
        // 桌面端没有同窗口宿主、公告又挂在壳上（没有 Scaffold）：退回自带窗口的底部弹窗，和原来一样
        fallbackToWindow = true,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                bulletin.title,
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.Bold,
            )
            if (bulletin.isPoll) {
                Spacer(Modifier.height(8.dp))
                PollMeta(bulletin)
            }
            if (bulletin.body.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                GithubMarkdown(
                    bulletin.body,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    textStyle = MiuixTheme.textStyles.body2,
                )
            }
            Spacer(Modifier.height(16.dp))
            if (bulletin.isPoll) {
                ChoiceList(choice, bulletin.options, bulletin.allowOther)
                val answers = choice.answers
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = { closeThen { onSubmitPoll(answers) } },
                    enabled = answers.isNotEmpty() && !choice.otherMissing,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        when {
                            choice.otherMissing -> "填一下「其他」再提交"
                            answers.isEmpty() -> "选一项再提交"
                            else -> "提交"
                        },
                        color = MiuixTheme.colorScheme.onPrimary,
                    )
                }
            } else if (isForceUpdate) {
                Button(
                    onClick = { closeThen(onPrimary) },
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("立即更新", color = MiuixTheme.colorScheme.onPrimary)
                }
                Spacer(Modifier.height(8.dp))
                TextButton(
                    text = "稍后",
                    onClick = { closeThen(onDismiss) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = com.xjtu.toolbox.ui.components.appTonalTextButtonColors(),
                )
            } else {
                // 「知道了」是确认（记账后不再弹）；划走、点外面才是「稍后」
                TextButton(
                    text = "知道了",
                    onClick = { closeThen(onPrimary) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}
