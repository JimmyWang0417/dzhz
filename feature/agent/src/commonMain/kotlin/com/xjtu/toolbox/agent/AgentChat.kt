@file:OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)

package com.xjtu.toolbox.agent

import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.layout.BoxWithConstraints
import com.xjtu.toolbox.ui.effect.BlurRevealText
import com.xjtu.toolbox.ui.effect.StreamingText
import com.xjtu.toolbox.ui.input.appCombinedClickable
import com.xjtu.toolbox.util.collapseWhitespace
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.LocalWallpaperBackdrop
import com.xjtu.toolbox.ui.components.pageBackgroundColor
import com.xjtu.toolbox.ui.components.reportBottomDock
import com.xjtu.toolbox.ui.glass.LocalGlassStyle
import com.xjtu.toolbox.ui.glass.rememberCouiPageBackdrop
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.scaleIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Build
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import com.xjtu.toolbox.platform.showBriefMessage
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.xjtu.toolbox.ui.adaptive.readableWidth
import com.xjtu.toolbox.ui.markdown.MarkdownText
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.components.overScrollVertical

@Composable
internal fun ChatPanel(
    /** 驱动这一屏的那一份会话状态：Android / 桌面是 [AgentViewModel]，浏览器是 `WebAgentSession` （循环在 serve）。 */
    vm: AgentChatSession,
    config: AgentConfig,
    /** 端装配与端上资源（见 `:feature:agent` 的 [AgentHost]）。 */
    host: AgentHost,
    /** 系统相册挑图（`:app` 实现；没有相册的端那一档不画，见 [AgentCapability.IMAGE_INPUT]）。 */
    imagePicker: AgentImagePicker,
    /** 语音输入（`:app` 实现）；null = 不画麦克风，见 [AgentCapability.VOICE_INPUT]。 */
    voiceInput: AgentVoiceInput? = null,
    /** 「这一端的屁岱比手机朴素在哪」那段话（见 [AgentHost.gapNote]）：给文案就画在对话最上面，默认不画。 */
    gapNote: String? = null,
    padding: PaddingValues,
    scrollBehavior: com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior?,
    onNavigate: (AppRoute) -> Unit,
    onOpenConfig: () -> Unit,
    onPushPreferences: () -> Unit = onOpenConfig,
    bottomReserve: Dp = 0.dp,
    /** 玻璃顶栏的高度，放进对话列表的顶部留白（列表铺到顶栏下面）。 */
    listTopPadding: Dp = 0.dp,
    /** 「戳一下底栏屁岱」的回应气泡（输入框正上方那颗小气泡）：宿主交 [PokeWhisper]；没有形象的端默认什么都不画。 */
    /** 首屏那个「屁岱形象 + 问候」：宿主交 [PidaiHero]；没有形象的端用 [AgentWelcome] 的默认实现（纯文字问候）。 */
    hero: @Composable (title: String, facts: WelcomeFacts, now: kotlinx.datetime.LocalDateTime) -> Unit =
        { title, f, n -> agentWelcomePlainHero(title, f, n) },
    pokeWhisper: @Composable (Modifier) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val sessionId = vm.currentSessionId
    val owned = vm.inputDraft
    val draft = owned ?: remember(vm, host, host.accountId, sessionId) { AgentInputDraft() }
    var input by draft.text
    var attachments by draft.attachments
    val panel = LocalAgentPanel.current
    val scope = rememberCoroutineScope()
    val activeDraft by rememberUpdatedState(draft)
    val accountCurrent = remember(vm, host, host.accountId, draft) { host.captureSession() }
    fun currentDraft() = scope.isActive && activeDraft === draft && accountCurrent() &&
        vm.currentSessionId == sessionId && vm.inputDraft === owned
    DisposableEffect(draft) {
        onDispose {
            if (owned == null && panel?.keepDraft != true && attachments.isNotEmpty()) host.deleteImageFiles(attachments)
        }
    }
    val sharedMaterials = remember(host, host.accountId) { host.sharedMaterials() }
    val pageVisible = com.xjtu.toolbox.ui.components.LocalPageVisible.current.value
    var showSharedMaterials by remember(sharedMaterials) { mutableStateOf(false) }
    LaunchedEffect(sharedMaterials, AgentShareInbox.generation, pageVisible) {
        if (pageVisible && sharedMaterials != null && accountCurrent() && AgentShareInbox.pendingOpen) {
            showSharedMaterials = true
            AgentShareInbox.consumeOpen()
        }
    }
    val editingLast = draft.editing != null
    LaunchedEffect(draft, sessionId, vm.draft) {
        if (!currentDraft()) return@LaunchedEffect
        vm.draft?.let {
            draft.invalidateCallbacks()
            host.deleteImageFiles(attachments)
            attachments = emptyList()
            input = it
            // 收起前正改着上一句的，接着改；中间换了会话或来了别的草稿就不算
            draft.editing = if (panel?.keptEdit == vm.currentSessionId to it) {
                vm.messages.lastOrNull { msg -> msg.role == "user" }
            } else null
            panel?.keptEdit = null
            vm.draft = null
        }
    }
    LaunchedEffect(vm.unsent) {
        vm.unsent?.let {
            input = if (input.isBlank()) it else "$it\n$input"
            vm.unsent = null
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    // open_page 工具要跳的页
    val navigate by rememberUpdatedState(onNavigate)
    if (pageVisible && host.visibleChatTransport == null) {
        LaunchedEffect(vm) { AgentNavigator.collect { navigate(it) } }
    }

    // 只在模型认图片、且**这一端真有相册**时给入口（见 AgentVision.supportsVision 与
    // [AgentCapability.IMAGE_INPUT]）。换模型会实时生效：从视觉模型切到非视觉模型时，
    // 已经挑好的图要清掉，否则发出去必被服务端拒。
    val visionEnabled = remember(config.provider, config.effectiveModel) {
        AgentVision.supportsVision(config) && AgentCapability.IMAGE_INPUT in host.honored
    }
    val latestVision by rememberUpdatedState(visionEnabled)
    DisposableEffect(panel, vm, draft) {
        onDispose {
            if (panel?.keepDraft != true) return@onDispose
            if (input.isNotBlank()) {
                vm.draft = input
                panel.keptEdit = if (draft.editing != null) vm.currentSessionId to input else null
            }
            if (attachments.isNotEmpty()) vm.draftImages += attachments
        }
    }
    LaunchedEffect(draft, sessionId, visionEnabled) {
        if (currentDraft() && !visionEnabled) {
            draft.invalidateCallbacks()
            host.deleteImageFiles(attachments)
            attachments = emptyList()
        }
    }
    LaunchedEffect(vm.draftImages) {
        if (vm.draftImages.isNotEmpty() && attachments.isNotEmpty()) {
            host.deleteImageFiles(attachments)
            attachments = emptyList()
        }
    }
    // 输入框空着时的推荐问法，空着点发送就发它：新对话里，在某一页上叫出小岱是「问这页」
    // （按这页登记的提议换成用户的口吻），在小岱页是随机一句常用问法；聊开了之后不推荐
    val composerHint = remember { COMPOSER_HINTS.random() }
    val pageTitle = com.xjtu.toolbox.ui.components.PidaiPageContext.title()
    val suggestion: String? = when {
        vm.messages.isNotEmpty() || vm.currentSessionId == AgentPushFocus.SESSION_ID -> null
        pageTitle != null -> pageAsk(com.xjtu.toolbox.ui.components.PidaiPageContext.current()?.hint)
        else -> composerHint
    }
    // 改上一句时原来的图跟着重发：算进「能不能发」和「还能加几张」
    val keptImages = if (draft.canReplace(vm)) draft.editing?.images?.size ?: 0 else 0
    fun send() {
        if (!currentDraft()) return
        val typed = input.trim()
        val images = vm.draftImages + attachments
        val bySuggestion = typed.isEmpty() && images.isEmpty() && suggestion != null
        val text = if (bySuggestion) suggestion!! else typed
        if ((text.isBlank() && images.isEmpty() && keptImages == 0) || vm.contextExhausted) return
        // 问这页：没带着页面内容的话，现在把这一页带上
        if (bySuggestion && pageTitle != null && vm.draftContext == null) {
            com.xjtu.toolbox.ui.components.PidaiPageContext.describe()?.let { (title, snapshot) ->
                vm.draftContext = AgentDraftContext(title, snapshot, fromPage = true)
            }
        }
        // 没有 key 时点发送，直接把人送到配置页，而不是让消息石沉大海
        if (!config.isConfigured) { onOpenConfig(); return }
        if (images.isNotEmpty() && !visionEnabled) {
            showBriefMessage("当前模型不支持图片，请切换到视觉模型")
            onOpenConfig()
            return
        }
        if (vm.draftImages.any { !host.imageFileExists(it) }) {
            host.deleteImageFiles(vm.draftImages)
            vm.draftImages = emptyList()
            showBriefMessage("教材页图已失效，请从阅读器重新打开草稿")
            return
        }
        val replace = draft.editing != null
        if (replace && (!draft.canReplace(vm) || images.isNotEmpty() || (text.isBlank() && keptImages == 0))) {
            draft.editing = null
            showBriefMessage("原消息已变化，请核对草稿后再发送")
            return
        }
        draft.invalidateCallbacks()
        input = ""
        attachments = emptyList()
        vm.draftImages = emptyList()
        keyboard?.hide()
        panel?.expand(false)
        if (replace) {
            draft.editing = null
            vm.replaceLastUserAndSend(text, config)
        } else {
            val context = vm.draftContext
            vm.draftContext = null
            vm.sendMessage(
                text,
                config,
                llmAnnex = context?.let(AgentAnnex::of),
                images = images,
                contextLabel = context?.label,
            )
            // 带着某一页发出的：记下这页对应这段对话，1 小时内在这页再叫小岱就接着聊
            if (context?.fromPage == true) AgentPageSessions.remember(context.label, vm.currentSessionId)
        }
    }

    /**
     * 卡片替用户发一句。
     *
     * 走的是和手打完全一样的路径（同一个 vm.sendMessage），所以历史、工具预算、限流
     * 都照常；这条消息也会像用户自己打的那样出现在对话里，不会凭空多出一段回复。
     */
    fun askFromWidget(text: String) {
        if (!currentDraft() || text.isBlank() || vm.isLoading || vm.contextExhausted) return
        if (!config.isConfigured) { onOpenConfig(); return }
        keyboard?.hide()
        vm.sendMessage(text, config)
    }

    // 卡片按钮（加入日程、待办）走和模型同一套工具，校验与冲突检测一致。
    // 工具装配要开加密存储（keystore 跨进程调用）：第一次点按钮时才在 IO 线程上建，不占切页那一帧
    val toolScope = rememberCoroutineScope()
    val widgetTools = remember(config) {
        toolScope.async(host.io, start = CoroutineStart.LAZY) { host.interactiveTools(config) }
    }
    val glass = LocalGlassStyle.current
    if (showSharedMaterials && pageVisible && sharedMaterials != null) key(sharedMaterials) {
        AgentShareSheet(
            store = sharedMaterials, host = host, current = ::currentDraft, canSend = config.isConfigured && !vm.isLoading,
            supportsImages = visionEnabled,
            sendHint = when { !config.isConfigured -> "尚未配置 AI 服务，请先在小岱设置中配置"; vm.isLoading -> "正在生成，完成后可发送"; else -> null },
            onDismiss = { showSharedMaterials = false },
            // 材料各自成一段对话，不接在手头的话题后面
            onSend = { material ->
                val images = host.copySharedImages(material.images)
                if (!currentDraft()) {
                    host.deleteImageFiles(images)
                } else if (images.size != material.images.size) {
                    host.deleteImageFiles(images)
                    showBriefMessage("图片已失效，请重新分享")
                } else {
                    val parked = sessionId == null && draft.hasContent()
                    vm.newMaterialSession()
                    showSharedMaterials = false
                    panel?.expand(false)
                    if (parked) showBriefMessage("原草稿已保留，点「新对话」可继续编辑")
                    vm.sendMessage(material.text, config, llmAnnex = AgentAnnex.SHARED_MATERIAL, images = images, contextLabel = "分享材料")
                }
            },
        )
    }
    // 聊天列表的 COUI 采样层：输入栏的玻璃底采它（不含输入栏自己，避免 RenderNode 环）。
    // 有壁纸时把壁纸采样源挂成父源：底由壁纸垫（页底色透明，不再挡住全局背景，#847），
    // 与 GlassTopBar 全应用玻璃顶栏同一模式。系统壁纸的采样源本身只有一层 0.80 半透明底，
    // composer 输出会跟着 80% 不透——这是全应用玻璃件在系统壁纸下的既有观感，不是本页特例。
    // 没有壁纸时垫的仍是页面底色（surface），采样不透底，跟以前一样。
    val couiChatBackdrop = if (glass) rememberCouiPageBackdrop(LocalWallpaperBackdrop.current) else null
    var composerHeightPx by remember { mutableIntStateOf(0) }
    val composerHeight = with(LocalDensity.current) { composerHeightPx.toDp() }

    Box(
        modifier
            // 宽屏下一行聊天横跨平板全宽让人找不到行首，整块（含输入栏）限宽居中。
            .readableWidth(760.dp)
            .fillMaxSize()
            // 只吃顶部（TopAppBar 高度）；底部由输入栏自己的 navigationBarsPadding + imePadding 处理，
            // 否则会和输入栏的 inset 双重叠加，键盘弹出时把输入框顶飞。
            .padding(top = padding.calculateTopPadding())
            // 垫 pageBackgroundColor 而不是写死 surface：有壁纸时透明，露出全局背景（#847）。卡片里用卡片自己的底
            .then(if (panel == null) Modifier.background(pageBackgroundColor) else Modifier)
    ) {
        // 内容层只录聊天列表和气泡；输入栏玻璃采样这一层，不能把自己也录进去。
        if (panel?.collapsed != true) Box(
            Modifier
                .fillMaxSize()
                .then(if (glass) couiChatBackdrop?.recordInto(Modifier) ?: Modifier else Modifier)
                .background(pageBackgroundColor)
        ) {
            Box(Modifier.fillMaxSize().clipToBounds()) {
            // 切会话（含首屏「接着聊」）：旧会话淡出、新会话略微上浮淡入
            AnimatedContent(
                targetState = vm.currentSessionId,
                transitionSpec = {
                    (fadeIn(tween(280, delayMillis = 90)) +
                        slideInVertically(tween(360, easing = FastOutSlowInEasing)) { it / 16 })
                        .togetherWith(fadeOut(tween(150)))
                },
                label = "agentSession",
            ) { sessionId ->
                // 退场那一屏停在自己的消息上，不跟着画新会话的内容
                val live = sessionId == vm.currentSessionId
                val frozen = remember { arrayOf<List<ChatMessage>>(emptyList()) }
                val messages: List<ChatMessage> = if (live) vm.messages.toList().also { frozen[0] = it } else frozen[0]
                val loading = live && vm.isLoading
                val listState = rememberLazyListState()
                val rowCache = remember(sessionId, config.showReasoning) { AgentRowCache(config.showReasoning) }
                val chatRows = rowCache.group(messages, loading)
                LaunchedEffect(chatRows.size, loading) {
                    if (live && chatRows.isNotEmpty() && AgentPushFocus.highlight == null) listState.scrollToItem(chatRows.lastIndex)
                }
                // #194：滚到被定位的推送，闪完清掉标记
                val flashAt = AgentPushFocus.highlight.takeIf { live }
                val flashIndex by rememberUpdatedState(
                    if (flashAt == null) -1 else chatRows.indexOfFirst { it is AgentRow.Assistant && it.msg.timestamp == flashAt }
                )
                LaunchedEffect(flashAt) {
                    if (flashAt == null) return@LaunchedEffect
                    try {
                        val idx = withTimeoutOrNull(3000) {
                            snapshotFlow { flashIndex }.first { it >= 0 }
                        } ?: return@LaunchedEffect
                        listState.animateScrollToItem(idx)
                        delay(1800)
                    } finally {
                        AgentPushFocus.highlight = null
                    }
                }
                val lastUser = messages.lastOrNull { it.role == "user" }
                // 对话会自动滚到底、换会话（都不经过嵌套滚动）：顶栏的按钮轮廓和折叠按列表实际位置来。
                // 只有当前会话报：换会话时退场那一屏还在组合里，它晚一步离场会把顶栏摆回「在顶部」
                if (live) com.xjtu.toolbox.ui.glass.ReportScrollPosition(listState, scrollBehavior)
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .overScrollVertical()
                        .then(if (scrollBehavior != null) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier),
                    // 页边距照 Material 紧凑窗口 16dp；助手正文再内收 2dp，总约 18dp（原来 24 + 8 = 32dp，一行少四五个字）
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp + listTopPadding, bottom = 16.dp + composerHeight),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
            // 这一端的屁岱缺什么，放在对话最前面
            if (gapNote != null) {
                item(key = "host-gap", contentType = "host-gap") { com.xjtu.toolbox.ui.components.GapNote(gapNote) }
            }
            if (messages.isEmpty()) {
                item(key = "welcome", contentType = "welcome") {
                    AgentWelcome(
                        host = host,
                        hero = hero,
                        greetingName = host.greetingName,
                        configured = config.isConfigured,
                        recent = vm.sessions.firstOrNull { it.id != AgentPushFocus.SESSION_ID },
                        onOpenRecent = vm::switchSession,
                        onAsk = ::askFromWidget,
                        onFill = { example ->
                            if (live && currentDraft()) {
                                if (host.visibleChatTransport != null && (input.isNotBlank() || draft.editing != null)) {
                                    showBriefMessage("请先处理输入框里的草稿")
                                } else input = example
                            }
                        },
                        onOpenConfig = onOpenConfig,
                    )
                }
            }
            items(
                chatRows,
                key = { it.key },
                contentType = {
                    when (it) {
                        is AgentRow.User -> "user"
                        is AgentRow.Assistant -> "assistant"
                    }
                },
            ) { row ->
                when (row) {
                    is AgentRow.User -> MessageBubble(
                        msg = row.msg,
                        host = host,
                        showReasoning = config.showReasoning,
                        onNavigate = onNavigate,
                        canEdit = live && !loading && vm.draftImages.isEmpty() && attachments.isEmpty() &&
                            vm.draftContext == null && row.msg === lastUser,
                        onEdit = {
                            if (currentDraft() && row.msg === vm.messages.lastOrNull { it.role == "user" }) {
                                draft.invalidateCallbacks()
                                input = row.msg.content
                                draft.editing = row.msg
                            }
                        },
                    )
                    is AgentRow.Assistant -> PushFlash(
                        active = flashAt != null && row.msg.timestamp == flashAt,
                        card = sessionId == AgentPushFocus.SESSION_ID,
                    ) {
                        MessageBubble(
                            msg = row.msg,
                            host = host,
                            showReasoning = config.showReasoning,
                            onNavigate = onNavigate,
                            toolEvents = row.tools,
                            streaming = loading && row === chatRows.last() && row.msg.content.isBlank() &&
                                messages.lastOrNull()?.role?.let(::isToolRole) != true,
                            generating = loading && row === chatRows.last(),
                            onAskFromWidget = ::askFromWidget,
                            onWidgetTool = { name, args -> widgetTools.await().execute(name, args) },
                            onPushPreferences = onPushPreferences.takeIf { sessionId == AgentPushFocus.SESSION_ID },
                        )
                    }
                }
            }
                }
            }
            // 聊天中戳底栏屁岱：首屏已经不在了，就在输入框正上方冒一句小话，几秒后自己收起。
            // 不走底栏气泡（会压住输入框），也不打断对话。
            if (vm.messages.isNotEmpty()) {
                pokeWhisper(Modifier.align(Alignment.BottomCenter).padding(bottom = composerHeight + 10.dp))
            }
            }
        }

        // 输入区浮在聊天内容上：玻璃模式下不铺底色，内容从下面透出来；经典模式保持原来的实底。
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                // 底部输入区会挡住浮在上面的提示（剪贴板校园链接的消息条）：把顶边报给 BottomDock，
                // 消息条按同一窗口里最高的输入栏抬到它上方（审核 #1131）
                .reportBottomDock()
                // 卡片收到最小时高度就按这一块来，所以它自己不能反过来被卡片压矮
                .then(if (panel != null) Modifier.wrapContentHeight(Alignment.Bottom, unbounded = true) else Modifier)
                .onSizeChanged {
                    composerHeightPx = it.height
                    panel?.composerHeight = it.height
                }
                .then(
                    when {
                        // 卡片里：消息滚到输入栏后面就渐隐，不在它下面露出半行字
                        panel?.collapsed == false -> Modifier.background(
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                0f to MiuixTheme.colorScheme.surface.copy(alpha = 0f), 0.5f to MiuixTheme.colorScheme.surface,
                            ),
                        )
                        glass || panel != null -> Modifier
                        else -> Modifier.background(MiuixTheme.colorScheme.surface)
                    },
                )
        ) {
        // 未配置模型时的提示条。放在输入栏正上方而不是弹窗或整页表单，
        // 是因为它要解释「为什么现在发不出去」，紧挨着发送动作才说得通。
        if (!config.isConfigured && vm.messages.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MiuixTheme.colorScheme.primary.copy(alpha = 0.08f),
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onOpenConfig() },
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "先填一下模型",
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            // 文案槽位（默认就是原来那句）：Key 不在本机的端（浏览器）在自己的 host 里换掉。
                            host.configHint,
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        // 「问小岱」带进来的页面内容：输入栏上方一颗标签，发送时随消息带给模型；叉掉就只发输入框里的话
        val draftContext = vm.draftContext
        var shownContextLabel by remember { mutableStateOf("") }
        if (draftContext != null) shownContextLabel = draftContext.label
        AnimatedVisibility(
            visible = draftContext != null,
            enter = fadeIn(tween(180)) + androidx.compose.animation.expandVertically(tween(240, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(140)) + androidx.compose.animation.shrinkVertically(tween(220, easing = FastOutSlowInEasing)),
        ) {
            ContextChip(
                text = "附带：$shownContextLabel",
                bare = panel?.collapsed == true,
                closeDescription = "不附带这段内容",
                onClose = { if (currentDraft()) vm.draftContext = null },
            )
        }
        // 「改上一条」：输入栏上方一颗胶囊，说明现在发出去会替换上一条，右边叉掉
        AnimatedVisibility(
            visible = editingLast,
            enter = fadeIn(tween(180)) + androidx.compose.animation.expandVertically(tween(240, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(140)) + androidx.compose.animation.shrinkVertically(tween(220, easing = FastOutSlowInEasing)),
        ) {
            ContextChip(
                text = host.editLastLabel,
                icon = Icons.Default.Edit,
                bare = panel?.collapsed == true,
                closeDescription = "取消修改",
                onClose = {
                    if (currentDraft() && draft.editing != null) {
                        draft.editing = null
                        input = ""
                    }
                },
            )
        }
        // 识别走 DeepSeek，没有 Key 就不给麦克风
        val voice = voiceInput?.takeIf { AgentCapability.VOICE_INPUT in host.honored && host.voiceAvailable(config) }
        // 推送记录只收小岱推来的消息，不在这里对话：换成一行说明和开新对话的入口
        if (vm.currentSessionId == AgentPushFocus.SESSION_ID) {
            PushLogFooter(bottomReserve = bottomReserve, onNewChat = { vm.newSession() })
        } else AgentComposer(
            host = host,
            placeholder = suggestion ?: "接着问…",
            placeholderSends = suggestion != null,
            input = input,
            onInputChange = { if (currentDraft()) input = it },
            onSend = { send() },
            onStop = { if (currentDraft()) vm.stop() },
            isLoading = vm.isLoading,
            contextExhausted = vm.contextExhausted,
            bottomReserve = bottomReserve,
            attachments = vm.draftImages + attachments,
            keptImages = keptImages,
            visionEnabled = visionEnabled && !editingLast,
            onPickImage = pick@{
                if (!currentDraft() || draft.editing != null) return@pick
                val token = draft.callbackToken
                // 压好落盘那一步在宿主那边（`:app` = AgentVision.attach）：选中的图直接给本地路径。
                imagePicker.pick((AgentVision.MAX_IMAGES_PER_MESSAGE - keptImages - attachments.size - vm.draftImages.size).coerceAtLeast(0)) { added ->
                    if (currentDraft() && latestVision && token === draft.callbackToken) {
                        if (added.isEmpty()) showBriefMessage("图片读取失败")
                        else host.deleteImageFiles(draft.acceptImages(vm, token, added))
                    } else host.deleteImageFiles(added)
                }
            },
            onRemoveAttachment = remove@{ path ->
                if (!currentDraft() || (path !in attachments && path !in vm.draftImages)) return@remove
                attachments = attachments - path
                vm.draftImages = vm.draftImages - path
                // 还没发出去就撤了，压缩件留着没用。
                host.deleteImageFiles(listOf(path))
            },
            pageBackdrop = if (glass) couiChatBackdrop else null,
            onOpenShared = if (sharedMaterials != null) ({ showSharedMaterials = true }) else null,
            voicePhase = voice?.phase,
            voiceAutoSend = voice?.autoSendTranscript ?: true,
            onVoiceStart = {
                // 键盘留着：一收，输入栏往下掉，按钮就从手指底下跑了
                // 松手识别完直接发出去；输入框里已经打了字的，接在后面一起发
                val token = draft.callbackToken
                val opened = panel?.closings
                voice?.begin(config.voiceKey) { text ->
                    // 识别完之前卡片已经收起或草稿已切换：作废，不发也不把卡片重新打开
                    if (!currentDraft() || token !== draft.callbackToken || panel?.closings != opened) return@begin
                    VoiceTranscript.heard(text)
                    input = if (input.isBlank()) text else "${input.trimEnd()} $text"
                    if (voice.autoSendTranscript && vm.draftImages.isEmpty()) send()
                }
            },
            onVoiceEnd = { cancel -> voice?.end(cancel) },
        )
        }
    }
}
/** 输入栏上方的一颗胶囊（附带的上下文、改上一条）：实底浮在聊天内容上，右边叉掉。 */
@Composable
private fun ContextChip(
    text: String,
    closeDescription: String,
    onClose: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Default.AttachFile,
    /** 放在收着的输入栏里：让开卡片的上沿和圆角，底色按卡片的来，不投影。 */
    bare: Boolean = false,
) {
    val primary = MiuixTheme.colorScheme.primary
    // 实底：半透明会被下面的气泡透花
    val chip = androidx.compose.ui.graphics.lerp(if (bare) MiuixTheme.colorScheme.surfaceContainer else MiuixTheme.colorScheme.surface, primary, 0.16f)
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, top = if (bare) 12.dp else 0.dp, bottom = if (bare) 2.dp else 8.dp)
            .shadow(if (bare) 0.dp else 6.dp, RoundedCornerShape(50), ambientColor = primary.copy(alpha = 0.25f), spotColor = primary.copy(alpha = 0.25f))
            .clip(RoundedCornerShape(50))
            .background(chip)
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = primary, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MiuixTheme.textStyles.footnote1, color = primary, fontWeight = FontWeight.Medium, maxLines = 1)
        Spacer(Modifier.width(4.dp))
        Box(
            Modifier.size(26.dp).clip(CircleShape).clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Close, contentDescription = closeDescription, tint = primary, modifier = Modifier.size(15.dp))
        }
    }
}

