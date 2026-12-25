package com.xjtu.toolbox.feedback

import com.xjtu.toolbox.ui.input.appPressFeedbackType
import com.xjtu.toolbox.ui.glass.PageScaffold
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.Schedule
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.community.LocalCommunityDiagnostics
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.AppPullToRefresh
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.components.ErrorState
import com.xjtu.toolbox.ui.components.SkeletonList
import com.xjtu.toolbox.ui.glass.*
import com.xjtu.toolbox.ui.markdown.GithubMarkdown
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.ui.theme.SemanticColors
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import com.xjtu.toolbox.ui.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.components.overScrollVertical

private const val FEEDBACK_GITHUB_ISSUE_URL = "https://github.com/xjtu-dzhz/dzhz/issues/new"
private const val FEEDBACK_DISCUSSIONS_URL = "https://github.com/xjtu-dzhz/dzhz/discussions"

/** 诊断信息与正文之间的分隔线（日报按它把诊断单独折叠）。 */
private const val DIAGNOSTICS_SEPARATOR = "———— 诊断信息 ————"

private val CATEGORIES = FeedbackStore.CATEGORIES

private enum class FeedbackTab(val label: String) { ASK("提反馈"), POLLS("投票"), QA("大家在问"), MINE("我的反馈") }

/**
 * 每一类的图标、颜色、引导语和输入框里的灰字模板。
 * 颜色只落在图标块、统计块和写作卡卡头上：一张卡只有这一处带类别色，回复统一用主色的「答」。
 * 浅色下用深一档的色，文字压在浅底上才看得清；深色下用浅一档的。
 */
private class Category(
    val icon: ImageVector,
    private val light: Color,
    private val dark: Color,
    val prompt: String,
    val template: String,
) {
    val color: Color @Composable get() = if (LocalIsDarkTheme.current) dark else light
}

private val CATEGORY_STYLES = mapOf(
    "有bug" to Category(Icons.Outlined.BugReport, Color(0xFFC4532B), Color(0xFFF0997B), "在哪个页面、做了什么、看到了什么？", "复现步骤：\n期望：\n实际："),
    "待改进" to Category(Icons.Outlined.Tune, Color(0xFFA86A0C), Color(0xFFF2B85A), "哪里用着别扭？你希望它怎样？", "现在：\n希望："),
    "新点子" to Category(Icons.Outlined.Lightbulb, Color(0xFF6259C9), Color(0xFFB3ADF0), "什么场景下想要它？现在怎么凑合的？", "场景：\n现在怎么做：\n希望怎样："),
    "其他" to Category(Icons.Outlined.ChatBubbleOutline, Color(0xFF4D7090), Color(0xFF9DB8D0), "想说什么？", "想说什么都可以"),
)

private fun styleOf(category: String): Category = CATEGORY_STYLES.getValue(FeedbackStore.normalizeCategory(category))

private val CARD_RADIUS = 16.dp
private val ITEM_GAP = 10.dp

