package com.xjtu.toolbox.notification

import androidx.compose.runtime.snapshotFlow
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import com.xjtu.toolbox.inbox.SelfTodo
import com.xjtu.toolbox.inbox.SelfTodoRules
import com.xjtu.toolbox.platform.KeyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** Reconcile an OS which registers the content in advance. The platform sees no account or todo ID. */
class SelfTodoReminderBatch private constructor(
    private val active: Set<String>,
    private val seen: Set<String>,
    private val requests: Map<Int, Pair<String, SelfTodoReminderPlan.Entry>>,
) {
    fun payload(clickUri: String, acknowledged: Set<Int> = emptySet()): String = buildJsonArray {
        for ((slot, item) in requests.entries.sortedBy { it.value.second.deadlineMs }) {
            val (key, entry) = item
            addJsonObject {
                put("id", slot)
                put("key", key)
                put("deadlineMs", entry.deadlineMs)
                put("title", entry.title)
                put("text", entry.text)
                put("clickUri", clickUri)
                put("delivered", key in seen || slot in acknowledged)
            }
        }
    }.toString()

    @Serializable
    private data class Result(val delivered: List<Int>, val retry: Boolean, val limited: Boolean = false)

    /** Only retry transient failures. Acknowledged members of a partial batch stay acknowledged. */
    suspend fun submit(
        clickUri: String,
        current: () -> Boolean,
        replace: suspend (String) -> String,
        commit: (List<Int>) -> Unit,
    ): String? {
        val acknowledged = mutableSetOf<Int>()
        repeat(3) { attempt ->
            if (!current()) return null
            try {
                val result = Json.decodeFromString<Result>(replace(payload(clickUri, acknowledged)))
                if (!current()) return null
                commit(result.delivered)
                // Empty snapshots have already exhausted the host's three cancellation attempts.
                if (result.retry && requests.isEmpty()) return DataStrings.current.selfTodoCancelUnconfirmed
                if (!result.retry) {
                    return if (result.limited) DataStrings.current.selfTodoPartialScheduled else null
                }
                acknowledged.addAll(result.delivered)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // The scheduler reconciles receipts before registering anything again.
            }
            if (attempt < 2) delay(200L * (attempt + 1))
        }
        return if (current()) DataStrings.current.selfTodoSyncFailed else null
    }

    /** A future registration is not a delivery. Never acknowledge unknown slots. */
    fun acknowledge(store: KeyValueStore, delivered: List<Int>, now: Long) {
        val previous = store.getStringSet(SEEN).orEmpty()
        val retained = previous.intersect(active).toMutableSet()
        for (slot in delivered) {
            val (key, entry) = requests[slot] ?: continue
            if (entry.deadlineMs <= now) retained.add(key)
        }
        if (retained != previous) store.putStringSet(SEEN, retained)
    }

    // Register with the OS even when the app can stay open. A foreground wake also
    // covers a refused registration without polling or a persistent background job.
    fun nextWake(plannedAt: Long): Long? = requests.values.minOfOrNull { (key, entry) ->
        if (key !in seen && entry.deadlineMs > plannedAt) entry.deadlineMs else entry.dueMs
    }

    companion object {
        private const val SEEN = "delivered"
        fun create(
            account: String?, todos: List<SelfTodo>, now: Long, store: KeyValueStore,
            digest: (String) -> String,
        ): SelfTodoReminderBatch {
            val seen = store.getStringSet(SEEN).orEmpty()
            val keys = todos.associate { todo ->
                val due = SelfTodoRules.dueMillis(todo)
                // Keep the receipt when a completed task is reopened without changing its due date.
                val identity = Json.encodeToString(listOf(account, todo.id, due.toString()))
                todo.id to digest(identity)
            }
            val entries = SelfTodoReminderPlan.entries(account, todos, now)
            val requests = linkedMapOf<Int, Pair<String, SelfTodoReminderPlan.Entry>>()
            for (entry in entries.sortedBy { keys.getValue(it.todoId) }) {
                val key = keys.getValue(entry.todoId)
                var index = key.take(5).toInt(16)
                check(requests.size < 0x100000)
                while (requests.containsKey(0x700000 + index)) index = (index + 1) and 0xfffff
                requests[0x700000 + index] = key to entry
            }
            return SelfTodoReminderBatch(keys.values.toSet(), seen, requests)
        }
    }
}

/** Run while the host is visible. Both submission and receipt writes recheck the same owner under lock. */
suspend fun observeSelfTodoReminders(
    account: String?,
    receipts: () -> KeyValueStore,
    digest: (String) -> String,
    ownsAccount: () -> Boolean,
    locked: (() -> Unit) -> Unit,
    replace: suspend (String, (() -> Unit) -> Unit) -> String,
    report: (String) -> Unit,
) {
    val changes = snapshotFlow { SelfTodoStore.revision to InboxStore.version }
        .map { (revision, _) ->
            try {
                withContext(Dispatchers.Default) { revision to InboxStore.load(account).importance }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        }
        .distinctUntilChanged()
    changes.collectLatest { change ->
        val revision = change?.first ?: return@collectLatest
        fun current() = SelfTodoStore.revision == revision && ownsAccount()
        fun commitIfCurrent(action: () -> Unit) = locked { if (current()) action() }
        while (current()) {
            val now = Clock.System.now().toEpochMilliseconds()
            val (store, batch) = try {
                withContext(Dispatchers.Default) {
                    val store = receipts()
                    store to SelfTodoReminderBatch.create(account, SelfTodoStore.reminderSnapshot(account), now, store, digest)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // A failed read must not turn into a request to cancel every timer.
                return@collectLatest
            }
            val warning = batch.submit(requireNotNull(XjtuDeepLink.linkFor(AppRoute.Inbox)), ::current,
                replace = { payload -> replace(payload, ::commitIfCurrent) },
                commit = { delivered ->
                    commitIfCurrent { batch.acknowledge(store, delivered, Clock.System.now().toEpochMilliseconds()) }
                })
            if (warning != null && current()) report(warning)
            val wake = batch.nextWake(now) ?: break
            delay((wake - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(1L))
        }
    }
}
