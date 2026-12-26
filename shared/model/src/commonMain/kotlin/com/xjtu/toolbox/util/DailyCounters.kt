package com.xjtu.toolbox.util

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/**
 * 按天累加的本机计数（小游戏时长、和小岱的交互次数），给学期总结用，不上传。
 * 存成一份 `「yyyy-MM-dd|项」→ 数` 的 JSON；[KEEP_DAYS] 之前的自动丢掉。
 *
 * [perAccount]：每个账号各记各的。还没认出账号、账号还没登录成功时先另放一份，之后并给下一个用到的账号；
 * 分账号之前混在一起的旧数据，在这台设备上只并一次，再从旧存档里导进来也不重复加。
 */
class DailyCounters(private val storeName: String, private val perAccount: Boolean = false) {
    private fun storeOf(account: String?): KeyValueStore {
        if (!perAccount) return keyValueStore(storeName)
        val waiting = keyValueStore(storeName + AccountContext.suffixFor(null))
        val id = account?.takeIf { it != AccountContext.unverifiedAccountId } ?: return waiting
        val suffix = AccountContext.suffixFor(id)
        // 并不过去（磁盘满、只读）就先留在原处，下次再并
        runCatching {
            handOverMixed(suffix)
            handOver(waiting, suffix)
            if (waiting.getString(KEY) != null) waiting.clear()
        }
        return keyValueStore(storeName + suffix)
    }

    /** 分账号之前的那一份：并过就在 [MOVED] 里记下，之后再出现的（从旧存档导进来的）直接丢掉。 */
    private fun handOverMixed(suffix: String) {
        val mixed = keyValueStore(storeName)
        if (mixed.getString(KEY) == null) return
        val moved = keyValueStore(MOVED)
        if (moved.getString(storeName) == null) {
            handOver(mixed, suffix)
            moved.putStringDurably(storeName, suffix)
        }
        mixed.clear()
    }

    /**
     * 把 [from] 里的加给 [suffix]，不清空：先记下给谁、这次的编号，再写好那一份（编号一起写进去）。
     * 清空之前被杀掉，下次照着记的接着做，不会加两遍，也不会给错人。
     */
    @OptIn(ExperimentalUuidApi::class)
    private fun handOver(from: KeyValueStore, suffix: String) {
        val pending = read(from)
        if (pending.isEmpty()) return
        val claim = from.getString(CLAIM) ?: "$suffix|${Uuid.random()}".also { from.putStringDurably(CLAIM, it) }
        val owner = keyValueStore(storeName + claim.substringBefore('|'))
        val mark = MARK + claim.substringAfter('|')
        val had = read(owner)
        if (mark in had) return
        val merged = had.filterKeys { !it.startsWith(MARK) }.toMutableMap()
        for ((key, amount) in pending) merged[key] = (merged[key] ?: 0L) + amount
        merged[mark] = 0L
        owner.putStringDurably(KEY, AppJson.encodeToString(merged))
    }

    /** 在后台写时，[account] 要在排队之前取好，免得排队期间切了账号记到别人名下。 */
    fun add(item: String, amount: Long = 1, date: LocalDate = todayOnCampus(), account: String? = AccountContext.activeAccountId) {
        if (amount <= 0) return
        synchronizedBlock(lock) {
            val own = storeOf(account)
            val oldest = date.minus(KEEP_DAYS, DateTimeUnit.DAY).toString()
            val map = read(own).filterKeys { it.substringBefore('|') >= oldest }.toMutableMap()
            val key = "$date|$item"
            map[key] = (map[key] ?: 0L) + amount
            own.putString(KEY, AppJson.encodeToString(map))
        }
    }

    /** [from]..[to] 之间的记录：(日期, 项, 数)。 */
    fun between(from: LocalDate, to: LocalDate): List<Triple<LocalDate, String, Long>> = synchronizedBlock(lock) { read(storeOf(AccountContext.activeAccountId)) }.mapNotNull { (k, n) ->
        val date = runCatching { LocalDate.parse(k.substringBefore('|')) }.getOrNull() ?: return@mapNotNull null
        Triple(date, k.substringAfter('|'), n).takeIf { date in from..to }
    }

    private fun read(store: KeyValueStore): Map<String, Long> =
        runCatching { AppJson.decodeFromString<Map<String, Long>>(store.getString(KEY) ?: "{}") }.getOrDefault(emptyMap())

    private companion object {
        const val KEY = "counts"
        const val CLAIM = "claim"
        /** 哪些计数的旧数据已经在这台设备上并过；不进存档。 */
        const val MOVED = "daily_counters_moved"
        /** 并过来的编号也存在那份 JSON 里，日期都以数字开头，不会撞上。 */
        const val MARK = "@"
        // 年度手账到次年 12 月 25 日还能重算，要用到前一年 1 月的记录
        const val KEEP_DAYS = 760
        val lock = Any()
    }
}
