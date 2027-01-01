// l10n-ignore-file (shared LLM background brief instructions & JSON output protocol)
package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.AppJson
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * Shared scheduling windows, budget cap, and once-per-day guards for Xiaodai's
 * background morning brief, evening brief, and Sunday weekly report.
 */
object PidaiBriefRules {

    enum class Kind(val key: String) {
        MORNING("morning"),
        EVENING("evening"),
        WEEKLY("weekly"),
    }

    /** Maximum background LLM calls per account per day (briefs + scheduled tasks combined). */
    const val DAILY_BUDGET = PidaiTaskBudget.DAILY_BUDGET

    /** Morning brief window: 06:30..09:59 campus time. */
    val MORNING_WINDOW: IntRange = 6 * 60 + 30 until 10 * 60

    /** Evening brief window: 20:30..22:59 campus time. */
    val EVENING_WINDOW: IntRange = 20 * 60 + 30 until 23 * 60

    /** Sunday weekly report window: 20:00..22:59 campus time. */
    val WEEKLY_WINDOW: IntRange = 20 * 60 until 23 * 60

    private const val PREFS_PREFIX = "pidai_brief_runs"
    private const val KEY_DONE = "done_by_kind"
    private val mapSerializer = MapSerializer(String.serializer(), String.serializer())
    private val lock = Any()

    /** Which briefs are eligible to run at [now] under [level] and [weeklyEnabled]. */
    fun dueBriefs(
        now: LocalDateTime,
        level: ProactiveLevel,
        weeklyEnabled: Boolean,
    ): List<Kind> {
        if (level == ProactiveLevel.OFF) return emptyList()
        val minute = now.hour * 60 + now.minute
        return buildList {
            if (minute in MORNING_WINDOW) add(Kind.MORNING)
            if (level == ProactiveLevel.STANDARD && minute in EVENING_WINDOW) add(Kind.EVENING)
            if (now.date.dayOfWeek == DayOfWeek.SUNDAY && minute in WEEKLY_WINDOW && weeklyEnabled) {
                add(Kind.WEEKLY)
            }
        }
    }

    /** Whether a background deferred worker should be registered for [accountId]. */
    fun shouldSchedule(
        accountId: String?,
        level: ProactiveLevel,
        hasTasks: Boolean,
    ): Boolean {
        if (accountId.isNullOrBlank() || accountId == DEMO_ACCOUNT_ID) return false
        return hasTasks || level != ProactiveLevel.OFF
    }

    private fun storeFor(accountId: String) =
        keyValueStore(PREFS_PREFIX + AccountContext.scheduleSuffix(accountId))

    /** Returns true once per (accountId, kind, today) and persists the marker atomically. */
    fun markOnce(accountId: String, kind: Kind, today: String): Boolean =
        markOnce(accountId, kind.key, today)

    fun markOnce(accountId: String, kind: String, today: String): Boolean = synchronizedBlock(lock) {
        if (accountId.isBlank() || kind.isBlank() || today.isBlank()) return@synchronizedBlock false
        val store = storeFor(accountId)
        val current = store.getString(KEY_DONE)
            ?.let { runCatching { AppJson.decodeFromString(mapSerializer, it) }.getOrNull() }
            .orEmpty()
        if (current[kind] == today) return@synchronizedBlock false
        val updated = current + (kind to today)
        store.putString(KEY_DONE, AppJson.encodeToString(mapSerializer, updated))
        true
    }

    fun hasRunToday(accountId: String, kind: Kind, today: String): Boolean = synchronizedBlock(lock) {
        if (accountId.isBlank() || today.isBlank()) return@synchronizedBlock false
        val current = storeFor(accountId).getString(KEY_DONE)
            ?.let { runCatching { AppJson.decodeFromString(mapSerializer, it) }.getOrNull() }
            .orEmpty()
        current[kind.key] == today
    }

    fun clearAccount(accountId: String) {
        if (accountId.isBlank()) return
        synchronizedBlock(lock) {
            storeFor(accountId).erasePartition()
        }
    }

    const val PLAIN_TEXT_NOTE =
        "\ntitle 和 body 都是纯文本：不用 Markdown（**、#、-、反引号、[链接](…)），分行直接换行。" +
            "\n遵守记忆里用户的偏好：他说过不想看的内容不写；他说过不要这类推送，就只输出 {\"title\":\"\",\"body\":\"\"}。"

    val MORNING_BRIEF_INSTRUCTION: String = """
任务：写一条早上的「今日简报」推送。依据给你的今天的课、待办和余额；可以用 get_notifications 看看今天有没有要紧的公开通知，campus_map 算一下课间要不要赶。
- 只说今天要知道、要做的事；先说最要紧的。余额不多才提余额。
- 语气是朋友提醒，不要客套。
只输出：{"title":"不超过 16 字","body":"不超过 120 字，2–4 行，每行一件事"}
    """.trimIndent() + PLAIN_TEXT_NOTE

    val EVENING_BRIEF_INSTRUCTION: String = """
任务：写一条晚上的「明日预告」推送：明天第一节几点在哪、要带什么、哪些待办快到期。明天没课就说一声，提醒一件最该做的事。
只输出：{"title":"不超过 16 字","body":"不超过 100 字，2–3 行"}
    """.trimIndent() + PLAIN_TEXT_NOTE

    val WEEKLY_COMMENT_INSTRUCTION: String = """
任务：给用户的「小岱周报」写一句点评。给你的是他这周的作业、下周 DDL 和校园卡消费，数字已经写在周报里，不要复述。
- 抓最值得说的一件：没交的作业、扎堆的 DDL、花得明显多或少；都平常就轻松说一句。
- 用你自己的说话风格，像朋友，不说教。
只输出：{"comment":"不超过 40 字的纯文本，不用 Markdown"}。用户不想收到这类推送时只输出 {"comment":""}。
    """.trimIndent()
}
