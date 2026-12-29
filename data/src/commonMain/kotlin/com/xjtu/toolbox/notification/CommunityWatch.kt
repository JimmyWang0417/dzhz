package com.xjtu.toolbox.notification

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.community.CommunityActivity
import com.xjtu.toolbox.community.CommunityActivityKind
import com.xjtu.toolbox.community.communityDelta
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.platform.DeferredTask
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.platform.withFreshSnapshot
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 两个开关沿用原设置。游标按校园账号和 GitHub 身份分开；旧游标没有账号归属，升级后由第一个检查的接着用一次。 */
class CommunityWatch(
    private val store: KeyValueStore = keyValueStore(PREFS),
    private val deliver: (List<InboxItem>, String) -> Unit = { items, owner -> InboxStore.postDurably(items, owner) },
) {
    companion object {
        const val PREFS = REMINDER_PREFERENCES
        const val ID = 3
        const val NAME = "community_watch"
        const val INTERVAL_MS = 4 * 60 * 60 * 1000L
        private val lock = Any()

        /** 登记和执行前都先排除访客与演示账号，避免无效任务读取 GitHub 凭据。 */
        fun eligibleAccount(account: String?): String? =
            account?.takeUnless { it.isBlank() || it == DEMO_ACCOUNT_ID }
    }

    private fun <T> edit(block: () -> T) = synchronizedBlock(lock) { store.withFreshSnapshot { block() } }
    private fun enabled(kind: CommunityActivityKind) = store.getBoolean("enabled_${kind.reminder.key}", false)
    private fun generation(kind: CommunityActivityKind) = store.getInt("generation_${kind.reminder.key}", 0)
    private fun plan() = CommunityActivityKind.entries.filter(::enabled).associateWith(::generation)

    fun switches() = edit { plan().keys }
    fun task() = DeferredTask(ID, NAME, INTERVAL_MS, switches().isNotEmpty())

    fun setEnabled(kind: CommunityActivityKind, value: Boolean) = edit {
        if (enabled(kind) != value) {
            store.putInt("generation_${kind.reminder.key}", generation(kind) + 1)
            store.putBoolean("enabled_${kind.reminder.key}", value)
        }
    }

    /** 锁库时保留现有登记。退出或关闭开关时撤销，重登后复用用户选择。 */
    fun registration(account: String?, signedIn: Boolean?): DeferredTask? {
        val task = task()
        if (!task.enabled || eligibleAccount(account) == null) return task.copy(enabled = false)
        return signedIn?.let { task.copy(enabled = it) }
    }

    private fun prefix(account: String, kind: CommunityActivityKind) =
        "cursor_${kind.reminder.key}_${AccountContext.scheduleSuffix(account)}."

    /** 删除账号缓存时同时阻止正在取数的任务重建游标。开关与其他账号的基线保留。 */
    fun clearAccount(account: String) = edit {
        require(account.isNotBlank())
        val prefixes = CommunityActivityKind.entries.map { prefix(account, it) }
        store.putInt("cleanup_epoch", store.getInt("cleanup_epoch", 0) + 1)
        store.keys().filter { key -> prefixes.any { key.startsWith(it) } }.forEach(store::remove)
    }

    suspend fun collect(
        account: String,
        login: String,
        current: () -> Boolean,
        fetch: suspend () -> Result<List<CommunityActivity>>,
    ) {
        if (eligibleAccount(account) == null || login.isBlank()) return
        val (expected, epoch) = edit { plan() to store.getInt("cleanup_epoch", 0) }
        val context = currentCoroutineContext()
        context.ensureActive()
        if (expected.isEmpty() || !current()) return
        val result = fetch()
        context.ensureActive()
        val items = result.getOrElse {
            if (it is kotlinx.coroutines.CancellationException) throw it
            Log.w("CommunityWatch", "Community round skipped: ${it.message}")
            return
        }
        if (!current()) return
        // 同一开关关闭再打开也会换代。网络请求期间不持锁。
        edit {
            if (epoch != store.getInt("cleanup_epoch", 0)) return@edit
            // 两个开关独立换代。只丢弃有变化的那一路，避免另一路的新回复滑出有限的搜索窗口。
            val live = plan()
            val unchanged = expected.filter { (kind, version) -> live[kind] == version }
            if (unchanged.isEmpty()) return@edit
            fun key(kind: CommunityActivityKind) = prefix(account, kind) + login.lowercase()
            val cursors = unchanged.mapValues { (kind, version) ->
                store.getString(key(kind))?.lines()?.takeIf { it.first() == version.toString() }
            }
            // 老版记过的接着用，升级前后这几小时的回复和 @ 不会漏
            val legacy = unchanged.keys.filterTo(mutableSetOf()) {
                store.getString(key(it)) == null && store.getBoolean("baselined_${it.reminder.key}", false)
            }
            val seen = cursors.mapValues { (kind, cursor) ->
                if (kind in legacy) store.getString("seen_${kind.reminder.key}").orEmpty().lines().filter { it.isNotBlank() }
                else cursor.orEmpty().drop(1)
            }
            val delta = communityDelta(items, unchanged.keys, seen, cursors.filterValues { it != null }.keys + legacy)
            context.ensureActive()
            if (!current()) return@edit
            if (delta.fresh.isNotEmpty()) deliver(delta.fresh.map(OwnInbox::community), account)
            context.ensureActive()
            if (!current()) return@edit
            delta.seen.forEach { (kind, ids) ->
                // 完整保留当前可见集合，避免历史超过 200 条时重复投递。
                val visible = ids.toHashSet()
                val merged = ids + seen.getValue(kind).filterNot { it in visible }.take(200)
                val lines = listOf(unchanged.getValue(kind).toString()) + merged
                if (lines != cursors[kind]) store.putString(key(kind), lines.joinToString("\n"))
                if (kind in legacy) store.remove("baselined_${kind.reminder.key}")
            }
        }
    }
}
