package com.xjtu.toolbox.mobile

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.agent.ChatterFacts
import com.xjtu.toolbox.agent.ChatterFactsLoader
import com.xjtu.toolbox.agent.ProactiveBubbleHost
import com.xjtu.toolbox.agent.ProactiveSignals
import com.xjtu.toolbox.agent.ProactiveSignalsMapper
import com.xjtu.toolbox.agent.ProactiveSource
import com.xjtu.toolbox.home.HomeHero
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleDiff
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.schedule.scheduleDiffStore
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.widget.BalanceCardStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.datetime.toInstant
import kotlin.time.Clock
import androidx.compose.runtime.snapshotFlow

/**
 * HarmonyOS / Ktor proactive source: reads only local caches on IO, never triggering network or login.
 * Exposes cached campus card balance, pending new grades, unseen notice, library urgent action,
 * exam countdown, schedule change, attendance alert, coupon alert, `inClass`, and `examToday`.
 */
internal class KtorProactiveSource(
    private val workspace: KtorWorkspace,
) : ProactiveSource {

    override val tellsAppFeatures: Boolean get() = true

    private val changes by lazy { scheduleDiffStore(workspace.accountId) }
    private var cachedFacts = ChatterFacts()
    private val lock = Any()
    private val consumedIds = linkedSetOf<String>()
    private var lastSnapshot: ProactiveSignalsMapper.Snapshot? = null
    private var selectedChange: ScheduleDiff.PendingChange? = null

    override fun facts(): ChatterFacts = cachedFacts

    override suspend fun signals(): ProactiveSignals {
        val first = read()
        if (!workspace.isCurrent()) return ProactiveSignals()
        if (canBubble()) return first
        snapshotFlow { canBubble() }.first { it }
        return read().takeIf { workspace.isCurrent() } ?: ProactiveSignals()
    }

    private fun canBubble(): Boolean =
        ProactiveBubbleHost.message == null && !ProactiveBubbleHost.autoSuppressed

    private suspend fun read(): ProactiveSignals = withContext(workspace.schedule.io) {
        if (!workspace.isCurrent()) return@withContext ProactiveSignals()
        val accountId = workspace.accountId
        val cache = workspace.schedule.cache(accountId)
        val holidays = workspace.schedule.holidays.peekCached(cache)
        val agenda = TermAgenda.load(cache, custom = workspace.schedule.customCourses, accountId = accountId, holidays = holidays)
        val exams = agenda?.let { ScheduleCache.readExams(cache, it.termCode) }.orEmpty()
        cachedFacts = ChatterFactsLoader.of(agenda, exams, holidays)

        val now = nowOnCampus()
        val nowMs = Clock.System.now().toEpochMilliseconds()
        val next = agenda?.start?.let { HomeHero.find(agenda.courses, it, holidays.keys, now) }
        val minutesToClass = next?.startAt?.let {
            (it.toInstant(CampusTimeZone) - now.toInstant(CampusTimeZone)).inWholeMinutes
        }

        val balance = readCachedBalance(accountId, now.date)
        val inbox = InboxStore.load(accountId.ifBlank { null })
        val consumedCopy = synchronizedBlock(lock) { consumedIds.toSet() }
        val change = if (workspace.isDemo) null else ScheduleDiff.pendingChange(changes)
        val snapshot = ProactiveSignalsMapper.map(
            now = now,
            nowMs = nowMs,
            agenda = agenda,
            exams = exams,
            balance = balance,
            nextCourseName = next?.title,
            minutesToClass = minutesToClass,
            scheduleChange = change?.text,
            inbox = inbox,
            consumedIds = consumedCopy,
        )
        if (!workspace.isCurrent()) return@withContext ProactiveSignals()
        synchronizedBlock(lock) {
            lastSnapshot = snapshot
            selectedChange = change
        }
        snapshot.signals
    }

    private fun readCachedBalance(accountId: String, today: kotlinx.datetime.LocalDate): Double? {
        if (workspace.isDemo || accountId.isBlank() || accountId == DEMO_ACCOUNT_ID) return null
        val liveMem = workspace.card.homeSnapshot(accountId)?.cardInfo?.balance
        if (liveMem != null && liveMem >= 0.0) return liveMem
        return runCatching {
            BalanceCardStore(accountId).current(today).balance.takeIf { it >= 0f }?.toDouble()
        }.getOrNull()
    }

    override fun consumed(id: String) {
        if (!workspace.isCurrent()) return
        when (id) {
            "schedule_change" -> {
                val selected = synchronizedBlock(lock) { selectedChange.also { selectedChange = null } }
                if (selected != null && workspace.isCurrent()) ScheduleDiff.consumePending(changes, selected)
            }
            "grade" -> synchronizedBlock(lock) { lastSnapshot?.gradeIds?.let(consumedIds::addAll) }
            "notice" -> synchronizedBlock(lock) { lastSnapshot?.noticeId?.let(consumedIds::add) }
            "attendance" -> synchronizedBlock(lock) { lastSnapshot?.attendanceId?.let(consumedIds::add) }
            "coupon" -> synchronizedBlock(lock) { lastSnapshot?.couponId?.let(consumedIds::add) }
            "library" -> synchronizedBlock(lock) { lastSnapshot?.libraryId?.let(consumedIds::add) }
        }
    }
}
