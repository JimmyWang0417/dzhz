package com.xjtu.toolbox.notification

import com.xjtu.toolbox.lms.LmsReminderPreferences
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.util.AppJson

/**
 * 后台提醒的开关与去重游标（存储文件 `reminder_watch`，键名不变）。
 *
 * 开关默认**全关**（[ReminderKind.GRADE] 例外）：学校的几项要在后台悄悄登录学校系统，
 * 社区两项要用 GitHub 令牌定时查询，有额外代价的功能由用户自己打开。
 * 去重游标不进备份：重装后当第一次见到，宁可重复提醒一条，也别因为游标错位漏提醒。
 */
class ReminderState(private val store: KeyValueStore = keyValueStore(PREFS)) {

    internal val community = CommunityWatch(store)

    private fun <T> access(block: () -> T): T = synchronizedBlock(LOCK) {
        // 文件快照可能被另一个进程替换。进锁后再读最新开关和游标，写入时保留其他提醒的值。
        store.withFreshSnapshot(block)
    }

    private fun enabled(kind: ReminderKind) = store.getBoolean("enabled_${kind.key}", kind.defaultEnabled)

    private fun readGeneration(kind: ReminderKind) = store.getInt("generation_${kind.key}", 0)

    fun isEnabled(kind: ReminderKind): Boolean = access { enabled(kind) }

    /** 过滤条件变动时，两路思源检查都应丢弃在途结果，保留已送达的游标。 */
    var filterCompletedLms: Boolean
        get() = access { store.getBoolean(LmsReminderPreferences.FILTER_COMPLETED, false) }
        set(value) = access {
            if (store.getBoolean(LmsReminderPreferences.FILTER_COMPLETED, false) == value) return@access
            for (kind in listOf(ReminderKind.LMS, ReminderKind.LMS_MESSAGE)) {
                store.putInt("generation_${kind.key}", readGeneration(kind) + 1)
            }
            store.putBoolean(LmsReminderPreferences.FILTER_COMPLETED, value)
        }

    /** 在同一份快照中读取开关与代数。未订阅的项目不能在任务中途加入。 */
    internal fun enabledGeneration(kind: ReminderKind): Int? = access {
        if (enabled(kind)) readGeneration(kind) else null
    }

    /** 同一任务的所有订阅必须来自同一个进程间快照，尤其是共用登录的思源两项。 */
    internal fun enabledGenerations(watch: CampusWatch): Map<ReminderKind, Int> = access {
        watch.kinds.filter(::enabled).associateWith(::readGeneration)
    }

    /** 关闭再打开仍然作废先前启动的检查，重复设置同一值不作废。 */
    internal fun recordGradeCheck(expected: Int?, post: () -> ReminderMessage?): ReminderMessage? = access {
        val kind = ReminderKind.GRADE
        if (!enabled(kind) || (expected != null && readGeneration(kind) != expected)) null else post()
    }

    // 学堂消息是否接管截止通知取决于两路开关，本地作业提醒只取决于自身。
    fun lmsCurrent(kind: ReminderKind, due: Int, messages: Int): Boolean = access {
        enabled(kind) && readGeneration(ReminderKind.LMS) == due &&
            (kind == ReminderKind.LMS || readGeneration(ReminderKind.LMS_MESSAGE) == messages)
    }

    fun generation(kind: ReminderKind): Int = access { readGeneration(kind) }

    /** 关掉时连基线一起清掉：再打开重新建基线，关着期间的旧事不补推。 */
    fun setEnabled(kind: ReminderKind, value: Boolean) {
        val activity = com.xjtu.toolbox.community.CommunityActivityKind.entries.firstOrNull { it.reminder == kind }
        // 社区开关有自己的原子读写与换代逻辑，不嵌套两次文件快照。
        if (activity != null) community.setEnabled(activity, value)
        access {
            if (activity == null) {
                if (enabled(kind) != value) store.putInt("generation_${kind.key}", readGeneration(kind) + 1)
                store.putBoolean("enabled_${kind.key}", value)
            }
            if (!value) {
                store.remove("baselined_${kind.key}")
                // 校园卡低余额是状态型提醒：关掉后清掉已提醒标记，再打开时按当前余额重新判定
                if (kind == ReminderKind.CAMPUS_CARD) store.remove("seen_${kind.key}")
            }
        }
    }

