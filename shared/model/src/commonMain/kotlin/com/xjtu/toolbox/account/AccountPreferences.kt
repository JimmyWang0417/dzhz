package com.xjtu.toolbox.account

import com.xjtu.toolbox.platform.collectionSuffix
import com.xjtu.toolbox.platform.keyValueStore

/** 按账号隔离的普通偏好存储；凭据与社区数据各有独立生命周期。 */
object AccountPreferences {
    val names = listOf(
        "campus_card", "score_cursor", "attendance_watch", "course_colors", "schedule_diff",
        "empty_room_cache", "attendance_records_ug", "attendance_records_pg", "agent_config",
        "agent_memory", "schedule_source", "schedule_changes", "inbox", "dorm_power",
        "payment_code", "self_todos", "schedule_unscheduled",
        // 以下是之前漏掉的（#1027）：校园卡完整流水快照（最长一年的商户与金额）、小岱分享、学业进度的抵扣确认
        "campus_card_data_cache", "agent_shares", "degree",
        // 小岱的定时任务、解读结果、用量、卡片上点过的记录
        "pidai_tasks", "pidai_budget", "agent_insight", "agent_usage", "agent_plan_added", "agent_post_published", "agent_activity_confirm",
        "notice_picks", "notification_sources", "widget_balance",
        // 自习座位、转专业记录、图书馆与作业记录
        "study_seat", "timed_reminders", "bus_trips", "personal", "home_care", "major_history", "library_log", "lms_due", "lms_submit_log",
        // 手账要用的计数：小游戏时长、打开次数、资料下载、空教室查询
        "game_playtime", "app_usage", "zyxf_usage", "room_queries",
    )

    // 仅用于删号，不能把本机运行记录列入存档可写白名单。
    val cleanupNames = names + listOf("pidai_brief_runs", "weekly_report")

    private val losslessNames = setOf(
        "schedule_diff", "attendance_records_ug", "attendance_records_pg", "score_cursor", "widget_balance",
        "pidai_budget", "pidai_brief_runs", "weekly_report", "course_colors",
    )

    /** 课程名称与自选配色共用同一个保留策略。 */
    fun stores(name: String, accountId: String): List<String> {
        // 与 InboxStore 的读写和清理保持一致。行存储不能认领旧版替换字符后同名的收纳记录。
        if (name == "inbox") return listOf(name + collectionSuffix(accountId))
        if (name == "lms_due") return listOf(name + collectionSuffix(accountId.ifEmpty { null }))
        if (name !in losslessNames) return listOf(name + AccountContext.suffixFor(accountId))
        val suffix = AccountContext.scheduleSuffix(accountId)
        return if (name == "course_colors") listOf("course_colors$suffix", "course_colors_seen$suffix")
        else listOf(name + suffix)
    }

    // 旧键没有原始账号，不能安全地自动认领。只有确认没有其他已保存账号共用时，才可随删号一并清除。
    private fun legacySuffix(accountId: String, savedIds: Collection<String>?): String? {
        val legacy = AccountContext.suffixFor(accountId)
        return legacy.takeIf {
            legacy != AccountContext.scheduleSuffix(accountId) && savedIds != null &&
                savedIds.none { id -> id != accountId && AccountContext.suffixFor(id) == legacy }
        }
    }

    fun cleanupStores(name: String, accountId: String, savedIds: Collection<String>?): List<String> {
        val current = stores(name, accountId)
        if (name == "lms_due") {
            // LmsDueStore 在旧 iOS 缓存中仍会回读这个分区。
            val oldIos = name + AccountContext.scheduleSuffix(accountId.ifEmpty { null })
            return if (oldIos in current) current else current + oldIos
        }
        if (name !in losslessNames) return current
        val legacy = legacySuffix(accountId, savedIds) ?: return current
        return if (name == "course_colors") current + listOf("course_colors$legacy", "course_colors_seen$legacy")
        else current + (name + legacy)
    }

    fun friendKeys(accountId: String, savedIds: Collection<String>?): List<String> =
        listOfNotNull(AccountContext.scheduleSuffix(accountId), legacySuffix(accountId, savedIds))
            .flatMap { listOf("list$it", "overlay$it") }

    private fun clearFriends(accountId: String, savedIds: Collection<String>?) {
        val keys = friendKeys(accountId, savedIds)
        removeKeys("friend_timetables") { it in keys }
    }

    /** 几个账号共用一份的存储，键名以账号结尾：图书馆的上次座位和校区、小岱按页面记的对话。 */
    private val keysEndWithAccount = listOf("library_favorites", "agent_page_sessions")

    /** 键名以账号开头：手账「学校没有这块」的记录。 */
    private const val KEYS_START_WITH_ACCOUNT = "term_report_unavailable"

    /** 共用存储 [name] 里的 [key] 是不是这个账号的。 */
    fun isSharedKeyOf(name: String, key: String, accountId: String): Boolean = when (name) {
        // 同步须识别新旧两种键。删号时仍由 clearFriends 判断旧键是否有歧义。
        "friend_timetables" -> key in friendKeys(accountId, emptyList())
        in keysEndWithAccount -> key.endsWith(AccountContext.suffixFor(accountId))
        KEYS_START_WITH_ACCOUNT -> key.startsWith("$accountId|")
        else -> false
    }

    /** 共用存储里删掉这个账号的键。 */
    fun clearSharedKeys(accountId: String) {
        val cleanup = AccountCleanup()
        cleanup.step { clearFriends(accountId, null) }
        for (name in keysEndWithAccount + KEYS_START_WITH_ACCOUNT) {
            cleanup.step { removeKeys(name) { isSharedKeyOf(name, it, accountId) } }
        }
        cleanup.finish()
    }

    /** 写到盘上才算删掉，写不进去会抛。 */
    private fun removeKeys(name: String, mine: (String) -> Boolean) {
        val store = keyValueStore(name)
        store.keys().filter(mine).forEach { store.putStringDurably(it, null) }
    }

    fun clearSavedData(accountId: String, savedIds: Collection<String>? = null) {
        val cleanup = AccountCleanup()
        cleanup.step { clearFriends(accountId, savedIds) }
        for (name in cleanupNames) {
            for (key in cleanupStores(name, accountId, savedIds)) cleanup.step {
                val retainCorruptCopy = name != "agent_shares"
                val store = keyValueStore(key, retainCorruptCopy)
                if (!retainCorruptCopy) store.erasePartition()
                else if (store.keys().isNotEmpty()) store.clear()
            }
        }
        cleanup.finish()
    }
}