/** 点开一条问答或一条自己的反馈：从底部弹出来读全文，关掉还停在原来的页签和位置。 */
private sealed interface FeedbackDetail {
    data class Qa(val qa: FeedbackPublicQa) : FeedbackDetail
    /** 只记是哪条工单：回复每次从最新的 replies 里取，弹窗开着时回复拉到了也跟着更新。 */
    data class Mine(val ticket: FeedbackStore.Ticket) : FeedbackDetail
}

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
    /** 问答拉到过一次了，一条都没有也算。 */
    var qaLoaded by remember { mutableStateOf(false) }
    var qaFailed by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    /** 下拉一次加一，投票区据此重新拉公告。 */
    var pollTick by remember { mutableStateOf(0) }

    val tabs = remember(polls) { FeedbackTab.entries.filter { it != FeedbackTab.POLLS || polls != null } }
    var tabName by rememberSaveable { mutableStateOf(FeedbackTab.ASK.name) }
    val tab = FeedbackTab.valueOf(tabName)
    var qaQuery by rememberSaveable { mutableStateOf("") }
    /** 「大家在问」按哪一类筛；null 是全部。 */
    var qaCategory by rememberSaveable { mutableStateOf<String?>(null) }
    // 从「提反馈」页点「全部」跳过来的：返回手势回提反馈页，不直接退出整页（#957）
    var qaFromAsk by rememberSaveable { mutableStateOf(false) }
    var detail by remember { mutableStateOf<FeedbackDetail?>(null) }
    var showAbout by remember { mutableStateOf(false) }
    // 每个页签各留一份滚动位置：从详情页回来、切页签再回来都停在原处
    val listStates: Map<FeedbackTab, LazyListState> = FeedbackTab.entries.associateWith { rememberLazyListState() }

    fun backFromQa() {
        qaFromAsk = false
        qaQuery = ""
        tabName = FeedbackTab.ASK.name
    }
    // 详情 sheet 开着时由它自己的返回处理先关 sheet
    BackHandler(enabled = detail == null && qaFromAsk && tabName == FeedbackTab.QA.name) { backFromQa() }

    // 这一次停留里哪些是新回复：一直标着、排在最前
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
                if (!qaLoaded) qaFailed = false
                val got = runCatching { source.publicQa() }.getOrNull()
                qaFailed = got == null
                got?.let {
                    qaLoaded = true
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

    val openDetail: (FeedbackDetail) -> Unit = { detail = it }
    val openCommunity = { onOpenCommunity?.invoke() ?: onOpenUrl(FEEDBACK_DISCUSSIONS_URL) }

    PageScaffold(
        title = "反馈中心",
        // 顶栏返回键与返回手势一致：从提反馈页跳到「大家在问」的，先回提反馈页
        onBack = {
            if (qaFromAsk && tabName == FeedbackTab.QA.name) backFromQa() else onBack()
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
                        UnconfiguredPage(onOpenCommunity = openCommunity, onOpenUrl = onOpenUrl)
                        return@Column
                    }
                    AnimatedContent(
                        targetState = tab,
                        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
                        label = "feedbackTab",
                        modifier = Modifier.fillMaxSize(),
                    ) { shownTab ->
                        val listState = listStates.getValue(shownTab)
                        ReportScrollPosition(listState, scrollBehavior)
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().overScrollVertical().imePadding(),
                            contentPadding = tabContentPadding(PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)),
                            verticalArrangement = Arrangement.spacedBy(ITEM_GAP),
                        ) {
                            when (shownTab) {
                                FeedbackTab.ASK -> askTab(
                                    source = source,
                                    publicQa = publicQa,
                                    onSubmitted = { tickets = store.tickets() },
                                    submission = submission,
                                    submitScope = scope,
                                    onOpenDetail = openDetail,
                                    onOpenAllQa = { qaQuery = ""; qaCategory = null; qaFromAsk = true; tabName = FeedbackTab.QA.name },
                                    onOpenMine = { tabName = FeedbackTab.MINE.name },
                                    onAbout = { showAbout = true },
                                    onOpenCommunity = openCommunity,
                                    onOpenUrl = onOpenUrl,
                                )
                                FeedbackTab.POLLS -> polls?.let { item(key = "polls") { PollSection(it, pollTick) } }
                                FeedbackTab.QA -> qaTab(
                                    items = publicQa,
                                    loading = !qaLoaded && !qaFailed,
                                    failed = qaFailed,
                                    query = qaQuery,
                                    onQuery = { qaQuery = it },
                                    picked = qaCategory,
                                    onPick = { qaCategory = it },
                                    onRetry = { scope.launch { reload() } },
                                    onOpen = { openDetail(FeedbackDetail.Qa(it)) },
                                )
                                FeedbackTab.MINE -> mineTab(
                                    tickets = tickets,
                                    replies = replies,
                                    fresh = freshThisVisit,
                                    onWrite = { tabName = FeedbackTab.ASK.name },
                                    onOpen = { t -> openDetail(FeedbackDetail.Mine(t)) },
                                )
                            }
                        }
                    }
                }
            }
        }
        // 点开的一条从底部弹出来读全文；OverlayBottomSheet 要放在 Scaffold 的正文里才找得到宿主。
        // 收起动画期间还要画着上一条，所以另记一份「最后一次打开的」
        var lastDetail by remember { mutableStateOf<FeedbackDetail?>(null) }
        detail?.let { lastDetail = it }
        lastDetail?.let { DetailSheet(it, replies, publicQa, show = detail != null, onDismiss = { detail = null }) }
    }

    if (showAbout) AboutDialog { showAbout = false }
}

// ───────────────────────────────────────────── 提反馈

/** 正在发送的那条的正文，页面关掉再进来也认得：不然草稿还在、发送键可点，会再发出一条重复的。 */
private object AskInFlight {
    var text by mutableStateOf<String?>(null)
}

/** 一次提交的状态，由页面持有：发送中、刚发出去的工单号（回执条显示它）、发送失败的提示。 */
internal class AskSubmission(val store: FeedbackStore) {
    /** 正在写的正文。放在页面级：切走再切回时表单重建，读到的仍是这一份，发出后清掉的也是这一份。 */
    var content by mutableStateOf(store.draft)
    // 开关和预览跟随本次提交，不能随列表项回收而重置。仅从磁盘找回草稿时不推断用户已同意。
    var category by mutableStateOf(CATEGORIES.first())
        private set
    var attachDiagnostics by mutableStateOf(content.isEmpty())
        private set
    private var snapshot: String? = null

    fun chooseCategory(value: String) {
        if (category == value) return
        category = value
        chooseDiagnostics(value == CATEGORIES.first())
    }

    fun chooseDiagnostics(enabled: Boolean) {
        attachDiagnostics = enabled
        snapshot = null
    }

    fun discardSnapshot() { snapshot = null }

    fun details(read: (() -> String)?): String? {
        if (!attachDiagnostics || read == null) return null
        val value = snapshot ?: runCatching(read).getOrDefault("").also { snapshot = it }
        return value.takeIf { it.isNotBlank() }
    }