/** 三个依次明灭的小圆点（共享的呼吸节奏，逐个错开相位），替代静态"思考中…"。 */
@Composable
private fun ThinkingDots() {
    val phase = com.xjtu.toolbox.ui.components.rememberLoopPhase()
    val dotColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        repeat(3) { i ->
            Box(
                Modifier
                    .size(7.dp)
                    .graphicsLayer { alpha = com.xjtu.toolbox.ui.components.breath(phase.value, low = 0.25f, offset = i * 0.15f) }
                    .background(dotColor, RoundedCornerShape(50))
            )
        }
    }
}

/**
 * 被定位的推送气泡背景闪两下（#194）。
 * [card]：推送记录里全是助手消息、中间没有用户气泡隔开，每条各包一张卡片，不然会连成一片字。
 */
@Composable
private fun PushFlash(active: Boolean, card: Boolean = false, content: @Composable () -> Unit) {
    val alpha = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(active) {
        if (!active) { alpha.snapTo(0f); return@LaunchedEffect }
        repeat(2) {
            alpha.animateTo(0.16f, androidx.compose.animation.core.tween(260))
            alpha.animateTo(0f, androidx.compose.animation.core.tween(440))
        }
    }
    val color = MiuixTheme.colorScheme.primary
    val cardModifier = if (card) {
        Modifier
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(com.xjtu.toolbox.ui.components.AppCardColor)
            .padding(vertical = 6.dp)
    } else Modifier
    Box(
        Modifier.fillMaxWidth().then(cardModifier).drawBehind {
            if (alpha.value > 0f) drawRoundRect(
                color.copy(alpha = alpha.value),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(16.dp.toPx()),
            )
        }
    ) { content() }
}

