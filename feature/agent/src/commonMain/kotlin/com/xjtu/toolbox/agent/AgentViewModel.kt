package com.xjtu.toolbox.agent

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.serialization.json.JsonArray
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.checkSessionGuard
import com.xjtu.toolbox.auth.withSessionGuard
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.jsonPrimitive
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.singletonState
import kotlin.time.Clock

/**
 * 聊天消息 UI 模型。
 *
 * @param navSuggestions 本轮涉及的功能页跳转建议，List<Pair<显示文字, [AppRoute.id]>>。
 *   存字符串而不是路由对象：聊天记录要落盘，点按钮时再用 [com.xjtu.toolbox.nav.appRouteOf] 解析回来。
 */
data class ChatMessage(
    val role: String,          // "user" | "assistant" | "tool_event"
    val content: String,
    val isToolCall: Boolean = false,
    val navSuggestions: List<Pair<String, String>> = emptyList(),
    val widgets: List<AgentWidget> = emptyList(),
    val reasoningContent: String = "",
    /** 随这条消息发出的图片，存的是应用私有目录里的压缩件路径。见 [AgentVision]。 */
    val images: List<String> = emptyList(),
    val timestamp: Long = Clock.System.now().toEpochMilliseconds(),
    /**
     * 工具调用失败信息：非 null 时 UI 上对应气泡标红并显示原因。
     * 区分 [isToolCall] 的"执行中转圈"和"执行失败"——避免用户被空提示骗"还在跑"。
     */
    val toolError: String? = null,
    /** 随这条用户消息悄悄发给模型的上下文来自哪（如「学业进度」）；非空时气泡上方标出来。 */
    val contextLabel: String? = null,
    val localOnly: Boolean = false,
)

/**
 * Agent 是否正在思考/生成——底栏小岱的「思考」动画读这里（见 PidaiNavButton）。
 * 与 [AgentViewModel.isLoading] 由同一个 setter 同步；单独拎出来是因为 ViewModel
 * 挂在导航项上，而底栏常驻，需要全局可观察（同 ProactiveBubbleHost 的路子）。
 */
object AgentThinkingHost {
    var isThinking by singletonState { mutableStateOf(false) }
}