    var submitting by mutableStateOf(false)
    /** 刚发出去的那条；开始写下一条时清掉，回执条跟着收起。 */
    var sentTicket by mutableStateOf<String?>(null)
    /** 发送成功后发送键亮「已发送」的那一下。 */
    var justSent by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    companion object {
        // 不保存诊断正文。重建后关闭附加开关，避免发送和之前预览不同的诊断。
        fun saver(store: FeedbackStore) = androidx.compose.runtime.saveable.listSaver<AskSubmission, Any>(
            save = { listOf(it.sentTicket.orEmpty(), it.category) },
            restore = { saved ->
                AskSubmission(store).apply {
                    sentTicket = (saved[0] as String).ifEmpty { null }
                    category = saved[1] as String
                    attachDiagnostics = false
                }
            },
        )
    }
}

private fun LazyListScope.askTab(
    source: FeedbackSource,
    publicQa: List<FeedbackPublicQa>,
    onSubmitted: () -> Unit,
    submission: AskSubmission,
    submitScope: CoroutineScope,
    onOpenDetail: (FeedbackDetail) -> Unit,
    onOpenAllQa: () -> Unit,
    onOpenMine: () -> Unit,
    onAbout: () -> Unit,
    onOpenCommunity: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    item(key = "form") { AskForm(source, publicQa, onSubmitted, submission, submitScope, onOpenDetail, onOpenAllQa, onOpenMine) }
    item(key = "links") {
        FooterLinks(
            "盒子做什么" to onAbout,
            "社区讨论" to onOpenCommunity,
            "GitHub Issue" to { onOpenUrl(FEEDBACK_GITHUB_ISSUE_URL) },
        )
    }
}

