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
import com.xjtu.toolbox.nav.AppRoute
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
    LaunchedEffect(vm) { vm.authExpired.collect { authExpiry.onAuthExpired(AppRoute.Judge, onBack) } }
    // 0=未评, 1=已评
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var confirming by remember { mutableStateOf(false) }
    com.xjtu.toolbox.ui.components.ReportToPidai(title) {
        if (vm.isLoading) return@ReportToPidai null
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            filter("栏", if (selectedTab == 0) "未评" else "已评")
            note("未评 ${vm.unfinished.size} 门，已评 ${vm.finished.size} 门")
            val list = if (selectedTab == 0) vm.unfinished else vm.finished
            section(if (selectedTab == 0) "未评课程" else "已评课程", list, max = 30) {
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
                tabs = listOf("未评 (${vm.unfinished.size})", "已评 (${vm.finished.size})"),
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
                title = "确认一键好评",
                summary = "将为 ${vm.unfinished.size} 门课程全部提交好评${vm.confirmText}",
                onDismissRequest = { confirming = false }
            ) {
                DialogButtons("确定", { confirming = false; vm.autoJudgeAll() }, cancel = "取消", onCancel = { confirming = false })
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
                    vm.errorMessage != null -> FullPageState(Modifier.fillMaxSize().padding(top = page.top)) { ErrorState(message = vm.errorMessage.orEmpty(), onRetry = { vm.load() }, modifier = Modifier.fillMaxSize()) }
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
                                    title = if (tab == 0) "暂无待评课程" else "暂无已评课程",
                                    subtitle = if (tab == 0) "本学期所有课程均已完成评教" else "尚未完成任何课程评教",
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
    Column(Modifier.readableWidth().fillMaxWidth().padding(bottom = 2.dp)) {
        PillButton(
            "一键全部好评",
            onClick = { if (!vm.isAutoJudging) onClick() },
            modifier = Modifier.fillMaxWidth(),
            primary = true,
            phase = if (vm.isAutoJudging) ButtonPhase.Busy else ButtonPhase.Idle, busyText = "评教中",
            progress = if (vm.isAutoJudging && vm.total > 0) ({ vm.progress.toFloat() / vm.total }) else null,
            icon = Icons.Default.ThumbUp,
        )
        if (!vm.isAutoJudging && vm.autoJudgeMessage.isEmpty()) return@Column
        Spacer(Modifier.height(8.dp))
        if (vm.autoJudgeMessage.isNotEmpty()) {
            NoticeBar(vm.autoJudgeMessage, Modifier.padding(top = 4.dp), onClose = if (vm.isAutoJudging) null else ({ vm.autoJudgeMessage = "" }))
        }
    }
}

@Composable
private fun QuestionnaireCard(card: JudgeCard, finished: Boolean, undoing: Boolean, onUndo: (() -> Unit)?) {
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
                    Text(
                        "${deadline.month.ordinal + 1}月${deadline.day}日截止 · " +
                            when {
                                days > 0 -> "还剩 $days 天"
                                days == 0 -> "今天截止"
                                else -> "已截止"
                            },
                        style = DzhzTheme.type.note,
                        color = if (urgent) DzhzTheme.colors.danger else DzhzTheme.colors.muted,
                        fontWeight = if (urgent) FontWeight.Medium else FontWeight.Normal,
                    )
                }
                if (card.tag.isNotBlank()) Tag(card.tag, Modifier.padding(top = 4.dp))
            }
            if (finished && onUndo != null) {
                PillButton("撤回评教", onUndo, tonal = true, small = true, phase = if (undoing) ButtonPhase.Busy else ButtonPhase.Idle, busyText = "撤回中…")
            }
        }
    }
}
