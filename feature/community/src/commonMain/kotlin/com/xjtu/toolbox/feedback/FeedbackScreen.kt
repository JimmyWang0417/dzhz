package com.xjtu.toolbox.feedback

import io.github.xjtudzhz.pinyin.matchesSearch
import com.xjtu.toolbox.ui.glass.PageScaffold
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.community.LocalCommunityDiagnostics
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.AppFilterChip
import com.xjtu.toolbox.ui.components.AppPullToRefresh
import com.xjtu.toolbox.ui.components.DismissibleTipBanner
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.components.ErrorState
import com.xjtu.toolbox.ui.components.SkeletonList
import com.xjtu.toolbox.ui.glass.*
import com.xjtu.toolbox.ui.markdown.GithubMarkdown
import com.xjtu.toolbox.ui.theme.SemanticColors
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

private const val FEEDBACK_GITHUB_ISSUE_URL = "https://github.com/xjtu-dzhz/dzhz/issues/new"
private const val FEEDBACK_DISCUSSIONS_URL = "https://github.com/xjtu-dzhz/dzhz/discussions"

/** Optional, scoped to the feedback form. Community posts do not inherit this supplier. */
val LocalFeedbackDeviceDiagnostics =
    androidx.compose.runtime.staticCompositionLocalOf<FeedbackDeviceDiagnostics?> { null }

private val CATEGORIES = FeedbackStore.CATEGORIES

private enum class FeedbackTab(val label: String) { ASK("提反馈"), POLLS("投票"), QA("大家在问"), MINE("我的反馈") }

/** 每一类的图标、引导语和一键插入的写法。 */
private class CategoryGuide(val icon: ImageVector, val prompt: String, val scaffolds: List<String>)

private val GUIDES = mapOf(
    "有bug" to CategoryGuide(Icons.Outlined.BugReport, "在哪个页面、做了什么、看到了什么？", listOf("复现步骤：", "期望：", "实际：")),
    "待改进" to CategoryGuide(Icons.Outlined.Tune, "哪里用着别扭？你希望它怎样？", listOf("现在：", "希望：")),
    "新点子" to CategoryGuide(Icons.Outlined.Lightbulb, "什么场景下想要它？现在怎么凑合的？", listOf("场景：", "现在怎么做：", "希望怎样：")),
    "其他" to CategoryGuide(Icons.AutoMirrored.Outlined.HelpOutline, "想说什么都可以", emptyList()),
)

/** 卡片统一的圆角、内边距、间距。 */
private val CARD_RADIUS = 16.dp
private val CARD_PADDING = 16.dp
private val ITEM_GAP = 12.dp

/**
 * 反馈中心：提反馈、投票、大家在问、我的反馈分页签。页内提交走反馈后端（见 [FeedbackSource]），
 * 开发者回复也显示在这里。后端没配时（[FeedbackSource.isConfigured]）不分页签，只剩外链。
 */