@Composable
private fun AskForm(
    source: FeedbackSource,
    publicQa: List<FeedbackPublicQa>,
    onSubmitted: () -> Unit,
    submission: AskSubmission,
    /** 页面的协程：提交在它上面跑，表单离开组合也不取消。 */
    submitScope: CoroutineScope,
    onOpenDetail: (FeedbackDetail) -> Unit,
    onOpenAllQa: () -> Unit,
    onOpenMine: () -> Unit,
) {
    val store = submission.store
    val diagnostics = LocalCommunityDiagnostics.current
    val sending = AskInFlight.text
    val submitting = submission.submitting || sending != null
    // 重新进来时上一次还在发：等它有了结果，发成了就清掉这里的正文、刷新「我的反馈」
    var watching by remember { mutableStateOf(sending) }
    LaunchedEffect(sending) {
        val sent = watching
        watching = sending
        if (sent != null && sending == null && store.draft.isBlank() && submission.content.trim() == sent) {
            submission.content = ""
            onSubmitted()
        }
    }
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
        // 开始写下一条，上一条的回执就收起来
        if (text.isNotEmpty()) submission.sentTicket = null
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
        val payload = submission.details(diagnostics)
            ?.let { "$text\n\n$DIAGNOSTICS_SEPARATOR\n$it" } ?: text
        val sentCategory = submission.category
        submitScope.launch {
            val ticket = store.newTicket()
            // 请求发出去就收不回：退出页面也等它回来，把工单记下，不然回复查不到、再发就是重复的一条
            val result = withContext(NonCancellable) {
                AskInFlight.text = text
                try {
                    runCatching {
                        source.submit(ticket = ticket, category = sentCategory, content = payload, contact = "", anonId = store.anonId())
                    }.onSuccess {
                        store.addTicket(FeedbackStore.Ticket(ticket, sentCategory, text, Clock.System.now().toEpochMilliseconds()))
                        if (store.draft.trim() == text) store.draft = ""
                    }
                } finally {
                    AskInFlight.text = null
                }
            }
            submission.submitting = false
            result.onSuccess {
                onSubmitted()
                // 只清发出去的那份草稿、只给它挂回执：发送期间又写了新内容的留着，
                // 也不能让新内容的发送键亮「已发送」——它还没发
                if (submission.content.trim() == text) {
                    submission.content = ""
                    submission.discardSnapshot()
                    submission.sentTicket = ticket
                    submission.justSent = true
                }
            }.onFailure {
                submission.error = "发送失败，检查下网络再试；也可以去 GitHub 提 Issue"
            }
            if (submission.justSent) {
                delay(1500)
                submission.justSent = false
            }
        }
    }

    // 发完不换页：写作卡原地清空，发送键亮一下「已发送」，卡下面滑出一条回执
    Column(verticalArrangement = Arrangement.spacedBy(ITEM_GAP)) {
        if (diagnostics != null) {
            Text(
                "每次都会发送应用版本、厂商、机型和系统版本。详细诊断还包括系统构建号、可用的冷启动统计和近期崩溃日志。",
                style = MiuixTheme.textStyles.footnote1,
            )
        }
        ComposerCard(
            category = submission.category,
            onCategory = submission::chooseCategory,
            content = submission.content,
            onEdit = ::edit,
            attachDiagnostics = submission.attachDiagnostics.takeIf { diagnostics != null },
            onAttachDiagnostics = submission::chooseDiagnostics,
            onPreviewDiagnostics = { previewDiagnostics = submission.details(diagnostics) ?: "（这次没取到诊断信息）" },
            submitting = submitting,
            justSent = submission.justSent,
            onSubmit = { if (!submitting) submit() },
        )
        AnimatedVisibility(submission.sentTicket != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            // 收起动画期间 sentTicket 已经是 null，记住最后一个工单号接着画
            var shownTicket by remember { mutableStateOf("") }
            submission.sentTicket?.let { shownTicket = it }
            SentReceipt(shownTicket, onOpenMine = onOpenMine)
        }
        error?.let { Text(it, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 4.dp)) }
        // 边写边查重：已经有回答的，提交前就看到；还没开始写就给几条常问的。两处用的都是「大家在问」的那张卡
        val similar = remember(submission.content, publicQa) { searchQa(submission.content, publicQa, drafting = true) }
        val (title, shown) = when {
            similar.isNotEmpty() -> lexicon.labels.draftMatches to similar
            submission.content.isBlank() -> lexicon.labels.emptyDraft to publicQa.take(lexicon.ranking.suggestionLimit).map { QaMatch(it) }
            else -> null to emptyList()
        }
        AnimatedVisibility(shown.isNotEmpty(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                SectionHeader(title.orEmpty(), action = "${lexicon.labels.showAll} ${publicQa.size}".takeIf { publicQa.isNotEmpty() }, onAction = onOpenAllQa)
                shown.forEach { (qa, terms) ->
                    QuestionRow(qa.category, qa.question, qa.answer, terms = terms, answerLines = 1) { onOpenDetail(FeedbackDetail.Qa(qa)) }
                }
            }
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

/**
 * 写作卡：卡头是类别（选中的那类展开成图标加名字、整条卡头染它的颜色，引导语跟着换色），
 * 中间是不带边框的正文区，底下一条工具栏放诊断信息、字数和发送。
 */
@Composable
private fun ComposerCard(
    category: String,
    onCategory: (String) -> Unit,
    content: String,
    onEdit: (String) -> Unit,
    /** null：这一端取不到诊断信息，不显示这一项。 */
    attachDiagnostics: Boolean?,
    onAttachDiagnostics: (Boolean) -> Unit,
    onPreviewDiagnostics: () -> Unit,
    submitting: Boolean,
    /** 刚发送成功：发送键亮一下「已发送」。 */
    justSent: Boolean,
    onSubmit: () -> Unit,
) {
    val style = styleOf(category)
    val tint = style.color
    val colors = MiuixTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
        insideMargin = PaddingValues(0.dp),
        colors = CardDefaults.defaultColors(color = AppCardColor),
    ) {
        Column(
            Modifier.fillMaxWidth().background(tint.copy(alpha = 0.10f)).padding(horizontal = 12.dp, vertical = 12.dp).animateContentSize(tween(200)),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 四类一条等宽分段：每段都有图标和名字，选中的那段整块填上它的颜色
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.onSurface.copy(alpha = 0.05f)).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CATEGORIES.forEach { c -> CategorySegment(c, selected = c == category, Modifier.weight(1f)) { onCategory(c) } }
            }
            Text(style.prompt, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold, color = tint, modifier = Modifier.padding(start = 4.dp))
        }
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 10.dp)) {
            Box(Modifier.fillMaxWidth().padding(end = 4.dp)) {
                // 不带边框的正文区：模板是灰字占位，一开始写就让位；最少六行，文字从顶上写起
                BasicTextField(
                    value = content,
                    onValueChange = onEdit,
                    textStyle = MiuixTheme.textStyles.body1.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    minLines = 6,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = style.prompt },
                )
                if (content.isEmpty()) {
                    Text(style.template, style = MiuixTheme.textStyles.body1, color = colors.onSurfaceVariantSummary.copy(alpha = 0.5f))
                }
            }
            HorizontalDivider(Modifier.padding(top = 12.dp, end = 4.dp))
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (attachDiagnostics != null) {
                    DiagnosticsToggle(attachDiagnostics, onAttachDiagnostics, onPreviewDiagnostics)
                }
                Spacer(Modifier.weight(1f))
                if (content.isNotEmpty()) {
                    Text("${content.length} 字", style = MiuixTheme.textStyles.footnote2, color = colors.onSurfaceVariantSummary, modifier = Modifier.padding(end = 10.dp))
                }
                SendButton(submitting = submitting, justSent = justSent, enabled = !submitting && content.isNotBlank(), onClick = onSubmit)
            }
        }
    }
}

/** 分段条里的一段：图标加名字；选中时整段填类别色、字反白，没选中时图标保留类别色、字是正文色。 */
@Composable
private fun CategorySegment(category: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val style = styleOf(category)
    val tint = style.color
    val onTint = if (LocalIsDarkTheme.current) Color.Black.copy(alpha = 0.85f) else Color.White
    val bg by animateColorAsState(if (selected) tint else Color.Transparent, tween(180), label = "segmentBg")
    Row(
        modifier.clip(RoundedCornerShape(10.dp)).background(bg)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .heightIn(min = 40.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(style.icon, contentDescription = null, tint = if (selected) onTint else tint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            category,
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) onTint else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.8f),
            maxLines = 1,
        )
    }
}

