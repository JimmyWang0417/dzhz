package com.xjtu.toolbox.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 模型下发的一次工具调用。 */
class AgentToolCall(
    val id: String,
    val name: String,
    val arguments: String,
)

/** 一次流式（SSE）请求的聚合结果：正文、思维链、工具调用、结束原因、总 token。 */
class AgentStreamResult(
    val content: String,
    val reasoningContent: String,
    val toolCalls: List<AgentToolCall>,
    val finishReason: String,
    val totalTokens: Long?,
    /** Anthropic 线的原始内容块（思考、服务端工具结果含加密字段），下一轮要逐字回传。其他线为 null。 */
    val nativeContent: JsonArray? = null,
)

/** 「把一次 chat/completions 请求发出去、按 SSE 增量收回来」这一格缝。 */
interface AgentTransport {
    /** 仅可见客户端禁止在后台自动重发合成的续写请求。 */
    val allowAutomaticContinuation: Boolean get() = true


    suspend fun stream(
        config: AgentConfig,
        reqBody: JsonObject,
        onDelta: suspend (String) -> Unit,
        onReasoningDelta: suspend (String) -> Unit,
    ): AgentStreamResult

    companion object {

        /** 没接传输层的端：真去发请求就是 Bug，所以抛。 */
        val None: AgentTransport = object : AgentTransport {
            override suspend fun stream(
                config: AgentConfig,
                reqBody: JsonObject,
                onDelta: suspend (String) -> Unit,
                onReasoningDelta: suspend (String) -> Unit,
            ): AgentStreamResult = throw IllegalStateException(
                "这一端没有接 LLM 传输层（见 AgentHost.transport）"
            )
        }
    }
}

/**
 * 一次工具调用自己的产出格子（卡片、读到的图），挂在这次调用的协程上下文里。
 *
 * 各工具集的 `pendingWidgets` / `pendingImages` 是整个工具集共用的一份，调度循环每跑完一个调用就
 * [AgentTools.drainWidgets] 一次——这只在一个接一个跑时才分得清是谁的。几个调用同时跑时，每个调用带一个
 * 自己的格子，产出经 [emitWidget] / [emitImage] 记进格子，就不会串到同时在跑的别的调用上。
 */
class AgentCallSink : kotlin.coroutines.AbstractCoroutineContextElement(AgentCallSink) {
    val widgets: MutableList<AgentWidget> = mutableListOf()
    val images: MutableList<String> = mutableListOf()

    /**
     * 这次调用自己的零碎状态（如最近一次登录失败的原因）。工具集里原本按「一次只跑一个调用」写成字段的东西，
     * 并行时放这里，免得同时在跑的调用互相覆盖。
     */
    val state: MutableMap<String, Any?> = HashMap()

    companion object Key : kotlin.coroutines.CoroutineContext.Key<AgentCallSink>
}

/** 这次调用的卡片记在哪：带了格子就是格子，否则是工具集共用的这份。读回或撤掉自己刚记的卡片要对着它。 */
suspend fun MutableList<AgentWidget>.forThisCall(): MutableList<AgentWidget> =
    kotlinx.coroutines.currentCoroutineContext()[AgentCallSink]?.widgets ?: this

/** 工具集记一张卡片：这次调用带了格子（并行执行）就记进格子，否则记进工具集共用的这份，由 drainWidgets 取走。 */
suspend fun MutableList<AgentWidget>.emitWidget(widget: AgentWidget) {
    forThisCall().add(widget)
}

/** 同 [emitWidget]，记的是读到的图。 */
suspend fun MutableList<String>.emitImage(images: Collection<String>) {
    (kotlinx.coroutines.currentCoroutineContext()[AgentCallSink]?.images ?: this).addAll(images)
}

/**
 * 服务端内置工具（如 Anthropic 兼容线的 `server_tool_use` / `web_search_tool_result`）的流式事件回调。
 * 复用 [AgentCallSink] 的协程上下文传递方式，不改动 [AgentTransport.stream] 签名。
 */
class AgentServerToolListener(
    val onCall: suspend (name: String) -> Unit,
    val onResult: suspend (name: String, success: Boolean, errorMessage: String?) -> Unit,
) : kotlin.coroutines.AbstractCoroutineContextElement(AgentServerToolListener) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<AgentServerToolListener>
}

/** 调度循环要工具层做的三件事：报出工具清单、报出限流分组键、执行一次调用。 */
interface AgentTools {

    /** OpenAI function calling 格式的工具描述（JSON 串，送给模型的那一份）。 */
    val toolDefinitions: String

    /** Local discovery scope for tools whose owner or configuration can change independently of their schema. */
    fun discoveryScopeOf(toolName: String): String = ""

    /** 不再公布给模型、但仍能执行的旧工具名（合并前的名字）：卡片按钮和旧对话里的调用还在用。 */
    val legacyNames: Set<String> get() = emptySet()

    /** 这次调用打的是哪个后端系统（限流用）。null = 纯本地工具，不需要间隔。 */
    fun rateLimitKeyOf(toolName: String): String?

