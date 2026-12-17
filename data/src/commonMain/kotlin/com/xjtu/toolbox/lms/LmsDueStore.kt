package com.xjtu.toolbox.lms

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import java.time.Duration
import java.time.Instant

private const val TAG = "LmsDueStore"

/**
 * 作业截止时间的落盘缓存。
 *
 * 这里只读写缓存，不发请求；采集都经 [LmsDueCollector]。Android 由首页刷新（最新学期）和截止提醒
 * Worker（全部课）写入；桌面和 serve 在读缓存前调 [LmsDueCollector.refreshIfStale]，按 TTL 节流、
 * 静默登录，登不上就照旧读旧缓存。各写入方覆盖的课程范围不一样，所以按 (courseId, activityId) 合并，不能直接覆盖。
 *
 * ## 为什么不在 `:app`
 *
 * 原来这份缓存长在 `:app`（`DataCache` + `android.content.Context`），只有 Android 用得上
 * ⇒ 桌面与 web 的日程页「接下来」一栏永远是空的。现在落到 `:data` 并改用共享的
 * [keyValueStore] 缝：Android 走 SharedPreferences、桌面走 properties 文件，同一份代码。
 * `:app` 只剩接线点（谁在什么时候拉数）。
 *
 * 老版本放在 `data_cache<账号后缀>/` 里的那份不用搬：`DataCache.clearIfPackageChanged` 每次换包
 * 都会先清掉 `data_cache*`，升级后旧文件已不存在。
 */
object LmsDueStore {

    /** 键名。已落盘的数据按它读，别改。 */
    const val KEY = "lms_due_items"

    /**
     * 截止早于「现在减 8 天」的条目丢掉。周报要数「本周截止 N 份、交了几份」（往回 7 天），
     * 只留 1 天的话周报永远只数到最近一天（#1008）。日程页只看最近的，自己再按 1 天筛。
     */
    private val EXPIRE_MARGIN: Duration = Duration.ofDays(8)

    private fun store(account: String): KeyValueStore =
        keyValueStore("lms_due" + AccountContext.suffixFor(account.ifEmpty { null }))

    fun save(items: List<LmsDue>, account: String) {
        if (items.isEmpty()) return
        runCatching {
            val kv = store(account)
            val existing = readItems(kv)
            val merged = mergeDue(existing, items)
            writeItems(kv, merged)
            InboxStore.setTodos(
                InboxCategories.LMS,
                OwnInbox.lmsTodos(merged),
                account.ifEmpty { null },
            )
        }.onFailure { Log.w(TAG, "作业截止缓存写入失败", it) }
    }

    fun load(account: String): List<LmsDue> = runCatching { readItems(store(account)) }.getOrDefault(emptyList())

    private fun readItems(kv: KeyValueStore): List<LmsDue> {
        return kv.getString(KEY)?.let { decode(it) }.orEmpty()
    }

    private fun writeItems(kv: KeyValueStore, items: List<LmsDue>) {
        kv.putString(KEY, AppJson.encodeToString(items))
    }

    private fun decode(raw: String): List<LmsDue> =
        runCatching { AppJson.decodeFromString<List<LmsDue>>(raw) }
            .onFailure { Log.w(TAG, "作业截止缓存解析失败", it) }
            .getOrDefault(emptyList())

    /**
     * 按 (courseId, activityId, exam) 合并：同一条以 fetchedAt 较新的为准；
     * 截止时间早于「现在减 1 天」的条目丢掉——留着也没人会看已经过期一天以上的作业。
     *
     * 公开而非 internal：`:app` 的既有单测（`LmsDueStoreTest` / `InboxTest`）直接调它，
     * 那两个测试逐字不动地留着当成这条规则的契约。
     */
    fun mergeDue(
        existing: List<LmsDue>,
        incoming: List<LmsDue>,
        now: Instant = Instant.now(),
    ): List<LmsDue> {
        val cutoff = now.minus(EXPIRE_MARGIN)
        return (existing + incoming)
            .groupBy { Triple(it.courseId, it.activityId, it.exam) }
            .values
            .map { group -> group.maxBy { it.fetchedAt } }
            .filter { item -> runCatching { Instant.parse(item.deadline) }.getOrNull()?.isAfter(cutoff) ?: true }
    }
}