/** 诊断信息胶囊：开着是浅主色底加勾，关着是灰底加回形针；开着时后面跟「预览」。 */
@Composable
private fun DiagnosticsToggle(on: Boolean, onChange: (Boolean) -> Unit, onPreview: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val fg = if (on) colors.primary else colors.onSurfaceVariantSummary
    val bg by animateColorAsState(if (on) colors.primary.copy(alpha = 0.12f) else colors.onSurface.copy(alpha = 0.06f), tween(180), label = "diagBg")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.clip(CircleShape).background(bg).toggleable(value = on, role = Role.Switch, onValueChange = onChange)
                .heightIn(min = 34.dp).padding(start = 10.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(if (on) Icons.Filled.CheckCircle else Icons.Outlined.AttachFile, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
            Text("附加详细诊断", style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Medium, color = fg)
        }
        AnimatedVisibility(on, enter = fadeIn(), exit = fadeOut()) {
            Text(
                "预览",
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 2.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onPreview)
                    .padding(horizontal = 8.dp, vertical = 10.dp),
            )
        }
    }
}

/** 写作卡右下角的发送键：整页唯一的实心主色按钮；刚发出去时变绿、打勾亮一下「已发送」。 */
@Composable
private fun SendButton(submitting: Boolean, justSent: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val ok = SemanticColors.current.success
    val bg by animateColorAsState(
        when {
            justSent -> ok.foreground
            enabled || submitting -> colors.primary
            else -> colors.primary.copy(alpha = 0.35f)
        },
        tween(200),
        label = "sendBg",
    )
    val fg = if (justSent) ok.container else colors.onPrimary
    Box(
        Modifier.clip(CircleShape)
            .background(bg)
            .clickable(enabled = enabled && !justSent, role = Role.Button, onClick = onClick)
            .heightIn(min = 38.dp)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = when {
                justSent -> "已发送"
                submitting -> "发送中…"
                else -> "发送"
            },
            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
            label = "sendLabel",
        ) { label ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (label == "已发送") Icon(Icons.Filled.Check, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
                Text(label, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold, color = fg)
            }
        }
    }
}

/**
 * 发送成功后挂在写作卡下面的一条回执：已收到、工单号（可复制）、去「我的反馈」。
 * 页面不换样子，写下一条时自己收起。
 */
@Composable
private fun SentReceipt(ticket: String, onOpenMine: () -> Unit) {
    @Suppress("DEPRECATION")
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val ok = SemanticColors.current.success
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(CARD_RADIUS)).background(ok.container).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = ok.foreground, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            buildAnnotatedString {
                append("已收到 · ")
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(ticket) }
            },
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = FontWeight.Medium,
            color = ok.foreground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(
            Icons.Outlined.ContentCopy,
            contentDescription = "复制工单号",
            tint = ok.foreground.copy(alpha = 0.8f),
            modifier = Modifier.size(36.dp).clip(CircleShape)
                .clickable { clipboard.setText(AnnotatedString(ticket)); showBriefMessage("已复制") }
                .padding(10.dp),
        )
        Spacer(Modifier.weight(1f))
        Text(
            "去我的反馈看 ›",
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = FontWeight.Medium,
            color = ok.foreground,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onOpenMine)
                .padding(horizontal = 10.dp, vertical = 12.dp),
        )
    }
}

/** 页底一行灰字入口：盒子做什么、社区、GitHub。 */
@Composable
private fun FooterLinks(vararg links: Pair<String, () -> Unit>) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        links.forEachIndexed { i, (label, onClick) ->
            if (i > 0) Text("·", style = MiuixTheme.textStyles.footnote1, color = colors.onSurfaceVariantSummary)
            Text(
                label,
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 8.dp, vertical = 12.dp),
            )
        }
    }
}

/** 「盒子做什么」：范围声明和提交须知合在一处，需要时再点开看。 */
@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    BackHandler { onDismiss() }
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    OverlayDialog(show = true, title = "盒子做什么", onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "盒子不替代移动交大，只把这几类做得更好用：入口难找的、信息分散的、缺少汇总和图表的、手机上不好用的。" +
                    "缴费、选课这类学校一步就能办好的，就不用反馈啦。",
                style = MiuixTheme.textStyles.body2,
                color = summary,
            )
            Text("怎么写更容易被修好", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
            listOf(
                "先搜「大家在问」，已有回答的问题不用再提；",
                "一条反馈只说一件事，问题附上复现步骤（可附加详细诊断）；",
                "开发者是本校学生志愿者，用课余时间维护，把信息写全比催促更管用；",
                "回复会出现在「我的反馈」，可能隔几天；",
                "精选反馈会公开，请勿填写个人信息（发送时也会自动打码）。",
            ).forEach { Text("· $it", style = MiuixTheme.textStyles.footnote1, color = summary) }
            TextButton(text = "知道了", onClick = onDismiss, colors = ButtonDefaults.textButtonColorsPrimary(), modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
    }
}

// ───────────────────────────────────────────── 大家在问

