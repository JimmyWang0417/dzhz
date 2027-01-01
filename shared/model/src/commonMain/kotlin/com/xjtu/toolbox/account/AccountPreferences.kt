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
        "pidai_budget", "pidai_brief_runs", "weekly_report", "course_colors", "lms_due",
    )

    /** 课程名称与自选配色共用同一个保留策略。 */
    fun stores(name: String, accountId: String): List<String> {
        // 与 InboxStore 的读写和清理保持一致。行存储不能认领旧版替换字符后同名的收纳记录。
        if (name == "inbox") return listOf(name + collectionSuffix(accountId))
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

    /**
     * 几个账号共用一份、键名里带账号的存储：删掉这个账号的键。
     * 以账号结尾的是图书馆的上次座位和校区、好友课表、小岱按页面记的对话；以账号开头的是手账「学校没有这块」的记录。
     */
    fun clearSharedKeys(accountId: String) {
        val suffix = AccountContext.suffixFor(accountId)
        val cleanup = AccountCleanup()
        cleanup.step { clearFriends(accountId, null) }
        for (name in listOf("library_favorites", "agent_page_sessions")) {
            cleanup.step { removeKeys(name) { it.endsWith(suffix) } }
        }
        cleanup.step { removeKeys("term_report_unavailable") { it.startsWith("$accountId|") } }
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
