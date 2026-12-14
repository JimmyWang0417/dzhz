package com.xjtu.toolbox.notification

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore

/**
 * 后台提醒。学校那几项互相独立，各自一个开关，也各自一份去重游标。
 *
 * [SELF_TODO] 是例外：它只用得到去重游标，**没有开关**（扫一遍本机待办是零代价，
 * 不值得再让用户去设置里打开一次），所以设置页不列它。
 */
enum class ReminderKind(val key: String, val title: String, val defaultEnabled: Boolean = false) {
    /** 图书馆预约后的签到 / 返座催办。 */
    LIBRARY("library", "图书馆签到/返座提醒"),

    /** 课表被改、考试临近。 */
    SCHEDULE("schedule", "课表变更与考试提醒"),

    /** 思源学堂作业快截止。 */
    LMS("lms", "作业截止提醒"),

    /** 学堂的新消息（作业退回、成绩更新、讨论回复、公告……），按新站分组各发一条；每组在系统里单独一个通知渠道。 */
    LMS_MESSAGE("lms_message", "学堂新消息"),

    /** 社区里自己的帖子被别人回复。 */
    COMMUNITY_REPLY("community_reply", "帖子被回复"),

    /** 社区里任意帖子 @ 了自己。 */
    COMMUNITY_MENTION("community_mention", "被 @ 提及"),

    /** 自建待办快截止。没有开关，只有去重游标（见类注释）。 */
    SELF_TODO("self_todo", "自建待办截止提醒"),

    /**
     * 出新成绩（#428）。默认开：出没出分是大家最在意的事，查一次成绩的代价也只是一天几次
     * 移动教务的静默登录。
     */
    GRADE("grade", "新成绩提醒", defaultEnabled = true),

    /** 校园卡余额低于阈值时提醒及时充值（#606）。 */
    CAMPUS_CARD("campus_card", "校园卡余额提醒"),
}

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