private fun LazyListScope.qaTab(
    items: List<FeedbackPublicQa>,
    loading: Boolean,
    failed: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    picked: String?,
    onPick: (String?) -> Unit,
    onRetry: () -> Unit,
    onOpen: (FeedbackPublicQa) -> Unit,
) {
    if (items.isEmpty()) {
        item(key = "state") {
            when {
                loading -> SkeletonList(rows = 4, rowHeight = 88.dp)
                failed -> ErrorState(message = lexicon.labels.loadError, onRetry = onRetry, modifier = Modifier.fillMaxWidth().height(280.dp))
                else -> EmptyState(title = lexicon.labels.emptyListTitle, subtitle = lexicon.labels.emptyListHint, modifier = Modifier.fillMaxWidth().height(280.dp))
            }
        }
        return
    }
    item(key = "filters") { QaFilters(items, picked, onPick, query, onQuery) }
    val candidates = if (picked == null) items else items.filter { FeedbackStore.normalizeCategory(it.category) == picked }
    val shown = searchQa(query, candidates)
    if (shown.isEmpty()) {
        item(key = "none") {
            EmptyState(title = lexicon.labels.noResults, subtitle = lexicon.labels.noResultsHint, icon = Icons.Outlined.Search, modifier = Modifier.fillMaxWidth().height(240.dp))
        }
        return
    }
    items(shown) { (qa, terms) -> QuestionRow(qa.category, qa.question, qa.answer, terms = terms) { onOpen(qa) } }
}