    /** 是否已把当前能看到的条目记为基线（基线之前的不提醒）。 */
    fun isBaselined(kind: ReminderKind): Boolean = access { store.getBoolean("baselined_${kind.key}", false) }

    fun setBaselined(kind: ReminderKind) = access { store.putBoolean("baselined_${kind.key}", true) }

    /** 这条提醒过没有。id 要能长期稳定标识一件事（作业 id、考试课程+日期）。 */
    fun hasSeen(kind: ReminderKind, id: String): Boolean = id in seen(kind)

    /** 前台和后台可能同时检查，低余额判定、写入收纳和记录已提醒必须串行。 */
    internal fun recordCampusCardCheck(
        id: String, balance: Double, runwayDays: Int?,
        expectedGeneration: Int? = null,
        post: () -> ReminderMessage,
    ): ReminderMessage? {
        val kind = ReminderKind.CAMPUS_CARD
        return access {
            if (!enabled(kind) || expectedGeneration != null && readGeneration(kind) != expectedGeneration) {
                return@access null
            }
            val previous = readSeen(kind)
            when (ReminderRules.campusCardDecision(balance, runwayDays, id in previous)) {
                ReminderRules.CampusCardDecision.NOTIFY -> {
                    val message = post()
                    writeSeen(kind, (previous + id).takeLast(MAX_SEEN))
                    message
                }
                ReminderRules.CampusCardDecision.RESET -> {
                    writeSeen(kind, previous.filterNot { it == id })
                    null
                }
                ReminderRules.CampusCardDecision.NONE -> null
            }
        }
    }

    /** 再次见到的挪到最新，超上限时先丢的是早已看不到的旧条目。 */
    fun markSeen(kind: ReminderKind, ids: Collection<String>) = access {
        if (ids.isEmpty()) return@access
        val again = ids.toSet()
        writeSeen(kind, (readSeen(kind).filterNot { it in again } + again).takeLast(MAX_SEEN))
    }

    /** 忘掉某一条的提醒记录（用户改了自建待办的截止时间：按新时间再提醒一回）。 */
    fun forget(kind: ReminderKind, ids: Collection<String>) = access {
        if (ids.isEmpty()) return@access
        val gone = ids.toSet()
        writeSeen(kind, readSeen(kind).filterNot { it in gone })
    }

    fun seen(kind: ReminderKind): List<String> = access { readSeen(kind) }

    private fun readSeen(kind: ReminderKind): List<String> =
        store.getString("seen_${kind.key}").orEmpty().split('\n').filter { it.isNotBlank() }

    private fun writeSeen(kind: ReminderKind, ids: List<String>) =
        store.putString("seen_${kind.key}", ids.joinToString("\n"))

    private fun examKey(account: String?) =
        "seen_exam_" + com.xjtu.toolbox.account.AccountContext.scheduleSuffix(account)

    internal fun seenExams(account: String?): Set<String> = access {
        store.getStringSet(examKey(account)).orEmpty()
    }

    /** 老版 seen_schedule 只有课名和日期，无法判定所属账号。新回执随身携带原分区，不读当前账号。 */
    internal fun pendingExamKey(account: String?, ids: Collection<String>): String? = access {
        val key = examKey(account)
        val seen = store.getStringSet(key).orEmpty()
        val fresh = ids.distinct().filterNot { it in seen }
        if (fresh.isEmpty()) null else "$key:${fresh.joinToString("\n")}"
    }

    internal fun markExamDelivered(receipt: String) = access {
        val key = receipt.substringBefore(':')
        val ids = receipt.substringAfter(':', "").split('\n').filter { it.isNotEmpty() }
        if (!key.startsWith("seen_exam_") || ids.isEmpty()) return@access
        val previous = store.getStringSet(key).orEmpty()
        store.putStringSet(key, (ids.toSet() + previous).take(MAX_SEEN).toSet())
    }

    private fun examPlanKey(account: String) =
        "exam_plan_" + com.xjtu.toolbox.account.AccountContext.scheduleSuffix(account)

    private fun readExamPlan(account: String): ExamPlanRecord = store.getString(examPlanKey(account))
        ?.let { runCatching { AppJson.decodeFromString<ExamPlanRecord>(it) }.getOrNull() } ?: ExamPlanRecord()

    internal fun examPlan(account: String): ExamPlanRecord = access { readExamPlan(account) }

