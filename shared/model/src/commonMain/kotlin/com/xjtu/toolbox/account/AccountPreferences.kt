package com.xjtu.toolbox.account

import com.xjtu.toolbox.platform.keyValueStore

/** Account-scoped ordinary preferences. Credentials and community data have separate lifetimes. */
object AccountPreferences {
    val names = listOf(
        "campus_card", "score_cursor", "attendance_watch", "course_colors", "schedule_diff",
        "empty_room_cache", "attendance_records_ug", "attendance_records_pg", "agent_config",
        "agent_memory", "schedule_source", "schedule_changes", "inbox", "dorm_power",
        "payment_code", "self_todos", "schedule_unscheduled",
        // 以下是之前漏掉的（#1027）：校园卡完整流水快照（最长一年的商户与金额）、小岱分享、学业进度的抵扣确认
        "campus_card_data_cache", "agent_shares", "degree",
    )

    fun clearSavedData(accountId: String, keep: Set<String> = emptySet()) {
        val suffix = AccountContext.suffixFor(accountId)
        for (name in names) {
            if ("prefs:$name" in keep) continue
            val store = keyValueStore(name + suffix)
            if (store.keys().isNotEmpty()) store.clear()
        }
    }
}
