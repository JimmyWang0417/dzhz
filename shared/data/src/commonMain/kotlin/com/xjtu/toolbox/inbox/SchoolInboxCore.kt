// l10n-ignore-file
package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import com.xjtu.toolbox.home.HomeRefreshPolicy
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.safeGet
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.safeString
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.YearMonth
import kotlinx.datetime.format.char
import kotlinx.datetime.plus
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.time.Clock

/** 学校收纳通过一网通办会话读取的四个固定 GET 端点。 */
enum class SchoolInboxEndpoint(val url: String) {
    MESSAGES("https://message-service.xjtu.edu.cn/center/api/v1/instantMessage/getAppMessageList/new?pageIndex=0&pageSize=30"),
    TODOS("https://transaction.xjtu.edu.cn/ttc/api/ttc/center-list/getToDoList?pageIndex=1&pageSize=30"),
    BOOKINGS("https://reservation.xjtu.edu.cn/api/myreservation/my?state=1&useState=0&current=1&size=20"),
    BUS("https://xjbus.xjtu.edu.cn/api/school/bus/user/pageReservationUsers?status=1&current=1&size=20"),
}

data class SchoolInboxResponse(val status: Int, val body: String)

/** 用当前账号的一网通办会话发 GET，返回最终 HTTP 状态与解码后的正文。非 2xx 可以省略正文。 */
fun interface SchoolInboxTransport {
    suspend fun get(endpoint: SchoolInboxEndpoint): SchoolInboxResponse
}

internal interface SchoolInboxStorage {
    fun schoolFetchedAt(account: String?): Long
    fun schoolFailedAt(account: String?): Long
    fun setSchoolFailedAt(at: Long, account: String?)
    fun post(items: List<InboxItem>, account: String?)
    fun setSchoolFetchedAt(at: Long, account: String?)
    fun setTodos(category: String, items: List<InboxItem>, account: String?)
    fun todos(category: String, account: String?): List<InboxItem>
}

private object SharedSchoolInboxStorage : SchoolInboxStorage {
    override fun schoolFetchedAt(account: String?) = InboxStore.load(account).schoolFetchedAt
    override fun schoolFailedAt(account: String?) = InboxStore.load(account).schoolFailedAt
    override fun setSchoolFailedAt(at: Long, account: String?) = InboxStore.setSchoolFailedAt(at, account)
    override fun post(items: List<InboxItem>, account: String?) = InboxStore.post(items, account)
    override fun setSchoolFetchedAt(at: Long, account: String?) = InboxStore.setSchoolFetchedAt(at, account)
    override fun setTodos(category: String, items: List<InboxItem>, account: String?) =
        InboxStore.setTodos(category, items, account)
    override fun todos(category: String, account: String?) = InboxStore.load(account).todos[category].orEmpty()
}

