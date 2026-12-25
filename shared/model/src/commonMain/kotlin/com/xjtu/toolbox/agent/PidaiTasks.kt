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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
)

object PidaiTaskStore {
    const val MAX_TASKS = 5
    private const val KEY = "tasks"

    private val store get() = keyValueStore("pidai_tasks" + AccountContext.safeSuffix())
    private val serializer = ListSerializer(PidaiTask.serializer())

    fun all(): List<PidaiTask> =
        store.getString(KEY)?.let { runCatching { AppJson.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    private val lock = Any()

    /**
     * 读出、改、写回在同一把锁里做完：后台到点跑任务时会写 lastRun，同时用户可能让小岱加或取消任务。
     * 分开读写的话，后写的一方拿旧列表整份覆盖，刚取消的任务会被写回来接着跑，刚加的会丢。
     */
    private fun update(transform: (List<PidaiTask>) -> List<PidaiTask>?): Boolean = synchronizedBlock(lock) {
        val next = transform(all()) ?: return@synchronizedBlock false
        store.putString(KEY, AppJson.encodeToString(serializer, next))
        true
    }

    fun add(task: PidaiTask): Boolean = update { tasks -> if (tasks.size >= MAX_TASKS) null else tasks + task }

    fun remove(id: String) {
        update { tasks -> tasks.filterNot { it.id == id } }
    }

    fun markRun(id: String, at: Long) {
        update { tasks -> tasks.map { if (it.id == id) it.copy(lastRun = at) else it } }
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

/** 小岱管定时任务的工具 `task`（add / list / cancel）；合并前的三个旧名仍可执行。 */
object PidaiTaskAgentTools : AgentTools {

    private val DAY_CODES = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")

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
                        "后台只能查公开通知、联网搜索、校园地图，查不了要登录的课表、成绩。最多 ${PidaiTaskStore.MAX_TASKS} 个。",
                    mapOf(
                        "action" to buildJsonObject {
                            put("type", "string")
                            put("description", "add / list / cancel。")
                            put("enum", JsonArray(listOf("add", "list", "cancel").map { JsonPrimitive(it) }))
                        },
                        "prompt" to prop("add：到点要做的事，写成给自己的指令，如「看教务处有没有奖学金通知，有就列出来」。"),
                        "time" to prop("add：每天几点，HH:mm。"),
                        "days" to prop("add：MON,TUE,WED,THU,FRI,SAT,SUN 逗号分隔。缺省：每天。"),
                        "keyword" to prop("cancel：任务内容里的关键词。"),
                    ),
                    listOf("action"),
                ),
            ),
        ).toString()
    }

    override fun rateLimitKeyOf(toolName: String): String? = null

    /** 新建、取消后台任务都要用户点头：任务每天自己跑、能联网、会花 API 额度。 */
    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? {
        val args = runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrNull() ?: return null
        fun arg(k: String) = args[k].safeStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val action = if (toolName == "task") arg("action") else toolName
        return when (action) {
            "add", "schedule_task" -> ToolApproval(
                "允许小岱新建后台任务？",
                "每天 ${arg("time").orEmpty()}${arg("days")?.let { "（$it）" }.orEmpty()}：${arg("prompt").orEmpty()}\n到点会自动运行，可能联网，会用你的 API 额度。",
                ToolApproval.Kind.PERSISTENT,
            )
            "cancel", "cancel_task" -> ToolApproval("允许小岱取消后台任务？", "包含「${arg("keyword").orEmpty()}」的任务", ToolApproval.Kind.PERSISTENT)
            else -> null
        }
    }

    override suspend fun execute(name: String, argsJson: String): String {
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
                )
                if (!PidaiTaskStore.add(task)) return "error: limit_reached; max: ${PidaiTaskStore.MAX_TASKS}"
                "ok: scheduled; time: $time; days: ${arg("days") ?: "every_day"}; prompt: $prompt"
            }
            "list", "list_tasks" -> PidaiTaskStore.all().takeIf { it.isNotEmpty() }?.joinToString("\n") { t ->
                val days = if (t.days.isEmpty()) "每天" else t.days.joinToString(",") { DAY_CODES[it - 1] }
                "- ${t.hour.toString().padStart(2, '0')}:${t.minute.toString().padStart(2, '0')} $days｜${t.prompt}"
            } ?: ToolReply.empty("tasks")
            "cancel", "cancel_task" -> {
                val kw = arg("keyword") ?: return ToolReply.missing("keyword")
                val hits = PidaiTaskStore.all().filter { it.prompt.contains(kw) }
                when {
                    hits.isEmpty() -> ToolReply.notFound("task", kw, PidaiTaskStore.all().map { it.prompt })
                    hits.size > 1 -> "error: ambiguous_match; param: keyword; candidates: ${hits.joinToString("；") { it.prompt }}"
                    else -> { PidaiTaskStore.remove(hits.single().id); "ok: cancelled; prompt: ${hits.single().prompt}" }
                }
            }
            else -> if (name == "task") ToolReply.badValue("action", "add/list/cancel") else ToolReply.notFound("tool", name)
        }
    }
}
