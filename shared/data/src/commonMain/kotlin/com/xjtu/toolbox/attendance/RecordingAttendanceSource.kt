package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.account.AccountContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.time.Clock

data class AttendanceOwner(val accountId: String?, val postgraduate: Boolean)

/** Mobile attendance and the timetable use the same per-term snapshot. */
class RecordingAttendanceSource(
    private val delegate: AttendanceSource,
    private val identity: () -> AttendanceOwner,
    private val onChanged: () -> Unit = {},
    private val publishIfCurrent: (() -> Unit) -> Unit = { it() },
) : AttendanceSource by delegate {
    override suspend fun getStreams(startDate: String, endDate: String): List<AttendanceStream> {
        val epoch = AccountContext.switchEpoch
        val owner = identity()
        val startedAt = Clock.System.now().toEpochMilliseconds()
        val streams = delegate.getStreams(startDate, endDate)
        val context = currentCoroutineContext()
        context.ensureActive()
        try {
            publishIfCurrent {
                context.ensureActive()
                if (epoch != AccountContext.switchEpoch || owner != identity()) return@publishIfCurrent
                if (AttendanceRecordStore.recordSwipe(owner, startDate, endDate, startedAt, streams)) onChanged()
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // A widget cache failure must not fail the attendance page.
        }
        context.ensureActive()
        return streams
    }

    override suspend fun getWaterRecords(
        termBh: String?, startDate: String, endDate: String,
    ): List<AttendanceWaterRecord> {
        val epoch = AccountContext.switchEpoch
        val owner = identity()
        val records = delegate.getWaterRecords(termBh, startDate, endDate)
        try {
            if (records.isNotEmpty()) {
                val terms = delegate.getTermList()
                val bh = termBh ?: delegate.getTermBh()
                val termCode = AttendanceRecordStore.termCodeOf(terms, bh)
                val context = currentCoroutineContext()
                if (termCode != null) publishIfCurrent {
                    context.ensureActive()
                    if (epoch != AccountContext.switchEpoch || owner != identity()) return@publishIfCurrent
                    val cached = AttendanceRecordStore.load(owner.postgraduate, termCode, owner.accountId)
                    val fullScan = startDate.isBlank() || startDate == terms.firstOrNull { it.bh == bh }?.startDate
                    AttendanceRecordStore.save(
                        owner.postgraduate,
                        AttendanceRecordStore.mergedShard(
                            termCode = termCode, fresh = records, cached = cached, fullScan = fullScan,
                            now = Clock.System.now().toEpochMilliseconds(),
                        ),
                        owner.accountId,
                    )
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // A cache miss or write failure must not hide a successful live query.
        }
        currentCoroutineContext().ensureActive()
        if (epoch == AccountContext.switchEpoch) runCatching { onChanged() }
        return records
    }
}
