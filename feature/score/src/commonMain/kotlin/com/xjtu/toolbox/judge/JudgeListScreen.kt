package com.xjtu.toolbox.judge

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Box
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.overlay.RoundDialog
import kotlinx.datetime.daysUntil
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.feedback.FullPageState
import io.github.dzhz.ui.platform.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.score.l10n.ScoreStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.adaptive.fullLineItem
import io.github.dzhz.ui.adaptive.readableWidth
import io.github.dzhz.ui.page.AppTabPager
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior

/** 评教列表的共享壳：两个 Tab（未评/已评）+ 课程卡。 */
@Composable
fun <Q> JudgeListScreen(title: String, vm: JudgeViewModel<Q>, onBack: () -> Unit) {
    // 会话失效：与校历/体测/成绩同一条缝（:app 注入 AppLoginState.handleAuthExpired）
    val authExpiry = LocalAuthExpiry.current
    LaunchedEffect(vm) { vm.authExpired.collect { authExpiry.onAuthExpired(AppRoute.Judge, hasContent = { vm.unfinished.isNotEmpty() || vm.finished.isNotEmpty() }, onBack) } }
    val strings = ScoreStrings.current
    val commonStrings = CommonStrings.current
    val lang = AppLocale.current
    // 0=未评, 1=已评
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var confirming by remember { mutableStateOf(false) }
    com.xjtu.toolbox.ui.components.ReportToPidai(title) {
        if (vm.isLoading) return@ReportToPidai null
        val s = ScoreStrings.current
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            filter(s.judgePidaiFilterTab, if (selectedTab == 0) s.judgeTabUnfinishedName else s.judgeTabFinishedName)
            note(s.judgePidaiSummary(vm.unfinished.size, vm.finished.size))
            val list = if (selectedTab == 0) vm.unfinished else vm.finished
            section(if (selectedTab == 0) s.judgePidaiUnfinishedSection else s.judgePidaiFinishedSection, list, max = 30) {
                val c = vm.card(it)
                "${c.course}｜${c.teacher}｜${c.tag}"
            }
        }
    }
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    PageScaffold(
        title = title,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        bottomContent = {
            io.github.dzhz.ui.page.DockedPageTabs(
                tabs = listOf(strings.judgeTabUnfinished(vm.unfinished.size), strings.judgeTabFinished(vm.finished.size)),
                selectedTabIndex = selectedTab,
                onTabSelected = { selectedTab = it },
            )
        },
    ) { page ->
        // 未评 / 已评
        Box(Modifier.fillMaxSize()) {
        // 课程卡分两三列铺开（AdaptiveCardGrid），标签和「一键好评」这种控件限宽居中
        Column(
            Modifier
                .fillMaxSize()
        ) {
            BackHandler(enabled = confirming) { confirming = false }
            RoundDialog(
                show = confirming,
                title = strings.judgeConfirmTitle,
                summary = strings.judgeConfirmSummary(vm.unfinished.size, vm.confirmText),
                onDismissRequest = { confirming = false }
            ) {
                DialogButtons(commonStrings.ok, { confirming = false; vm.autoJudgeAll() }, cancel = commonStrings.cancel, onCancel = { confirming = false })
            }

            DropRefresh(
                refreshing = vm.isRefreshing,
                onRefresh = { vm.load(silent = true) },
                scrollBehavior = scrollBehavior,
                // 下拉指示器从玻璃顶栏（含标签行）下面出来
                topPadding = page.top,
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    vm.isLoading -> FullPageState(Modifier.fillMaxSize().padding(top = page.top)) { SkeletonList(Modifier.fillMaxSize()) }
                    vm.errorText != null -> FullPageState(Modifier.fillMaxSize().padding(top = page.top)) { ErrorState(message = vm.errorText?.resolve(lang).orEmpty(), onRetry = { vm.load() }, modifier = Modifier.fillMaxSize()) }
                    else -> AppTabPager(
                        pageCount = 2,
                        selectedTabIndex = selectedTab,
                        onTabSelected = { selectedTab = it },
                        modifier = Modifier.fillMaxSize(),
                    ) { tab ->
                        val list = if (tab == 0) vm.unfinished else vm.finished
                        if (list.isEmpty()) {
                            FullPageState(Modifier.fillMaxSize().padding(top = page.top)) {
                                EmptyState(
                                    title = if (tab == 0) strings.judgeEmptyUnfinishedTitle else strings.judgeEmptyFinishedTitle,
                                    subtitle = if (tab == 0) strings.judgeEmptyUnfinishedSubtitle else strings.judgeEmptyFinishedSubtitle,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        } else {
                            io.github.dzhz.ui.adaptive.AdaptiveCardGrid(
                                modifier = Modifier.fillMaxSize(),
                                spacing = 10.dp,
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp + page.top, bottom = 12.dp)
                            ) {
                                // 一键好评是「未评」列表的第一项，跟着列表滚
                                // 一键好评是「未评」列表的第一项，跟着列表滚。
                                // 只读端（canSubmit=false）整块不出现 —— 不画一个点了会失败的按钮。
                                if (tab == 0 && vm.canSubmit) fullLineItem(key = "auto_judge") { AutoJudgeBlock(vm) { confirming = true } }
                                items(list, key = { vm.card(it).key }) { q ->
                                    val card = vm.card(q)
                                    QuestionnaireCard(
                                        card = card,
                                        finished = tab == 1,
                                        undoing = vm.undoingKey == card.key,
                                        onUndo = if (tab == 1 && vm.canUndo) { { vm.undo(q) } } else null,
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
}

/** 一键好评按钮 + 进度条 + 结果说明。 */
@Composable
private fun <Q> AutoJudgeBlock(vm: JudgeViewModel<Q>, onClick: () -> Unit) {
    val strings = ScoreStrings.current
    val lang = AppLocale.current
    val message = vm.autoJudgeMessageText?.resolve(lang).orEmpty()
    Column(Modifier.readableWidth().fillMaxWidth().padding(bottom = 2.dp)) {
        PillButton(
            strings.judgeAutoAllButton,
            onClick = { if (!vm.isAutoJudging) onClick() },
            modifier = Modifier.fillMaxWidth(),
            primary = true,
            phase = if (vm.isAutoJudging) ButtonPhase.Busy else ButtonPhase.Idle, busyText = strings.judgeAutoJudging,
            progress = if (vm.isAutoJudging && vm.total > 0) ({ vm.progress.toFloat() / vm.total }) else null,
            icon = Icons.Default.ThumbUp,
        )
        if (!vm.isAutoJudging && message.isEmpty()) return@Column
        Spacer(Modifier.height(8.dp))
        if (message.isNotEmpty()) {
            NoticeBar(message, Modifier.padding(top = 4.dp), onClose = if (vm.isAutoJudging) null else ({ vm.autoJudgeMessageText = null }))
        }
    }
}

@Composable
private fun QuestionnaireCard(card: JudgeCard, finished: Boolean, undoing: Boolean, onUndo: (() -> Unit)?) {
    val strings = ScoreStrings.current
    val lang = AppLocale.current
    SolidCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(Modifier.weight(1f)) {
                Text(card.course, style = DzhzTheme.type.body, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(card.teacher, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                card.deadline?.let { deadline ->
                    val days = com.xjtu.toolbox.util.todayOnCampus().daysUntil(deadline)
                    // 没评且一周内截止的标红提醒
                    val urgent = !finished && days in 0..6
                    val dateText = L10nFormat.monthDay(deadline, lang)
                    Text(
                        when {
                            days > 0 -> strings.judgeDeadlineDaysLeft(dateText, days)
                            days == 0 -> strings.judgeDeadlineToday(dateText)
                            else -> strings.judgeDeadlineOverdue(dateText)
                        },
                        style = DzhzTheme.type.note,
                        color = if (urgent) DzhzTheme.colors.danger else DzhzTheme.colors.muted,
                        fontWeight = if (urgent) FontWeight.Medium else FontWeight.Normal,
                    )
                }
                if (card.tag.isNotBlank()) Tag(card.tag, Modifier.padding(top = 4.dp))
            }
            if (finished && onUndo != null) {
                PillButton(strings.judgeUndoButton, onUndo, tonal = true, small = true, phase = if (undoing) ButtonPhase.Busy else ButtonPhase.Idle, busyText = strings.judgeUndoing)
            }
        }
    }
}
