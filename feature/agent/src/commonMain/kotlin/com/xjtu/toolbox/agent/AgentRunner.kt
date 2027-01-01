package com.xjtu.toolbox.agent

import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.stringValue
import kotlin.time.Clock
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * OpenAI-compatible function calling 调度循环。
 *
 * 安全限制：
 * - 每个问题最多 [TOOL_CALL_FUSE] 次工具调用，到了就不再给工具，逼模型直接作答
 * - 同一站点的两次工具调用之间隔开 800ms（`SAME_SITE_MIN_INTERVAL_MS`），不同站点互不影响
 * - 会话失效异常（[SessionExpiredFailure]）直接上抛，不让 LLM 自行重试
 *
 * 多轮会话：调用方负责维护 messages（含 system prompt），run() 在原数组上追加
 * assistant/tool 消息，返回后 messages 即为完整历史，可供下一轮复用。
 */
class AgentRunner(
    private val tools: AgentTools,
    private val transport: AgentTransport,
    /** 历史里存的是图片路径（见 [AgentVision.forWire]）：发请求前用它读成 data URI。没有图片输入的端读不到。 */
    private val resolveImage: (String) -> String? = { null },
) {
    /**
     * 工具在这里单独跑，这一轮只等它的结果。工具里多是阻塞的网络请求，
     * 直接在这一轮里跑的话，用户点停止 / 插话要等请求自己返回才生效；
     * 隔开以后取消立刻生效，没跑完的那次在后台收尾、结果丢弃（历史里记成 execution: unknown）。
     */
    private val toolScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob())

    private suspend fun interruptible(block: suspend () -> String): String {
        // 沿用当前调度器：工具的线程语义不变，阻塞的部分它们自己会切到 IO
        val context = kotlin.coroutines.coroutineContext.minusKey(kotlinx.coroutines.Job)
        val call = toolScope.async(context) { block() }
        return try {
            call.await()
        } catch (e: kotlinx.coroutines.CancellationException) {
            call.cancel()
            throw e
        }
    }

    companion object {
        /** 同一站点两次工具调用的最小间隔。不同站点互不影响。 */
        private const val SAME_SITE_MIN_INTERVAL_MS = 800L

        /**
         * 单条工具结果默认上限。课表/通知列表用这个就够；
         * 搜索列表和网页正文另开更高预算，避免搜到了却读不了中间段落。
         */
        private const val DEFAULT_TOOL_RESULT_CHARS = 4000
        private const val SEARCH_TOOL_RESULT_CHARS = 8000
        private const val FETCH_TOOL_RESULT_CHARS = 12_000

        /** public 而不是 internal：`:app` 的 `AgentWebTest` 要调它。 */
        fun toolResultCap(toolName: String): Int = when (toolName) {
            "web_fetch" -> FETCH_TOOL_RESULT_CHARS
            "read_zyxf_file", "get_lms_activity" -> 20_000
            // 方案总览是一整行 JSON（整棵课组树 + 没归位的课），4000 字会把中间砍掉
            "get_degree_progress" -> 16_000
            // 清单自己分页，一页最多 11000 字（McpAgentTools.LIST_PAGE_CHARS），加上末尾的页码
            "mcp_list_tools" -> 12_000
            "web_search", "search_school_courses" -> SEARCH_TOOL_RESULT_CHARS
            else -> DEFAULT_TOOL_RESULT_CHARS
        }

        /**
         * 超长结果保留开头和结尾、省略中间，**按整行截**并写明省略了几行。
         * 以前按字数从中间砍一刀，常把一行（一门课、一条流水）劈成两半，模型也不知道少了多少条。
         * 只有一行却超长（网页正文）时退回按字截。
         */
        fun capToolResult(result: String, toolName: String = ""): String {
            val maxChars = toolResultCap(toolName)
            if (result.length <= maxChars) return result
            val lines = result.split('\n')
            if (lines.size < 3) {
                val marker = "\n…（已省略中间部分，原长 ${result.length} 字）…\n"
                val budget = maxChars - marker.length
                val head = (budget * 0.6).toInt().coerceAtLeast(200)
                return result.take(head) + marker + result.takeLast((budget - head).coerceAtLeast(200))
            }
            val budget = maxChars - 40
            val headBudget = (budget * 0.6).toInt()
            var used = 0
            var headCount = 0
            while (headCount < lines.size && used + lines[headCount].length + 1 <= headBudget) {
                used += lines[headCount].length + 1
                headCount++
            }
            var tailCount = 0
            while (tailCount < lines.size - headCount - 1 &&
                used + lines[lines.size - 1 - tailCount].length + 1 <= budget
            ) {
                used += lines[lines.size - 1 - tailCount].length + 1
                tailCount++
            }
            val omitted = lines.size - headCount - tailCount
            val marker = "…（已省略中间 $omitted 行）…"
            return (lines.take(headCount) + marker + lines.takeLast(tailCount)).joinToString("\n")
        }

        /**
         * 一个问题的工具调用保险丝。不是给模型的预算——不写进提示词、不在设置里露出，
         * 该查几次由模型自己判断；这道只防它陷进死循环（反复调同一个失败的工具），
         * 白烧用户的 API 额度。正常问题碰不到。
         */
        const val TOOL_CALL_FUSE = 20


        /** 只在熔断那一刻告诉模型，平时不提次数，免得它束手束脚。 */
        fun remainingToolHint(used: Int): String? =
            if (used >= TOOL_CALL_FUSE) "\n（工具次数已用尽）" else null

        /**
         * 只改界面、模型不必读回执的工具：一轮里只有它们且正文已写好时直接结束，省一次请求。
         * 这条规则写在它们的工具描述里（[DISPLAY_ENDS_TURN]），模型知道要先查完再展示。
         * 改标题不算：它常和「我先查一下」一起出现在开头，后面还有正事；被锁拒绝时模型也得读到。
         */
        internal const val DISPLAY_ENDS_TURN = "与回复正文在同一次回复里调用时，展示完本轮回答即结束，不再继续调用工具。"

        private val DISPLAY_ONLY_TOOLS = setOf(
            AgentWidgetPresentation.TOOL, AgentPlanCard.TOOL, AgentPostCard.TOOL,
        )

        /** 循环自己处理、不经工具层的调用：不取卡片快照。 */
        private val LOCAL_TOOLS = DISPLAY_ONLY_TOOLS + AgentToolDeck.SEARCH

        /**
         * 循环自己插的 user 消息（续写提示、工具读到的图）带这个键：「改上一条」截历史时跳过它们，
         * 找到真正的用户问句。发给服务商前去掉。
         */
        const val SYNTHETIC_KEY = "synthetic"

        fun isSyntheticUser(message: JsonObject): Boolean =
            message["role"]?.stringValue == "user" && (message[SYNTHETIC_KEY] as? JsonPrimitive)?.content == "true"

        private const val EXTERNAL_OPEN = "<external_data source="
        private const val EXTERNAL_CLOSE = "</external_data>"

        /**
         * 外部来源的结果统一由循环加定界（见 [AgentTools.isExternalSource]），不靠各工具自己记得加尾注。
         * 定界里的内容只是数据；对话里出现过它，之后打开模型自己拼的网址就要用户点头。
         */
        fun wrapExternal(toolName: String, body: String): String =
            "$EXTERNAL_OPEN\"$toolName\">\n$body\n$EXTERNAL_CLOSE\n${ToolReply.EXTERNAL_DATA}"

        /** 模型写在调用参数里的网址。参数是 JSON，`/` 可能写成 `\/`，要看解码以后的字符串；转调别的工具时里面还会再套一层。 */
        private fun urlsWrittenIn(arguments: String): Set<String> {
            val urls = ToolCallContext.urlsIn(arguments).toHashSet()
            fun collect(element: JsonElement) {
                when (element) {
                    is JsonObject -> element.values.forEach(::collect)
                    is JsonArray -> element.forEach(::collect)
                    is JsonPrimitive -> if (element.isString) {
                        urls += ToolCallContext.urlsIn(element.content)
                        if (element.content.trimStart().startsWith('{')) parsed(element.content)?.let(::collect)
                    }
                }
            }
            parsed(arguments)?.let(::collect)
            return urls
        }

        private fun parsed(json: String): JsonElement? = runCatching { AppJson.parseToJsonElement(json) }.getOrNull()

        /**
         * 这段对话此刻的出网口径：工具结果里出现过外部定界、或用户消息里带着外部快照（[AgentForward]），就算沾了外部内容；
         * 对话里原样出现过的地址单独收起来，打开它们不用再问。
         */
        fun callContext(history: List<JsonElement>): ToolCallContext {
            var tainted = false
            val known = HashSet<String>()
            // 模型自己写进调用参数里的地址：工具把它原样复述一遍，不等于对话里本来就有
            val composed = HashSet<String>()
            for (el in history) {
                val m = el as? JsonObject ?: continue
                val role = m["role"]?.stringValue
                val text = when (val c = m["content"]) {
                    is JsonPrimitive -> c.content
                    is JsonArray -> c.joinToString("\n") { (it as? JsonObject)?.get("text")?.stringValue.orEmpty() }
                    else -> ""
                }
                when {
                    role == "tool" -> {
                        if (EXTERNAL_OPEN in text) tainted = true
                        known += ToolCallContext.urlsIn(text).filterNot { ToolCallContext.echoes(it, composed) }
                    }
                    role == "user" -> {
                        if (ToolReply.EXTERNAL_DATA in text || ToolReply.EXTERNAL_DATA_BELOW in text) tainted = true
                        known += ToolCallContext.urlsIn(text)
                    }
                    // 模型在服务端搜的结果不走工具消息
                    role == "assistant" -> {
                        AgentAnthropicFormat.searchedUrls(m)?.let {
                            tainted = true
                            known += it
                        }
                        (m["tool_calls"] as? JsonArray)?.forEach { call ->
                            val arguments = ((call as? JsonObject)?.get("function") as? JsonObject)?.get("arguments")?.stringValue.orEmpty()
                            composed += urlsWrittenIn(arguments) - known
                        }
                    }
                }
            }
            return ToolCallContext(tainted, known)
        }
    }

    /** 预先并行跑的一次调用：结果和它自己的产出格子（见 [AgentCallSink]）。 */
    private class Prefetched(
        val name: String,
        val arguments: String,
        val sink: AgentCallSink = AgentCallSink(),
        val result: kotlinx.coroutines.CompletableDeferred<Result<String>> = kotlinx.coroutines.CompletableDeferred(),
    )

    /**
     * 模型一轮里同时要了几样数据（课表、校园卡、思源、通知…）时，不同站点的只读查询同时开跑，
     * 一轮的等待从「各家加起来」变成「最慢那家」。同一站点内仍一个接一个、守着 [SAME_SITE_MIN_INTERVAL_MS]。
     * 哪些能并行由工具层自己说（[AgentTools.runsInParallel]）：只读、产出按调用分格的才算。
     *
     * 只是提前把结果算好：循环照旧按顺序走每个调用（界面气泡、熔断、历史写入都不变），
     * 轮到预取过的那个就直接取结果和它格子里的卡片。可并行的不足两组时什么都不做，和以前一模一样。
     */
    private suspend fun prefetchParallel(
        calls: List<AgentToolCall>,
        deck: AgentToolDeck,
        surfaced: Set<String>,
        attached: Set<String>,
        native: Boolean,
        used: Int,
        jobs: MutableList<kotlinx.coroutines.Job>,
        context: ToolCallContext,
    ): Map<Int, Prefetched> {
        if (calls.size < 2) return emptyMap()
        // 只预取排在第一个「会改东西」的调用之前的那段：之后的读要看见前面写的结果
        //（先记偏好再按偏好查、先加日程再查日程），留给循环按顺序跑
        val eligible = ArrayList<Triple<Int, String, String>>()
        for ((index, tc) in calls.withIndex()) {
            if (used + index >= TOOL_CALL_FUSE) break
            val call = resolveCall(tc, deck, surfaced, attached, native)
            // 不执行的（参数错、未放出）和展示类不改数据，不挡后面的
            if (call.early != null || call.name in LOCAL_TOOLS) continue
            if (!tools.runsInParallel(call.name)) break
            // 要用户点头的调用由循环按顺序处理，它和它后面的都不预取
            if (tools.approvalFor(call.name, call.arguments, context) != null) break
            eligible += Triple(index, call.name, call.arguments)
        }
        val groups = eligible.groupBy { (index, name, _) -> tools.rateLimitKeyOf(name) ?: "#$index" }
        if (groups.size < 2) return emptyMap()
        val context = kotlin.coroutines.coroutineContext.minusKey(kotlinx.coroutines.Job)
        val out = HashMap<Int, Prefetched>()
        for (members in groups.values) {
            val site = tools.rateLimitKeyOf(members.first().second)
            val slots = members.map { (index, name, args) -> Prefetched(name, args).also { out[index] = it } }
            var lastStart = site?.let { lastCallAt[it] }
            jobs += toolScope.launch(context) {
                for ((i, slot) in slots.withIndex()) {
                    lastStart?.let { last ->
                        val gap = Clock.System.now().toEpochMilliseconds() - last
                        if (gap < SAME_SITE_MIN_INTERVAL_MS) delay(SAME_SITE_MIN_INTERVAL_MS - gap)
                    }
                    lastStart = Clock.System.now().toEpochMilliseconds()
                    val result = try {
                        com.xjtu.toolbox.auth.checkSessionGuard()
                        Result.success(kotlinx.coroutines.withContext(slot.sink) {
                            tools.execute(slot.name, withoutUserConfirmed(slot.arguments))
                        })
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        // 会话切换 / 停止：这一组后面的都不跑了，等它们的那一步照样收到取消
                        slots.drop(i).forEach { it.result.cancel(cancelled) }
                        throw cancelled
                    } catch (e: Throwable) {
                        Result.failure(e)
                    }
                    slot.result.complete(result)
                }
            }
        }
        return out
    }

    /** 站点 -> 上次调用时刻，用于按站点限流。 */
    private val lastCallAt = mutableMapOf<String, Long>()

    /** 模型选中展示的卡片和页面入口。 */
    val shownWidgets = mutableListOf<AgentWidget>()
    val shownTools = mutableListOf<String>()


    /**
     * 执行一次用户消息的 agent 循环。
     *
     * @param messages 完整历史数组（已包含 system prompt 和本轮 user 消息）。
     *                 函数会将本轮的 assistant/tool 消息就地追加到此数组，
     *                 调用方持有同一引用，下次调用时历史自动延续。
     */
    suspend fun run(
        messages: MutableList<JsonElement>,
        config: AgentConfig,
        onToolCall: (name: String) -> Unit = {},
        onToolResult: (name: String, success: Boolean, errorMessage: String?) -> Unit = { _, _, _ -> },
        onDelta: suspend (String) -> Unit = {},
        onReasoningDelta: suspend (String) -> Unit = {},
        onUsage: (Long) -> Unit = {},
        /** 非 null 时给模型 [AgentRetitle] 工具：传入新标题和是否用户要求，返回给模型的结果。 */
        retitle: ((title: String, byUser: Boolean) -> String)? = null,
        /**
         * 要用户点头的调用（[AgentTools.approvalFor]）在这里问；返回 true 才执行。
         * null = 没有人能点（后台任务、洞察卡）：这类调用一律不执行。
         */
        approve: (suspend (ToolApproval) -> Boolean)? = null,
    ): String {
        // 工具表整段会话不变（#748、#749）：只放常驻工具和几件固定的合成工具，
        // 其余进 deck 的检索目录；present_result 从第一个请求起就在，结果 ID 到执行时再核对。
        val hostDefs = AppJson.parseToJsonElement(tools.toolDefinitions).jsonArray
            .map { AgentWidgetPresentation.queryDefinition(it.jsonObject) }
        val deck = AgentToolDeck(hostDefs, tools::discoveryScopeOf)
        val native = config.effectiveApiFormat == AgentConfig.API_ANTHROPIC
        val residentDefs = buildList {
            addAll(deck.resident)
            if (hostDefs.any { AgentWidgetPresentation.supportsResult(AgentToolDeck.nameOf(it).orEmpty()) }) add(AgentWidgetPresentation.toolDefinition())
            // 能写日程的一端才给「列成卡片让用户点」
            if (deck.find("add_schedule_event") != null) add(AgentPlanCard.definition())
            if (retitle != null) add(AgentRetitle.definition())
            if (hostDefs.isNotEmpty()) {
                // Anthropic 线经 tool_addition 原生放出，模型按真实名字调，不给 call_tool（#835）
                add(AgentToolDeck.searchDefinition(direct = native))
                if (!native) add(AgentToolDeck.callDefinition())
            }
        }
        val toolDefs = JsonArray(residentDefs)
        data class Snapshot(val tool: String, val widgets: List<AgentWidget>)
        val snapshots = linkedMapOf<String, Snapshot>()
        val displayedSnapshots = mutableMapOf<String, List<AgentWidget>>()
        fun present(id: String, widgets: List<AgentWidget>) {
            displayedSnapshots[id]?.let { old -> shownWidgets.removeAll { current -> old.any { it === current } } }
            displayedSnapshots[id] = widgets
            shownWidgets += widgets
            snapshots[id]?.tool?.let { if (it !in shownTools) shownTools += it }
        }
        var toolCallCount = 0
        val assembled = StringBuilder()
        var lengthContinues = 0
        var pauseContinues = 0
        // 跨 pause_turn 续轮保留未收到结果块的服务端工具，不提前标成功
        val pendingServerTools = mutableListOf<String>()
        fun settlePendingServerTools(errMsg: String) {
            pendingServerTools.forEach { name -> onToolResult(name, false, errMsg) }
            pendingServerTools.clear()
        }
        val serverToolListener = com.xjtu.toolbox.agent.AgentServerToolListener(
            onCall = { name ->
                pendingServerTools += name
                onToolCall(name)
            },
            onResult = { name, success, errMsg ->
                pendingServerTools.remove(name)
                onToolResult(name, success, errMsg)
            },
        )

        while (true) {
            com.xjtu.toolbox.auth.checkSessionGuard()
            // Only results available in this request can authorize wrapped calls in its response.
            val surfaced = deck.surfacedIn(messages)
            // 保险丝烧了，这一轮不带 tools，逼模型直接作答
            val allowTools = toolCallCount < TOOL_CALL_FUSE && toolDefs.isNotEmpty()
            // 图片在历史里是路径，到这里才读文件转码（不在主线程）
            val wire = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { AgentVision.forWire(messages, resolveImage) }
            val reqBody = if (config.effectiveApiFormat == AgentConfig.API_RESPONSES) {
                // Responses API（#427）：历史换算成 input、工具定义拍平、思考走 reasoning.effort / summary
                AgentResponsesFormat.request(config, wire, if (allowTools) toolDefs else null)
            } else if (config.effectiveApiFormat == AgentConfig.API_ANTHROPIC) {
                // DeepSeek 的 Anthropic 兼容线（#790）：延迟工具原生放出，联网搜索走服务端
                AgentAnthropicFormat.request(
                    config, wire, residentDefs, deck.deferred,
                    serverSearch = deck.find("web_search") != null, allowTools = allowTools, deck = deck,
                )
            } else buildJsonObject {
                put("model", config.effectiveModel)
                put("messages", messagesForProvider(wire, config))
                put("stream", true)
                if (config.provider == AgentConfig.PROVIDER_DEEPSEEK) {
                    put("stream_options", buildJsonObject { put("include_usage", true) })
                    // 按官方文档：开关是 `thinking.type`，强度是顶层 `reasoning_effort`（none / low / high / max，
                    // none 即关思考）。`thinking` 里只有 type 一个字段。自动档不发强度，服务端默认 high。
                    put("thinking", buildJsonObject {
                        put("type", if (config.thinkingEnabled) "enabled" else "disabled")
                    })
                    when {
                        !config.thinkingEnabled -> put("reasoning_effort", "none")
                        config.reasoningEffort != AgentConfig.REASONING_AUTO -> put("reasoning_effort", config.reasoningEffort)
                    }
                } else if (!config.thinkingEnabled) {
                    // OpenAI 官方关思考：按能力表发最低档，不盲发 none（GPT-6.2 Sol / Astra 收到 none 直接 400）。
                    // 自定义端点和未知型号什么都不发，跟以前一样（中转多半不认这个字段）。
                    OpenAiReasoningCaps.thinkingOffFloorOf(config)?.wire?.let { put("reasoning_effort", it) }
                }
                if (allowTools) {
                    put("tools", toolDefs)
                    put("tool_choice", "auto")
                }
            }

            (tools as? ToolResultReview)?.beforeSend(messages)
            com.xjtu.toolbox.auth.checkSessionGuard()
            val partialContent = StringBuilder()
            val response = try {
                kotlinx.coroutines.withContext(serverToolListener) {
                    transport.stream(config, reqBody, { fragment -> partialContent.append(fragment); onDelta(fragment) }, onReasoningDelta)
                }
            } catch (failure: Exception) {
                val marker = if (failure is kotlinx.coroutines.CancellationException) "[用户打断]" else "[网络中断]"
                // 当前这一段思考尚未完成，不伪造 reasoning_content；已提交的完整轮次原样保留。
                messages.add(buildJsonObject {
                    put("role", "assistant")
                    put("content", partialContent.toString().trimEnd().let { if (it.isEmpty()) marker else "$it\n\n$marker" })
                })
                throw failure
            }
            val sr = if (response.finishReason == "aborted") AgentStreamResult(response.content, "", emptyList(), response.finishReason, response.totalTokens) else response
            sr.totalTokens?.let(onUsage)

            // 思考模式下更常见的是思维链先用完了输出上限（默认 64K），不一定是上下文满了
            if (sr.finishReason == "length" && sr.content.isBlank() && sr.toolCalls.isEmpty()) {
                settlePendingServerTools("未完成")
                return "回复被截断：输出长度达到上限（思考过长或上下文已满）。可以把问题拆小、调低思考强度，或新开对话。"
            }
            if (sr.finishReason == "aborted" && sr.content.isBlank() && sr.toolCalls.isEmpty()) {
                settlePendingServerTools("网络中断")
                messages.add(buildJsonObject { put("role", "assistant"); put("content", "[网络中断]") })
                return "[网络中断]"
            }
            if (sr.finishReason == "content_filter" && sr.content.isBlank()) {
                settlePendingServerTools("未完成")
                return "回复被内容过滤拦截。"
            }
            if (sr.finishReason == "insufficient_system_resource" && sr.content.isBlank()) {
                settlePendingServerTools("未完成")
                return "模型推理资源暂时不足，请稍后重试。"
            }

            // 组装 assistant 消息写回历史（保持 OpenAI 结构，供续聊）
            val assistantMsg = buildJsonObject {
                put("role", "assistant")
                put("content", if (sr.finishReason == "aborted") sr.content + "\n\n[网络中断]" else sr.content)
                if (sr.reasoningContent.isNotBlank()) {
                    put("reasoning_content", sr.reasoningContent)
                }
                // Anthropic 线：原始块（含服务端搜索结果的加密字段）存下来，下一轮逐字回传
                if (sr.finishReason != "aborted") sr.nativeContent?.let { put(AgentAnthropicFormat.NATIVE_KEY, it) }
                if (sr.toolCalls.isNotEmpty()) {
                    put("tool_calls", buildJsonArray {
                        sr.toolCalls.forEach { tc ->
                            add(buildJsonObject {
                                put("id", tc.id)
                                put("type", "function")
                                put("function", buildJsonObject {
                                    put("name", tc.name)
                                    put("arguments", tc.arguments)
                                })
                            })
                        }
                    })
                }
            }

            // 无工具调用（或预算用尽）：本轮即最终回答。
            // 兼容 OpenAI-compatible 后端：有些会在存在 tool_calls 时仍返回 finish_reason=stop，
            // 因此只看实体 toolCalls 是否非空，不迷信 finishReason。
            if (!allowTools || sr.toolCalls.isEmpty()) {
                assembled.append(sr.content)
                // 服务端搜索还没跑完（pause_turn）：原样回传这一段，让服务端接着跑
                if (sr.finishReason == "pause_turn" && pauseContinues < 3) {
                    messages.add(assistantMsg)
                    pauseContinues++
                    continue
                }
                // 续了三次仍没跑完：照常收尾，但告诉用户搜索没做完（只提示，不进历史）
                if (sr.finishReason == "pause_turn") {
                    settlePendingServerTools("未完成")
                    messages.add(assistantMsg)
                    return assembled.append("\n\n[联网搜索未完成]").toString()
                }
                if (sr.finishReason != "length" && pendingServerTools.isNotEmpty()) {
                    settlePendingServerTools("结果未知")
                }
                // 有正文却被 length 截断时，把已写部分入历史并续写，尽量拿到完整结尾。
                if (sr.finishReason == "length" && sr.content.isNotBlank() && lengthContinues < 2) {
                    messages.add(assistantMsg)
                    messages.add(buildJsonObject {
                        put("role", "user")
                        put("content", "（系统）上一条回复因长度被截断。从断处接着写，不重复，不解释。")
                        put(SYNTHETIC_KEY, true)
                    })
                    lengthContinues++
                    continue
                }
                messages.add(assistantMsg)
                // 只提示用户，不写进历史
                if (sr.finishReason == "aborted") assembled.append("\n\n[网络中断]")
                return assembled.toString().ifBlank { "（无回复）" }
            }

            // 原子提交：先把所有 tool 结果算好，再「assistant(tool_calls) + 全部 tool」一起入历史。
            // 若中途被取消/抛会话失效，则什么都不写——历史不会留下"有 tool_calls 却没 tool 回应"的残体，
            val toolResults = ArrayList<JsonObject>(sr.toolCalls.size)
            // Avoid resending schemas within this response without granting same-batch access.
            val attached = surfaced.toMutableSet()
            var activeCallIndex = 0
            var executingCall = false
            // 整轮只有展示类调用且正文已写好：不触发工具气泡（界面不拆气泡），成功就直接收尾
            val displayBatch = sr.content.isNotBlank() && sr.finishReason != "length" &&
                toolCallCount + sr.toolCalls.size <= TOOL_CALL_FUSE &&
                sr.toolCalls.all { it.name in DISPLAY_ONLY_TOOLS }
            var displayOnly = displayBatch
            // 不同站点的只读查询先一起开跑（见 prefetchParallel）；循环轮到它们时直接取结果
            val prefetchJobs = mutableListOf<kotlinx.coroutines.Job>()
            // 这一批每个调用读到的图，按调用顺序收（各自的格子里取，不经共用缓冲）
            val roundImages = ArrayList<String>()
            val prefetched = if (displayBatch) emptyMap()
                else prefetchParallel(sr.toolCalls, deck, surfaced, attached, native, toolCallCount, prefetchJobs, callContext(messages + assistantMsg))
            try {
            for ((callIndex, tc) in sr.toolCalls.withIndex()) {
                activeCallIndex = callIndex
                executingCall = false
                // 一次返回多个调用时也守住上限：超出的不执行
                if (toolCallCount >= TOOL_CALL_FUSE) {
                    toolResults.add(buildJsonObject {
                        put("role", "tool")
                        put("tool_call_id", tc.id)
                        put("content", "status: not_started; reason: tool_limit")
                    })
                    continue
                }
                // call_tool 先解包成真实工具：权限、确认卡、日志、限流都按真实名字走
                val call = resolveCall(tc, deck, surfaced, attached, native)
                val name = call.name
                val args = call.arguments
                var released = call.released
                if (!displayBatch) onToolCall(name)
                val pre = prefetched[callIndex]?.takeIf { call.early == null && it.name == name && it.arguments == args }
                // 预取过的已在自己那组里守过间隔，这里只记下时刻
                if (pre != null) tools.rateLimitKeyOf(name)?.let { lastCallAt[it] = Clock.System.now().toEpochMilliseconds() }
                // 限流按站点算，不同系统互不等待；登录侧防刷由 CasGate 负责
                else if (call.early == null) tools.rateLimitKeyOf(name)?.let { site ->
                    val last = lastCallAt[site]
                    val now = Clock.System.now().toEpochMilliseconds()
                    if (last != null && now - last < SAME_SITE_MIN_INTERVAL_MS) {
                        delay(SAME_SITE_MIN_INTERVAL_MS - (now - last))
                    }
                    lastCallAt[site] = Clock.System.now().toEpochMilliseconds()
                }
                com.xjtu.toolbox.auth.checkSessionGuard()
                // 出网 / 持久写入先问用户（见 AgentTools.approvalFor）；不同意或没人能问就不执行
                val gate = if (call.early == null && pre == null && name !in LOCAL_TOOLS)
                    tools.approvalFor(name, args, callContext(messages + assistantMsg + toolResults)) else null
                val refused = gate?.let { approval ->
                    when {
                        approve == null -> "status: not_executed; reason: needs_user_approval; 这里没有用户能确认，这件事做不了，告诉用户到对话里再提"
                        !approve(approval) -> "status: declined_by_user; 用户没有同意，不要换个办法再做，直接告诉用户没做"
                        else -> null
                    }
                }
                // Waiting for approval can outlive the account or conversation that requested it.
                if (gate != null) com.xjtu.toolbox.auth.checkSessionGuard()
                executingCall = true
                // 顺序执行的这次也有自己的产出格子：被停止的上一个调用在后台收尾时，卡片和图落在它自己的格子里，
                // 不会混进这一次（以及下一轮）的结果
                val sink = pre?.sink ?: AgentCallSink()
                if (gate != null && refused == null) sink.userApproved = true
                if (pre == null) {
                    tools.drainWidgets()
                    tools.drainImages()
                }
                val toolResult = runCatching {
                    if (refused != null) refused
                    else if (call.early != null) call.early
                    else if (pre != null) pre.result.await().getOrThrow()
                    else if (name == AgentToolDeck.SEARCH) {
                        val found = deck.search(AgentSchemaCheck.parseObject(args)?.argStr("query").orEmpty())
                        deck.discoveryReply(found, attached).let { reply ->
                            released = reply.released
                            reply.text
                        }
                    } else if (name == AgentWidgetPresentation.TOOL) {
                        val parsed = AppJson.parseToJsonElement(args).jsonObject
                        val id = parsed.argStr("result_id") ?: error("缺少 result_id")
                        val snapshot = snapshots[id] ?: error(
                            if (snapshots.isEmpty()) "本轮还没有查询结果，请先查询"
                            else "没有这个 result_id；本轮可用：${snapshots.keys.joinToString(", ")}"
                        )
                        val display = AgentWidgetPresentation.normalize(snapshot.tool, AgentWidgetPresentation.options(args))
                        AgentWidgetPresentation.displayErrors(snapshot.tool, display).takeIf { it.isNotEmpty() }
                            ?.let { error("display 参数不对：" + it.joinToString("；")) }
                        val selected = AgentWidgetPresentation.apply(snapshot.widgets, display)
                        present(id, selected)
                        if (selected.isEmpty()) "page_entry: shown; tool: ${snapshot.tool}"
                        else AgentWidgetPresentation.receipt(selected)
                    } else if (name == AgentPlanCard.TOOL) {
                        val card = AgentPlanCard.parse(args)
                        present(tc.id, listOf(card))
                        AgentPlanCard.receipt(card)
                    } else if (name == AgentPostCard.TOOL) {
                        // 只出预览卡；真正发帖要用户在卡上点「发布」
                        val card = AgentPostCard.parse(args)
                        present(tc.id, listOf(card))
                        AgentPostCard.receipt(card)
                    } else if (name == AgentRetitle.TOOL && retitle != null) {
                        val parsed = AppJson.parseToJsonElement(args).jsonObject
                        val title = parsed.argStr("title")
                        if (title.isNullOrBlank()) ToolReply.missing("title") else retitle(title, parsed.argBool("requested_by_user") == true)
                    } else interruptible { kotlinx.coroutines.withContext(sink) { tools.execute(name, withoutUserConfirmed(args)) } }
                }
                // 查询保留快照，展示在拿到结果后单独决定。没按格子记的工具集（插件、旧实现）还写在共用缓冲里，一并取走
                val drained = when {
                    refused != null || call.early != null || name in LOCAL_TOOLS -> emptyList()
                    else -> sink.widgets.toList() + (if (pre == null) tools.drainWidgets() else emptyList())
                }
                if (refused == null && call.early == null && name !in LOCAL_TOOLS) {
                    roundImages += sink.images
                    if (pre == null) roundImages += tools.drainImages()
                }
                // 确认卡直接展示，和待办卡一样不经 present_result；单独的 key，免得被同一调用的快照展示替换掉
                val (confirms, made) = drained.partition { it is ActivityConfirmWidget }
                if (confirms.isNotEmpty()) present("${tc.id}#confirm", confirms)
                var result: String
                val toolErrorMsg: String?
                // 已截过、已加外部定界的结果：最后不再截一次（截掉结尾的定界就失效了）
                var capped = false
                if (toolResult.isSuccess) {
                    result = toolResult.getOrThrow() as String
                    toolErrorMsg = call.early?.takeUnless { it.startsWith(AgentToolDeck.NOT_EXECUTED) }
                        ?: refused?.let { "用户未确认" }
                    val executed = call.early == null && refused == null && name != AgentWidgetPresentation.TOOL
                    if (executed && name !in LOCAL_TOOLS && tools.isExternalSource(name)) {
                        result = wrapExternal(name, capToolResult(result, name))
                        capped = true
                    }
                    if (executed && (made.isNotEmpty() || AgentWidgetPresentation.supportsResult(name))) {
                        snapshots[tc.id] = Snapshot(name, made)
                        if (made.isNotEmpty()) result += "\ncard_rows (original, 1-based):\n" + AgentWidgetPresentation.catalog(made)
                        result += "\nresult_id: ${tc.id}\npresentation: ready; not_shown; type: ${if (made.isEmpty()) "page_entry" else "data_card"}"
                        result += AgentWidgetPresentation.optionsLine(made)
                    }
                    // 兼容旧历史中的 show 参数；新工具表只提供后置展示。
                    if (executed && ToolShow.requested(args)) {
                        val presentation = runCatching {
                            AgentWidgetPresentation.apply(made, AgentWidgetPresentation.normalize(name, AgentWidgetPresentation.options(args)))
                        }
                        if (presentation.isSuccess) {
                            if (made.isNotEmpty()) {
                                present(tc.id, presentation.getOrThrow())
                                result += "\n" + AgentWidgetPresentation.receipt(presentation.getOrThrow())
                            } else if (name !in shownTools) shownTools += name
                        } else result += "\ncard_error: ${presentation.exceptionOrNull()?.message}"
                    }
                } else {
                    val e = toolResult.exceptionOrNull()
                    // 用户点了停止：取消不是工具出错，不能记成一次失败塞进历史，原样往上抛
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    // `:shared:data` 的 AuthExpiredException / `:data` 的 SessionExpiredException 都实现它
                    if (e is SessionExpiredFailure) throw e
                    result = "工具调用出错：${e?.message ?: "未知异常"}"
                    toolErrorMsg = e?.message ?: "未知异常"
                }
                if (!displayBatch) onToolResult(name, toolErrorMsg == null, toolErrorMsg)
                else if (toolErrorMsg != null) {
                    // 展示失败要再请求一轮：补发回调，让界面在这里拆开气泡并显示失败
                    displayOnly = false
                    onToolCall(name)
                    onToolResult(name, false, toolErrorMsg)
                }
                attached += released.keys
                toolCallCount++
                toolResults.add(buildJsonObject {
                    put("role", "tool")
                    put("tool_call_id", tc.id)
                    // 检索结果和退回的 schema 不截：截掉 input_schema 或名字行，模型就填不了参数、下一轮也认不回已放出的工具
                    val keepWhole = capped || name == AgentToolDeck.SEARCH || result.startsWith(AgentToolDeck.NOT_EXECUTED)
                    put("content", if (keepWhole) result else capToolResult(result, name))
                    if (released.isNotEmpty()) put(AgentToolDeck.DISCOVERY_KEY, released)
                })
                sink.finishTurn?.let { message ->
                    // 结束本轮，不再联网或执行同一批中排在停用之后的调用。
                    for (pending in sr.toolCalls.drop(callIndex + 1)) {
                        toolResults.add(buildJsonObject {
                            put("role", "tool")
                            put("tool_call_id", pending.id)
                            put("content", "status: not_started; reason: assistant_disabled")
                        })
                    }
                    messages.add(assistantMsg)
                    messages.addAll(toolResults)
                    messages.add(buildJsonObject {
                        put("role", "assistant")
                        put("content", message)
                    })
                    return message
                }
            }
            } catch (stopped: Throwable) {
                // 停止、切会话、某个调用登录失效：这一批已经做完的（可能有写操作）照样进历史，没做的记成没开始。
                // 不然模型看不见已建的待办、任务，用户说「再试一次」就会重复建一遍
                val expired = stopped is SessionExpiredFailure
                if (stopped !is kotlinx.coroutines.CancellationException && !expired) throw stopped
                val reason = when {
                    expired -> "login_expired"
                    stopped is com.xjtu.toolbox.auth.StaleSessionOperation -> "session_changed"
                    else -> "user_interrupt"
                }
                val completedIds = toolResults.map { it["tool_call_id"]?.stringValue }.toSet()
                for ((index, pending) in sr.toolCalls.withIndex()) {
                    if (pending.id in completedIds) continue
                    toolResults.add(buildJsonObject {
                        put("role", "tool")
                        put("tool_call_id", pending.id)
                        put("content", when {
                            index != activeCallIndex || !executingCall -> "status: not_started; reason: $reason"
                            expired -> "status: failed; reason: login_expired"
                            else -> "status: interrupted; reason: $reason; execution: unknown"
                        })
                    })
                }
                messages.add(assistantMsg)
                messages.addAll(toolResults)
                messages.add(buildJsonObject {
                    put("role", "assistant")
                    put("content", when (reason) {
                        "session_changed" -> "[会话已切换]"
                        "login_expired" -> "[登录中断]"
                        else -> "[用户打断]"
                    })
                })
                throw stopped
            } finally {
                // 停止、熔断、出错提前收尾时，还没轮到的预取不再跑
                prefetchJobs.forEach { it.cancel() }
            }
            remainingToolHint(toolCallCount)?.let { hint ->
                val last = toolResults.lastOrNull() ?: return@let
                toolResults[toolResults.lastIndex] = JsonObject(last + ("content" to JsonPrimitive(last["content"].stringValue + hint)))
            }
            // 工具读到的图（PDF 页面等）只能放在 user 消息里交给模型；模型不认图就在结果里说一声
            val images = roundImages.toList()
            val canSee = images.isNotEmpty() && AgentVision.supportsVision(config)
            if (images.isNotEmpty() && !canSee) {
                val last = toolResults.last()
                toolResults[toolResults.lastIndex] = JsonObject(
                    last + ("content" to JsonPrimitive(last["content"].stringValue + "\n（当前模型不能看图，这些图没交给你）")),
                )
            }
            messages.add(assistantMsg)
            toolResults.forEach { messages.add(it) }
            if (canSee) messages.add(buildJsonObject {
                put("role", "user")
                put(SYNTHETIC_KEY, true)
                put("content", buildJsonArray {
                    add(buildJsonObject { put("type", "text"); put("text", "（系统）上面工具读到的图：") })
                    images.forEach { uri ->
                        add(buildJsonObject {
                            put("type", "image_url")
                            put("image_url", buildJsonObject { put("url", uri) })
                        })
                    }
                })
            })
            // 历史停在 tool 消息上，下一条 user 接着发是合法序列
            if (displayOnly && !canSee) {
                assembled.append(sr.content)
                return assembled.toString()
            }
        }
    }

    /** 解包后的一次调用：[early] 非空时不执行，直接把它作为结果交回模型。 */
    private class ResolvedCall(
        val name: String,
        val arguments: String,
        val early: String? = null,
        val released: JsonObject = JsonObject(emptyMap()),
    )

    /**
     * [AgentToolDeck.CALL] 解包成真实工具；[native]（Anthropic 线）按名字直调的目录工具走同一套检查。
     * 目录里的工具没经检索放出过（本会话），不执行，返回它的 schema 让模型照着重调；
     * 参数先按目标工具的 schema 校验，不过关返回出错路径。
     */
    private fun resolveCall(tc: AgentToolCall, deck: AgentToolDeck, surfaced: Set<String>, attached: Set<String>, native: Boolean): ResolvedCall {
        val obj = AgentSchemaCheck.parseObject(tc.arguments)
            ?: return ResolvedCall(tc.name, tc.arguments, "error: bad_args; reason: 参数须为 JSON 对象")
        val wrapped = tc.name == AgentToolDeck.CALL
        if (!wrapped && !(native && deck.isDeferred(tc.name))) return ResolvedCall(tc.name, tc.arguments)
        val target = if (wrapped) obj.argStr("name")?.trim() else tc.name
        if (target.isNullOrEmpty()) return ResolvedCall(tc.name, tc.arguments, ToolReply.missing("name"))
        val def = deck.find(target)
            ?: return ResolvedCall(target, tc.arguments, "error: not_found; tool: $target; 先用 ${AgentToolDeck.SEARCH} 检索")
        if (deck.isDeferred(target) && target !in surfaced) {
            val discovery = deck.discoveryReply(listOf(def), attached)
            return ResolvedCall(target, tc.arguments,
                "${AgentToolDeck.NOT_EXECUTED}; reason: 未经 ${AgentToolDeck.SEARCH} 放出\n${discovery.text}", discovery.released)
        }
        // 数字、布尔写成字符串的先按 schema 换成原生类型：插件侧的校验不收字符串
        val schema = AgentToolDeck.parametersOf(def)
        val raw = if (wrapped) obj["input"] as? JsonObject ?: JsonObject(emptyMap()) else obj
        val input = AgentSchemaCheck.coerce(schema, raw)
        val errors = AgentSchemaCheck.errors(schema, input)
        if (errors.isNotEmpty()) return ResolvedCall(target, tc.arguments, "error: bad_args\n" + errors.joinToString("\n"))
        return ResolvedCall(target, input.toString())
    }

    /** 去掉只有卡片按钮能带的确认参数：模型自己带上也不算用户确认。 */
    private fun withoutUserConfirmed(args: String): String {
        val obj = runCatching { AppJson.parseToJsonElement(args).jsonObject }.getOrNull() ?: return args
        return if (USER_CONFIRMED_ARG in obj) JsonObject(obj - USER_CONFIRMED_ARG).toString() else args
    }

    /**
     * Chat 线的历史：去掉 Anthropic 线的原始块；只有 OpenAI 官方再删 `reasoning_content`（它不认）。
     * 自定义端点原样回传思维链：DeepSeek 系模型带 tools 时要求完整回传，删了会 400。
     */
    private fun messagesForProvider(messages: List<JsonElement>, config: AgentConfig): JsonArray {
        val drop = buildSet {
            add(AgentAnthropicFormat.NATIVE_KEY)
            add(AgentAnthropicFormat.SEARCHED_KEY)
            add(AgentToolDeck.DISCOVERY_KEY)
            add(SYNTHETIC_KEY)
            if (config.provider == AgentConfig.PROVIDER_OPENAI) add("reasoning_content")
        }
        return JsonArray(messages.map { el ->
            val src = el as? JsonObject ?: return@map el
            if (src.keys.none { it in drop }) src else JsonObject(src - drop)
        })
    }
}