/** 四块统计块就是分类筛选：点一块只看这一类，再点一次回到全部。下面是搜索。 */
@Composable
private fun QaFilters(items: List<FeedbackPublicQa>, picked: String?, onPick: (String?) -> Unit, query: String, onQuery: (String) -> Unit) {
    val counts = remember(items) { items.groupingBy { FeedbackStore.normalizeCategory(it.category) }.eachCount() }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CATEGORIES.forEach { c ->
                StatTile(c, counts[c] ?: 0, selected = picked == c, modifier = Modifier.weight(1f)) { onPick(if (picked == c) null else c) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 页面级搜索用 AppSearchBar：自带胶囊底色，直接放在页面背景上也看得清
            com.xjtu.toolbox.ui.components.AppSearchBar(
                query = query,
                onQueryChange = onQuery,
                label = picked?.let { lexicon.labels.searchCategory.replace("{category}", it) } ?: lexicon.labels.search,
                modifier = Modifier.weight(1f),
            )
            if (picked != null) {
                Text(
                    lexicon.labels.clearCategory,
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Medium,
                    color = styleOf(picked).color,
                    modifier = Modifier.padding(start = 4.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { onPick(null) }
                        .padding(horizontal = 10.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun StatTile(category: String, count: Int, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val style = styleOf(category)
    val tint = style.color
    val colors = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .background(if (selected) tint.copy(alpha = 0.16f) else AppCardColor)
            .then(if (selected) Modifier.border(1.5.dp, tint, shape) else Modifier)
            .clickable(role = Role.Tab, onClickLabel = if (selected) lexicon.labels.clearCategory else lexicon.labels.onlyCategory.replace("{category}", category), onClick = onClick)
            .alpha(if (count == 0 && !selected) 0.5f else 1f)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(style.icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.height(2.dp))
        Text("$count", style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.Bold, color = if (selected) tint else colors.onSurface)
        Text(category, style = MiuixTheme.textStyles.footnote2, color = if (selected) tint else colors.onSurfaceVariantSummary, maxLines = 1)
    }
}

// ───────────────────────────────────────────── 我的反馈

private fun LazyListScope.mineTab(
    tickets: List<FeedbackStore.Ticket>,
    replies: Map<String, FeedbackReply>,
    fresh: Set<String>,
    onWrite: () -> Unit,
    onOpen: (FeedbackStore.Ticket) -> Unit,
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
    item(key = "summary") { MineSummary(tickets.size, tickets.count { it.id in replies }, fresh.size) }
    // 新回复置顶，然后等回复，最后已回复；状态写在每张卡右上角，不再分段
    val (withNew, rest) = tickets.partition { it.id in fresh }
    val (answered, pending) = rest.partition { it.id in replies }
    items(withNew + pending + answered, key = { it.id }) { t -> TicketRow(t, replies[t.id], isNew = t.id in fresh) { onOpen(t) } }
}

/** 顶上一条：有新回复时浅染主色说有几条，平时只是总数。 */
@Composable
private fun MineSummary(total: Int, answered: Int, fresh: Int) {
    val colors = MiuixTheme.colorScheme
    val hot = fresh > 0
    val fg = if (hot) colors.primary else colors.onSurface
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(CARD_RADIUS))
            .background(if (hot) colors.primary.copy(alpha = 0.12f) else AppCardColor)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Outlined.MarkChatUnread, contentDescription = null, tint = if (hot) colors.primary else colors.onSurfaceVariantSummary, modifier = Modifier.size(20.dp))
        Text(if (hot) "$fresh 条新回复" else "共 $total 条反馈", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold, color = fg, modifier = Modifier.weight(1f))
        Text(
            if (hot) "共 $total 条 · 已回复 $answered" else "已回复 $answered 条",
            style = MiuixTheme.textStyles.footnote1,
            color = if (hot) colors.primary.copy(alpha = 0.8f) else colors.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun TicketRow(ticket: FeedbackStore.Ticket, reply: FeedbackReply?, isNew: Boolean, onClick: () -> Unit) {
    val semantic = SemanticColors.current
    val colors = MiuixTheme.colorScheme
    val (label, tint) = when {
        isNew -> "新回复" to colors.primary
        reply != null -> "已回复" to semantic.success.foreground
        else -> "等回复" to semantic.warning.foreground
    }
    QuestionRow(
        category = ticket.category,
        question = ticket.content,
        answer = reply?.text,
        answerLines = 1,
        highlighted = isNew,
        header = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(ticket.createdAt.takeIf { it > 0L }?.let(::dateCn) ?: "", style = MiuixTheme.textStyles.footnote2, color = colors.onSurfaceVariantSummary, modifier = Modifier.weight(1f))
                Box(Modifier.size(6.dp).clip(CircleShape).background(tint))
                Spacer(Modifier.width(5.dp))
                Text(label, style = MiuixTheme.textStyles.footnote2, fontWeight = FontWeight.Medium, color = tint)
            }
        },
        onClick = onClick,
    )
}

// ───────────────────────────────────────────── 详情

/** 底部弹出的阅读排版：上面一张问题卡（浅染类别色），下面一张回复卡（开发者头像、完整 Markdown）。 */
@Composable
private fun DetailSheet(
    detail: FeedbackDetail,
    replies: Map<String, FeedbackReply>,
    publicQa: List<FeedbackPublicQa>,
    show: Boolean,
    onDismiss: () -> Unit,
) {
    BackHandler(enabled = show) { onDismiss() }
    OverlayBottomSheet(
        show = show,
        title = if (detail is FeedbackDetail.Qa) "大家在问" else "我的反馈",
        onDismissRequest = onDismiss,
    ) {
        DetailBody(detail, replies, publicQa)
    }
}

@Composable
private fun DetailBody(detail: FeedbackDetail, replies: Map<String, FeedbackReply>, publicQa: List<FeedbackPublicQa>) {
    @Suppress("DEPRECATION")
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val colors = MiuixTheme.colorScheme
    val category: String
    val text: String
    val date: String?
    val reply: FeedbackReply?
    when (detail) {
        is FeedbackDetail.Qa -> {
            // 问答整份刷新过的话用新的那份（按问题对上），对不上就用打开时那份
            val qa = publicQa.firstOrNull { it.question == detail.qa.question } ?: detail.qa
            category = qa.category
            text = qa.question
            date = null
            reply = FeedbackReply(qa.answer, time = "", by = qa.by)
        }
        is FeedbackDetail.Mine -> {
            category = detail.ticket.category
            text = detail.ticket.content
            date = detail.ticket.createdAt.takeIf { it > 0L }?.let { "提交于 " + dateTimeCn(it) }
            reply = replies[detail.ticket.id]
        }
    }
    val tint = styleOf(category).color
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 600.dp).navigationBarsPadding().overScrollVertical(),
        contentPadding = PaddingValues(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(ITEM_GAP),
    ) {
        item(key = "question") {
            Card(Modifier.fillMaxWidth(), cornerRadius = 20.dp, insideMargin = PaddingValues(0.dp), colors = CardDefaults.defaultColors(color = AppCardColor)) {
                Column(Modifier.fillMaxWidth().background(tint.copy(alpha = 0.10f)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CategoryIcon(category, size = 28.dp)
                        Text(FeedbackStore.normalizeCategory(category), style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold, color = tint, modifier = Modifier.weight(1f))
                        date?.let { Text(it, style = MiuixTheme.textStyles.footnote2, color = colors.onSurfaceVariantSummary) }
                    }
                    SelectionContainer {
                        if (detail is FeedbackDetail.Qa) {
                            Text(text, style = MiuixTheme.textStyles.title4, fontWeight = FontWeight.SemiBold)
                        } else {
                            Text(text, style = MiuixTheme.textStyles.body1)
                        }
                    }
                }
            }
        }
        item(key = "reply") {
            Card(Modifier.fillMaxWidth(), cornerRadius = 20.dp, colors = CardDefaults.defaultColors(color = AppCardColor)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (reply == null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Outlined.Schedule, contentDescription = null, tint = SemanticColors.current.warning.foreground, modifier = Modifier.size(20.dp))
                            Text("还在等开发者回复，一般要几天，回复了会出现在这里。", style = MiuixTheme.textStyles.body2, color = colors.onSurfaceVariantSummary)
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AnswerBadge(size = 30.dp)
                            Column {
                                Text(reply.by.ifBlank { "开发者" }, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold)
                                Text(
                                    listOfNotNull("开发者回复", reply.time.takeIf { it.isNotBlank() }).joinToString(" · "),
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = colors.onSurfaceVariantSummary,
                                )
                            }
                        }
                        GithubMarkdown(reply.text, textStyle = MiuixTheme.textStyles.body1)
                    }
                }
            }
        }
        if (detail is FeedbackDetail.Mine) {
            item(key = "ticket") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "工单号 ${detail.ticket.id}",
                        style = MiuixTheme.textStyles.footnote1,
                        fontFamily = FontFamily.Monospace,
                        color = colors.onSurfaceVariantSummary,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        Icons.Outlined.ContentCopy,
                        contentDescription = "复制工单号",
                        tint = colors.onSurfaceVariantSummary,
                        modifier = Modifier.size(40.dp).clip(CircleShape)
                            .clickable { clipboard.setText(AnnotatedString(detail.ticket.id)); showBriefMessage("已复制") }
                            .padding(11.dp),
                    )
                }
            }
        }
    }
}

