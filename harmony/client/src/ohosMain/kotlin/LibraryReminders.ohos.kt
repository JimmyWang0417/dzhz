@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.auth.readReminderBooking
import com.xjtu.toolbox.auth.withReminderSession
import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.notification.LibraryReminderDeadline
import com.xjtu.toolbox.notification.LibraryReminderWork
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.notification.ReminderState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import kotlin.time.Clock
import kotlin.uuid.Uuid

private const val LIBRARY_NOTICE = LibraryReminderDeadline.NOTICE_ID
private val library = ReminderKind.LIBRARY
private fun nowMs() = Clock.System.now().toEpochMilliseconds()
private fun revision() = Uuid.random().toString()

private fun libraryWork(owner: String) = LibraryReminderWork(smartPrefs(owner), ::nowMs, ::revision)

private fun generation(owner: String): Int? {
    if (owner.isBlank() || owner == DEMO_ACCOUNT_ID) return null
    val state = ReminderState()
    return state.generation(library).takeIf { state.isEnabled(library) }
}

private fun registration(items: List<LibraryReminderDeadline>, ids: IntRange, now: Long) = buildJsonArray {
    for (id in ids) {
        val item = items.singleOrNull { it.id == id && !it.complete }
        addJsonObject {
            put("id", id)
            put("interval", 0)
            put("enabled", item != null)
            if (item != null) {
                put("batteryNotLow", false)
                put("delayMs", (item.dueAt - now).coerceAtLeast(0L))
                put("revision", item.revision)
                put("successorId", item.successorId)
            }
        }
    }
}.toString()

/** Only the latest observation may register work. Never suspend while holding the identity lock. */
internal class LibraryRegistration(
    private val items: List<LibraryReminderDeadline>,
    private val cancel: Boolean,
) {
    private val serial = revision()
    init { latest.value = serial }

    suspend fun submit(current: () -> Boolean) {
        fun valid() = latest.value == serial && current()
        val result = try {
            withTimeoutOrNull(15_000L) {
                Host.call("deferredSchedule", "", registration(items, LibraryReminderDeadline.ids, nowMs()),
                    enqueueWith = { enqueue ->
                        mobileAccounts.withIdentityLock {
                            if (valid()) {
                                if (cancel) Host.post("scheduleNoticeCancel", LIBRARY_NOTICE.toString())
                                enqueue()
                            }
                        }
                    })
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (result != "ok" && result != "unsupported" && valid()) Host.notify("系统未能更新图书馆提醒计划")
    }

    private companion object { val latest = MutableStateFlow("") }
}

private fun LibraryReminderWork.Plan.registration() = LibraryRegistration(items, cancel)

/** Called under the foreground identity lock. */
internal fun observeLibraryReminders(
    owner: String, booking: MyBookingInfo?, expectedSeat: LibrarySeatFact?,
): LibraryRegistration? {
    val identity = mobileAccounts.state.value.active?.takeIf { it.accountId == owner } ?: return null
    return libraryWork(owner).observe(booking, expectedSeat, generation(owner), identity.lastUsedAt)?.registration()
}

internal suspend fun reconcileLibraryReminders(owner: String?, current: () -> Boolean) {
    val plan = mobileAccounts.withIdentityLock {
        if (!current()) return@withIdentityLock null
        val active = mobileAccounts.state.value.active
        if (owner.isNullOrBlank() || owner == DEMO_ACCOUNT_ID || active == null || active.accountId != owner) {
            LibraryRegistration(emptyList(), true)
        } else {
            libraryWork(owner).restore(generation(owner), active.lastUsedAt).registration()
        }
    }
    plan?.submit(current)
}

internal suspend fun collectLibraryWork(id: Int): String = withContext(Dispatchers.IO) {
    val state = ReminderState()
    if (id !in LibraryReminderDeadline.ids || !state.isEnabled(library)) return@withContext ""
    val accounts = AccountStore()
    val owner = accounts.activeAccountId()?.takeUnless { it.isBlank() || it == DEMO_ACCOUNT_ID }
        ?: return@withContext ""
    val outcome = libraryWork(owner).collect(id, owns = { item ->
        state.isEnabled(library) && state.generation(library) == item.generation &&
            accounts.activeAccount()?.let { it.accountId == owner && it.lastUsedAt == item.activatedAt } == true
    }) { current ->
        withReminderSession(owner, current) { it.readReminderBooking() }
    } ?: return@withContext ""
    if (!outcome.current()) return@withContext ""
    coroutineContext[DeferredReceipt]?.attach?.invoke { index, _ -> index == 0 && outcome.current() }
    buildJsonObject {
        if (outcome.refreshSeat) put("form", "SmartCard")
        outcome.next?.let { put("schedule", registration(listOf(it), it.id..it.id, nowMs())) }
        if (outcome.cancel) put("cancelId", LIBRARY_NOTICE)
        outcome.alert?.let { alert ->
            putJsonArray("notices") {
                addJsonObject {
                    put("id", LIBRARY_NOTICE)
                    putJsonObject("body") {
                        put("title", alert.title)
                        put("detail", alert.text)
                        put("expandedText", alert.text)
                        put("clickUri", checkNotNull(XjtuDeepLink.linkFor(AppRoute.Library)))
                    }
                }
            }
        }
    }.toString()
}