    /** [change] 的第二个参数是旧版记下的提醒过的考试；并入新计划后就不再需要，随即删掉。 */
    internal fun updateExamPlan(account: String, change: (ExamPlanRecord, seen: Set<String>) -> ExamPlanRecord) = access {
        val old = readExamPlan(account)
        val seen = store.getStringSet(examKey(account)).orEmpty()
        val next = change(old, seen)
        if (next != old) store.putString(examPlanKey(account), AppJson.encodeToString(next))
        if (seen.isNotEmpty() && next.exams.isNotEmpty()) store.remove(examKey(account))
    }

    internal fun clearExamAndBalance(account: String) = access {
        require(account.isNotBlank())
        store.remove(examKey(account))
        store.remove(examPlanKey(account))
        val kind = ReminderKind.CAMPUS_CARD
        val previous = readSeen(kind)
        val remaining = previous.filterNot { it == ReminderRules.campusCardLowKey(account) }
        if (remaining.size != previous.size) {
            if (remaining.isEmpty()) store.remove("seen_${kind.key}") else writeSeen(kind, remaining)
        }
    }

    private fun lmsKey(kind: ReminderKind, account: String) =
        "cursor_${kind.key}_${com.xjtu.toolbox.account.AccountContext.scheduleSuffix(account)}"

    fun clearLmsAccount(account: String) = access {
        require(account.isNotBlank())
        store.remove(lmsSessionKey(account))
        store.remove(lmsKey(ReminderKind.LMS, account))
        store.remove(lmsKey(ReminderKind.LMS_MESSAGE, account))
    }

    // 只为正在使用的账号保存随机标记。删号时连键一起删除，再次添加同一账号也不会接受旧回执。
    private fun lmsSessionKey(account: String) =
        "lms_session_" + com.xjtu.toolbox.account.AccountContext.scheduleSuffix(account)

    @OptIn(kotlin.uuid.ExperimentalUuidApi::class)
    private fun sessionFor(account: String): String {
        val key = lmsSessionKey(account)
        return store.getString(key) ?: kotlin.uuid.Uuid.random().toString().also { store.putString(key, it) }
    }

    internal fun beginLmsCheck(account: String): String = access {
        require(account.isNotBlank())
        sessionFor(account)
    }

    internal class LmsReceipt(
        val kind: ReminderKind,
        val account: String,
        val generation: Int,
        val session: String,
        val batch: LmsReminder.Batch,
    )

    /** 收纳和系统通知分开确认。收纳成功后只生成内存回执，不提前写去重游标。 */
    internal fun prepareLmsCheck(
        kind: ReminderKind,
        account: String,
        expected: Int?,
        expectedSession: String? = null,
        post: (seen: Set<String>, dueEnabled: Boolean) -> List<LmsReminder.Batch>,
    ): List<LmsReceipt> = access {
        require(kind == ReminderKind.LMS || kind == ReminderKind.LMS_MESSAGE)
        val generation = readGeneration(kind)
        if (account.isBlank() || !enabled(kind) || expected != null && generation != expected)
            return@access emptyList()
        val session = expectedSession ?: sessionFor(account)
        if (expectedSession != null && store.getString(lmsSessionKey(account)) != session) return@access emptyList()
        val seen = store.getStringSet(lmsKey(kind, account)).orEmpty()
        post(seen, enabled(ReminderKind.LMS)).map { LmsReceipt(kind, account, generation, session, it) }
    }

    /** 分组的回执可能乱序到达。每次都从最新快照合并，忽略清理账号或切换开关之前的回执。 */
    internal fun commitLmsDelivery(receipt: LmsReceipt) = access {
        val kind = receipt.kind
        if (!enabled(kind) || receipt.generation != readGeneration(kind) || receipt.session != store.getString(lmsSessionKey(receipt.account)))
            return@access
        val key = lmsKey(kind, receipt.account)
        val seen = store.getStringSet(key).orEmpty()
        val keep = maxOf(MAX_SEEN, LmsReminder.MAX_MESSAGE_PAGES * com.xjtu.toolbox.lms.LMS_MESSAGE_PAGE_SIZE)
        store.putStringSet(key, (receipt.batch.ids.toSet() + seen).take(keep).toSet())
    }

    companion object {
        /** 进程内所有实例共用这把锁：Worker 与界面各拿一个 ReminderState 也不能同时读-改-写。 */
        private val LOCK = Any()

        const val PREFS = CommunityWatch.PREFS

        /** 已提醒过的条目上限，超出从最旧的丢掉，避免存储无限涨。 */
        private const val MAX_SEEN = 200
    }
}