// ───────────────────────────────────────────── 共用

/**
 * 问题卡：左边类别图标块，右边问题（两行）和以「答」领起的回复摘要。
 * 「大家在问」「我的反馈」、提反馈页的常问都用它；长内容不在卡里展开，点进详情页读。
 */
@Composable
private fun QuestionRow(
    category: String,
    question: String,
    answer: String?,
    terms: List<String> = emptyList(),
    answerLines: Int = 2,
    highlighted: Boolean = false,
    header: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(CARD_RADIUS)
    Card(
        modifier = Modifier.fillMaxWidth().then(if (highlighted) Modifier.border(1.5.dp, colors.primary.copy(alpha = 0.55f), shape) else Modifier),
        cornerRadius = CARD_RADIUS,
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        colors = CardDefaults.defaultColors(color = AppCardColor),
        pressFeedbackType = appPressFeedbackType(),
        showIndication = true,
        onClick = onClick,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CategoryIcon(category, size = 32.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                header?.invoke()
                Text(
                    highlight(question.lineSequence().joinToString(" ").trim(), terms, pinyin = true),
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!answer.isNullOrBlank()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 2.dp)) {
                        AnswerBadge(size = 17.dp, modifier = Modifier.padding(top = 1.dp))
                        Text(
                            highlight(plainText(answer), terms),
                            style = MiuixTheme.textStyles.body2,
                            color = colors.onSurfaceVariantSummary,
                            maxLines = answerLines,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** 类别图标块：浅染类别色的圆角方块。 */
@Composable
private fun CategoryIcon(category: String, size: Dp) {
    val style = styleOf(category)
    val tint = style.color
    val dark = LocalIsDarkTheme.current
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(tint.copy(alpha = if (dark) 0.22f else 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(style.icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.56f))
    }
}

/** 开发者回复的标记：主色圆底上一个「答」。 */
@Composable
private fun AnswerBadge(size: Dp, modifier: Modifier = Modifier) {
    val colors = MiuixTheme.colorScheme
    Box(modifier.size(size).clip(CircleShape).background(colors.primary), contentAlignment = Alignment.Center) {
        Text(
            "答",
            style = MiuixTheme.textStyles.footnote2.copy(fontSize = (size.value * 0.56f).sp, lineHeight = (size.value * 0.7f).sp),
            fontWeight = FontWeight.Bold,
            color = colors.onPrimary,
        )
    }
}

@Composable
private fun SectionHeader(title: String, action: String? = null, onAction: () -> Unit = {}) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (action != null) {
            Text(
                "$action ›",
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onAction)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
            )
        }
    }
}

/** 搜索词标主色。 */
@Composable
private fun highlight(text: String, terms: List<String>, pinyin: Boolean = false): AnnotatedString {
    val color = MiuixTheme.colorScheme.primary
    return remember(text, terms, color, pinyin) {
        buildAnnotatedString {
            append(text)
            for (range in qaHighlights(text, terms, pinyin)) {
                addStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold), range.first, range.last + 1)
            }
        }
    }
}

/** 回复摘要：Markdown 记号和换行去掉，压成一段。 */
private fun plainText(markdown: String): String =
    markdown.lineSequence()
        .map { it.trim().trimStart('#', '>', '-', '*', ' ').trim() }
        .filter { it.isNotEmpty() && !it.startsWith("```") }
        .joinToString(" ")
        .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
        .replace(Regex("[*_`~]+"), "")

/** 后端没配：没有应用内反馈，只剩外链。 */
@Composable
private fun UnconfiguredPage(onOpenCommunity: () -> Unit, onOpenUrl: (String) -> Unit) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(ITEM_GAP)) {
        Card(Modifier.fillMaxWidth(), cornerRadius = 20.dp, colors = CardDefaults.defaultColors(color = AppCardColor)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.HelpOutline, contentDescription = null, tint = MiuixTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                    Text("这个安装包没有应用内反馈", style = MiuixTheme.textStyles.subtitle, fontWeight = FontWeight.SemiBold)
                }
                Text("此版本不能直接发送，请去社区或 GitHub 提。", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
        FooterLinks(
            "社区讨论" to onOpenCommunity,
            "GitHub Issue" to { onOpenUrl(FEEDBACK_GITHUB_ISSUE_URL) },
        )
    }
}

private fun dateCn(epochMs: Long): String {
    val d = campusDateTimeOf(epochMs).date
    return "${d.monthNumber}月${d.dayOfMonth}日"
}

private fun dateTimeCn(epochMs: Long): String {
    val t = campusDateTimeOf(epochMs)
    return "${t.date.monthNumber}月${t.date.dayOfMonth}日 ${t.hour.toString().padStart(2, '0')}:${t.minute.toString().padStart(2, '0')}"
}
