package com.xjtu.toolbox.agent

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList

/** Only in memory. A fresh instance per visit invalidates callbacks even after A → B → A. */
class AgentInputDraft internal constructor() {
    internal var callbackToken = Any()
        private set
    internal fun invalidateCallbacks() { callbackToken = Any() }

    internal val text = mutableStateOf("")
    internal val attachments = mutableStateOf<List<String>>(emptyList())
    internal var editing by mutableStateOf<ChatMessage?>(null)
    internal var incoming by mutableStateOf<String?>(null)
    internal var images by mutableStateOf<List<String>>(emptyList())
    internal var context by mutableStateOf<AgentDraftContext?>(null)

    internal fun resume() = AgentInputDraft().also {
        it.text.value = text.value
        it.attachments.value = attachments.value
        it.incoming = incoming
        it.images = images
        it.context = context
        // Loaded messages are new objects. Retain the text but never retarget a destructive edit.
    }

    internal fun hasContent() = editing != null || text.value.isNotEmpty() || incoming != null ||
        images.isNotEmpty() || attachments.value.isNotEmpty() || context != null

    internal fun canReplace(session: AgentChatSession): Boolean = editing != null &&
        (session.inputDraft == null || session.inputDraft === this) && !session.isLoading &&
        editing === session.messages.lastOrNull { it.role == "user" }

    /** Returns only files whose ownership never transferred to this draft. */
    internal fun acceptImages(session: AgentChatSession, token: Any, added: List<String>): List<String> {
        if (token !== callbackToken || editing != null ||
            (session.inputDraft != null && session.inputDraft !== this)) return added
        val room = (AgentVision.MAX_IMAGES_PER_MESSAGE - session.draftImages.size - attachments.value.size).coerceAtLeast(0)
        attachments.value += added.take(room)
        return added.drop(room)
    }
}

/** 外部请求不能替换空白对话的草稿，也不能覆盖切换后刚恢复的目标草稿。 */
internal fun AgentChatSession.rejectDraftConflict(pending: AgentPendingPrompt.Pending): Boolean {
    if (inputDraft?.hasContent() != true) return false
    pending.abandon()
    return true
}

/** 「一屏屁岱对话」这件事的成员面。 */
interface AgentChatSession {
    /** Native sessions retain drafts when a page closes. Other hosts can use a page-local input. */
    val inputDraft: AgentInputDraft? get() = null
    val externalToolRequest: ExternalToolRequest? get() = null
    fun answerExternalTool(allow: Boolean) {}

    /** 屏上的消息。`delta` / `reasoning` / `tool_call` / `tool_result` 都往这里写。 */
    val messages: SnapshotStateList<ChatMessage>

    /** 有没有一轮正在生成（底栏的思考动画与它同源）。 */
    val isLoading: Boolean

    /** 这一轮的失败文案（`null` = 没有）。与 `AgentViewModel` 同名同型。 */
    var errorMessage: String?

    /** 要填进输入框的话（外部深链带来的，只填不发），输入框取走后置回 `null`。 */
    var draft: String?

    /** 没发出去、要还给输入框的话：接在用户已经在打的字前面，不顶掉。输入框取走后置回 `null`。 */
    var unsent: String?
        get() = null
        set(_) = Unit

    /** 由页面交给对话草稿的本地附件，发送前可以移除。 */
    var draftImages: List<String>
        get() = emptyList()
        set(_) = Unit

    /** 草稿附带的 App 上下文（「问小岱」带进来的页面内容）：输入框上方显示成标签，发送时随消息发给模型。 */
    var draftContext: AgentDraftContext?
        get() = null
        set(_) {}

    /** 上下文是否已达上限（800k token）。 */
    val contextExhausted: Boolean

    /** [contextExhausted] 刚刚由 `false` 变 `true` 的一次性标记。 */
    val contextExhaustedJustTriggered: Boolean

    /** 取走 [contextExhaustedJustTriggered]（取走即清零），返回取走的值。 */
    fun consumeContextExhaustedTrigger(): Boolean

    /** 会话表（新的在前，按 `updatedAt` 降序）。 */
    val sessions: SnapshotStateList<AgentSession>

    /** 当前会话 id（`null` = 还没建）。 */
    val currentSessionId: String?

    /** 接上落盘并拉齐会话表与当前会话（屏进来时调一次）。 */
    fun bind(store: AgentSessionPersistence)

    /** 新开一个会话。 */
    fun newSession()

    /** 分享材料独立成一段对话，不取回或发送暂存的新对话草稿。 */
    fun newMaterialSession() = newSession()

    /** 切到某个会话（实现方负责「切走就取消本轮、防串台」）。 */
    fun switchSession(id: String)

    /** 从落盘重读并切到某个会话（后台往里追加过消息时用）。正在生成时不打断，返回 false。 */
    fun reloadSession(id: String): Boolean {
        if (isLoading) return false
        switchSession(id)
        return currentSessionId == id
    }

    /** 删掉某个会话（幂等）。 */
    fun deleteSession(id: String)

    /** 给某个会话改名（标题随之锁定，不再被自动总结覆盖）。 */
    fun renameSession(id: String, title: String)

    /** 停止正在生成的那一轮。 */
    fun stop()

    /** 改掉最后一条用户消息并重发；原来的图片照带，[addedImages] 是改的时候新加的。 */
    fun replaceLastUserAndSend(newText: String, config: AgentConfig, addedImages: List<String> = emptyList())

    /** 发一条用户消息。 */
    fun sendMessage(
        userText: String,
        config: AgentConfig,
        llmAnnex: String? = null,
        images: List<String> = emptyList(),
        /** [llmAnnex] 的来源名，标在这条消息上（如「学业进度」）；带了 annex 却不给时标「App 快照」。 */
        contextLabel: String? = null,
    )

    companion object {

        /** 上下文耗尽时那句文案。 */
        const val CONTEXT_EXHAUSTED_MESSAGE = AGENT_CONTEXT_EXHAUSTED_MESSAGE
    }
}

data class ExternalToolRequest(
    val endpoint: String,
    val tool: String,
    val arguments: String,
    /** 确认弹窗的自定义标题（如学生资料的「允许小岱读取这些个人信息？」）；null 用默认的远程工具文案。 */
    val title: String? = null,
    /** 弹窗正文；null 用「服务 / 工具 / 参数」三行。 */
    val body: String? = null,
    /** 标题下的说明；null 用远程工具那句。 */
    val summary: String? = null,
) {
    // 连续两次调用可能参数完全一致，每一次都要重新展示并独立确认。
    internal val dialogKey = Any()
}

internal fun AgentChatSession.answerExternalTool(request: ExternalToolRequest, allow: Boolean) {
    if (externalToolRequest === request) answerExternalTool(allow)
}
