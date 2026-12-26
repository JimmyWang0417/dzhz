package com.xjtu.toolbox.main

import com.xjtu.toolbox.agent.ChatterFacts
import com.xjtu.toolbox.agent.ChatterFactsLoader
import com.xjtu.toolbox.agent.PidaiStageEnv
import com.xjtu.toolbox.agent.ProactiveBubbleHost
import com.xjtu.toolbox.agent.ProactiveRules
import com.xjtu.toolbox.agent.ProactiveSignals
import com.xjtu.toolbox.agent.ProactiveSource
import com.xjtu.toolbox.home.HomeHero
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleDiff
import com.xjtu.toolbox.schedule.ScheduleHost
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.schedule.scheduleDiffStore
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.widget.BalanceCardStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant
import androidx.compose.runtime.snapshotFlow
import kotlin.concurrent.Volatile

/** Shared mobile proactive data source backed by local schedule, balance card, and optional library timer caches. */
class MobileProactiveSource(
    private val isCurrent: () -> Boolean,
    private val schedule: ScheduleHost,
    private val accountId: String?,
    private val cardSnapshot: () -> Double? = { null },
    private val installedOn: () -> LocalDate? = { null },
    private val libraryPendingAction: (String, LocalDateTime) -> String? = { _, _ -> null },
    override val tellsAppFeatures: Boolean = true,
) : ProactiveSource {
    @Volatile
    private var facts = ChatterFacts()

    override fun facts(): ChatterFacts = facts

    private fun canBubble(): Boolean =
        ProactiveBubbleHost.message == null && !ProactiveBubbleHost.autoSuppressed

    override suspend fun signals(): ProactiveSignals {
        if (!isCurrent()) return ProactiveSignals()
        val first = read()
        if (canBubble()) return first
        snapshotFlow { canBubble() || !isCurrent() }.first { it }
        if (!isCurrent()) return ProactiveSignals()
        return read()
    }

    private suspend fun read(): ProactiveSignals = withContext(schedule.io) {
        if (!isCurrent()) return@withContext ProactiveSignals()
        val cache = schedule.cache(accountId)
        val holidays = runCatching { schedule.holidays.peekCached(cache) }.getOrDefault(emptyMap())
        val agenda = runCatching {
            TermAgenda.load(cache, custom = schedule.customCourses, accountId = accountId, holidays = holidays)
        }.getOrNull()
        val exams = agenda?.let { runCatching { ScheduleCache.readExams(cache, it.termCode) }.getOrNull() }.orEmpty()
        val now = nowOnCampus()
        facts = ChatterFactsLoader.of(
            agenda = agenda,
            exams = exams,
            holidays = holidays,
            today = now.date,
            installedOn = installedOn(),
        )
        val next = agenda?.start?.let { HomeHero.find(agenda.courses, it, holidays.keys, now) }
        val balance = cardSnapshot() ?: accountId?.takeIf { it.isNotBlank() }?.let { owner ->
            runCatching { BalanceCardStore(owner).current(now.date)?.balance?.toDouble() }.getOrNull()
        }
        val libraryAction = accountId?.takeIf { it.isNotBlank() }?.let { owner ->
            runCatching { libraryPendingAction(owner, now) }.getOrNull()
        }
        ProactiveSignals(
            balance = balance,
            nextCourseName = next?.title,
            minutesToClass = next?.startAt?.let {
                (it.toInstant(CampusTimeZone) - now.toInstant(CampusTimeZone)).inWholeMinutes
            },
            libraryPendingAction = libraryAction,
            examCountdown = ExamCountdown.next(exams),
            scheduleChange = ScheduleDiff.pending(scheduleDiffStore()),
        )
    }

    override fun consumed(id: String) {
        if (!isCurrent()) return
        if (id == "schedule_change") ScheduleDiff.setPending(scheduleDiffStore(), null)
    }
}

/** Shared mobile [PidaiStageEnv] delegating voice availability so offline-speech hosts work without a cloud key. */
class MobilePidaiStageEnv(
    private val captureSessionFn: () -> (() -> Boolean),
    private val voiceKeyFn: () -> String,
    private val voiceAvailableFn: () -> Boolean,
    private val proactive: ProactiveSource,
) : PidaiStageEnv {
    override fun captureSession(): () -> Boolean = captureSessionFn()
    override fun voiceKey(): String = if (captureSessionFn()()) voiceKeyFn() else ""
    override fun voiceAvailable(): Boolean = captureSessionFn()() && voiceAvailableFn()

    override fun pokeLine(): String? {
        if (!captureSessionFn()()) return null
        return ProactiveRules.pickOnTap(proactive)?.also(ProactiveRules::markTapped)?.text
    }
}