    /**
     * 这个工具能不能和同一轮里别的调用同时跑：只读取数、产出经 [emitWidget] / [emitImage] 记的才答 true。
     * 默认 false，照旧一个接一个跑（产出写在共用缓冲里的工具集同时跑会串卡片）。
     */
    fun runsInParallel(toolName: String): Boolean = false

    /** 执行一次工具调用，返回给模型看的文本。失败就抛，由循环决定怎么记。 */
    suspend fun execute(name: String, argsJson: String): String

    /**
     * 这个工具交回的是不是外部来源的内容（网页、搜索结果、公众号、通知正文、学辅文件、作业说明、
     * 活动正文、当前页文字……）：循环给它的结果统一加定界，并据此判断上下文里有没有混进外部内容。
     */
    fun isExternalSource(toolName: String): Boolean = false

    /**
     * 这次调用要不要先让用户点头（见 [ToolApproval]）；null = 直接跑。
     * 持久写入（偏好、后台任务、应用设置）每次都问；出网（联网搜索、抓网页）在上下文混进外部内容后才问，
     * 抓的是搜索结果里出现过的地址时不问。[context] 由循环给。
     */
    fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? = null

    /** 取走这一轮工具读到的图（PDF 页面、图片附件，`data:image/…`）：循环随后作为一条 user 消息交给模型看。 */
    fun drainImages(): List<String> = emptyList()

    // ── 屏那几件（不是循环要的，是 `AgentViewModel` 要的）────────────────────

    /** 取走这一轮生成的卡片（课表、成绩、空教室、图书馆座位……）并清空。 */
    fun drainWidgets(): List<AgentWidget> = emptyList()

    /** 用户画像那一段（姓名／学院／身份），拼进系统提示。没接的端是空串。 */
    suspend fun userContext(allowNetwork: Boolean): String = ""

    /** 记住的用户偏好那一段，拼进系统提示。 */
    fun memoryBlock(): String = ""

    companion object {

        /** 什么都没接的工具层：画不出工具、执行一律回 `not_found`。 */
        val None: AgentTools = object : AgentTools {
            override val toolDefinitions: String = "[]"
            override fun rateLimitKeyOf(toolName: String): String? = null
            override suspend fun execute(name: String, argsJson: String): String =
                ToolReply.notFound("tool", name)
        }
    }
}

/**
 * 一次调用发生时的上下文：[tainted] = 这段对话里已经有外部来源的内容（见 [AgentTools.isExternalSource]）；
 * [searchedUrls] = 联网搜索结果里出现过的、或用户自己写在消息里的地址。
 */
class ToolCallContext(
    val tainted: Boolean = false,
    val searchedUrls: Set<String> = emptySet(),
) {
    /** 出网调用的统一口径：没沾外部内容不问；沾了就问，除非目标地址来自搜索结果或用户自己写的。 */
    fun outbound(title: String, detail: String, url: String? = null): ToolApproval? = when {
        !tainted -> null
        url != null && url.trim().trimEnd('/') in searchedUrls -> null
        else -> ToolApproval(title, detail, ToolApproval.Kind.OUTBOUND)
    }

    companion object {
        private val URL = Regex("""https?://[^\s<>"'）)\]]+""")

        /** 从搜索结果文本里收地址（去掉结尾斜杠，比对时同样处理）。 */
        fun urlsIn(text: String): Set<String> = URL.findAll(text).mapTo(HashSet()) { it.value.trimEnd('/', '.', '，', '。') }
    }
}

/**
 * 要用户点头才跑的一次调用：卡片上的标题和内容（写清要做什么、发到哪、写下什么）。
 * 用户拒绝时工具不执行，模型收到 `status: declined_by_user`；没有人能点（后台任务、洞察卡）时一律不执行。
 */
class ToolApproval(val title: String, val detail: String, val kind: Kind) {
    enum class Kind {
        /** 把内容发到外部（联网搜索、抓网页）。 */
        OUTBOUND,
        /** 留下之后每次对话、后台都会生效的东西（偏好、后台任务、应用设置）。 */
        PERSISTENT,
        /** 只改本机上的一条记录，随时能撤（「我坐这儿」）。 */
        LOCAL,
    }
}

/** 按 DeepSeek 错误码表转成能照着办的中文；400/422 等参数类错误保留服务端原文，便于排查。 */
fun agentHttpErrorText(code: Int, serverMessage: String): String = when (code) {
    401 -> "API Key 无效，请到小岱设置里检查。"
    402 -> "AI 服务商账户余额不足，请先充值。"
    429 -> "请求太频繁，请稍后再试。"
    500, 502, 503 -> "AI 服务商暂时繁忙（HTTP $code），请稍后再试。"
    else -> "LLM 请求失败：$serverMessage"
}

/** 协议报文取字符串字段：只认 JSON 字符串；缺失、null、数字、布尔、对象都给空串。 */
fun JsonObject.stringField(key: String): String =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