class AgentViewModel internal constructor(
    private val host: AgentHost,
    private val writes: kotlinx.coroutines.CoroutineScope,
) : ViewModel(), AgentChatSession {
    constructor(host: AgentHost) : this(host, diskScope)

    private var pageOpener: (suspend (com.xjtu.toolbox.nav.AppRoute) -> Boolean)? = null

    // A new chat gets its ID on first send. The turn guard owns that ID, the binding owns the page.
    internal fun attachPageOpener(open: (com.xjtu.toolbox.nav.AppRoute) -> Boolean): () -> Unit {
        lateinit var bound: suspend (com.xjtu.toolbox.nav.AppRoute) -> Boolean
        bound = { route ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                checkSessionGuard()
                pageOpener === bound && open(route)
            }
        }
        pageOpener = bound
        return { if (pageOpener === bound) pageOpener = null }
    }

    override var externalToolRequest by mutableStateOf<ExternalToolRequest?>(
        null, androidx.compose.runtime.referentialEqualityPolicy(),
    )
        private set
    private var externalToolAnswer: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
    override fun answerExternalTool(allow: Boolean) {
        externalToolAnswer?.complete(allow && binding?.current?.invoke() != false)
    }

    private suspend fun confirmExternalTool(endpoint: String, tool: String, arguments: String, title: String? = null): Boolean =
        ask(ExternalToolRequest(endpoint, tool, arguments, title))

    /** 出网、持久写入的调用（见 [ToolApproval]）：同一个确认弹窗，写清要做什么。 */
    private suspend fun confirmApproval(approval: ToolApproval): Boolean = ask(
        ExternalToolRequest(
            endpoint = "", tool = "", arguments = approval.detail,
            title = approval.title,
            body = approval.detail,
            summary = when (approval.kind) {
                ToolApproval.Kind.OUTBOUND -> "这个网址不在对话里，是小岱自己写的，可能带有对话中的内容。"
                ToolApproval.Kind.PERSISTENT -> "确认后会一直生效（之后的对话和后台任务都会用到），可以在设置里改回。"
                ToolApproval.Kind.LOCAL -> "只记在这台设备上，随时能取消。"
            },
        ),
    )

    private suspend fun ask(request: ExternalToolRequest): Boolean {
        val answer = kotlinx.coroutines.CompletableDeferred<Boolean>()
        externalToolAnswer?.complete(false)
        externalToolAnswer = answer
        externalToolRequest = request
        return try { answer.await() } finally {
            if (externalToolAnswer === answer) {
                externalToolRequest = null
                externalToolAnswer = null
            }
        }
    }

    /** 「我的」学生资料（#721）：个人级字段每次读取都要弹窗确认，写清要读哪些字段。 */
    private suspend fun confirmStudentFields(fields: List<String>): Boolean =
        confirmExternalTool(
            endpoint = "「我的」页学生资料",
            tool = "student_info",
            arguments = fields.joinToString("、"),
            title = "允许小岱读取这些个人信息？",
        )
    companion object {
        /** 只发图没打字时，发给模型的那一句。 */
        private const val IMAGE_ONLY_TEXT = "（见图）"

        /** 所有对话页共用一条写盘队列：同一批文件，一个接一个写。 */
        private val diskScope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default.limitedParallelism(1),
        )

        /** 流式分片合并写入的间隔：约 3 帧，肉眼仍是连续输出，重组和解析次数降一两个数量级。 */
        private const val STREAM_FLUSH_MS = 50L
        /** 见 [AGENT_CONTEXT_EXHAUSTED_MESSAGE]：serve 侧的同一句文案就是它。 */
        const val CONTEXT_EXHAUSTED_MESSAGE = AGENT_CONTEXT_EXHAUSTED_MESSAGE
    }

    override val messages = mutableStateListOf<ChatMessage>()
    override var isLoading by mutableStateOf(false)
        private set

    /** 加载态的唯一写入口：UI 加载与底栏思考动画共用同一信号，不会各走各的。 */
    private fun applyLoading(loading: Boolean) {
        if (isLoading != loading) host.generating(loading)
        isLoading = loading
        AgentThinkingHost.isThinking = loading
    }
    override var errorMessage by mutableStateOf<String?>(null)

    /** 仅在当前账号的 ViewModel 内保留未发送内容。 */
    // null 是尚未发出第一条消息的新对话，不为草稿创建磁盘会话。
    private val savedDrafts = mutableMapOf<String?, AgentInputDraft>()
    override var inputDraft by mutableStateOf(AgentInputDraft())
        private set
    override var draft: String?
        get() = inputDraft.incoming
        set(value) { inputDraft.incoming = value }
    override var draftImages: List<String>
        get() = inputDraft.images
        set(value) { inputDraft.images = value }
    override var draftContext: AgentDraftContext?
        get() = inputDraft.context
        set(value) { inputDraft.context = value }
    /**
     * 上下文耗尽标记。变 true 时 UI 应主动弹窗提醒用户"请新开对话"，
     * 而不是悄悄把输入框禁用 + 文字提示里藏一句。
     */
    override var contextExhausted by mutableStateOf(false)
        private set
    private var lastTotalTokens: Long? = null

    /** contextExhausted 刚刚由 false 变 true 的一次性事件：UI 用 LaunchedEffect 弹窗。 */
    override var contextExhaustedJustTriggered by mutableStateOf(false)
        private set
    override fun consumeContextExhaustedTrigger(): Boolean {
        val v = contextExhaustedJustTriggered
        contextExhaustedJustTriggered = false
        return v
    }

    // ── 多会话状态 ──────────────────────────────────────────────────────
    override val sessions = mutableStateListOf<AgentSession>()
    override var currentSessionId by mutableStateOf<String?>(null)
        private set
    private class SessionBinding(val source: AgentSessionPersistence, val current: () -> Boolean) {
        val store = source.pinned()

        // Written only by the serial disk queue. IDs such as the push log repeat across accounts.
        @kotlin.concurrent.Volatile
        var unwritten: Map<String, StoredConversation> = emptyMap()
    }

    private var binding: SessionBinding? = null
    private val store get() = binding?.takeIf { it.current() }?.store

    // LLM 多轮历史（含 system prompt + 所有轮次），与 messages（UI 专用）独立维护。
    // 保持历史稳定以利用 provider 端 prefix cache：system prompt 只在首轮写入一次。
    private var llmHistory: MutableList<JsonElement> = mutableListOf()

    // AgentToolRegistry 保持在 ViewModel 级别，使 loginFailedAt 冷却状态跨消息保留
    private var tools: AgentTools? = null
    /** 搜索 Key 变了（含开关搜索）就重建：web_search / web_fetch 是否进工具表看它。 */
    private var toolsSearchKey: String? = null
    private var toolsMcpConfig: Triple<Boolean, String, String>? = null
    /** 工具注册表里的 DataCache 构造时绑定账号，换账号必须重建，否则工具读写的是旧账号缓存。 */
    private var toolsAccountId: String? = null
    private var visibleMcpTools: AgentTools? = null
    private var visibleMcpConfig: Triple<Boolean, String, String>? = null
    private var visibleMcpAccountId: String? = null
    private var visibleTurnOwns: (() -> Boolean)? = null

    /**
     * 上一次为补全用户画像联网时的登录态。登录态没变就不再重试，
     * 免得没登录的人每条消息都先干等一轮网络超时。见 [sendMessage]。
     */
    private var userContextProbe: String? = null

    // 当前生成任务，供"停止生成"取消
    private var currentJob: kotlinx.coroutines.Job? = null
    private var currentTurn: ChatTurn? = null
    /** 会话被读过或删过几次，用来判断后台收尾那次存盘还要不要写回去。 */
    private val reads = mutableMapOf<String, Int>()
    /**
     * 轮次代际号：每发起一轮 +1。被新一轮顶掉的旧协程（如「改上一条重发」）cancel 之后
     * 还会跑完自己的 catch / finally，用它判断「我还是不是最新一轮」，不是就别碰共享状态
     * （打断标记、loading、currentJob、待发队列）。不用 `currentJob === 本协程`：
     * viewModelScope 是 Main.immediate，协程体可能在 currentJob 赋值前就开始跑。
     */
    private var turnGeneration = 0
    private data class PendingInput(val text: String, val config: AgentConfig, val annex: String?, val images: List<String>, val contextLabel: String?, val pageTitle: String? = null)
    private val pendingInputs = ArrayDeque<PendingInput>()

    private fun discardPending() {
        while (pendingInputs.isNotEmpty()) host.deleteImageFiles(pendingInputs.removeFirst().images)
    }

    /** 停止正在进行的生成。 */
    override fun stop() { discardPending(); currentJob?.cancel() }

    override fun replaceLastUserAndSend(
        newText: String,
        config: AgentConfig,
        addedImages: List<String>,
    ) {
        val text = newText.trim()
        // 改的是文字，图片和附带的页面内容跟着这条消息一起重发：用户点"改上一条"是想换个问法，
        // 不是想把它们撤回——丢掉会让新问题突然没了上下文。
        val last = messages.lastOrNull { it.role == "user" }
        val keptImages = last?.images.orEmpty()
        if (text.isBlank() && keptImages.isEmpty() && addedImages.isEmpty()) return
        currentJob?.cancel()
        applyLoading(false)
        val annex = last?.contextLabel?.let { AgentAnnex.recover(lastSentText(), last.content.ifBlank { IMAGE_ONLY_TEXT }) }
        dropLastUserTurn()
        sendMessage(text, config, annex, keptImages + addedImages, last?.contextLabel.takeIf { annex != null })
    }

    /** 历史里真正的上一句问话；跳过循环自己插的 user 消息（续写提示、工具读到的图）。没有时为 -1。 */
    private fun lastUserIndex(): Int = llmHistory.indexOfLast { el ->
        val message = el.jsonObject
        message["role"]?.stringValue == "user" && !AgentRunner.isSyntheticUser(message)
    }

    /** 上一句问话发给模型的原文，时间行和附注都在里面。 */
    private fun lastSentText(): String = when (val content = llmHistory.getOrNull(lastUserIndex())?.jsonObject?.get("content")) {
        is JsonPrimitive -> content.content
        is JsonArray -> content.firstNotNullOfOrNull { (it as? JsonObject)?.get("text")?.stringValue }.orEmpty()
        else -> ""
    }

    private fun dropLastUserTurn() {
        val uiIdx = messages.indexOfLast { it.role == "user" }
        if (uiIdx >= 0) {
            while (messages.size > uiIdx) messages.removeAt(messages.lastIndex)
        }
        val lastUser = lastUserIndex()
        if (lastUser >= 0) llmHistory = llmHistory.take(lastUser).toMutableList()
        persist()
    }

    private fun settleToolAt(index: Int, success: Boolean, err: String?) {
        if (index !in messages.indices) return
        val bubble = messages[index]
        if (bubble.role != "tool_event") return
        messages[index] = bubble.copy(
            isToolCall = false,
            content = if (success) agentCompleteToolLabel(bubble.content) else bubble.content,
            toolError = if (success) null else (err ?: bubble.toolError),
        )
    }

    /** 修复历史完整性：见 [agentSanitizeHistory]（两端同一份判据）。 */
    private fun sanitizeHistory() {
        llmHistory = agentSanitizeHistory(llmHistory)
    }

    // ── 会话管理 ────────────────────────────────────────────────────────

    /**
     * 绑定持久化存储并加载会话列表。同一账号只做一次；换了账号要重来，
     * 不然上一个账号的对话还摆在屏幕上，再发一条就整段写进新账号的目录。
     */
    override fun bind(store: AgentSessionPersistence) {
        val previous = binding
        if (previous != null && previous.source === store && previous.current()) return
        val epoch = AccountContext.switchEpoch
        val account = AccountContext.activeAccountId
        val hostCurrent = host.captureConfigOwner()
        val owner = SessionBinding(store) {
            AccountContext.switchEpoch == epoch && AccountContext.activeAccountId == account && hostCurrent()
        }
        ++turnGeneration
        currentJob?.cancel()
        currentJob = null
        externalToolAnswer?.complete(false)
        externalToolAnswer = null
        externalToolRequest = null
        applyLoading(false)
        clearDrafts()
        binding = owner
        currentSessionId = null
        messages.clear(); llmHistory = mutableListOf(); userContextProbe = null
        tools = null; visibleMcpTools = null; visibleMcpConfig = null; visibleMcpAccountId = null
        // 清空会话只看索引里的标记，不逐份读正文（历史多、对话长时首屏要读几百 KB）
        val listed = if (owner.current()) owner.store.list().takeIf { owner.current() }.orEmpty() else emptyList()
        val empties = listed.filter { it.empty && it.id != AgentPushFocus.SESSION_ID && !it.locked }.map { it.id }
        sessions.clear()
        sessions.addAll(listed.filterNot { it.id in empties })
        if (empties.isNotEmpty()) onDisk(owner.store) { empties.forEach { owner.store.delete(it) } }
        // 每次打开都是首屏；上次的对话由首屏最上面那一条接回去
        newSession()
    }

    override fun newSession() = startChat(material = false)

    override fun newMaterialSession() = startChat(material = true)

    private fun startChat(material: Boolean) {
        discardPending()
        moveDraft(null, material)
        if (store == null) return
        leaveTurn()   // 取消进行中的生成，避免写入新会话造成错乱
        currentSessionId = null
        messages.clear(); llmHistory = mutableListOf(); tools = null; visibleMcpTools = null; visibleMcpConfig = null; visibleMcpAccountId = null; errorMessage = null
        lastTotalTokens = null; contextExhausted = false; contextExhaustedJustTriggered = false
        refreshSessions()
    }

    override fun switchSession(id: String) {
        if (id == currentSessionId && messages.isNotEmpty()) return
        loadSession(id)
    }

    private fun loadSession(id: String) {
        val store = store ?: return
        // 还排在写盘队列里没落地的那份比盘上的新
        val convo = binding?.unwritten?.get(id) ?: store.load(id) ?: return
        discardPending()
        leaveTurn()   // 切换前停掉旧生成，避免两个会话内容串台
        reads[id] = (reads[id] ?: 0) + 1
        moveDraft(id)
        currentSessionId = id
        messages.clear()
        convo.messages.forEach { m ->
            messages.add(ChatMessage(
                role = m.role,
                content = m.content,
                navSuggestions = m.nav.mapNotNull { if (it.size >= 2) it[0] to it[1] else null },
                widgets = m.widgets.orEmpty().mapNotNull { storedToWidget(it) },
                reasoningContent = m.reasoningContent.orEmpty(),
                // 图片文件可能已被清掉（清缓存、换账号），这里只过滤掉不存在的，
                // 气泡少显示一张图，比留个破图标好。
                images = m.images.orEmpty().filter { path -> host.imageFileExists(path) },
                timestamp = m.timestamp ?: Clock.System.now().toEpochMilliseconds(),
                isToolCall = false,
                toolError = m.toolError,
                contextLabel = m.contextLabel,
                localOnly = m.localOnly,
            ))
        }
        llmHistory = runCatching {
            AgentAnthropicFormat.withoutNativeHistory(AppJson.parseToJsonElement(convo.llmHistory).jsonArray).toMutableList()
        }.getOrDefault(mutableListOf())
        lastTotalTokens = convo.lastTotalTokens
        contextExhausted = convo.contextExhausted
        contextExhaustedJustTriggered = false
        // 落盘的 system prompt 原样沿用，缺了才在下一轮生成（见 sendMessage）
        tools = null; visibleMcpTools = null; visibleMcpConfig = null; visibleMcpAccountId = null; errorMessage = null
    }

    /**
     * 离开正在生成的这一轮。已出的半截回答先存回原对话；这一轮收完尾（Runner 把已经做完的工具写进历史）再存一次，
     * 不然回来只剩问题，模型也不知道日程、待办已经建过。
     */
    private fun leaveTurn() {
        val job = currentJob
        val turn = currentTurn
        currentTurn = null
        if (isLoading && job != null) turn?.detach(job)
        job?.cancel()
        applyLoading(false)
    }

    private fun release(draft: AgentInputDraft) {
        host.deleteImageFiles(draft.images + draft.attachments.value)
    }

    private fun moveDraft(next: String?, material: Boolean = false) {
        val id = currentSessionId
        if (id == null && next == null && !material) release(inputDraft)
        else if (inputDraft.hasContent()) savedDrafts[id] = inputDraft.resume()
        inputDraft = if (material) AgentInputDraft() else savedDrafts.remove(next) ?: AgentInputDraft()
    }

    private fun clearDrafts() {
        savedDrafts.values.forEach(::release)
        savedDrafts.clear()
        release(inputDraft)
        inputDraft = AgentInputDraft()
    }

    override fun onCleared() {
        discardPending()
        clearDrafts()
        super.onCleared()
    }

    override fun reloadSession(id: String): Boolean {
        val store = store ?: return false
        if (isLoading || (binding?.unwritten?.get(id) == null && store.load(id) == null)) return false
        refreshSessions()
        loadSession(id)
        return currentSessionId == id
    }

    override fun deleteSession(id: String) {
        val store = store ?: return
        // 和写盘排在同一队：先删再被还没写完的那次存回来，会话就「删不掉」
        sessions.removeAll { it.id == id }
        reads[id] = (reads[id] ?: 0) + 1
        onDisk(store) {
            store.delete(id)
        }
        if (currentSessionId == id) {
            // 正在生成的也不要了：先放开当前会话再取消，这一轮收尾时才不会把它又存回去
            currentSessionId = null
            currentJob?.cancel(); applyLoading(false)
            val next = sessions.firstOrNull()
            if (next != null) switchSession(next.id)
            if (currentSessionId == id || currentSessionId == null) newSession()
        }
        savedDrafts.remove(id)?.let(::release)
    }

    override fun renameSession(id: String, title: String) {
        val store = store ?: return
        // 手动改名也先遮挡再截断：标题进会话索引，不能带已登记的个人明文（#721 CodeRabbit）
        val clean = StudentInfoMasking.mask(title.trim()).take(40).ifEmpty { return }
        updateListed(id) { it.copy(title = clean, locked = true, aiTitled = false) }
        onDisk(store) { store.rename(id, clean) }
    }

    private fun refreshSessions() {
        val store = store ?: return
        onDisk(store) { }
    }

    /**
     * 写盘队列：遮挡、序列化、写文件一个接一个在后台跑，不占主线程；页面关掉也会写完。
     * 每次跑完在主线程刷新会话列表；写失败提示一句，内存里的对话不动，下一次写盘会整份再写。
     */
    private fun onDisk(store: AgentSessionPersistence, onWritten: () -> Unit = {}, work: suspend () -> Unit) {
        val owner = binding ?: return
        if (owner.store !== store) return
        writes.launch {
            if (!owner.current()) return@launch
            val failure = runCatching { work() }.exceptionOrNull()
            if (!owner.current()) return@launch
            val listed = runCatching { store.list() }.getOrNull()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (binding !== owner || !owner.current()) return@withContext
                listed?.let { fresh -> sessions.clear(); sessions.addAll(fresh) }
                if (failure != null) errorMessage = "对话没保存成功（${failure.message ?: "存储不可用"}），内容还在，下次会再存"
                else onWritten()
            }
        }
    }

    /** 先改内存里的会话列表（界面立刻变），盘上那份由写盘队列跟上。 */
    private fun updateListed(id: String, change: (AgentSession) -> AgentSession) {
        val i = sessions.indexOfFirst { it.id == id }
        if (i >= 0) sessions[i] = change(sessions[i])
    }

    /** 标题锁没锁，按内存里的会话列表判（列表随每次写盘刷新）。 */
    private fun titleLocked(id: String) = sessions.firstOrNull { it.id == id }?.locked == true

    /** llmHistory 存盘前在 JSON 树里逐个遮挡字符串值：值里带换行时序列化成 \n，事后对整串做字面替换会漏掉（#721）。 */
    private fun maskJsonTree(element: JsonElement): JsonElement = when (element) {
        is JsonPrimitive -> when {
            !element.isString -> element
            else -> {
                val masked = StudentInfoMasking.mask(element.content)
                // 工具调用的 arguments 本身是内嵌 JSON 字符串：里面的值带着转义引号，
                // 解析出来逐节点遮挡，字面替换够不到转义形态
                val embedded = runCatching { AppJson.parseToJsonElement(masked) }.getOrNull()
                if (embedded is JsonObject || embedded is JsonArray) JsonPrimitive(maskJsonTree(embedded).toString())
                else JsonPrimitive(masked)
            }
        }
        is JsonArray -> JsonArray(element.map { maskJsonTree(it) })
        is JsonObject -> JsonObject(element.mapValues { (_, v) -> maskJsonTree(v) })
        else -> element
    }

    /**
     * 把当前会话写盘。保留 tool_event 工具调用记录（下次进入不丢）；标题已锁定时不自动覆盖。
     * 主线程只取快照，遮挡和写文件在写盘队列里做（见 [onDisk]）。
     */
    private fun persist(
        id: String? = currentSessionId,
        shot: List<ChatMessage> = messages.toList(),
        rawHistory: List<JsonElement> = llmHistory,
        tokens: Long? = lastTotalTokens,
        exhausted: Boolean = contextExhausted,
    ) {
        val store = store ?: return
        id ?: return
        val owner = binding ?: return
        val history = AgentAnthropicFormat.withoutNativeHistory(rawHistory)
        val lockedTitle = sessions.firstOrNull { it.id == id }?.takeIf { it.locked }?.title
        var merged = false
        lateinit var convo: StoredConversation
        onDisk(store, onWritten = { if (merged && currentSessionId == id) reloadSession(id) }) {
            val stored = shot.map {
                // 会话存档里个人级学生信息存遮挡值（#721）：明文只在当前对话里活着
                StoredMessage(
                    it.role,
                    StudentInfoMasking.mask(it.content),
                    it.navSuggestions.map { p -> listOf(p.first, p.second) },
                    it.widgets.map { widget -> widget.toStored() },
                    it.reasoningContent.takeIf { reasoning -> reasoning.isNotBlank() }?.let { reasoning -> StudentInfoMasking.mask(reasoning) },
                    it.timestamp,
                    it.toolError,
                    it.images.takeIf { images -> images.isNotEmpty() },
                    it.contextLabel,
                    it.localOnly,
                )
            }
            // 锁定标题可能登记在个人值进遮挡表之前，复用时也要过一遍遮挡（#721 CodeRabbit）
            val title = lockedTitle?.let { StudentInfoMasking.mask(it) } ?: deriveTitle(shot)
            convo = StoredConversation(stored, maskJsonTree(history).toString(), tokens, exhausted)
            if (!owner.current()) return@onDisk
            owner.unwritten = owner.unwritten + (id to convo)
            try {
                if (id != AgentPushFocus.SESSION_ID) store.save(id, convo, title)
                // 推送记录：生成期间后台可能追加了推送，并回后再重读，免得整段覆盖掉
                else store.update(id, title) { disk -> mergeAppendedPushes(disk, convo).also { merged = it !== convo } }
            } finally {
                if (owner.unwritten[id] === convo) owner.unwritten = owner.unwritten - id
            }
        }
    }

    /**
     * user 消息开头的实时标签（时间、教学周、节次、当前模型），见 [AgentNowTag]：一段对话里会变，
     * 所以不放进只生成一次的系统提示；和上一次带的没差别时不再带。
     */
    private fun nowTag(model: String): String? =
        AgentNowTag.next(nowOnCampus(), host.termWeek(), model, AgentNowTag.lastIn(llmHistory))

    /** 正在起标题的会话：发出时起一次，首轮结束再兜一次，同一时间只发一个请求。 */
    private val titling = mutableSetOf<String>()

    /**
     * 用 AI 把对话总结成简短标题（仿 opencode）；用户已改名则不动。
     * 只看第一条消息、一发出就起：不等回复，侧栏马上有标题，输入短、结果也稳。没起成就留着首条消息截断的那个。
     */
    private fun maybeAutoTitle(config: AgentConfig) {
        val store = store ?: return
        val id = currentSessionId ?: return
        if (titleLocked(id) || id in titling) return
        if (messages.count { it.role == "user" } != 1) return
        val firstUser = messages.firstOrNull { it.role == "user" }?.content?.trim().orEmpty()
        if (firstUser.isBlank()) return
        val current = host.captureSession()
        titling += id
        viewModelScope.launch {
            try {
                val title = withSessionGuard(current) { host.generateTitle(config, firstUser, "") }
                    ?.takeIf { it.isNotBlank() }
                    ?: return@launch
                if (current() && this@AgentViewModel.store === store && !titleLocked(id)) {
                    val masked = StudentInfoMasking.mask(title)
                    // 期间用户可能已手动改名：写盘那一刻再按盘上的锁判一次
                    onDisk(store) { if (!store.isLocked(id)) store.rename(id, masked, lock = true, ai = true) }
                }
            } finally {
                titling -= id
            }
        }
    }

    /**
     * [AgentRetitle] 工具落地。用户在对话里明确要改（[byUser]）就照改，并当作用户自己定的名字，之后不再自动改；
     * 模型自发改名时，用户手动改过名的会话一律拒绝。
     */
    private fun retitleSession(id: String, raw: String, byUser: Boolean): String {
        val store = store ?: return ToolReply.failed("rename", "no_store")
        val listed = sessions.firstOrNull { it.id == id }
        if (!byUser && listed != null && listed.locked && !listed.aiTitled) return "error: user_renamed; 用户改过标题，不要自己改；用户明确要求时再改"
        // 先遮挡再截断：11 位手机号截成前 10 位就匹配不上登记表了（#721 CodeRabbit）
        val title = sanitizeAgentTitle(StudentInfoMasking.mask(raw.trim()), "", AGENT_TITLE_MAX_CHARS).ifBlank { return ToolReply.missing("title") }
        updateListed(id) { it.copy(title = title, locked = true, aiTitled = !byUser) }
        onDisk(store) { store.rename(id, title, lock = true, ai = !byUser) }
        return "ok: renamed; title: $title"
    }

    /** 标题取首条用户消息（按会话标题的上限截断），无则默认。首条消息里可能带个人值，写索引前先遮挡。 */
    private fun deriveTitle(shot: List<ChatMessage> = messages): String {
        val firstUser = shot.firstOrNull { it.role == "user" }?.content?.trim().orEmpty()
        return when {
            firstUser.isBlank() -> AGENT_SESSION_DEFAULT_TITLE
            else -> sanitizeAgentTitle(StudentInfoMasking.mask(firstUser), AGENT_SESSION_DEFAULT_TITLE, AGENT_TITLE_MAX_CHARS)
        }
    }

    override fun sendMessage(
        userText: String,
        config: AgentConfig,
        /** 不进聊天气泡，只进发给模型的 user 消息（默认值写在 [AgentChatSession] 那条接口上）。 */
        llmAnnex: String?,
        /** 随消息发送的图片路径，见 [AgentVision.attach]。 */
        images: List<String>,
        contextLabel: String?,
    ) {
        val current = binding?.current ?: host.captureSession()
        if (!current()) return
        val accountEpoch = AccountContext.switchEpoch
        // 只发图不打字是合理的（「这是什么」），所以有图时允许正文为空。
        if (userText.isBlank() && images.isEmpty()) return
        if (isLoading) {
            pendingInputs.addLast(PendingInput(userText, config, llmAnnex, images, contextLabel))
            currentJob?.cancel()
            return
        }
        if (contextExhausted) {
            errorMessage = CONTEXT_EXHAUSTED_MESSAGE
            return
        }
        val newChat = currentSessionId == null
        if (newChat) currentSessionId = runCatching { store?.create()?.id }.getOrElse {
            errorMessage = "对话没法保存（${it.message ?: "存储不可用"}），这段对话关掉就没了"
            null
        }
        AgentUsage.message(newChat)
        errorMessage = null
        // 带了上下文却没说来源的（提醒气泡、外部入口），也要标出来：用户该知道这条不只是他打的那句
        val label = if (host.visibleChatTransport != null) null
            else contextLabel ?: if (!llmAnnex.isNullOrBlank()) "App 快照" else null
        messages.add(ChatMessage("user", userText, images = images, contextLabel = label))
        persist()
        maybeAutoTitle(config)
        applyLoading(true)

        val pageTitle = com.xjtu.toolbox.ui.components.PidaiPageContext.title()
        val turn = ChatTurn(PendingInput(userText, config, llmAnnex, images, contextLabel, pageTitle), current, accountEpoch)
        currentTurn = turn
        currentJob = viewModelScope.launch { turn.run(this) }
    }

    private fun toolsFor(config: AgentConfig): AgentTools {
        // 首次调用时初始化，此后复用（loginFailedAt 冷却状态得以保留）
        val accountNow = com.xjtu.toolbox.account.AccountContext.activeAccountId
        val mcpConfig = Triple(config.mcpEnabled, config.mcpEndpoint, config.mcpToken)
        if (toolsSearchKey != config.webSearchKey || toolsAccountId != accountNow || toolsMcpConfig != mcpConfig) {
            tools = null
            toolsMcpConfig = mcpConfig
            toolsSearchKey = config.webSearchKey
            toolsAccountId = accountNow
        }
        // 工具层与传输层都是**端装配**（见 `:feature:agent` 的 [AgentHost]）：`:app` 交取数那些
        // `*Api` + Android 能力，桌面交它能取到的那部分。没接的端 `honored` 为空，
        // 那几档就不会画给模型（见 `AgentCapability`）。
        return tools ?: CompositeAgentTools(host.interactiveTools(config),
            buildList {
                if (config.mcpEnabled && host.supportsMcp) add(host.mcpTools(config, ::confirmExternalTool))
                add(host.studentInfoTools(config, ::confirmStudentFields))
            }
        ).also { tools = it }
    }

    private fun visibleMcpToolsFor(config: AgentConfig): AgentTools? {
        if (!config.mcpEnabled || !host.supportsMcp) {
            visibleMcpTools = null
            visibleMcpConfig = null
            visibleMcpAccountId = null
            return null
        }
        val accountNow = AccountContext.activeAccountId
        val mcpConfig = Triple(config.mcpEnabled, config.mcpEndpoint, config.mcpToken)
        if (visibleMcpConfig != mcpConfig || visibleMcpAccountId != accountNow) {
            visibleMcpTools = null
            visibleMcpConfig = mcpConfig
            visibleMcpAccountId = accountNow
        }
        return visibleMcpTools ?: host.mcpTools(config) { endpoint, tool, arguments ->
            val guard = visibleTurnOwns ?: return@mcpTools false
            if (!guard()) return@mcpTools false
            confirmExternalTool(endpoint, tool, arguments) && guard()
        }.takeUnless { it === AgentTools.None }?.also { visibleMcpTools = it }
    }

    private inner class ChatTurn(
        private val input: PendingInput,
        private val current: () -> Boolean,
        private val accountEpoch: Long,
    ) {
        private val turnSid = currentSessionId
        private var reviewedReply = false
        private val turnGen = ++turnGeneration
        private val config get() = input.config
        private fun isLatestTurn() = turnGen == turnGeneration
        private var mfaBubbleIdx = -1
        private var mfaJob: kotlinx.coroutines.Job? = null
        private var streamIdx = -1   // 流式回答气泡的下标，首个 delta 到达时创建

        // 流式分片先攒着，按 STREAM_FLUSH_MS 合并写进 messages。以前每个分片都
        // `content + frag` 整串拼接一次、触发一次重组、MarkdownText 再把全文重新解析一遍，
        // 长回复在快模型上是 O(n²)，气泡明显掉帧。全部回调都在主线程，无需加锁。
        private val pendingContent = StringBuilder()
        private val pendingReasoning = StringBuilder()
        private var flushJob: kotlinx.coroutines.Job? = null
        private fun flushStream() {
            flushJob?.cancel()
            flushJob = null
            if (pendingContent.isEmpty() && pendingReasoning.isEmpty()) return
            // 被新一轮顶掉后 streamIdx 可能已指向新一轮的气泡，残留分片直接丢掉
            if (current() && currentSessionId == turnSid && isLatestTurn() && streamIdx in messages.indices) {
                val m = messages[streamIdx]
                messages[streamIdx] = m.copy(
                    content = m.content + pendingContent,
                    reasoningContent = m.reasoningContent + pendingReasoning,
                )
            }
            pendingContent.setLength(0)
            pendingReasoning.setLength(0)
        }
        private fun scheduleFlush() {
            if (flushJob != null) return
            flushJob = viewModelScope.launch {
                kotlinx.coroutines.delay(STREAM_FLUSH_MS)
                flushJob = null   // 先置空，flushStream 里的 cancel 不会取消到自己
                flushStream()
            }
        }
        private fun ensureStreamBubble() {
            if (streamIdx < 0) {
                messages.add(ChatMessage("assistant", "", localOnly = reviewedReply))
                streamIdx = messages.lastIndex
            }
        }
        private val toolBubbleIndices = mutableListOf<Int>()
        private var turnUserMsg: JsonElement? = null
        /** 按给定的「此刻」一行拼出这条 user 消息，由 [appendUserMessage] 填好。 */
        private var userMessage: (nowFacts: String?) -> JsonObject = { error("还没有 user 消息") }
        private fun markBubbleInterrupted(marker: String) {
            if (streamIdx in messages.indices) {
                val previous = messages[streamIdx]
                messages[streamIdx] = previous.copy(content = previous.content.trimEnd().let { if (it.isEmpty()) marker else "$it\n\n$marker" })
            } else messages.add(ChatMessage("assistant", marker))
        }
        private fun markInterrupted(marker: String) {
            if (currentSessionId != turnSid) return
            markBubbleInterrupted(marker)
            // 初始化、认证阶段也可能中断，尚未进入 Runner 时补一个普通 assistant 状态。
            val lastRole = llmHistory.lastOrNull()?.jsonObject?.get("role")?.stringValue
            if (lastRole == "user" && llmHistory.lastOrNull() === turnUserMsg) {
                llmHistory.add(buildJsonObject { put("role", "assistant"); put("content", marker) })
            }
        }

        /** 用户切走或新建对话：截下这段对话存回原处，之后这一轮不再碰界面。 */
        fun detach(job: kotlinx.coroutines.Job) {
            val sid = turnSid ?: return
            if (currentSessionId != sid || !isLatestTurn() || !current() || AccountContext.switchEpoch != accountEpoch) return
            flushStream()
            toolBubbleIndices.forEach { settleToolAt(it, false, "已中断") }
            toolBubbleIndices.clear()
            clearMfaBubble()
            val marker = "[用户打断]"
            markBubbleInterrupted(marker)
            turnGeneration++
            val shot = messages.toList()
            val history = llmHistory
            // 收尾那次存盘时界面已经是别的对话了，这两样也得现在截下
            val tokens = lastTotalTokens
            val exhausted = contextExhausted
            val read = reads[sid]
            // 还没有回答时补一个中断状态。只补在存盘的那份里：Runner 收尾时还要往原来的列表接着写
            fun settled() = history.toList().let {
                val userMsg = turnUserMsg
                if (userMsg != null && it.lastOrNull() === userMsg) it + buildJsonObject { put("role", "assistant"); put("content", marker) } else it
            }
            persist(sid, shot, settled(), tokens, exhausted)
            job.invokeOnCompletion {
                // 已经回到这段对话、删了它，或换了账号：不再覆盖。取消可能当场就收完尾，这时 currentSessionId 还没换，不能拿它判断
                if (reads[sid] == read && AccountContext.switchEpoch == accountEpoch && current()) {
                    persist(sid, shot, settled(), tokens, exhausted)
                }
            }
        }

        suspend fun run(scope: kotlinx.coroutines.CoroutineScope) {
            try {
                if (!current()) throw StaleSessionOperation()
                val visible = host.visibleChatTransport
                val runner: AgentRunner
                val reply: String
                if (visible != null) {
                    if (!isLatestTurn() || currentSessionId != turnSid) throw StaleSessionOperation()
                    val transcript = AgentVision.visibleChatHistory(messages, AgentVision.supportsVision(config))
                    require(transcript.lastOrNull()?.jsonObject?.get("role")?.stringValue == "user") { "请重新输入问题" }
                    val sources = host.academicQueries
                    fun ownsTurn() = current() && isLatestTurn() && currentSessionId == turnSid &&
                        (sources == null || host.academicQueries === sources)
                    val turnOwner: () -> Boolean = ::ownsTurn
                    suspend fun reviewAndApprove(body: String): Boolean {
                        if (!ownsTurn()) return false
                        val destination = config.effectiveBaseUrl.substringAfter("://").substringBefore('/').substringAfterLast('@')
                        val allowed = ask(ExternalToolRequest(
                            endpoint = destination, tool = if (sources == null) "mcp" else "academic", arguments = body,
                            title = "发送本次查询结果？",
                            summary = "以下内容将随本轮对话发送给 ${config.effectiveModel}（$destination）。拒绝将停止本轮请求。",
                            body = body,
                        ))
                        if (allowed && ownsTurn()) {
                            reviewedReply = true
                            return true
                        }
                        return false
                    }
                    val reviewed: AgentTools = if (sources == null) AgentTools.None
                        else ReviewedAcademicTools(sources, turnOwner, pageOpener, ::reviewAndApprove)
                    val extras = buildList {
                        addAll(host.visibleExtraTools(config, turnOwner))
                        visibleMcpToolsFor(config)?.let(::add)
                    }
                    val activeTools: AgentTools = if (extras.isEmpty()) {
                        reviewed
                    } else {
                        val combined = CompositeAgentTools(reviewed, extras)
                        object : AgentTools by combined, ToolResultReview {
                            override suspend fun execute(name: String, argsJson: String): String {
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                if (!ownsTurn()) throw StaleSessionOperation()
                                val result = try {
                                    combined.execute(name, argsJson)
                                } catch (failure: Exception) {
                                    failure.checkAgentSessionFailure()
                                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                    if (!ownsTurn()) throw StaleSessionOperation()
                                    throw failure
                                }
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                if (!ownsTurn()) throw StaleSessionOperation()
                                return result
                            }

                            override suspend fun beforeSend(history: List<JsonElement>) {
                                if (reviewed is ToolResultReview) {
                                    reviewed.beforeSend(history)
                                    return
                                }
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                if (!ownsTurn()) throw StaleSessionOperation()
                                val results = history.mapNotNull { element ->
                                    val message = element.jsonObject
                                    if (message["role"]?.jsonPrimitive?.content != "tool") return@mapNotNull null
                                    message.getValue("content").jsonPrimitive.content
                                }
                                if (results.isEmpty()) return
                                if (!reviewAndApprove(results.joinToString("\n\n"))) {
                                    throw kotlinx.coroutines.CancellationException("已取消发送查询结果")
                                }
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                if (!ownsTurn()) throw StaleSessionOperation()
                            }
                        }
                    }
                    visibleTurnOwns = turnOwner
                    runner = AgentRunner(activeTools, visible, host::imageDataUri)
                    try {
                        reply = withSessionGuard(turnOwner) {
                            visiblePersonaSystemMessage(
                                supportsPersona = host.supportsPersona,
                                ownsTurn = turnOwner,
                                configPersona = config.persona,
                                hostPersona = host::personaPrompt,
                            )?.let { transcript.add(0, it) }
                            runAgent(runner, null, transcript)
                        }
                    } finally {
                        if (visibleTurnOwns === turnOwner) visibleTurnOwns = null
                        transcript.clear()
                    }
                } else {
                    val registry = toolsFor(config)
                    runner = AgentRunner(registry, host.transport(), host::imageDataUri)
                    // 问题一发出就进模型历史并落盘：之后画像联网、请求出错或进程被杀，下次打开这句问话都还在上下文里
                    val retitle = appendUserMessage()
                    persist(turnSid)
                    attachNowFacts()
                    prepareSystemPrompt(registry)
                    mfaJob = host.mfaRequests?.let { flow -> scope.launch { flow.collect(::onMfaRequest) } }
                    reply = withSessionGuard(current) { runAgent(runner, retitle) }
                }
                if (!current()) throw StaleSessionOperation()
                complete(runner, reply)
            } catch (e: kotlinx.coroutines.CancellationException) {
                interrupted(e)
                throw e
            } catch (e: Exception) {
                reportFailure(e)
            } finally {
                finish()
            }
        }

        private suspend fun prepareSystemPrompt(registry: AgentTools) {
            // 同一提示版本在会话内复用，升级提示规则时替换旧版本。
            // 名字、偏好和画像的普通变更从新会话生效；时间和模型走每条消息头。
            val hasSystem = llmHistory.size > 0 && runCatching {
                llmHistory[0].jsonObject.get("role")?.stringValue == "system" &&
                    AgentPrompt.isCurrent(llmHistory[0].jsonObject.get("content")?.stringValue.orEmpty())
            }.getOrDefault(false)
            if (!hasSystem) {
                // 联网补齐姓名/学院只在登录态变过之后再试：没登录时每个新对话都去撞一次网络，
                // 只会让第一条消息先干等一轮超时。
                val loginKey = host.loginKey
                val allowProfileNetwork = userContextProbe != loginKey
                if (allowProfileNetwork) userContextProbe = loginKey
                val systemPrompt = AgentPrompt.build(
                    assistantName = config.effectiveName,
                    userContext = withSessionGuard(current) {
                        registry.userContext(allowNetwork = allowProfileNetwork).also { checkSessionGuard() }
                    },
                    memoryBlock = registry.memoryBlock(),
                    persona = config.persona.ifBlank { host.personaPrompt() },
                )
                // system 必须待在第 0 位：整段历史是 provider 端 prefix cache 的比对前缀
                val rebuilt = mutableListOf<JsonElement>()
                rebuilt.add(buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                (0 until llmHistory.size)
                    .map { llmHistory[it] }
                    .filterNot { el ->
                        runCatching { el.jsonObject.get("role")?.stringValue == "system" }
                            .getOrDefault(false)
                    }
                    .forEach { rebuilt.add(it) }
                llmHistory = rebuilt
            }
        }

        /**
         * 把「此刻」那一行（[AgentNowFacts]）补进刚发出的这条消息。要读本机缓存，放在消息落盘之后：
         * 这时被打断，丢的只是这一行，不是用户的话。
         */
        private suspend fun attachNowFacts() {
            if (!host.knowsNow) return
            if (!config.tellNow) {
                for (i in llmHistory.indices) llmHistory[i] = AgentNowFacts.without(llmHistory[i])
                return
            }
            val facts = withContext(host.io) { runCatching { host.nowFacts(nowOnCampus()) }.getOrNull() }
            if (!current()) throw StaleSessionOperation()
            val line = AgentNowFacts.next(facts, AgentNowFacts.lastIn(llmHistory)) ?: return
            val at = llmHistory.indexOfLast { it === turnUserMsg }
            if (at < 0) return
            llmHistory[at] = userMessage(line).also { turnUserMsg = it }
        }

        private fun appendUserMessage(): ((String, Boolean) -> String)? {
            val llmAnnex = input.annex
            val images = input.images
            val userText = input.text
            // 每条 user 消息携带实时时间，杜绝"今天/明天"按会话起始日的陈旧判断。
            // annex 只给模型看、不进气泡，自带说明（见 AgentAnnex）。
            // 改标题工具（#484）：除推送会话外每轮都给，工具列表前后不变，不破坏前缀缓存；
            // 能不能改在执行时判（retitleSession）。当前标题跟着实时标签走，模型才知道话题跳没跳
            val retitleTitle = turnSid?.takeIf { it != AgentPushFocus.SESSION_ID }
                ?.let { sid -> sessions.firstOrNull { it.id == sid } }
                ?.let { session ->
                    // 编辑首条提问时，磁盘队列可能还没更新标题，不能把撤回的原文拼入新请求。
                    if (!session.locked && lastUserIndex() < 0) AGENT_SESSION_DEFAULT_TITLE else session.title
                }
            val retitle: ((String, Boolean) -> String)? =
                if (retitleTitle != null && turnSid != null) { raw, byUser -> retitleSession(turnSid, raw, byUser) } else null
            val tag = nowTag(config.effectiveModel)
            val title = retitleTitle?.takeIf { it != AgentRetitle.lastIn(llmHistory) }
            val head = when {
                title == null -> tag
                tag == null -> "[" + AgentRetitle.tag(title).removePrefix(" · ") + "]"
                else -> tag.removeSuffix("]") + AgentRetitle.tag(title) + "]"
            }
            // 没带快照的消息只交代用户发送时所在页面（换了页才说），内容由模型自己用 read_current_page 取
            val annex = llmAnnex?.takeIf { it.isNotBlank() }
                ?: input.pageTitle?.takeIf { it != AgentAnnex.lastPageIn(llmHistory) }?.let(AgentAnnex::where)
            userMessage = { nowFacts ->
                val llmUser = buildString {
                    if (head != null) append(head).append('\n')
                    if (nowFacts != null) append(nowFacts).append('\n')
                    if (annex != null) {
                        append(annex.trim())
                        append("\n\n")
                    }
                    append(userText.ifBlank { IMAGE_ONLY_TEXT })
                }
                buildJsonObject {
                    put("role", "user")
                    // 无图时这里仍是纯字符串，历史结构和以前完全一致。
                    put("content", AgentVision.userContent(llmUser, images))
                }
            }
            val userMsg = userMessage(null)
            turnUserMsg = userMsg
            llmHistory.add(userMsg)
            sanitizeHistory()   // 自愈：清掉上一次中断留下的 tool_calls 残体
            // 带图轮数攒多了才裁一次，见 AgentVision.pruneOldImages
            AgentVision.pruneOldImages(llmHistory)
            return retitle
        }

        private fun onMfaRequest(req: AgentMfaRequest?) {
            if (!current() || !isLatestTurn()) return
            if (req != null && mfaBubbleIdx < 0 && currentSessionId == turnSid) {
                messages.add(
                    ChatMessage(
                        role = "tool_event",
                        content = "需要登录验证：等待「${req.siteName}」短信验证码…",
                        isToolCall = true,
                    )
                )
                mfaBubbleIdx = messages.lastIndex
            } else if (req == null && mfaBubbleIdx >= 0) {
                // MFA 结束（无论成功或取消）：把气泡关掉
                clearMfaBubble()
            }
        }

        private fun clearMfaBubble() {
            if (mfaBubbleIdx in messages.indices) {
                messages[mfaBubbleIdx] = messages[mfaBubbleIdx].copy(isToolCall = false)
            }
            mfaBubbleIdx = -1
        }

        private suspend fun runAgent(
            runner: AgentRunner,
            retitle: ((String, Boolean) -> String)?,
            history: MutableList<JsonElement> = llmHistory,
        ): String =
            runner.run(
                messages = history,
                config = config,
                onDelta = { frag ->
                    if (currentSessionId == turnSid) {   // 已切走则不再写，防串台
                        ensureStreamBubble()
                        pendingContent.append(frag)
                        scheduleFlush()
                    }
                },
                onReasoningDelta = { frag ->
                    if (currentSessionId == turnSid) {
                        ensureStreamBubble()
                        pendingReasoning.append(frag)
                        scheduleFlush()
                    }
                },
                onToolCall = { name ->
                    // 本轮模型可能先输出思考/短回复，再请求工具；工具执行后下一次模型回复应新开气泡。
                    // 换气泡前先把攒着的分片落到旧气泡上。
                    flushStream()
                    streamIdx = -1
                    AgentUsage.tool(name)
                    val label = agentToolLabel(name)
                    if (currentSessionId == turnSid) {
                        messages.add(ChatMessage("tool_event", label, isToolCall = true))
                        toolBubbleIndices.add(messages.lastIndex)
                    }
                },
                onToolResult = { _, success, errMsg ->
                    if (currentSessionId == turnSid && toolBubbleIndices.isNotEmpty()) {
                        val lastIdx = toolBubbleIndices.last()
                        settleToolAt(lastIdx, success, errMsg ?: "工具调用失败")
                        toolBubbleIndices.remove(lastIdx)
                    }
                },
                onUsage = { totalTokens ->
                    lastTotalTokens = totalTokens
                    if (totalTokens >= AGENT_CONTEXT_TOKEN_LIMIT) {
                        val wasExhausted = contextExhausted
                        contextExhausted = true
                        // 只在本次会话中由「未耗尽 → 耗尽」转变时弹窗，避免每次回复都触发
                        if (!wasExhausted) {
                            contextExhaustedJustTriggered = true
                        }
                    }
                },
                retitle = retitle,
                approve = ::confirmApproval,
            )

        private fun complete(runner: AgentRunner, reply: String) {
            toolBubbleIndices.forEach { settleToolAt(it, true, null) }
            toolBubbleIndices.clear()
            mfaJob?.cancel()
            mfaJob = null
            // MFA 还挂起时退出 run 的极端情况下，标记 mfaBubble 完成避免残留加载图标
            clearMfaBubble()

            // 存的是 [AppRoute.id]：聊天记录要落盘，点按钮时再用 appRouteOf 解析回来
            val navSuggestions = agentNavSuggestions(runner.shownTools)

            val widgets = runner.shownWidgets.toList()
            flushStream()
            if (currentSessionId == turnSid && isLatestTurn()) {   // 仍在本会话、仍是最新一轮才写 UI
                if (streamIdx >= 0) {
                    messages[streamIdx] = messages[streamIdx].copy(
                        content = reply, navSuggestions = navSuggestions, widgets = widgets, localOnly = reviewedReply
                    )
                } else {
                    messages.add(ChatMessage("assistant", reply, navSuggestions = navSuggestions, widgets = widgets, localOnly = reviewedReply))
                }
            }
        }

        private fun interrupted(e: kotlinx.coroutines.CancellationException) {
            flushStream()
            // 被新一轮顶掉时，旧这一轮已经从 messages / llmHistory 里撤掉了，再标记会标到新一轮头上
            if (!isLatestTurn() || AccountContext.switchEpoch != accountEpoch) return
            markInterrupted(if (e is StaleSessionOperation) "[会话已切换]" else "[用户打断]")
            if (currentSessionId == turnSid) {
                toolBubbleIndices.forEach { settleToolAt(it, false, "已中断") }
                toolBubbleIndices.clear()
            }
        }

        private fun reportFailure(e: Exception) {
            // 被新一轮顶掉后才冒出来的普通异常：别给新一轮标中断、写 errorMessage
            if (current() && isLatestTurn()) {
                if (currentSessionId == turnSid) {
                    toolBubbleIndices.forEach { settleToolAt(it, false, e.message ?: "调用已结束，请重试") }
                    toolBubbleIndices.clear()
                }
                // 「登录态失效」是 `:core` 的标记接口（见 `error/SessionExpiredFailure`）——
                // `catch` 抓不了接口，所以先抓 `Exception` 再判，与评教/成绩/校园卡/加餐券同一条缝。
                if (e is com.xjtu.toolbox.error.SessionExpiredFailure) {
                    markInterrupted("[登录中断]")
                    if (currentSessionId == turnSid)
                        messages.add(ChatMessage("assistant", "登录未完成，请进入对应功能验证后重试。"))
                } else {
                    // 兜底文案：异常 message 可能为 null（如某些 IO/解析异常），避免直接显示「出错了：null」
                    val detail = e.message?.takeIf { it.isNotBlank() }
                        ?: e::class.simpleName?.let { "请求异常（$it）" }
                        ?: "未知错误"
                    flushStream()
                    markInterrupted("[网络中断]")
                    if (currentSessionId == turnSid) {
                        errorMessage = detail
                        messages.add(ChatMessage("assistant", "出错了：$detail"))
                    }
                }
            }
        }

        private fun finish() {
            mfaJob?.cancel()
            flushStream()   // 出错路径上已收到的部分也要落到气泡里再持久化
            // 已被新一轮顶掉：loading、currentJob、待发队列都归新一轮管，这里一概不动
            if (currentSessionId == turnSid && isLatestTurn()) {
                messages.indices.filter { messages[it].isToolCall }.forEach { index ->
                    settleToolAt(index, false, "调用已结束")
                }
                applyLoading(false)
                // Keep completed tool receipts in the original real chat only, never under a switched account.
                if (AccountContext.switchEpoch == accountEpoch) persist(turnSid)
                currentJob = null
                if (!current()) discardPending()
                pendingInputs.removeFirstOrNull()?.let { next ->
                    sendMessage(next.text, next.config, next.annex, next.images, next.contextLabel)
                }
            }
        }
    }

}

/** Build a turn-scoped persona system message only when opted in, owned, and non-blank. */
internal fun visiblePersonaSystemMessage(
    supportsPersona: Boolean,
    ownsTurn: () -> Boolean,
    configPersona: String,
    hostPersona: () -> String,
): JsonObject? {
    if (!supportsPersona || !ownsTurn()) return null
    val text = configPersona.ifBlank { hostPersona() }.trim()
    if (text.isEmpty() || !ownsTurn()) return null
    return buildJsonObject {
        put("role", "system")
        put("content", "说话风格（用户在设置里给你选的角色口吻，照着说）：\n$text\n口头禅一条回答里最多一两处。")
    }
}
