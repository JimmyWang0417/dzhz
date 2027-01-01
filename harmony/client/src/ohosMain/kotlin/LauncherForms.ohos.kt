@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import androidx.compose.ui.graphics.toArgb
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.inbox.*
import com.xjtu.toolbox.nav.*
import com.xjtu.toolbox.schedule.CourseColors
import com.xjtu.toolbox.schedule.colorOf
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.widget.BalanceCard
import com.xjtu.toolbox.widget.TodoCard
import kotlinx.cinterop.*
import kotlinx.serialization.json.*
import platform.posix.memcpy
import kotlin.time.Clock

private fun notices(): JsonObject {
    val card = NoticeWatchBinding.state.card()
    val today = todayOnCampus()
    return buildJsonObject {
        put("updated", card.timeText)
        put("emptyTitle", card.emptyTitle)
        put("emptyDetail", card.emptyDetail)
        putJsonArray("rows") {
            card.entries.forEachIndexed { index, entry ->
                addJsonObject {
                    put("title", entry.shortLabel(today))
                    put("date", entry.dayLabel(today))
                    put("ref", card.reference(index))
                }
            }
        }
    }
}

private fun balance(data: BalanceCard) = buildJsonObject {
    put("updated", data.updated)
    put("balance", BalanceCard.money(data.balance))
    put("today", BalanceCard.money(data.todaySpend))
    put("breakfast", BalanceCard.meal(data.breakfast))
    put("lunch", BalanceCard.meal(data.lunch))
    put("dinner", BalanceCard.meal(data.dinner))
}

// Do not pass account IDs, task IDs, route parameters or links through a launcher Want.
private fun reference(owner: String?, item: InboxItem): String {
    val fields = listOf(owner, item.id, item.route)
    return casSha256(Json.encodeToString(fields).encodeToByteArray()).toHexString()
}

private fun todos(owner: String?, inbox: InboxData, now: Long) = buildJsonObject {
    val items = InboxRules.todos(inbox, now)
    TodoCard.nextChange(inbox, now)?.let { put("nextChangeMs", it - now) }
    val colors = CourseColors.forWidget(owner, items.mapNotNull { it.colorCourse })
    put("countText", TodoCard.countText(items.size))
    putJsonArray("rows") {
        items.take(10).forEach { item ->
            addJsonObject {
                put("source", item.source.take(80))
                put("title", TodoCard.itemTitle(item).take(240))
                put("due", TodoCard.dueLabel(item.expiresAt, now))
                put("accent", "#" + TodoCard.accent(item) { colors.colorOf(it).toArgb() }
                    .toUInt().toString(16).padStart(8, '0'))
                put("ref", reference(owner, item))
                put("toggleable", !owner.isNullOrBlank() && owner != DEMO_ACCOUNT_ID && item.category == InboxCategories.SELF)
            }
        }
    }
}

private fun toggleSelfTodo(owner: String?, ref: String, now: Long) {
    if (owner.isNullOrBlank() || owner == DEMO_ACCOUNT_ID) return
    val inbox = InboxStore.readForWidget(owner)
    val match = InboxRules.todos(inbox, now)
        .take(10)
        .firstOrNull { it.category == InboxCategories.SELF && reference(owner, it) == ref }
        ?: return
    val open = SelfTodoStore.open(owner)
    val target = open.firstOrNull { SelfTodoRules.toInboxItem(it, now).id == match.id } ?: return
    SelfTodoStore.complete(target.id, owner)
}

internal fun pendingForLauncher(owner: String?, now: Long) = InboxRules.todos(InboxStore.readForWidget(owner), now)

internal fun launcherTarget(key: String, owner: String?): AppRoute = when {
    key == "balance" -> AppRoute.CampusCard
    key.startsWith("smart:") -> runCatching { smartTarget(owner, key.removePrefix("smart:")) }.getOrDefault(AppRoute.Main)
    key == "schedule" -> AppRoute.Schedule
    key.startsWith("todo:") -> runCatching {
        val ref = key.removePrefix("todo:")
        val item = if (ref.isEmpty()) null else pendingForLauncher(owner, Clock.System.now().toEpochMilliseconds())
            .take(10).firstOrNull { reference(owner, it) == ref }
        appRouteOf(item.todoCardRouteId()) ?: AppRoute.Inbox
    }.getOrDefault(AppRoute.Inbox)
    else -> runCatching { NoticeWatchBinding.state.card().resolve(key) }.getOrNull().noticeCardRoute()
}

private fun snapshot(name: String, calendar: FormCalendar): JsonObject {
    if (name.startsWith("registry:")) return launcherRegistry(name)
    if (name == "NoticeCard") return notices()
    if (name.startsWith("StackCard:")) return stackForm(name) { snapshot(it, calendar) }
    if (name.startsWith("SmartCard:")) return smartForm(name, calendar)
    val store = AccountStore()
    val owner = store.activeAccountId()
    val now = Clock.System.now().toEpochMilliseconds()
    val data = when {
        name == "ScheduleCard" || name == "ScheduleCard:prev" || name == "ScheduleCard:next" || name == "TwoDayCard" ->
            scheduleForm(name, owner, now, calendar)
        name == "TodoCard" -> todos(owner, InboxStore.readForWidget(owner), now)
        name.startsWith("TodoCard:toggle:") -> {
            val ref = name.removePrefix("TodoCard:toggle:")
            if (ref.matches(Regex("[0-9a-f]{64}"))) toggleSelfTodo(owner, ref, now)
            todos(owner, InboxStore.readForWidget(owner), now)
        }
        name == "BalanceCard" || name == "BalanceCard:refresh" ->
            balance(owner?.let { com.xjtu.toolbox.widget.BalanceCardStore(it).current() } ?: BalanceCard())
        else -> error("Unknown form")
    }
    check(owner == store.activeAccountId())
    return data
}

/** Resolve only local snapshots. A cold launcher must never create an authenticated session. */
@CName("DzhzLauncherForm")
fun launcherForm(directory: CPointer<ByteVar>?, database: CPointer<ByteVar>?, kind: CPointer<ByteVar>?, out: CPointer<ByteVar>?, capacity: Int): Int {
    if (directory == null || kind == null || out == null || capacity <= 0) return 0
    return try {
        val path = directory.toKString()
        if (!path.startsWith('/')) return 0
        com.xjtu.toolbox.platform.usesCollectionRows = true
        database?.toKString()?.takeIf { it.startsWith('/') }?.let { Host.databaseDirectory = it }
        Host.directory = path
        val command = kind.toKString()
        val reply = if (command.startsWith("calendar:")) Json.parseToJsonElement(command.removePrefix("calendar:")).jsonObject else null
        val name = reply?.getValue("name")?.jsonPrimitive?.content ?: command
        if (reply != null) require(
            name == "ScheduleCard" || name == "TwoDayCard" ||
                name.matches(Regex("StackCard:[0-9]{1,24}")) ||
                name.matches(Regex("SmartCard:[0-9]{1,24}:0:0")),
        )
        val calendar = FormCalendar(reply)
        val bytes = calendar.attach(snapshot(name, calendar)).toString().encodeToByteArray()
        if (bytes.size > capacity) return 0
        bytes.usePinned { memcpy(out, it.addressOf(0), bytes.size.convert()) }
        bytes.size
    } catch (_: Throwable) {
        0
    }
}
