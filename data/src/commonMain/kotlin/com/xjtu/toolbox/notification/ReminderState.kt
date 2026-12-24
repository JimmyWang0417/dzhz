package com.xjtu.toolbox.notification

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore

/**
 * 后台提醒的开关与去重游标（存储文件 `reminder_watch`，键名不变）。
 *
 * 开关默认**全关**（[ReminderKind.GRADE] 例外）：学校的几项要在后台悄悄登录学校系统，
 * 社区两项要用 GitHub 令牌定时查询，有额外代价的功能由用户自己打开。
 * 去重游标不进备份：重装后当第一次见到，宁可重复提醒一条，也别因为游标错位漏提醒。
 */
class ReminderState(private val store: KeyValueStore = keyValueStore(PREFS)) {

    fun isEnabled(kind: ReminderKind): Boolean = synchronized(LOCK) { store.getBoolean("enabled_${kind.key}", kind.defaultEnabled) }

    /** 关掉时连基线一起清掉：再打开重新建基线，关着期间的旧事不补推。 */
    fun setEnabled(kind: ReminderKind, value: Boolean) = synchronized(LOCK) {
        store.putBoolean("enabled_${kind.key}", value)
        if (!value) {
            store.remove("baselined_${kind.key}")
            // 校园卡低余额是状态型提醒：关掉后清掉已提醒标记，再打开时按当前余额重新判定
            if (kind == ReminderKind.CAMPUS_CARD) store.remove("seen_${kind.key}")
        }
    }

    /** 是否已把当前能看到的条目记为基线（基线之前的不提醒）。 */
    fun isBaselined(kind: ReminderKind): Boolean = synchronized(LOCK) { store.getBoolean("baselined_${kind.key}", false) }

    fun setBaselined(kind: ReminderKind) = synchronized(LOCK) { store.putBoolean("baselined_${kind.key}", true) }

    /** 这条提醒过没有。id 要能长期稳定标识一件事（作业 id、考试课程+日期）。 */
    fun hasSeen(kind: ReminderKind, id: String): Boolean = id in seen(kind)

    /** 前台和后台可能同时检查，低余额判定、写入收纳和记录已提醒必须串行。 */
    internal fun recordCampusCardCheck(id: String, balance: Double, runwayDays: Int?, post: () -> String): String? =
        synchronized(LOCK) {
            val kind = ReminderKind.CAMPUS_CARD
            if (!isEnabled(kind)) return@synchronized null
            when (ReminderRules.campusCardDecision(balance, runwayDays, hasSeen(kind, id))) {
                ReminderRules.CampusCardDecision.NOTIFY -> {
                    val body = post()
                    markSeen(kind, listOf(id))
                    body
                }
                ReminderRules.CampusCardDecision.RESET -> {
                    forget(kind, listOf(id))
                    null
                }
                ReminderRules.CampusCardDecision.NONE -> null
            }
        }

    /** 再次见到的挪到最新，超上限时先丢的是早已看不到的旧条目。 */
    fun markSeen(kind: ReminderKind, ids: Collection<String>) = synchronized(LOCK) {
        if (ids.isEmpty()) return@synchronized
        val again = ids.toSet()
        val merged = (seen(kind).filterNot { it in again } + again).takeLast(MAX_SEEN)
        store.putString("seen_${kind.key}", merged.joinToString("\n"))
    }

    /** 忘掉某一条的提醒记录（用户改了自建待办的截止时间：按新时间再提醒一回）。 */
    fun forget(kind: ReminderKind, ids: Collection<String>) = synchronized(LOCK) {
        if (ids.isEmpty()) return@synchronized
        val gone = ids.toSet()
        store.putString("seen_${kind.key}", seen(kind).filterNot { it in gone }.joinToString("\n"))
    }

    fun seen(kind: ReminderKind): List<String> = synchronized(LOCK) {
        store.getString("seen_${kind.key}").orEmpty().split('\n').filter { it.isNotBlank() }
    }

    companion object {
        /** 进程内所有实例共用这把锁：Worker 与界面各拿一个 ReminderState 也不能同时读-改-写。 */
        private val LOCK = Any()

        const val PREFS = "reminder_watch"

        /** 已提醒过的条目上限，超出从最旧的丢掉，避免存储无限涨。 */
        private const val MAX_SEEN = 200
    }
}

