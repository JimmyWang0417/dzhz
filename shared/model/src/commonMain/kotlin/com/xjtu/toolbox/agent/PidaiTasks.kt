package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock

/** 用户交给小岱的定时任务：到点由后台跑一次，结果进收纳和通知。 */
@Serializable
data class PidaiTask(
    val id: String,
    val prompt: String,
    val hour: Int,
    val minute: Int,
    /** 1=周一 … 7=周日；空 = 每天。 */
    val days: List<Int> = emptyList(),
    val lastRun: Long = 0L,
    /** 用户同意过这件任务在后台查询登录后的数据（课表、成绩等）。旧任务没问过，一律为 false。 */
    val campusData: Boolean = false,
)

object PidaiTaskStore {
    const val MAX_TASKS = 5
    private const val KEY = "tasks"

    private fun storeFor(accountId: String?) = keyValueStore("pidai_tasks" + AccountContext.suffixFor(accountId))
    private val serializer = ListSerializer(PidaiTask.serializer())

    fun all(): List<PidaiTask> = all(AccountContext.activeAccountId)

    fun all(accountId: String?): List<PidaiTask> =
        storeFor(accountId).getString(KEY)?.let { runCatching { AppJson.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    private val lock = Any()

    /**
     * 读出、改、写回在同一把锁里做完：后台到点跑任务时会写 lastRun，同时用户可能让小岱加或取消任务。
     * 分开读写的话，后写的一方拿旧列表整份覆盖，刚取消的任务会被写回来接着跑，刚加的会丢。
     */
    private fun update(accountId: String?, transform: (List<PidaiTask>) -> List<PidaiTask>?): Boolean = synchronizedBlock(lock) {
        val next = transform(all(accountId)) ?: return@synchronizedBlock false
        storeFor(accountId).putString(KEY, AppJson.encodeToString(serializer, next))
        true
    }

    fun add(task: PidaiTask): Boolean = add(AccountContext.activeAccountId, task)

    fun add(accountId: String?, task: PidaiTask): Boolean =
        update(accountId) { tasks -> if (tasks.size >= MAX_TASKS) null else tasks + task }

    fun remove(id: String) = remove(AccountContext.activeAccountId, id)

    fun remove(accountId: String?, id: String) {
        update(accountId) { tasks -> tasks.filterNot { it.id == id } }
    }

    fun markRun(id: String, at: Long) = markRun(AccountContext.activeAccountId, id, at)

    fun markRun(accountId: String?, id: String, at: Long) {
        update(accountId) { tasks -> tasks.map { if (it.id == id) it.copy(lastRun = at) else it } }
    }

    /** 后台约一小时看一次：跨过零点的那一次，前一天深夜该跑的还补得上。 */
    private const val CATCH_UP_HOURS = 3

    /**
     * [now] 这一刻该跑的任务：最近一次该跑的时刻已过、那一次还没跑过。
     * 前一天的只在 [CATCH_UP_HOURS] 小时内补，隔得更久就算了，不在第二天白天补发昨晚的。
     */
    fun due(now: LocalDateTime, tasks: List<PidaiTask> = all()): List<PidaiTask> = tasks.filter { dueDate(now, it) != null }

    /** [t] 现在该跑的是哪一天的那次；不该跑为 null。零点后补跑的算前一天的。 */
    fun dueDate(now: LocalDateTime, t: PidaiTask): LocalDate? {
        val nowMs = now.toInstant(CampusTimeZone).toEpochMilliseconds()
        fun missed(date: LocalDate, withinMs: Long): Boolean {
            if (t.days.isNotEmpty() && date.dayOfWeek.isoDayNumber !in t.days) return false
            val slot = LocalDateTime(date, LocalTime(t.hour, t.minute)).toInstant(CampusTimeZone).toEpochMilliseconds()
            return nowMs - slot in 0..withinMs && t.lastRun < slot
        }
        val yesterday = now.date.minus(1, DateTimeUnit.DAY)
        return when {
            missed(now.date, Long.MAX_VALUE) -> now.date
            missed(yesterday, CATCH_UP_HOURS * 3_600_000L) -> yesterday
            else -> null
        }
    }
}

/** 后台定时任务的每日调用预算（按账号、按天隔离，单键原子写入避免跨天部分失败）。 */
object PidaiTaskBudget {
    const val DAILY_BUDGET = 6
    private const val KEY_RECORD = "record"
    private const val MAX_RETAINED_DAYS = 7
    private val mapSerializer = MapSerializer(String.serializer(), Int.serializer())
    private val lock = Any()

    private fun storeFor(accountId: String) = keyValueStore("pidai_budget" + AccountContext.scheduleSuffix(accountId))

    private fun countsFor(store: com.xjtu.toolbox.platform.KeyValueStore): Map<String, Int> {
        val raw = store.getString(KEY_RECORD)
        if (raw != null) return runCatching { AppJson.decodeFromString(mapSerializer, raw) }.getOrNull().orEmpty()
        // 旧版鸿蒙只存当天的 day/count。仅在同一无损分区中继承，不能猜测标点账号的旧键归属。
        val day = store.getString("day")?.takeIf { it.isNotBlank() } ?: return emptyMap()
        return mapOf(day to store.getInt("count", 0).coerceAtLeast(0))
    }

    fun take(accountId: String, today: String, maxPerDay: Int = DAILY_BUDGET): Boolean = synchronizedBlock(lock) {
        if (accountId.isBlank() || today.isBlank() || maxPerDay <= 0) return@synchronizedBlock false
        val store = storeFor(accountId)
        val counts = countsFor(store)
        val count = counts[today] ?: 0
        if (count >= maxPerDay) return@synchronizedBlock false
        val updated = LinkedHashMap<String, Int>(counts.size + 1)
        counts.entries
            .filter { it.key != today && it.value > 0 }
            .sortedByDescending { it.key }
            .take(MAX_RETAINED_DAYS - 1)
            .forEach { (day, used) -> updated[day] = used }
        updated[today] = count + 1
        store.putString(KEY_RECORD, AppJson.encodeToString(mapSerializer, updated))
        true
    }

    fun used(accountId: String, today: String): Int = synchronizedBlock(lock) {
        if (accountId.isBlank() || today.isBlank()) return@synchronizedBlock 0
        countsFor(storeFor(accountId))[today] ?: 0
    }
}

/** 鸿蒙后台任务桥接输出裁剪：保证序列化后严格小于 64 KiB。 */
object PidaiDeferredPayload {
    const val WORK_ID = 20
    const val NOTICE_ID = 3500
    const val MAX_BYTES = 60_000
    const val MAX_NOTICES = 5

    data class Notice(val id: Int, val title: String, val detail: String, val clickUri: String)

    fun clip(text: String, maxUnits: Int): String {
        if (text.length <= maxUnits) return text
        if (maxUnits <= 1) return "…"
        val end = if (text[maxUnits - 2].isHighSurrogate()) maxUnits - 2 else maxUnits - 1
        return text.take(end) + "…"
    }

    fun encode(notices: List<Notice>, maxBytes: Int = MAX_BYTES): String {
        if (notices.isEmpty()) return ""
        val bounded = notices.take(MAX_NOTICES)
        var titleLimit = 96
        var detailLimit = 384
        repeat(8) {
            val json = buildJsonObject {
                put("notices", JsonArray(bounded.map { n ->
                    val detail = clip(n.detail, detailLimit)
                    buildJsonObject {
                        put("id", n.id)
                        put("body", buildJsonObject {
                            put("title", clip(n.title, titleLimit))
                            put("detail", detail)
                            put("expandedText", detail)
                            put("clickUri", n.clickUri)
                        })
                    }
                }))
            }.toString()
            if (json.encodeToByteArray().size <= maxBytes) return json
            titleLimit = (titleLimit / 2).coerceAtLeast(16)
            detailLimit = (detailLimit / 2).coerceAtLeast(24)
        }
        return ""
    }
}

/** 小岱管定时任务的工具 `task`（add / list / cancel）；合并前的三个旧名仍可执行。 */
object PidaiTaskAgentTools : AgentTools {

    internal val DAY_CODES = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")

    override val legacyNames = setOf("schedule_task", "list_tasks", "cancel_task")

    override val toolDefinitions: String by lazy {
        fun prop(d: String) = buildJsonObject { put("type", "string"); put("description", d) }
        fun tool(name: String, desc: String, props: Map<String, JsonObject>, required: List<String>) = buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", name)
                put("description", desc)
                put("parameters", buildJsonObject {
                    put("type", "object")
                    put("properties", JsonObject(props))
                    put("required", JsonArray(required.map { JsonPrimitive(it) }))
                })
            })
        }
        JsonArray(
            listOf(
                tool(
                    "task",
                    "小岱的后台定时任务，到点把结果推送到通知和「消息收纳」：add 新建，list 列出，cancel 取消。" +
                        "后台默认只有公开通知、联网搜索、校园地图；课表、考试、成绩、作业、考勤、校园卡、图书馆预约要带 campus_data=true 才查得到。最多 ${PidaiTaskStore.MAX_TASKS} 个。",
                    mapOf(
                        "action" to buildJsonObject {
                            put("type", "string")
                            put("description", "add / list / cancel。")
                            put("enum", JsonArray(listOf("add", "list", "cancel").map { JsonPrimitive(it) }))
                        },
                        "prompt" to prop("add：到点要做的事，写成给自己的指令，如「看教务处有没有奖学金通知，有就列出来」。"),
                        "time" to prop("add：每天几点，HH:mm。"),
                        "days" to prop("add：MON,TUE,WED,THU,FRI,SAT,SUN 逗号分隔。缺省：每天。"),
                        "campus_data" to buildJsonObject {
                            put("type", "boolean")
                            put("description", "add：任务要查登录后的数据时为 true。缺省：false。")
                        },
                        "keyword" to prop("cancel：任务内容里的关键词。"),
                    ),
                    listOf("action"),
                ),
            ),
        ).toString()
    }

    override fun rateLimitKeyOf(toolName: String): String? = null

    private fun wantsCampusData(args: JsonObject): Boolean = (args["campus_data"] as? JsonPrimitive)?.booleanOrNull == true

    /** 新建、取消后台任务都要用户点头：任务每天自己跑、能联网、会花 API 额度。 */
    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? {
        val args = runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrNull() ?: return null
        fun arg(k: String) = args[k].safeStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val action = if (toolName == "task") arg("action") else toolName
        val campus = if (wantsCampusData(args)) {
            "\n每次运行会在后台登录学校系统，查询课表、成绩、作业等数据，并发送给你选的模型服务商。"
        } else ""
        return when (action) {
            "add", "schedule_task" -> ToolApproval(
                "允许小岱新建后台任务？",
                "每天 ${arg("time").orEmpty()}${arg("days")?.let { "（$it）" }.orEmpty()}：${arg("prompt").orEmpty()}\n到点会自动运行，可能联网，会用你的 API 额度。$campus",
                ToolApproval.Kind.PERSISTENT,
            )
            "cancel", "cancel_task" -> ToolApproval("允许小岱取消后台任务？", "包含「${arg("keyword").orEmpty()}」的任务", ToolApproval.Kind.PERSISTENT)
            else -> null
        }
    }

    override suspend fun execute(name: String, argsJson: String): String =
        executeForAccount(AccountContext.activeAccountId, name, argsJson)

    internal fun executeForAccount(
        accountId: String?,
        name: String,
        argsJson: String,
        onChanged: (() -> Unit)? = null,
    ): String {
        val args = runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrDefault(JsonObject(emptyMap()))
        fun arg(k: String) = args[k].safeStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val action = if (name == "task") arg("action") ?: return ToolReply.missing("action") else name
        return when (action) {
            "add", "schedule_task" -> {
                val prompt = arg("prompt") ?: return ToolReply.missing("prompt")
                val time = arg("time") ?: return ToolReply.missing("time")
                val (h, m) = Regex("""^(\d{1,2}):(\d{2})$""").find(time)?.destructured?.let { (a, b) -> a.toInt() to b.toInt() }
                    ?.takeIf { (a, b) -> a in 0..23 && b in 0..59 } ?: return ToolReply.badFormat("time", "HH:mm")
                val days = arg("days")?.split(',')?.map { it.trim().uppercase() }?.filter { it.isNotEmpty() }?.map { code ->
                    DAY_CODES.indexOf(code).takeIf { it >= 0 }?.plus(1) ?: return ToolReply.badValue("days", DAY_CODES.joinToString(","))
                }.orEmpty()
                val task = PidaiTask(
                    id = "t" + Clock.System.now().toEpochMilliseconds(),
                    prompt = prompt, hour = h, minute = m, days = days.distinct().sorted(),
                    // 今天已经过点的不补跑，从下一次开始
                    lastRun = Clock.System.now().toEpochMilliseconds(),
                    campusData = wantsCampusData(args),
                )
                if (!PidaiTaskStore.add(accountId, task)) return "error: limit_reached; max: ${PidaiTaskStore.MAX_TASKS}"
                onChanged?.invoke()
                "ok: scheduled; time: $time; days: ${arg("days") ?: "every_day"}; campus_data: ${task.campusData}; prompt: $prompt"
            }
            "list", "list_tasks" -> PidaiTaskStore.all(accountId).takeIf { it.isNotEmpty() }?.joinToString("\n") { t ->
                val days = if (t.days.isEmpty()) "每天" else t.days.joinToString(",") { DAY_CODES[it - 1] }
                "- ${t.hour.toString().padStart(2, '0')}:${t.minute.toString().padStart(2, '0')} $days｜${t.prompt}${if (t.campusData) "｜可查登录后的数据" else ""}"
            } ?: ToolReply.empty("tasks")
            "cancel", "cancel_task" -> {
                val kw = arg("keyword") ?: return ToolReply.missing("keyword")
                val tasks = PidaiTaskStore.all(accountId)
                val hits = tasks.filter { it.prompt.contains(kw) }
                when {
                    hits.isEmpty() -> ToolReply.notFound("task", kw, tasks.map { it.prompt })
                    hits.size > 1 -> "error: ambiguous_match; param: keyword; candidates: ${hits.joinToString("；") { it.prompt }}"
                    else -> {
                        PidaiTaskStore.remove(accountId, hits.single().id)
                        onChanged?.invoke()
                        "ok: cancelled; prompt: ${hits.single().prompt}"
                    }
                }
            }
            else -> if (name == "task") ToolReply.badValue("action", "add/list/cancel") else ToolReply.notFound("tool", name)
        }
    }
}

/** 绑定账号与切号校验的定时任务工具，防止异步执行期间跨账号写入。 */
class ScopedPidaiTaskAgentTools(
    private val accountId: String,
    private val isCurrent: () -> Boolean,
    private val onChanged: () -> Unit = {},
) : AgentTools {
    override val legacyNames: Set<String> get() = PidaiTaskAgentTools.legacyNames
    override val toolDefinitions: String get() = PidaiTaskAgentTools.toolDefinitions
    override fun rateLimitKeyOf(toolName: String): String? = PidaiTaskAgentTools.rateLimitKeyOf(toolName)
    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? =
        if (!isCurrent()) null else PidaiTaskAgentTools.approvalFor(toolName, argsJson, context)

    override suspend fun execute(name: String, argsJson: String): String {
        if (accountId.isBlank() || !isCurrent()) return "error: account_switched"
        return PidaiTaskAgentTools.executeForAccount(accountId, name, argsJson) {
            if (isCurrent()) onChanged()
        }
    }
}