/** 思考、工具调用共用的过程小卡：收起时一行摘要，点开看全部。 */
@Composable
private fun AgentTraceCard(
    label: String,
    summary: String,
    accent: Color,
    expandable: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    /** 正在进行：摘要一个字一个字写出来，换下一步时旧的退开。 */
    live: Boolean = false,
    leading: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {},
    details: @Composable () -> Unit = {},
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = com.xjtu.toolbox.ui.components.AppInsetColor,
        modifier = modifier
            .widthIn(max = 340.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .then(if (expandable) Modifier.clickable(onClick = onToggle) else Modifier),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 22.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                leading()
                Text(label, style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Bold, color = accent)
                if (!expanded && live && summary.isNotBlank()) {
                    StreamingText(
                        summary,
                        Modifier.weight(1f),
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        style = MiuixTheme.textStyles.footnote1,
                    )
                } else if (!expanded && summary.isNotBlank()) {
                    Text(
                        summary,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else Spacer(Modifier.weight(1f))
                trailing()
                if (expandable) {
                    Icon(
                        if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (expanded) "收起$label" else "展开$label",
                        modifier = Modifier.size(16.dp),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
            AnimatedVisibility(visible = expanded && expandable) {
                Column(Modifier.padding(top = 6.dp)) { details() }
            }
        }
    }
}
@Composable
private fun ReasoningBar(
    text: String,
    streaming: Boolean = false,
    onNavigate: (AppRoute) -> Unit = {},
    /** 思考过程里也可能带图：取图引擎照样递下去（见 [AgentImageLoader]）。 */
    images: AgentImageLoader = AgentImageLoader.None,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    AgentTraceCard(
        label = "思考",
        summary = text.take(240).collapseWhitespace(),
        accent = MiuixTheme.colorScheme.primary,
        expandable = text.isNotBlank(),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        trailing = {
            Box(Modifier.width(31.dp).height(10.dp), contentAlignment = Alignment.Center) {
                if (streaming) ThinkingDots()
            }
        },
        details = {
            Column(Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                // 流式 Markdown 的未闭合列表、代码块会反复重排；生成时用稳定文本，结束后再排版。
                if (streaming) Text(text, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                else MarkdownText(
                    text = text,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    images = images,
                    onLink = { url -> onNavigate(AppRoute.Browser(url)) },
                    // 和流式阶段的纯文本同一字号，结束时不跳
                    bodyStyle = MiuixTheme.textStyles.body2,
                )
            }
        },
    )
}
private fun toolLabel(msg: ChatMessage) = msg.content.removeSuffix("…").trim()

/** 同一个工具的不同状态文案（「整理结果卡片」/「已整理结果卡片」）归到一起。 */
private fun toolKey(msg: ChatMessage) = toolLabel(msg).removePrefix("已").substringBefore(" · ").trim()
/** 一轮里调用过的工具，收成一张小卡；多个或出错时可展开看每一次。 */
@Composable
private fun ToolCallNote(events: List<ChatMessage>, modifier: Modifier = Modifier) {
    if (events.isEmpty()) return
    val running = events.any { it.isToolCall }
    // 失败后同一工具又调成功了（模型自己改参数重试）：那次失败只是过程，不标红、不进摘要
    val recovered = events.indices.filter { i ->
        events[i].toolError != null && events.drop(i + 1).any { later ->
            later.toolError == null && !later.isToolCall && toolKey(later) == toolKey(events[i])
        }
    }.toSet()
    val hasError = events.indices.any { events[it].toolError != null && it !in recovered }
    var expanded by remember(events.first().timestamp) { mutableStateOf(false) }
    val labels = events.filterIndexed { i, _ -> i !in recovered }.map { toolLabel(it) }.filter { it.isNotBlank() }
    val summary = when {
        running -> labels.lastOrNull().orEmpty()
        hasError -> labels.joinToString(" · ").ifBlank { "调用失败" }
        else -> labels.joinToString(" · ")
    }
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val tint = if (hasError) MiuixTheme.colorScheme.error else muted
    AgentTraceCard(
        label = if (running) "调用中" else "工具",
        summary = summary,
        accent = tint,
        expandable = events.size > 1 || hasError,
        expanded = expanded,
        onToggle = { expanded = !expanded },
        modifier = modifier,
        live = running,
        leading = {
            if (running) {
                CircularProgressIndicator(size = 11.dp, strokeWidth = 1.5.dp)
            } else {
                Icon(Icons.Outlined.Build, contentDescription = null, modifier = Modifier.size(13.dp), tint = tint)
            }
        },
        details = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                events.forEachIndexed { i, event ->
                    val err = event.toolError
                    Text(
                        when {
                            err == null -> toolLabel(event)
                            i in recovered -> "${toolLabel(event)} · 参数有误，已自动重试"
                            else -> "${toolLabel(event)} · $err"
                        },
                        style = MiuixTheme.textStyles.footnote2,
                        color = if (err != null && i !in recovered) MiuixTheme.colorScheme.error else muted,
                    )
                }
            }
        },
    )
}
/** 用户自己的一句。刚说出来的那句把字写出来：一行放得下就一个个飞进来，放不下的由糊变清；写完换回普通文字，能选字。 */
@Composable
private fun UserText(msg: ChatMessage, modifier: Modifier) {
    val style = MiuixTheme.textStyles.body1
    val ink = MiuixTheme.colorScheme.onPrimary
    var spoken by remember(msg.timestamp) { mutableStateOf(VoiceTranscript.take(msg.content)) }
    if (!spoken) {
        Text(msg.content, modifier = modifier, style = style, color = ink)
        return
    }
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val oneLine = remember(msg.content, constraints) {
            measurer.measure(msg.content, style, constraints = Constraints(maxWidth = constraints.maxWidth)).lineCount == 1
        }
        if (oneLine) StreamingText(msg.content, color = ink, style = style, onSettled = { spoken = false })
        else BlurRevealText(msg.content, color = ink, style = style)
    }
}

@Composable
private fun MessageBubble(
    msg: ChatMessage,
    /** 端上资源（附件缩略图要读本地文件，卡片要平面图/存进下载）。 */
    host: AgentHost,
    showReasoning: Boolean,
    onNavigate: (AppRoute) -> Unit,
    canEdit: Boolean = false,
    onEdit: () -> Unit = {},
    toolEvents: List<ChatMessage> = emptyList(),
    /** 这一行是正在生成、还没出正文的最后一行：思考卡上显示跳动的点。 */
    streaming: Boolean = false,
    /** 这一行还在生成，不管出没出正文：没写完的回复不给整条复制。 */
    generating: Boolean = false,
    /** 卡片替用户问一句（如资料卡上点"打开目录"）。 */
    onAskFromWidget: (String) -> Unit = {},
    /** 卡片上的操作（加入日程等）转给工具执行。 */
    onWidgetTool: (suspend (String, String) -> String)? = null,
    onPushPreferences: (() -> Unit)? = null,
) {
    // 与 `:core` 其余几屏同一套写法（`community` / `emptyroom`）：
    // 已废弃的 [LocalClipboardManager] 在共享 UI 里是**唯一**能用的一份（新的 `LocalClipboard`
    // 要平台自己的 `ClipEntry`，Android 那个必须构造 `android.content.ClipData`）。
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    fun copyText(text: String) {
        clipboard.setText(androidx.compose.ui.text.AnnotatedString(text))
        showBriefMessage("已复制")
    }
    when (msg.role) {
        "user" -> {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                // 这条消息还悄悄带了 App 给的上下文：标出来源，用户才知道小岱看到的不只是这一句
                msg.contextLabel?.let { label ->
                    Row(
                        Modifier.padding(bottom = 4.dp)
                            .clip(RoundedCornerShape(50))
                            .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.10f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = null, tint = MiuixTheme.colorScheme.primary, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("附带：$label", style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.primary)
                    }
                }
                if (msg.images.isNotEmpty()) {
                    Row(
                        Modifier.padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        msg.images.forEach { AttachmentThumb(it, host, size = 76.dp) }
                    }
                }
                // 只发图不打字时不画空气泡——一个空的蓝色圆角块看着像渲染坏了。
                if (msg.content.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(20.dp, 6.dp, 20.dp, 20.dp),
                        color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier
                            .widthIn(max = 300.dp)
                            .clip(RoundedCornerShape(20.dp, 6.dp, 20.dp, 20.dp))
                            .then(
                                if (canEdit) Modifier.appCombinedClickable(
                                    onClick = {},
                                    onLongClick = onEdit,
                                ) else Modifier
                            ),
                    ) {
                        val body = @Composable {
                            UserText(msg, Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                        }
                        // 能改的那条长按是编辑，其余的长按选字
                        if (canEdit) body() else SelectionContainer { body() }
                    }
                }
            }
        }
        else -> {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.Start
            ) {
                val showThinking = showReasoning && msg.reasoningContent.isNotBlank() || streaming && msg.content.isBlank()
                // 思考、工具、正文收进一个满宽的白底气泡（不像用户那条限宽），卡片和跳转按钮放在气泡外
                if (showThinking || toolEvents.isNotEmpty() || msg.content.isNotBlank() || onPushPreferences != null) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp, 20.dp, 20.dp, 20.dp))
                            // 统一使用 AppCardColor，与页面其余卡片保持同一层级
                            .background(com.xjtu.toolbox.ui.components.AppCardColor)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        if (showThinking) {
                            ReasoningBar(
                                text = if (showReasoning) msg.reasoningContent else "",
                                streaming = streaming,
                                onNavigate = onNavigate,
                                images = host.images,
                            )
                            if (msg.content.isNotBlank() && toolEvents.isEmpty()) Spacer(Modifier.height(10.dp))
                        }
                        if (toolEvents.isNotEmpty()) {
                            ToolCallNote(
                                toolEvents,
                                Modifier.padding(
                                    top = if (showThinking) 6.dp else 0.dp,
                                    bottom = if (msg.content.isNotBlank()) 10.dp else 0.dp,
                                ),
                            )
                        }
                        if (msg.content.isNotBlank()) {
                            // 长按选字，选多少复制多少（#1144）；整条复制走下面的按钮
                            SelectionContainer {
                                MarkdownText(
                                    text = msg.content,
                                    color = MiuixTheme.colorScheme.onSurface,
                                    modifier = Modifier.fillMaxWidth(),
                                    images = host.images,
                                    onLink = { url ->
                                        onNavigate(AppRoute.Browser(url))
                                    },
                                    reveal = generating,
                                )
                            }
                            if (!generating) {
                                Icon(
                                    Icons.Default.ContentCopy,
                                    contentDescription = "复制整条回复",
                                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier
                                        .align(Alignment.End)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(role = androidx.compose.ui.semantics.Role.Button) { copyText(msg.content) }
                                        .padding(8.dp)
                                        .size(16.dp),
                                )
                            }
                        }
                        onPushPreferences?.let { open ->
                            Text("减少此类推送…", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(6.dp))
                                    .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = open)
                                    .padding(horizontal = 4.dp, vertical = 6.dp))
                        }
                    }
                }
                msg.widgets.forEach { widget ->
                    AgentWidgetView(
                        widget,
                        host,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = if (msg.content.isNotBlank()) 10.dp else 0.dp),
                        // 卡片上点"打开目录"等于替用户问一句，直接走正常发送路径，
                        // 历史、限流、工具预算全都照常。
                        onAsk = onAskFromWidget,
                        onNavigate = onNavigate,
                        onTool = onWidgetTool,
                    )
                }
                if (msg.navSuggestions.isNotEmpty()) {
                    FlowRow(
                        modifier = Modifier.padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // 跳转按钮：主题色淡底 + 箭头，一看就是「点了去那一页」，和普通标签区分开
                        msg.navSuggestions.forEach { (label, route) ->
                            val accent = MiuixTheme.colorScheme.primary
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(accent.copy(alpha = 0.10f))
                                    .clickable { appRouteOf(route)?.let(onNavigate) }
                                    .padding(start = 12.dp, end = 9.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    label,
                                    style = MiuixTheme.textStyles.footnote1,
                                    fontWeight = FontWeight.Medium,
                                    color = accent,
                                )
                                Spacer(Modifier.width(3.dp))
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 页面登记的提议是小岱的口吻（「要我帮你挑出和你有关的通知吗？」），换成用户问的话；没有就问这一页。 */
internal fun pageAsk(hint: String?): String =
    hint?.trim()?.let { Regex("""^要我帮你(.+?)吗[？?]?$""").find(it)?.groupValues?.get(1) }
        ?.let { "帮我" + it.replace("你", "我") }
        ?: "帮我看看这页"
