package com.xjtu.toolbox.bulletin


import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.ExpandRow
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.lists.Dot
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.surface.SolidCard
import com.xjtu.toolbox.nav.cardSource
import io.github.dzhz.ui.controls.PillButton
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import io.github.dzhz.ui.overlay.ElementSheet
import com.xjtu.toolbox.ui.markdown.GithubMarkdown
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.home.l10n.HomeStringsTable
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.nav.rememberZoomOrigin
import io.github.dzhz.ui.controls.ChoiceList
import io.github.dzhz.ui.controls.rememberChoiceState
import io.github.dzhz.ui.theme.SemanticColors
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

internal fun bulletinLevelLabel(
    level: BulletinLevel,
    strings: HomeStringsTable = HomeStrings.current,
) = when (level) {
    BulletinLevel.FORCE_UPDATE -> strings.bulletinLevelForceUpdate
    BulletinLevel.UPDATE -> strings.bulletinLevelUpdate
    BulletinLevel.CRITICAL -> strings.bulletinLevelCritical
    BulletinLevel.WARN -> strings.bulletinLevelWarn
    BulletinLevel.INFO -> strings.bulletinLevelInfo
}

/** 公告堆叠条：一张卡里逐条列，默认展开第一条。 */
@Composable
fun BulletinNoticePanel(
    bulletins: List<Bulletin>,
    onTap: (Bulletin) -> Unit,
    onDetail: (Bulletin, SeamlessCardSource?) -> Unit,
    onDismiss: (Bulletin) -> Unit,
) {
    if (bulletins.isEmpty()) return
    val strings = HomeStrings.current
    val common = CommonStrings.current
    var expandedId by remember { mutableStateOf<String?>(bulletins.first().id) }
    val mutedColor = DzhzTheme.colors.muted
    LaunchedEffect(bulletins.map { it.id }) {
        if (expandedId != null && bulletins.none { it.id == expandedId }) {
            expandedId = bulletins.first().id
        }
    }

    // 「卡片 → 公告详情」的起点：KIT 走 Bitmap 源要矩形，Compose 回落的放大转场也要它。
    val origin = rememberZoomOrigin(Corners.Card)

    val rows: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth()) {
            bulletins.forEachIndexed { index, bulletin ->
                if (index > 0) {
                    SectionDivider(16.dp, 16.dp)
                }
                val accent = bulletinAccent(bulletin.level)
                val expanded = expandedId == bulletin.id
                // 返回转场的源元素快照：缩回时画在原位，和卡面同一套内容与底色。
                val snapshot: @Composable (Modifier) -> Unit = { m -> NoticePanelSnapshot(bulletin, m) }
                ExpandRow(
                    expanded, { expandedId = if (expanded) null else bulletin.id },
                    header = {
                        NoticeHead(bulletin)
                        if (!bulletin.isPoll && (
                            bulletin.level == BulletinLevel.INFO ||
                                bulletin.level == BulletinLevel.WARN ||
                                bulletin.level == BulletinLevel.UPDATE
                            )
                        ) {
                            AppIconButton(onClick = { onDismiss(bulletin) }) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = common.close,
                                    tint = mutedColor,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    },
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 36.dp, end = 16.dp, bottom = 14.dp)
                    ) {
                        if (bulletin.body.isNotBlank()) {
                            GithubMarkdown(
                                bulletin.body,
                                color = mutedColor,
                                textStyle = DzhzTheme.type.note,
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                        if (bulletin.isPoll) {
                            TextLink(strings.bulletinActionAnswerPoll, { onTap(bulletin) }, color = accent)
                            return@ExpandRow
                        }
                        when (bulletin.level) {
                            BulletinLevel.FORCE_UPDATE -> {
                                TextLink(strings.bulletinActionUpdateNow, { onTap(bulletin) }, color = accent)
                            }
                            BulletinLevel.UPDATE -> {
                                TextLink(strings.bulletinActionGoUpdate, { onTap(bulletin) }, color = accent)
                            }
                            BulletinLevel.CRITICAL -> {
                                TextLink(strings.bulletinActionGotIt, { onDismiss(bulletin) }, color = accent)
                            }
                            BulletinLevel.INFO, BulletinLevel.WARN -> {
                                if (!bulletin.url.isNullOrBlank() || bulletin.body.isNotBlank()) {
                                    TextLink(strings.bulletinActionViewDetail, {
                                        origin.open(AppRoute.NoticeDetail.of(bulletin).id, face = snapshot) { onDetail(bulletin, origin.cardSource()) }
                                    }, color = accent)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    SolidCard(Modifier.fillMaxWidth().then(origin.modifier)) { rows() }
}

@Composable
private fun NoticePanelSnapshot(bulletin: Bulletin, modifier: Modifier) = SolidCard(modifier.fillMaxSize()) {
    // 留边和 ExpandRow 的标题行一致，缩回时对得上
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { NoticeHead(bulletin) }
}

/** 一条公告的标题行：级别的色点、级别、标题。 */
@Composable
private fun RowScope.NoticeHead(bulletin: Bulletin) {
    val strings = HomeStrings.current
    val accent = bulletinAccent(bulletin.level)
    Dot(accent, size = 8.dp)
    Column(Modifier.weight(1f)) {
        Text(
            if (bulletin.isPoll) strings.bulletinKindPoll else bulletinLevelLabel(bulletin.level, strings),
            style = DzhzTheme.type.note,
            color = accent,
            fontWeight = FontWeight.Bold,
        )
        Text(
            bulletin.title,
            style = DzhzTheme.type.small,
            fontWeight = FontWeight.Bold,
            color = DzhzTheme.colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 投票标题下的一行：单选 / 可多选，以及截止倒计时。 */
@Composable
private fun PollMeta(bulletin: Bulletin) {
    val strings = HomeStrings.current
    val colors = DzhzTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Tag(if (bulletin.allowMultiple) strings.bulletinPollMultiple else strings.bulletinPollSingle)
        bulletin.remainingText(Clock.System.now())?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, style = DzhzTheme.type.note, color = colors.muted)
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
    val strings = HomeStrings.current
    val isForceUpdate = bulletin.level == BulletinLevel.FORCE_UPDATE
    val kind = when {
        bulletin.isPoll -> strings.bulletinDialogKindPoll
        bulletin.level == BulletinLevel.UPDATE -> strings.bulletinDialogKindUpdate
        bulletin.level == BulletinLevel.CRITICAL -> strings.bulletinDialogKindCritical
        else -> bulletinLevelLabel(bulletin.level, strings)
    }
    val choice = rememberChoiceState(bulletin.id, bulletin.options, bulletin.allowMultiple)
    // 画在主窗口根部的同窗口覆盖层里（ElementSheet）：启动时弹，没有触发它的元素，从底边滑上来。
    // 正文的滚动、导航条避让由弹层自己做
    ElementSheet(
        visible = show.value && pending == null,
        onDismissRequest = { closeThen(onDismiss) },
        onDismissed = {
            val action = pending
            pending = null
            action?.invoke()
        },
        anchor = null,
        title = bulletin.title,
        allowDismiss = !forceAnswer,
        // 桌面端没有同窗口宿主、公告又挂在壳上（没有 Scaffold）：退回自带窗口的底部弹窗，和原来一样
    ) {
        Column(Modifier.fillMaxWidth()) {
            Tag(kind, color = bulletinAccent(bulletin.level))
            if (bulletin.isPoll) {
                Spacer(Modifier.height(8.dp))
                PollMeta(bulletin)
            }
            if (bulletin.body.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                GithubMarkdown(
                    bulletin.body,
                )
            }
            Spacer(Modifier.height(16.dp))
            if (bulletin.isPoll) {
                ChoiceList(choice, bulletin.options, bulletin.allowOther)
                val answers = choice.answers
                Spacer(Modifier.height(20.dp))
                PillButton(
                    text = when {
                            choice.otherMissing -> strings.bulletinPollOtherRequired
                            answers.isEmpty() -> strings.bulletinPollSelectOne
                            else -> strings.bulletinPollSubmit
                        },
                    onClick = { closeThen { onSubmitPoll(answers) } },
                    enabled = answers.isNotEmpty() && !choice.otherMissing,
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (isForceUpdate) {
                PillButton(
                    text = strings.bulletinActionUpdateNow,
                    onClick = { closeThen(onPrimary) },
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                PillButton(
                    text = strings.bulletinActionLater,
                    onClick = { closeThen(onDismiss) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                // 「知道了」是确认（记账后不再弹）；划走、点外面才是「稍后」
                PillButton(
                    text = strings.bulletinActionGotIt,
                    onClick = { closeThen(onPrimary) },
                    modifier = Modifier.fillMaxWidth(),
                    primary = true,
                )
            }
        }
    }
}
