package com.xjtu.toolbox.notification

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.Serializable
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/**
 * 到点说一句的提醒：场馆快开始、校车快发车。时刻都是死的，提前就能算好，不用后台去查。
 * [at] 是提醒的时刻，[until] 之后就不用再提了；[route] 是点开去哪一页（`AppRoute.id`）。
 * [immediate] 是刚查到、没能提前排的：提前把通知交给系统的端（iOS）要自己马上发出去。
 */
@Serializable
data class TimedReminder(
    val id: String, val title: String, val text: String, val at: Long, val until: Long, val route: String, val immediate: Boolean = false,
)

/**
 * 各账号排着的 [TimedReminder]，存在本机。这里只管存和取，到点叫醒、发通知归各端：
 * 安卓排闹钟，iOS 提前交给系统。桌面和网页发不了，[supported] 是 false，页面上不给入口。
 */
object TimedReminders {
    /** 一个账号最多排这么多条。 */
    private const val MAX = 40

    /** 到点了却没发出去，隔这么久再试。 */
    private const val RETRY_MS = 60_000L
    private const val KEY = "items"
    private val lock = Any()

    /** 这一端会不会到点发通知。 */
    @Volatile
    var supported: Boolean = false

    /** 有增减时叫宿主重排。 */
    @Volatile
    var onChanged: () -> Unit = {}

    private fun store(account: String?) = keyValueStore("timed_reminders" + AccountContext.suffixFor(account))

    private fun read(account: String?): List<TimedReminder> =
        store(account).getString(KEY)?.let { runCatching { AppJson.decodeFromString<List<TimedReminder>>(it) }.getOrNull() }.orEmpty()

    /** 还没过时的，最近的在前。 */
    fun all(account: String?, now: Long = nowMs()): List<TimedReminder> = synchronizedBlock(lock) { read(account) }.filter { it.until > now }

    fun has(account: String?, id: String): Boolean = all(account).any { it.id == id }

    fun add(account: String?, item: TimedReminder) = update(account) { items -> items.filterNot { it.id == item.id } + item }

    fun remove(account: String?, id: String) = update(account) { items -> items.filterNot { it.id == id } }

    /**
     * 把 [outdated] 认出来的那些换成 [items]。已经过了提醒时刻的不再排，免得刚打开页面就弹；
     * 但早就排着、到点了还没来得及弹的要留下。放不下时少排新的，不挤掉别的。
     */
    fun replace(account: String?, items: List<TimedReminder>, now: Long = nowMs(), outdated: (id: String) -> Boolean) = update(account, now) { old ->
        val others = old.filterNot { outdated(it.id) }
        others + items.filter { item -> item.at > now || old.any { it.id == item.id } }.sortedBy { it.at }.take((MAX - others.size).coerceAtLeast(0))
    }

    /** 把到点的逐条交给 [post]，返回 true 的才算发过、不再留着；没发出去的下次再试，直到 [TimedReminder.until]。 */
    fun deliver(account: String?, now: Long = nowMs(), post: (TimedReminder) -> Boolean) {
        val done = all(account, now).filter { it.at <= now && post(it) }.mapTo(HashSet()) { it.id }
        synchronizedBlock(lock) {
            val old = read(account)
            val rest = old.filterNot { it.id in done || it.until <= now }
            if (rest != old) write(account, rest)
        }
    }

    /** 下次该醒的时刻：最近一条的提醒时刻，或者到点没发出去的重试时刻。 */
    fun nextAt(account: String?, now: Long = nowMs()): Long? = all(account, now).minOfOrNull { if (it.at > now) it.at else now + RETRY_MS }

    fun clearAccount(account: String?) = synchronizedBlock(lock) { store(account).clear() }

    private fun update(account: String?, now: Long = nowMs(), change: (List<TimedReminder>) -> List<TimedReminder>) {
        val changed = synchronizedBlock(lock) {
            val old = read(account)
            val next = change(old).filter { it.until > now }.sortedBy { it.at }.take(MAX)
            if (next != old) write(account, next)
            next != old
        }
        if (changed) onChanged()
    }

    private fun write(account: String?, items: List<TimedReminder>) =
        store(account).putString(KEY, if (items.isEmpty()) null else AppJson.encodeToString(items))

    private fun nowMs() = Clock.System.now().toEpochMilliseconds()
}
