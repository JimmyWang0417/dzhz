package com.xjtu.toolbox.notification

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.jwapp.NewGradeCursor
import com.xjtu.toolbox.jwapp.ScoreItem
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.platform.withFreshSnapshot

/**
 * 新成绩的去重游标与「还没提醒」的计数（存储 `score_cursor<账号后缀>`，键名不变）。
 * 首页刷新和后台提醒共用这一份：谁先看到谁报，同一门只报一次。
 */
object GradeCursorStore {
    private val lock = Any()

    /** 旧游标（只记总门数），已由 [KEY_SEEN] 取代，读到就顺手删掉。 */
    private const val KEY_OLD_TOTAL = "proactive_score_total"
    private const val KEY_SEEN = "seen_grade_keys"
    private const val KEY_PENDING = "proactive_score_new"

    /** 字母数字账号保留原名。含标点的旧文件没有账号标识，不能把它当作任一账号的基线。 */
    fun storeName(account: String?) = "score_cursor" + AccountContext.scheduleSuffix(account)

    fun clearAccount(account: String) {
        require(account.isNotBlank())
        access(account) { clear() }
    }

    private fun <T> access(account: String?, action: KeyValueStore.() -> T): T = synchronizedBlock(lock) {
        val store = keyValueStore(storeName(account))
        store.withFreshSnapshot { store.action() }
    }

    /**
     * 拿这次取到的全部成绩推进游标，返回**这次新出分的那几门**。首次（没有基线）只建基线、返回空：
     * 不知道之前见过哪些，报「新增 200 门」只会让人以为坏了。只有成功取到数据才调用，失败时不动基线。
     */
    fun advance(terms: List<TermScore>, account: String? = AccountContext.activeAccountId): List<ScoreItem> = runCatching {
        access(account) {
            val previous = getString(KEY_SEEN)?.split('\n')?.filter { it.isNotBlank() }?.toSet()
            val adv = NewGradeCursor.advance(previous, terms)
            putString(KEY_SEEN, adv.seen.joinToString("\n"))
            remove(KEY_OLD_TOTAL)
            adv.fresh
        }
    }.getOrDefault(emptyList())

    /** 通知没发出去时记下来、交给屁岱气泡接手的新成绩门数。 */
    fun pending(account: String? = AccountContext.activeAccountId): Int =
        runCatching { access(account) { getInt(KEY_PENDING, 0) } }.getOrDefault(0)

    fun setPending(n: Int, account: String? = AccountContext.activeAccountId) {
        runCatching { access(account) { putInt(KEY_PENDING, n) } }
    }

    /** 读和加在同一次快照内完成，避免前后台同时更新时丢掉另一方的增量。 */
    fun addPending(n: Int, account: String?) {
        runCatching { access(account) { putInt(KEY_PENDING, getInt(KEY_PENDING, 0) + n) } }
    }
}