/** 学校收纳读写共用 [InboxStore] 的账号分区。传输由发起刷新时的会话提供。 */
class SchoolInboxCore internal constructor(
    private val store: SchoolInboxStorage,
    private val clock: Clock,
) {
    constructor() : this(SharedSchoolInboxStorage, Clock.System)

    companion object {
        const val TTL_MS = 30L * 60 * 1000
        private const val TAG = "SchoolInbox"

        /** 事务中心推来的消息和它的待办是同一件事，只收待办。 */
        private const val TRANSACTION_APP_ID = "b125b6f0e46911ebc909e55a42ec966e"

        private val WALL_TIME = LocalTime.Format {
            hour()
            char(':')
            minute()
            char(':')
            second()
        }
    }

    fun isDue(account: String?, now: Long = clock.now().toEpochMilliseconds()): Boolean =
        now - store.schoolFetchedAt(account) >= TTL_MS

    /** 后台这会儿该不该拉：过了 [TTL_MS]，并且上次后台失败后已经歇够。 */
    internal fun isSilentlyDue(account: String?, now: Long = clock.now().toEpochMilliseconds()): Boolean =
        isDue(account, now) && !HomeRefreshPolicy.failedRecently(now, store.schoolFailedAt(account))

    internal fun markSilentFailure(account: String?) =
        store.setSchoolFailedAt(clock.now().toEpochMilliseconds(), account)

    /** 串行刷新四路。[publishIfCurrent] 在当前代次有效时同步执行一组写入。 */
    suspend fun refresh(
        transport: SchoolInboxTransport,
        account: String?,
        publishIfCurrent: (() -> Unit) -> Unit = { it() },
    ) {
        val fetched = refreshPart("messages") {
            val root = get(transport, SchoolInboxEndpoint.MESSAGES)
            // 业务报错不应在接下来的 30 分钟内抑制重试。
            if (root["data"] !is JsonArray && root.obj("data")?.arr("list") == null) {
                throw IOException("学校消息响应不对")
            }
            val messages = parseMessages(root)
            publish(publishIfCurrent) {
                store.post(messages, account)
                store.setSchoolFetchedAt(clock.now().toEpochMilliseconds(), account)
            }
        }
        refreshTodos(transport, account, publishIfCurrent)
        val bookings = listOf(SchoolInboxEndpoint.BOOKINGS to "预约中心", SchoolInboxEndpoint.BUS to "校车")
            .map { (endpoint, name) -> name to refreshPart(name) { bookingTodo(get(transport, endpoint), name) } }
        currentCoroutineContext().ensureActive()
        // 成功的空结果照样替换；失败的那一路留着上次的，不然没用掉的预约会被当成办完
        if (bookings.any { it.second.isSuccess }) {
            publish(publishIfCurrent) {
                val before = store.todos(InboxCategories.BOOKING, account)
                val todos = bookings.mapNotNull { (name, result) ->
                    if (result.isSuccess) result.getOrNull() else before.firstOrNull { it.id == bookingId(name) }
                }
                store.setTodos(InboxCategories.BOOKING, todos, account)
            }
        }
        // 取到一半要重新登录、又被推后的，告诉调用方，别和学校那边出错混在一起
        fetched.exceptionOrNull()?.takeIf { it is SiteAuthenticationDeferred }?.let { throw it }
    }

    /** 只重拉事务中心待办。失败保留上次结果。 */
    suspend fun refreshTodos(
        transport: SchoolInboxTransport,
        account: String?,
        publishIfCurrent: (() -> Unit) -> Unit = { it() },
    ) {
        refreshPart("todos") {
            val todos = parseTodos(get(transport, SchoolInboxEndpoint.TODOS))
            publish(publishIfCurrent) { store.setTodos(InboxCategories.SCHOOL_TODO, todos, account) }
        }
    }

    private suspend fun <T> refreshPart(name: String, fetch: suspend () -> T): Result<T> = try {
        Result.success(fetch())
    } catch (e: CancellationException) {
        throw e
    } catch (e: AccountSwitchedException) {
        throw e
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        Log.w(TAG, "$name: refresh failed")
        Result.failure(e)
    }

    private suspend fun publish(publishIfCurrent: (() -> Unit) -> Unit, write: () -> Unit) {
        val context = currentCoroutineContext()
        context.ensureActive()
        publishIfCurrent {
            context.ensureActive()
            write()
        }
    }

    private suspend fun get(transport: SchoolInboxTransport, endpoint: SchoolInboxEndpoint): JsonObject {
        val context = currentCoroutineContext()
        context.ensureActive()
        val response = transport.get(endpoint)
        context.ensureActive()
        if (response.status !in 200..299) error("HTTP ${response.status}")
        return response.body.safeParseJsonObject()
    }

    private fun epoch(text: String): Long {
        val stamp = text.take(19)
        if (stamp.length != 19 || stamp[7] != '-' || stamp[10] != ' ') return 0L
        val dayText = stamp.substring(8, 10)
        if (!dayText.all { it in '0'..'9' }) return 0L
        val day = dayText.toInt()
        if (day !in 1..31) return 0L
        return runCatching {
            val month = YearMonth.parse(stamp.substring(0, 7))
            require(month.year > 0)
            // 沿用旧格式的 SMART 行为：月内日期钳到月底，24:00:00 进到次日。
            val date = LocalDate(month.year, month.month, minOf(day, month.lastDay.day))
            val time = stamp.substring(11)
            val local = if (time == "24:00:00") {
                LocalDateTime(date.plus(1, DateTimeUnit.DAY), LocalTime(0, 0))
            } else {
                LocalDateTime(date, LocalTime.parse(time, WALL_TIME))
            }
            campusEpochMsOf(local)
        }.getOrDefault(0L)
    }

    internal fun parseMessages(root: JsonObject): List<InboxItem> =
        (root.safeGet("data") as? JsonArray ?: root.obj("data")?.arr("list") ?: JsonArray(emptyList()))
            .mapNotNull { it as? JsonObject }
            .filter { it.safeGet("appId").safeString() != TRANSACTION_APP_ID }
            .mapNotNull { m ->
                val id = m.safeGet("id").safeStringOrNull() ?: return@mapNotNull null
                val body = InboxRules.plainText(m.safeGet("content").safeString())
                val source = InboxRules.signature(body) ?: m.safeGet("appName").safeStringOrNull()?.takeIf { it.isNotBlank() } ?: "学校通知"
                if (InboxRules.isShortLived(source)) return@mapNotNull null
                val link = m.safeGet("mobileUrl").safeString().ifBlank { m.safeGet("url").safeString() }
                InboxItem(
                    id = "school:$id",
                    category = InboxCategories.school(source),
                    source = source,
                    title = m.safeGet("title").safeString().ifBlank { source },
                    body = body,
                    time = epoch(m.safeGet("editTime").safeString()),
                    route = link.takeIf { it.startsWith("http") }?.let { AppRoute.Browser(it).id },
                )
            }

    internal fun parseTodos(root: JsonObject): List<InboxItem> {
        val data = root.safeGet("data")
        // 认不出列表就是业务错误（如 {code:500, data:null}）：抛出去让本轮保留上次的待办，不能清空（#1028）
        val items = data as? JsonArray ?: (data as? JsonObject)?.arr("items")
            ?: throw IOException("事务中心待办响应不对：${root.keys}")
        return items.mapNotNull { it as? JsonObject }.mapNotNull { t ->
            val title = t.safeGet("title").safeString().ifBlank { t.safeGet("transactionName").safeString() }
            if (title.isBlank()) return@mapNotNull null
            val link = listOf("mHandleUrl", "handleUrl", "mViewUrl", "viewUrl")
                .firstNotNullOfOrNull { k -> t.safeGet(k).safeStringOrNull()?.takeIf { it.startsWith("http") } }
            val node = t.safeGet("nodeName").safeString()
            InboxItem(
                id = "todo:" + (t.safeGet("taskId").safeStringOrNull() ?: "$title@${t.safeGet("addTime").safeString()}"),
                category = InboxCategories.SCHOOL_TODO,
                source = t.safeGet("appName").safeString().ifBlank { t.safeGet("custom1").safeString() }.ifBlank { "事务中心" },
                title = title,
                body = listOfNotNull(node.takeIf { it.isNotBlank() }, "已超时".takeIf { t.safeGet("timeOut").safeString() == "true" }).joinToString(" · "),
                time = epoch(t.safeGet("addTime").safeString()),
                route = link?.let { AppRoute.Browser(it).id },
            )
        }
    }

    private fun bookingId(name: String) = "booking:$name"

    /** 预约记录只报数量，文案口径与 `:feature:notice` 的 `OwnInbox.todo(...)` 一致。 */
    private fun bookingTodo(root: JsonObject, name: String): InboxItem? {
        // 没有 data 是业务错误，不是「没有预约」：抛出去保留上次的（#1028）
        val data = root.obj("data") ?: throw IOException("$name 响应不对：${root.keys}")
        val total = data.safeGet("total").safeInt()
        if (total <= 0) return null
        return InboxItem(
            id = bookingId(name),
            category = InboxCategories.BOOKING,
            source = name,
            title = "$name 有 $total 个待使用的预约",
            time = clock.now().toEpochMilliseconds(),
            route = null,
        )
    }
}
