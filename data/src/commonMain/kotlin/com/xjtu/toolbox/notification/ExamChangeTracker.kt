package com.xjtu.toolbox.notification

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.termreport.TermReportGrades
import com.xjtu.toolbox.termreport.YearReportReminder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.Serializable
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** 先清快照，再删除账号及其缓存，期间阻止后台考试检查向该账号的收纳补写消息。 */
suspend fun <T> withExamReminderCacheCleared(account: String, remove: suspend () -> T): T =
    ExamChangeTracker().withCacheCleared(account) {
        ReminderState().apply {
            clearExamAndBalance(account)
            clearLmsAccount(account)
        }
        GradeCursorStore.clearAccount(account)
        // 键里带着学号和 GitHub 用户名，不删会留在本机
        CommunityWatch().clearAccount(account)
        TermReportGrades.clearAccount(account)
        YearReportReminder.clearAccount(account)
        remove()
    }

/** 提醒基线由后台检查独占，日程页等展示缓存的读写不会推进它。 */
internal class ExamChangeTracker(
    private val store: KeyValueStore = keyValueStore("exam_change_watch", retainCorruptCopy = false),
) {
    @Serializable
    private data class Snapshot(val exams: List<ExamItem>, val pending: Change? = null)

    @Serializable
    internal data class Change(val id: String, val lines: List<String>)

    /**
     * 把取数和落盘串起来，上一轮响应不会晚于下一轮提交。先持久化变更，再用同一 ID 写消息收纳；
     * 收纳写入失败可以重试，收纳成功后清除待发送记录，系统通知只尝试一次。
     */
    @OptIn(ExperimentalUuidApi::class)
    suspend fun check(
        account: String?,
        term: String,
        isCurrent: () -> Boolean,
        now: () -> LocalDateTime,
        fetch: suspend () -> List<ExamItem>?,
        post: (Change) -> Unit,
        deliver: (Change) -> Unit,
        publishIfCurrent: (() -> Unit) -> Unit = { publish -> if (isCurrent()) publish() },
        onExams: (List<ExamItem>) -> Unit,
    ) = requests.withLock checking@{
        if (!isCurrent()) return@checking
        fun publish(block: () -> Unit) = publishIfCurrent { if (isCurrent()) block() }
        val prefix = termKeyPrefix(account)
        val key = prefix + term
        fun load(key: String) = store.getString(key)
            ?.let { runCatching { AppJson.decodeFromString<Snapshot>(it) }.getOrNull() }
        fun save(key: String, snapshot: Snapshot) = store.putStringDurably(key, AppJson.encodeToString(snapshot))
        fun sendPending(key: String, snapshot: Snapshot): Snapshot {
            val change = snapshot.pending ?: return snapshot
            post(change)
            val sent = snapshot.copy(pending = null)
            save(key, sent)
            deliver(change)
            return sent
        }

        fun retryPending(key: String, snapshot: Snapshot): Snapshot = try {
            sendPending(key, snapshot)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ExamChangeTracker", "Pending exam change record will be retried next round", e)
            snapshot
        }

        val baseline = try {
            Result.success(storage.withLock {
                // 待投递事件可跨学期重试，也不依赖本轮能否拉到考试表。
                var snapshot: Snapshot? = null
                publish {
                    for (oldKey in store.keys().filter { it.startsWith(prefix) && it != key }) {
                        load(oldKey)?.let { retryPending(oldKey, it) }
                    }
                    snapshot = load(key)?.let { retryPending(key, it) }
                }
                snapshot
            })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ExamChangeTracker", "Exam change snapshot temporarily unreadable; still checking upcoming exams", e)
            Result.failure(e)
        }
        // 删除账号只等待持久化操作，可以在网络请求尚未返回时完成。
        if (!isCurrent()) return@checking
        val exams = fetch() ?: return@checking
        storage.withLock {
            if (!isCurrent()) return@withLock
            val previous = baseline.getOrNull()
            val comparison = if (baseline.isSuccess) ExamCountdown.compare(previous?.exams, exams, now()) else null
            publish {
                try {
                    // 当前学期的旧消息还没写成功时，保留它和对应基线，下次再比较。
                    if (comparison != null && previous?.pending == null &&
                        (previous == null || previous.exams.toSet() != comparison.exams.toSet())
                    ) {
                        val pending = comparison.changes.takeIf { it.isNotEmpty() }?.let { Change(Uuid.random().toString(), it) }
                        val snapshot = Snapshot(comparison.exams, pending)
                        save(key, snapshot)
                        sendPending(key, snapshot)
                    }
                } finally {
                    // 有可信的匹配时，展示和临近提醒也使用补全后的字段。
                    if (isCurrent()) onExams(comparison?.exams ?: exams.filter {
                        it.courseCode.isNotBlank() || it.courseName.isNotBlank()
                    })
                }
            }
        }
    }

    suspend fun <T> withCacheCleared(account: String, remove: suspend () -> T): T = storage.withLock {
        withContext(NonCancellable) {
            val prefix = termKeyPrefix(account)
            store.keys().filter { it.startsWith(prefix) }.forEach { store.putStringDurably(it, null) }
            remove()
        }
    }

    private fun termKeyPrefix(account: String?): String = "${AccountContext.scheduleSuffix(account)}/term_"

    private companion object {
        val requests = Mutex()
        val storage = Mutex()
    }
}
