package com.xjtu.toolbox.account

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
    )

    private val losslessNames = setOf("schedule_diff", "attendance_records_ug", "attendance_records_pg", "score_cursor")

    /** 课程名称与自选配色共用同一个保留策略。 */
    fun stores(name: String, accountId: String): List<String> {
        if (name in losslessNames) return listOf(name + AccountContext.scheduleSuffix(accountId))
        if (name == "inbox" || name == "self_todos" || name == "agent_shares") {
            return listOf(name + AccountContext.suffixFor(accountId))
        }
        if (name != "course_colors") return listOf(name + AccountContext.suffixFor(accountId))
        val suffix = AccountContext.scheduleSuffix(accountId)
        return listOf("course_colors$suffix", "course_colors_seen$suffix")
    }

    // 绝不加载旧版有损键；显式删除时，除非其他已保存账号可能拥有该旧缓存（账号表上锁时无法证明独占），否则一并清除。
    fun cleanupStores(name: String, accountId: String, savedIds: Collection<String>?): List<String> {
        val current = stores(name, accountId)
        if (name !in losslessNames) return current
        val legacy = AccountContext.suffixFor(accountId)
        if (name + legacy in current || savedIds == null ||
            savedIds.any { it != accountId && AccountContext.suffixFor(it) == legacy }) return current
        return current + (name + legacy)
    }

    fun clearSavedData(accountId: String, keep: Set<String> = emptySet(), savedIds: Collection<String>? = null) {
        for (name in names) {
            if ("prefs:$name" in keep) continue
            for (key in cleanupStores(name, accountId, savedIds)) {
                val retainCorruptCopy = name != "agent_shares"
                val store = keyValueStore(key, retainCorruptCopy)
                if (!retainCorruptCopy) store.erasePartition()
                else if (store.keys().isNotEmpty()) store.clear()
            }
        }
    }
}
