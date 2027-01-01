package com.xjtu.toolbox.util

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.serialization.Serializable

/**
 * 学辅资料站的使用：`download` 下载、`course:<顶层目录>` 资料属于哪门课（顶层目录就是课程或类别）。
 * 只在用户本来就在下载时记一笔，给学期总结用。
 */
val ZyxfUsage = DailyCounters("zyxf_usage", perAccount = true)

/** 空闲教室每次查询查了哪些楼（项 = 楼名）。 */
val RoomQueries = DailyCounters("room_queries", perAccount = true)

/** 思源学堂一次作业提交：截止与提交时刻都是 epoch 毫秒。 */
@Serializable
data class LmsSubmitRecord(val course: String, val title: String, val deadline: Long?, val submittedAt: Long)

/**
 * 思源学堂作业的提交记录（作业 id → 最近一次提交），打开作业详情时顺手记下，给学期总结用。
 * 不额外请求：详情页本来就要拉提交列表。[KEEP] 条之前的丢掉。
 * 按账号分仓存储，切号不串；读取时若当前账号仓为空，兼容读取历史未分仓数据。
 */
object LmsSubmitLog {
    private const val KEY = "records"
    private const val KEEP = 600
    private val lock = Any()
    private fun store(account: String?) = keyValueStore("lms_submit_log${AccountContext.suffixFor(account)}")
    private val legacyStore get() = keyValueStore("lms_submit_log")

    fun record(activityId: Int, record: LmsSubmitRecord, account: String? = AccountContext.activeAccountId) {
        synchronizedBlock(lock) {
            val map = read(account)
            if (map[activityId.toString()] == record) return@synchronizedBlock
            val next = (map + (activityId.toString() to record)).entries
                .sortedBy { it.value.submittedAt }.takeLast(KEEP).associate { it.key to it.value }
            store(account).putString(KEY, AppJson.encodeToString(next))
        }
    }

    fun all(account: String? = AccountContext.activeAccountId): List<LmsSubmitRecord> = read(account).values.toList()

    fun clearAccount(account: String?) = synchronizedBlock(lock) {
        store(account).clear()
    }

    private fun read(account: String?): Map<String, LmsSubmitRecord> = synchronizedBlock(lock) {
        val scoped = store(account).getString(KEY)
        if (!scoped.isNullOrBlank()) {
            return@synchronizedBlock runCatching { AppJson.decodeFromString<Map<String, LmsSubmitRecord>>(scoped) }.getOrDefault(emptyMap())
        }
        // 兼容老版本未按账号分仓时攒下的记录：与迁移在同一把锁里完成，迁完把旧仓清空，
        // 否则下一个账号（自己仓还空着）会再次回退读到同一批记录，等于跨账号串数据
        val legacy = legacyStore.getString(KEY) ?: return@synchronizedBlock emptyMap()
        val migrated = runCatching { AppJson.decodeFromString<Map<String, LmsSubmitRecord>>(legacy) }.getOrDefault(emptyMap())
        if (migrated.isNotEmpty()) store(account).putString(KEY, AppJson.encodeToString(migrated))
        legacyStore.remove(KEY)
        migrated
    }
}
