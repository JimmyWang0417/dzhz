package com.xjtu.toolbox.lms

import kotlin.time.Clock
import kotlin.time.Duration
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * 采集作业与测试的截止，以学校的待办（`/api/todos`）为准：一次请求拿到所有没交的作业、测试和截止，
 * 不逐门课拉活动、逐条查交没交。写进 [LmsDueStore]。
 *
 * 首页刷新和安卓、桌面的截止提醒直接调 [collect]；没有后台排程的端读记录前调 [refreshIfStale]。
 */
object LmsDueCollector {
    private var refresh = LmsDueRefresh()

    /**
     * 拉一次学校待办并落盘，返回其中没交的作业（不含测试）。待办拉不到时抛出，旧记录不动。
     * [publish] 用来包住「账号还是这个才写」，里面 [isCurrent] 仍为真才落盘。合并规则见 [LmsDueStore.merge]。
     */
    suspend fun collect(
        todos: suspend () -> List<LmsTodo>,
        account: String,
        publish: (() -> Unit) -> Unit = { it() },
        notifications: List<LmsNotification> = emptyList(),
        completedHomework: suspend (List<LmsDue>) -> Set<LmsDue> = { emptySet() },
        isCurrent: () -> Boolean,
    ): List<LmsDue> {
        if (!isCurrent()) return emptyList()
        // 请求发出后详情可能已经确认提交，晚到的旧待办不能把它重新置为未交
        val now = Clock.System.now()
        val items = LmsDueStore.merge(todos(), LmsDueStore.load(account), now, notifications)
        val caller = currentCoroutineContext()
        caller.ensureActive()
        if (!isCurrent()) return emptyList()
        val completed = completedHomework(items)
        return publishHomework(items, account, { write -> publish { caller.ensureActive(); write() } }, completed, isCurrent)
    }

    // 同步发布期间其他采集可能已写入更正，提醒和已读标识必须使用锁内合并后的截止
    internal fun publishHomework(
        items: List<LmsDue>,
        account: String,
        publish: (() -> Unit) -> Unit,
        completed: Set<LmsDue> = emptySet(),
        isCurrent: () -> Boolean,
    ): List<LmsDue> {
        var saved = emptyList<LmsDue>()
        publish { if (isCurrent()) saved = LmsDueStore.save(items, account) }
        // 只采信本轮核实的完整记录。并发刷新带回的更新待交记录（包括退回重交）优先
        return saved.filter { !it.exam && it !in completed }
    }

    /** 距上次采集超过 [ttl]、且 [allowed] 时才跑一轮，返回这次是否真的跑了，规则见 [LmsDueRefresh]。 */
    suspend fun refreshIfStale(
        account: String,
        todos: suspend () -> List<LmsTodo>,
        ttl: Duration = LmsDueRefresh.TTL,
        allowed: () -> Boolean = { true },
        publish: (() -> Unit) -> Unit = { it() },
        isCurrent: () -> Boolean = { true },
    ): Boolean = refresh.ifStale(account, ttl, allowed) { collect(todos, account, publish, isCurrent = isCurrent) }

    /** 测试用：清掉节流记录。 */
    internal fun resetRefreshClock() {
        refresh = LmsDueRefresh()
    }

    /**
     * 本机还记着没交的作业或测试时，再问一次学校。在电脑或学堂网页上交的，不问就不知道。离上次查不到 [ttl] 就不查。
     *
     * 返回待交里有没有新布置的，或改了标题、截止的：首页「思源」卡片显示的是这些，要跟着重取。
     * 只是交掉了几份不算，那张卡不写交没交。
     */
    suspend fun requeryPending(
        account: String,
        todos: suspend () -> List<LmsTodo>,
        ttl: Duration = LmsDueRefresh.TTL,
        publish: (() -> Unit) -> Unit = { it() },
        isCurrent: () -> Boolean,
    ): Boolean {
        val before = pending(account)
        return before.isNotEmpty() && refreshIfStale(account, todos, ttl, publish = publish, isCurrent = isCurrent) &&
            !before.containsAll(pending(account))
    }

    private fun pending(account: String): Set<List<Any>> {
        val now = Clock.System.now()
        return LmsDueStore.load(account).filter { !it.submitted && !LmsDueStore.isPast(it, now) }
            .mapTo(HashSet()) { listOf(it.courseId, it.activityId, it.exam, it.title, it.deadline) }
    }
}