@Composable
fun FeedbackScreen(
    source: FeedbackSource,
    onOpenUrl: (String) -> Unit,
    onBack: () -> Unit,
    /** 应用内社区；null 时退回讨论区网页。 */
    onOpenCommunity: (() -> Unit)? = null,
    /** 投票区的数据；null（桌面 / Web）就没有「投票」页签。 */
    polls: FeedbackPolls? = null,
    store: FeedbackStore = FeedbackStore,
) {
    val scope = rememberCoroutineScope()
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()

    var tickets by remember { mutableStateOf(store.tickets()) }
    var replies by remember { mutableStateOf(store.cachedReplies()) }
    var publicQa by remember { mutableStateOf(store.cachedPublicQa()) }
    var unread by remember { mutableStateOf(store.unread(replies)) }
    var qaLoading by remember { mutableStateOf(false) }
    var qaFailed by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    /** 下拉一次加一，投票区据此重新拉公告。 */
    var pollTick by remember { mutableStateOf(0) }

    val tabs = remember(polls) { FeedbackTab.entries.filter { it != FeedbackTab.POLLS || polls != null } }
    var tabName by rememberSaveable { mutableStateOf(FeedbackTab.ASK.name) }
    val tab = FeedbackTab.valueOf(tabName)
    // 「大家在问」里要展开、搜索的那一条（从提反馈页的胶囊、查重结果跳过来）
    var qaQuery by rememberSaveable { mutableStateOf("") }
    // 从「提反馈」页点「大家常问」跳过来的：返回手势回提反馈页，不直接退出整页（#957）
    var qaFromAsk by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = qaFromAsk && tabName == FeedbackTab.QA.name) {
        qaFromAsk = false
        qaQuery = ""
        tabName = FeedbackTab.ASK.name
    }

    // 这一次停留里哪些是新回复：一直高亮、展开
    var freshThisVisit by remember { mutableStateOf(emptySet<String>()) }
    // 提交归页面管，不归表单：表单一切页签就离开组合，发到一半的请求不能跟着取消
    val submission = rememberSaveable(store, saver = AskSubmission.saver(store)) { AskSubmission(store) }

    /** 每次进页面、每次下拉都拉一次回复和问答：回复按工单号查，问答整份拉。 */
    suspend fun reload() {
        if (!source.isConfigured) return
        coroutineScope {
            if (tickets.isNotEmpty()) launch {
                runCatching { source.replies(tickets.map { it.id }) }.getOrNull()?.let { got ->
                    // 以后端为准整份替换：删掉的回复这里也要消失
                    store.cacheReplies(got)
                    replies = got
                    // 按回复回来这一刻在哪个页签算：发请求时在「我的反馈」、回来时已经切走的，新回复没人看到，留着未读
                    if (tabName == FeedbackTab.MINE.name) {
                        freshThisVisit = freshThisVisit + store.unread(got)
                        store.markRead(got)
                        unread = emptySet()
                    } else {
                        unread = store.unread(got)
                    }
                }
            }
            launch {
                qaLoading = true
                val got = runCatching { source.publicQa() }.getOrNull()
                qaLoading = false
                qaFailed = got == null
                got?.let {
                    store.cachePublicQa(it)
                    publicQa = store.cachedPublicQa()
                }
            }
        }
    }
    LaunchedEffect(Unit) { reload() }

    // 进「我的反馈」即已读
    LaunchedEffect(tab) {
        if (tab == FeedbackTab.MINE) {
            freshThisVisit = unread
            store.markRead(replies)
            unread = emptySet()
        }
    }

    PageScaffold(
        title = "反馈中心",
        // 顶栏返回键与返回手势一致：从提反馈页跳到「大家常问」的，先回提反馈页
        onBack = {
            if (qaFromAsk && tabName == FeedbackTab.QA.name) {
                qaFromAsk = false
                qaQuery = ""
                tabName = FeedbackTab.ASK.name
            } else {
                onBack()
            }
        },
        scrollBehavior = scrollBehavior,
        // 分段条挂在顶栏下沿，跟顶栏一起折叠、一起取样，不被顶栏的雾盖住（同日程页）
        bottomContent = {
            com.xjtu.toolbox.ui.components.DockedPageTabs(
                tabs = tabs.map { if (it == FeedbackTab.MINE && unread.isNotEmpty()) "${it.label} ${unread.size}" else it.label },
                selectedTabIndex = tabs.indexOf(tab).coerceAtLeast(0),
                onTabSelected = { qaFromAsk = false; tabName = tabs[it].name },
                visible = source.isConfigured,
            )
        },
    ) { page ->
        AppPullToRefresh(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                pollTick++
                scope.launch {
                    reload()
                    refreshing = false
                }
            },
            scrollBehavior = scrollBehavior,
            topPadding = page.top,
            modifier = Modifier.fillMaxSize(),
        ) {
            // 桌面、Web 的宽窗口里限宽居中
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(top = page.top)) {
                    if (!source.isConfigured) {
                        UnconfiguredPage(onOpenCommunity = { onOpenCommunity?.invoke() ?: onOpenUrl(FEEDBACK_DISCUSSIONS_URL) }, onOpenUrl = onOpenUrl)
                        return@Column
                    }
                    AnimatedContent(
                        targetState = tab,
                        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
                        label = "feedbackTab",
                        modifier = Modifier.fillMaxSize(),
                    ) { shown ->
                        val listState = rememberReportedLazyListState(scrollBehavior)
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().overScrollVertical().imePadding(),
                            contentPadding = tabContentPadding(PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)),
                            verticalArrangement = Arrangement.spacedBy(ITEM_GAP),
                        ) {
                            when (shown) {
                                FeedbackTab.ASK -> askTab(
                                    source = source,
                                    publicQa = publicQa,
                                    onSubmitted = { tickets = store.tickets() },
                                    submission = submission,
                                    submitScope = scope,
                                    onOpenQa = { q -> qaQuery = q; qaFromAsk = true; tabName = FeedbackTab.QA.name },
                                    onOpenMine = { tabName = FeedbackTab.MINE.name },
                                    onOpenCommunity = { onOpenCommunity?.invoke() ?: onOpenUrl(FEEDBACK_DISCUSSIONS_URL) },
                                    onOpenUrl = onOpenUrl,
                                )
                                FeedbackTab.POLLS -> polls?.let { item(key = "polls") { PollSection(it, pollTick) } }
                                FeedbackTab.QA -> qaTab(
                                    items = publicQa,
                                    loading = qaLoading,
                                    failed = qaFailed,
                                    query = qaQuery,
                                    onQuery = { qaQuery = it },
                                    onRetry = { scope.launch { reload() } },
                                )
                                FeedbackTab.MINE -> mineTab(
                                    tickets = tickets,
                                    replies = replies,
                                    fresh = freshThisVisit,
                                    onWrite = { tabName = FeedbackTab.ASK.name },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────────────────────────── 提反馈

/** 一次提交的状态，由页面持有：发送中、发出去的工单号、发送失败的提示。 */
private class AskSubmission(val store: FeedbackStore) {
    /** 正在写的正文。放在页面级：切走再切回时表单重建，读到的仍是这一份，发出后清掉的也是这一份。 */
    var content by mutableStateOf(store.draft)
    var submitting by mutableStateOf(false)
    var sentTicket by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)

    companion object {
        fun saver(store: FeedbackStore) = androidx.compose.runtime.saveable.Saver<AskSubmission, String>(
            save = { it.sentTicket },
            restore = { AskSubmission(store).apply { sentTicket = it } },
        )
    }
}

private fun LazyListScope.askTab(
    source: FeedbackSource,
    publicQa: List<FeedbackPublicQa>,
    onSubmitted: () -> Unit,
    submission: AskSubmission,
    submitScope: CoroutineScope,
    onOpenQa: (String) -> Unit,
    onOpenMine: () -> Unit,
    onOpenCommunity: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    item(key = "scope") { ScopeNotice(submission.store) }
    item(key = "before") { BeforeAskCard() }
    item(key = "form") { AskForm(source, publicQa, onSubmitted, submission, submitScope, onOpenQa, onOpenMine) }
    item(key = "elsewhere") {
        Row(horizontalArrangement = Arrangement.spacedBy(ITEM_GAP)) {
            EntryCard(Icons.Outlined.Forum, "去社区聊", "和同学一起讨论", Modifier.weight(1f), onOpenCommunity)
            EntryCard(Icons.Outlined.Code, "GitHub Issue", "xjtu-dzhz/dzhz", Modifier.weight(1f)) { onOpenUrl(FEEDBACK_GITHUB_ISSUE_URL) }
        }
    }
}

/** 范围声明：关掉后记住，不再出现。 */
@Composable
private fun ScopeNotice(store: FeedbackStore) {
    var closed by remember { mutableStateOf(store.scopeNoticeClosed) }
    DismissibleTipBanner(
        visible = !closed,
        title = "盒子做什么",
        text = "盒子不替代移动交大，只把这几类做得更好用：\n" +
            "· 入口难找的\n· 信息分散的\n· 缺少汇总和图表的\n· 手机上不好用的\n" +
            "缴费、选课这类学校一步就能办好的，就不用反馈啦。",
        onDismiss = {
            closed = true
            store.scopeNoticeClosed = true
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AskForm(
    source: FeedbackSource,
    publicQa: List<FeedbackPublicQa>,
    onSubmitted: () -> Unit,
    submission: AskSubmission,
    /** 页面的协程：提交在它上面跑，表单离开组合也不取消。 */
    submitScope: CoroutineScope,
    onOpenQa: (String) -> Unit,
    onOpenMine: () -> Unit,
) {
    val store = submission.store
    val diagnostics = LocalCommunityDiagnostics.current
    val deviceDiagnostics = LocalFeedbackDeviceDiagnostics.current
    var category by rememberSaveable { mutableStateOf(CATEGORIES.first()) }
    // 报 bug 时默认附诊断信息，换了类别按新类别重置
    var attachDiagnostics by remember(category) { mutableStateOf(category == CATEGORIES.first()) }
    val submitting = submission.submitting
    // 填写时的提示（太短）；发送失败记在 [submission] 上，切走再回来还看得到
    var hint by remember { mutableStateOf<String?>(null) }
    val error = hint ?: submission.error
    var privacyNotice by remember { mutableStateOf<String?>(null) }
    var previewDiagnostics by remember { mutableStateOf<String?>(null) }
    /** 打码前的原文；用户点「恢复原文」后记为 [unguarded]，这段原样内容不再检查。 */
    var beforeScrub by remember { mutableStateOf("") }
    var unguarded by remember { mutableStateOf<String?>(null) }

    fun edit(text: String) {
        submission.content = text
        hint = null
        submission.error = null
        store.draft = text
    }

    fun submit() {
        val raw = submission.content.trim()
        val scrubbed = if (raw == unguarded) PrivacyGuard.Result(raw, emptyList()) else PrivacyGuard.scrub(raw, source.privateTerms())
        if (scrubbed.found.isNotEmpty()) {
            beforeScrub = raw
            edit(scrubbed.text)
            privacyNotice = PrivacyGuard.notice(scrubbed.found)
            return
        }
        val text = scrubbed.text
        if (text.length < 5) {
            hint = "再多写一点吧，太短了没法定位问题"
            return
        }
        submission.submitting = true
        hint = null
        submission.error = null
        // 诊断信息只进提交内容，不进本地「我的反馈」
        val payload = deviceDiagnostics?.prepare(text, attachDiagnostics)
            ?: FeedbackFormPayload(text, diagnostics?.takeIf { attachDiagnostics }?.let { runCatching(it).getOrNull() })
        val sentCategory = category
        submitScope.launch {
            val ticket = store.newTicket()
            val result = runCatching {
                source.submitForm(ticket, sentCategory, payload, store.anonId())
            }
            submission.submitting = false
            result.onSuccess {
                // 后端收下了就一定记进「我的反馈」，不管这时表单还在不在：否则这条工单查不到回复，重试又是一个新工单号
                store.addTicket(FeedbackStore.Ticket(ticket, sentCategory, text, Clock.System.now().toEpochMilliseconds()))
                onSubmitted()
                // 只清发出去的那份草稿：发送期间又写了新内容的留着
                if (store.draft.trim() == text) {
                    store.draft = ""
                    submission.content = ""
                }
                submission.sentTicket = ticket
            }.onFailure {
                submission.error = "发送失败，检查下网络再试；也可以去 GitHub 提 Issue"
            }
        }
    }

    AnimatedContent(submission.sentTicket, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(140)) }, label = "askOrSent") { sent ->
        if (sent != null) {
            SentCard(sent, onOpenMine = onOpenMine, onAnother = { submission.sentTicket = null })
            return@AnimatedContent
        }
        Column(verticalArrangement = Arrangement.spacedBy(ITEM_GAP)) {
            // 类别：一行四块
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CATEGORIES.forEach { c ->
                    CategoryTile(c, GUIDES.getValue(c).icon, selected = c == category, Modifier.weight(1f)) { category = c }
                }
            }
            FeedbackCard {
                val guide = GUIDES.getValue(category)
                TextField(
                    value = submission.content,
                    onValueChange = ::edit,
                    label = guide.prompt,
                    singleLine = false,
                    // 用最少行数撑出高度、不用 heightIn（#956）：高度撑出来时文字在框里竖直居中，像是写在中间；
                    // 行数撑出来的框文字从顶上开始写，写多了框跟着长
                    minLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // 这一类的写法：点一下在末尾插一行
                    FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        guide.scaffolds.forEach { s ->
                            ScaffoldChip(s) { edit(submission.content.trimEnd().let { if (it.isEmpty()) s else "$it\n$s" }) }
                        }
                    }
                    Text("${submission.content.length} 字", style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
                if (diagnostics != null || deviceDiagnostics != null) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { attachDiagnostics = !attachDiagnostics }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("附上诊断信息", style = MiuixTheme.textStyles.body2)
                            Text(if (deviceDiagnostics != null) "应用版本、机型和系统版本" else "版本、机型和最近一次崩溃日志，不含账号", style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        }
                        Text(
                            "预览",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = deviceDiagnostics == null || attachDiagnostics) {
                                    previewDiagnostics = if (deviceDiagnostics != null) {
                                        deviceDiagnostics.preview(attachDiagnostics)
                                    } else diagnostics?.let { runCatching(it).getOrNull() }
                                    if (previewDiagnostics == null) previewDiagnostics = "（这次没取到诊断信息）"
                                }
                                .padding(horizontal = 10.dp, vertical = 12.dp),
                        )
                        Switch(checked = attachDiagnostics, onCheckedChange = { attachDiagnostics = it })
                    }
                }
            }
            // 边写边查重：已经有回答的，提交前就看到
            val similar = remember(submission.content, publicQa) { similarQa(submission.content, publicQa) }
            AnimatedVisibility(similar.isNotEmpty(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                SimilarCard(similar, onOpen = onOpenQa)
            }
            // 还没开始写：给几条常问的
            AnimatedVisibility(submission.content.isBlank() && publicQa.isNotEmpty(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("大家常问", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(start = 4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        publicQa.take(3).forEach { qa -> AppFilterChip(selected = false, onClick = { onOpenQa(qa.question) }, label = qa.question.let { if (it.length > 18) it.take(17) + "…" else it }) }
                    }
                }
            }
            error?.let { Text(it, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 4.dp)) }
            TextButton(
                text = if (submitting) "发送中…" else "发送",
                onClick = { if (!submitting) submit() },
                enabled = !submitting && submission.content.isNotBlank(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            )
        }
    }

    privacyNotice?.let { notice ->
        BackHandler { privacyNotice = null }
        OverlayDialog(show = true, title = "已打码", summary = notice, onDismissRequest = { privacyNotice = null }) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(
                    text = "恢复原文",
                    onClick = {
                        edit(beforeScrub)
                        unguarded = beforeScrub
                        privacyNotice = null
                    },
                    modifier = Modifier.weight(1f),
                )
                TextButton(text = "好的", onClick = { privacyNotice = null }, colors = ButtonDefaults.textButtonColorsPrimary(), modifier = Modifier.weight(1f))
            }
        }
    }
    previewDiagnostics?.let { text ->
        BackHandler { previewDiagnostics = null }
        OverlayDialog(show = true, title = "会附上的诊断信息", onDismissRequest = { previewDiagnostics = null }) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(text, style = MiuixTheme.textStyles.footnote1, fontFamily = FontFamily.Monospace, maxLines = 18, overflow = TextOverflow.Ellipsis)
                TextButton(text = "知道了", onClick = { previewDiagnostics = null }, colors = ButtonDefaults.textButtonColorsPrimary(), modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun CategoryTile(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val primary = MiuixTheme.colorScheme.primary
    val fg = if (selected) primary else MiuixTheme.colorScheme.onSurfaceVariantSummary
    Column(
        modifier
            .clip(RoundedCornerShape(CARD_RADIUS))
            .background(if (selected) primary.copy(alpha = 0.12f) else AppCardColor)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(22.dp))
        Text(label, style = MiuixTheme.textStyles.footnote1, color = fg, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun ScaffoldChip(text: String, onClick: () -> Unit) {
    Text(
        "+ " + text.removeSuffix("："),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.primary,
        modifier = Modifier.clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** 写的内容和已有问答撞上了：列出最像的几条，点开就是那条的回答。 */
@Composable
private fun SimilarCard(items: List<FeedbackPublicQa>, onOpen: (String) -> Unit) {
    FeedbackCard {
        Text("这些可能已经回答了你的问题", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold)
        items.forEach { qa ->
            var open by remember(qa.question) { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { open = !open }.padding(vertical = 6.dp).animateContentSize()) {
                Text(qa.question, style = MiuixTheme.textStyles.body2, maxLines = if (open) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
                if (open) {
                    Spacer(Modifier.height(6.dp))
                    ReplyBlock(qa.answer, qa.by, collapsedLines = null)
                    Text(
                        "在「大家在问」里看",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp).clickable { onOpen(qa.question) },
                    )
                }
            }
        }
    }
}

/** 发送成功：打勾、工单号、去看、复制、再写一条。 */
@Composable
private fun SentCard(ticket: String, onOpenMine: () -> Unit, onAnother: () -> Unit) {
    @Suppress("DEPRECATION")
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val ok = SemanticColors.current.success
    FeedbackCard(horizontal = Alignment.CenterHorizontally) {
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        AnimatedVisibility(shown, enter = scaleIn(initialScale = 0.4f) + fadeIn()) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(ok.container), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = ok.foreground, modifier = Modifier.size(32.dp))
            }
        }
        Text("收到了", style = MiuixTheme.textStyles.title4, fontWeight = FontWeight.Bold)
        Text(
            buildAnnotatedString {
                append("工单号 ")
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)) { append(ticket) }
            },
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text("开发者回复后会出现在「我的反馈」里，可能要几天。", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(
                text = "复制工单号",
                onClick = {
                    clipboard.setText(AnnotatedString(ticket))
                    showBriefMessage("已复制")
                },
                modifier = Modifier.weight(1f),
            )
            TextButton(text = "查看我的反馈", onClick = onOpenMine, colors = ButtonDefaults.textButtonColorsPrimary(), modifier = Modifier.weight(1f))
        }
        Text(
            "再写一条",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.primary,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAnother).padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun EntryCard(icon: ImageVector, title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.clip(RoundedCornerShape(CARD_RADIUS)).background(AppCardColor).clickable(onClick = onClick).padding(CARD_PADDING),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MiuixTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Column {
            Text(title, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ───────────────────────────────────────────── 大家在问

/** 每类先露几条，段尾点开看全部。 */
private const val QA_PER_GROUP = 5

private fun LazyListScope.qaTab(
    items: List<FeedbackPublicQa>,
    loading: Boolean,
    failed: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    onRetry: () -> Unit,
) {
    if (items.isEmpty()) {
        item(key = "state") {
            when {
                loading -> SkeletonList(rows = 4, rowHeight = 88.dp)
                failed -> ErrorState(message = "没拉到问答，检查下网络", onRetry = onRetry, modifier = Modifier.fillMaxWidth().height(280.dp))
                else -> EmptyState(title = "还没有公开的问答", subtitle = "精选的反馈和回复会出现在这里", modifier = Modifier.fillMaxWidth().height(280.dp))
            }
        }
        return
    }
    item(key = "filters") { QaFilters(items, query, onQuery) }
    item(key = "list") { QaGroups(items, query) }
}

/** 「提交前请先看这里」：默认收起只露一行。 */
@Composable
private fun BeforeAskCard() {
    var open by rememberSaveable { mutableStateOf(false) }
    val arrow by animateFloatAsState(if (open) 180f else 0f, tween(200), label = "beforeArrow")
    FeedbackCard(modifier = Modifier.clickable { open = !open }.animateContentSize(tween(220))) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("提交前请先看这里", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Icon(Icons.Outlined.ExpandMore, contentDescription = if (open) "收起" else "展开", tint = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.rotate(arrow))
        }
        if (open) {
            listOf(
                "提交前先搜「大家在问」，已有回答的问题不再单开工单；",
                "一条反馈只说一件事，问题请附复现步骤（诊断信息默认附带）；",
                "开发者是本校学生志愿者，用课余时间维护。把信息写全、语气友好，比催促更能让问题被修好；",
                "反馈没有客服承诺：回复会出现在「我的反馈」，可能隔几天；",
                "精选反馈会公开，请勿填写个人信息（发送时也会自动打码）。",
            ).forEach { Text("· $it", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary) }
        }
    }
}

/** 搜索 + 分类：两者叠加。分类选中状态只在这一页里记。 */
private val qaCategory = mutableStateOf<String?>(null)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QaFilters(items: List<FeedbackPublicQa>, query: String, onQuery: (String) -> Unit) {
    var picked by qaCategory
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 页面级搜索用 AppSearchBar：自带胶囊底色，直接放在页面背景上也看得清（普通输入框是给卡片里的表单用的）
        com.xjtu.toolbox.ui.components.AppSearchBar(
            query = query,
            onQueryChange = onQuery,
            label = "搜问题和回答",
            modifier = Modifier.fillMaxWidth(),
        )
        val counts = remember(items) { items.groupingBy { FeedbackStore.normalizeCategory(it.category) }.eachCount() }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppFilterChip(selected = picked == null, onClick = { picked = null }, label = "全部 ${items.size}")
            CATEGORIES.forEach { c ->
                val n = counts[c] ?: 0
                if (n > 0) AppFilterChip(selected = picked == c, onClick = { picked = if (picked == c) null else c }, label = "$c $n")
            }
        }
    }
}

@Composable
private fun QaGroups(items: List<FeedbackPublicQa>, query: String) {
    val picked = qaCategory.value
    val terms = remember(query) { query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() } }
    val shown = remember(items, terms, picked) {
        items.filter { qa ->
            (picked == null || FeedbackStore.normalizeCategory(qa.category) == picked) &&
                terms.all { t -> qa.question.matchesSearch(t) || qa.answer.contains(t, ignoreCase = true) }
        }
    }
    if (shown.isEmpty()) {
        EmptyState(title = "没有对得上的", subtitle = "换个说法，或者直接去提一条", icon = Icons.Outlined.Search, modifier = Modifier.fillMaxWidth().height(240.dp))
        return
    }
    // 搜索时按命中直接列；不搜时按分类分段，每段先露几条
    Column(verticalArrangement = Arrangement.spacedBy(ITEM_GAP)) {
        if (terms.isNotEmpty() || picked != null) {
            shown.forEach { QaCard(it, terms, startOpen = shown.size == 1) }
        } else {
            CATEGORIES.forEach { c ->
                val group = shown.filter { FeedbackStore.normalizeCategory(it.category) == c }
                if (group.isEmpty()) return@forEach
                var all by rememberSaveable(c) { mutableStateOf(false) }
                Text("$c · ${group.size}", style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
                (if (all) group else group.take(QA_PER_GROUP)).forEach { QaCard(it, terms) }
                if (group.size > QA_PER_GROUP && !all) {
                    Text(
                        "这一类还有 ${group.size - QA_PER_GROUP} 条",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { all = true }.padding(vertical = 12.dp, horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun QaCard(qa: FeedbackPublicQa, terms: List<String>, startOpen: Boolean = false) {
    var open by rememberSaveable(qa.question) { mutableStateOf(startOpen) }
    FeedbackCard(modifier = Modifier.clickable { open = !open }.animateContentSize(tween(200))) {
        Text(highlight(qa.question, terms), style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold, maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
        ReplyBlock(qa.answer, qa.by, collapsedLines = if (open) null else 3)
    }
}

/** 搜索词标主色。 */
@Composable
private fun highlight(text: String, terms: List<String>): AnnotatedString {
    val color = MiuixTheme.colorScheme.primary
    return remember(text, terms, color) {
        buildAnnotatedString {
            append(text)
            terms.forEach { t ->
                var from = 0
                while (true) {
                    val at = text.indexOf(t, from, ignoreCase = true)
                    if (at < 0) break
                    addStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold), at, at + t.length)
                    from = at + t.length
                }
            }
        }
    }
}

// ───────────────────────────────────────────── 我的反馈

private fun LazyListScope.mineTab(
    tickets: List<FeedbackStore.Ticket>,
    replies: Map<String, FeedbackReply>,
    fresh: Set<String>,
    onWrite: () -> Unit,
) {
    if (tickets.isEmpty()) {
        item(key = "empty") {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                EmptyState(title = "还没有提过反馈", subtitle = "提了之后回复会出现在这里", modifier = Modifier.fillMaxWidth().height(260.dp))
                TextButton(text = "去提一条", onClick = onWrite, colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
        return
    }
    item(key = "overview") { MineOverview(tickets.size, tickets.count { it.id in replies }, fresh.size) }
    // 新回复置顶，然后处理中，最后已回复（按月份分段）
    val (withNew, rest) = tickets.partition { it.id in fresh }
    val (answered, pending) = rest.partition { it.id in replies }
    if (withNew.isNotEmpty()) {
        item(key = "h_new") { SectionLabel("新回复") }
        items(withNew, key = { it.id }) { TicketCard(it, replies[it.id], isNew = true) }
    }
    if (pending.isNotEmpty()) {
        item(key = "h_pending") { SectionLabel("处理中") }
        items(pending, key = { it.id }) { TicketCard(it, null, isNew = false) }
    }
    answered.groupBy { monthOf(it.createdAt) }.forEach { (month, group) ->
        item(key = "h_$month") { SectionLabel("已回复 · $month") }
        items(group, key = { it.id }) { TicketCard(it, replies[it.id], isNew = false) }
    }
}

@Composable
private fun MineOverview(total: Int, answered: Int, fresh: Int) {
    FeedbackCard {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            listOf("全部" to total, "已回复" to answered, "新回复" to fresh).forEachIndexed { i, (label, n) ->
                if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(MiuixTheme.colorScheme.outline.copy(alpha = 0.2f)))
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$n", style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.Bold, color = if (label == "新回复" && n > 0) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface)
                    Text(label, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
}

/** 一条工单：工单号（可复制）、状态、时间线；有新回复的高亮、默认展开。 */
@Composable
private fun TicketCard(ticket: FeedbackStore.Ticket, reply: FeedbackReply?, isNew: Boolean) {
    @Suppress("DEPRECATION")
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var open by rememberSaveable(ticket.id) { mutableStateOf(isNew) }
    val semantic = SemanticColors.current
    val status = when {
        isNew -> Triple("新回复", MiuixTheme.colorScheme.primary, MiuixTheme.colorScheme.primary.copy(alpha = 0.12f))
        reply != null -> Triple("已回复", semantic.success.foreground, semantic.success.container)
        else -> Triple("处理中", semantic.warning.foreground, semantic.warning.container)
    }
    val accent = MiuixTheme.colorScheme.primary
    FeedbackCard(
        modifier = Modifier
            .then(if (isNew) Modifier.drawWithContent {
                drawContent()
                drawRect(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.08f), Color.Transparent)))
            } else Modifier)
            .clickable { open = !open }
            .animateContentSize(tween(200)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                ticket.id,
                style = MiuixTheme.textStyles.footnote1,
                fontFamily = FontFamily.Monospace,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Icon(
                Icons.Outlined.ContentCopy,
                contentDescription = "复制工单号",
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 2.dp).size(32.dp).clip(CircleShape)
                    .clickable { clipboard.setText(AnnotatedString(ticket.id)); showBriefMessage("已复制") }
                    .padding(8.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                status.first,
                style = MiuixTheme.textStyles.footnote2,
                fontWeight = FontWeight.Medium,
                color = status.second,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(status.third).padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        Text(ticket.content, style = MiuixTheme.textStyles.body2, maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
        // 时间线：提交 → 回复
        Text(
            listOfNotNull(
                FeedbackStore.normalizeCategory(ticket.category),
                ticket.createdAt.takeIf { it > 0L }?.let { "提交于 " + dateTimeCn(it) },
                reply?.time?.takeIf { it.isNotBlank() }?.let { "回复于 $it" },
            ).joinToString(" · "),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        if (reply != null) {
            if (open) ReplyBlock(reply.text, reply.by, collapsedLines = null)
            else Text("点开看回复", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.primary)
        }
    }
}

// ───────────────────────────────────────────── 共用

/** 开发者回复：左边一道主色竖线；[collapsedLines] 不为空时只露这么几行，末尾渐隐。 */
@Composable
private fun ReplyBlock(text: String, by: String, collapsedLines: Int?) {
    val primary = MiuixTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(primary.copy(alpha = 0.6f)))
        Column(Modifier.padding(start = 10.dp)) {
            Text(if (by.isBlank()) "开发者回复" else "开发者 @$by 回复", style = MiuixTheme.textStyles.footnote1, color = primary, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            if (collapsedLines == null) {
                GithubMarkdown(text, textStyle = MiuixTheme.textStyles.body2)
            } else {
                val card = AppCardColor
                Text(
                    text.lineSequence().joinToString(" ").trim(),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = collapsedLines,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier.drawWithContent {
                        drawContent()
                        // 末行渐隐，不用省略号截断
                        val fade = size.height / collapsedLines
                        drawRect(Brush.verticalGradient(listOf(Color.Transparent, card), startY = size.height - fade, endY = size.height))
                    },
                )
            }
        }
    }
}

@Composable
private fun FeedbackCard(
    modifier: Modifier = Modifier,
    horizontal: Alignment.Horizontal = Alignment.Start,
    content: @Composable () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth(), cornerRadius = CARD_RADIUS, colors = CardDefaults.defaultColors(color = AppCardColor)) {
        Column(
            modifier.fillMaxWidth().padding(CARD_PADDING),
            horizontalAlignment = horizontal,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { content() }
    }
}

/** 后端没配：没有应用内反馈，只剩外链。 */
@Composable
private fun UnconfiguredPage(onOpenCommunity: () -> Unit, onOpenUrl: (String) -> Unit) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(ITEM_GAP)) {
        FeedbackCard {
            Text("这个安装包没有应用内反馈", style = MiuixTheme.textStyles.subtitle, fontWeight = FontWeight.SemiBold)
            Text("此版本不能直接发送，请去社区或 GitHub 提。", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(ITEM_GAP)) {
            EntryCard(Icons.Outlined.Forum, "去社区聊", "和同学一起讨论", Modifier.weight(1f), onOpenCommunity)
            EntryCard(Icons.Outlined.Code, "GitHub Issue", "xjtu-dzhz/dzhz", Modifier.weight(1f)) { onOpenUrl(FEEDBACK_GITHUB_ISSUE_URL) }
        }
    }
}

/**
 * 正在写的内容和已有问答撞上的几条：把内容切成 2~4 字的片段，看问题里命中多少，命中够多才算。
 * 纯本地，不调接口；写得太短不查。
 */
internal fun similarQa(content: String, qa: List<FeedbackPublicQa>, max: Int = 3): List<FeedbackPublicQa> {
    val text = content.replace(Regex("[\\s\\p{Punct}，。！？、；：（）「」]+"), "")
    if (text.length < 4 || qa.isEmpty()) return emptyList()
    val grams = buildSet { for (n in 2..3) for (i in 0..text.length - n) add(text.substring(i, i + n)) }
    return qa.map { it to grams.count { g -> it.question.contains(g, ignoreCase = true) } }
        .filter { (_, hits) -> hits >= 3 }
        .sortedByDescending { it.second }
        .take(max)
        .map { it.first }
}

private fun dateTimeCn(epochMs: Long): String {
    val t = campusDateTimeOf(epochMs)
    return "${t.date.monthNumber}月${t.date.dayOfMonth}日 ${t.hour.toString().padStart(2, '0')}:${t.minute.toString().padStart(2, '0')}"
}

private fun monthOf(epochMs: Long): String {
    if (epochMs <= 0L) return "更早"
    val d = campusDateTimeOf(epochMs).date
    return "${d.year}年${d.monthNumber}月"
}
