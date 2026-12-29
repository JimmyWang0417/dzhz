package com.xjtu.toolbox.schedule

import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.lists.StatTiles
import io.github.dzhz.ui.lists.StatItem
import io.github.dzhz.ui.lists.FieldRow
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.ExpandBody
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.error.FriendlyError
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.schedule.l10n.ScheduleStringsTable
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.SemanticColors
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatTwoDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import io.github.dzhz.ui.fields.TextField
import kotlin.math.roundToInt

internal class ScheduleCalendarSync(
    private val host: ScheduleHost,
    private val vm: ScheduleViewModel,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    data class Review(
        val key: CalendarSyncKey,
        val destination: CalendarSyncDestination?,
        val changes: List<CalendarSyncChange>,
        val unchanged: List<CalendarSyncFields>,
        val course: CustomCourse?,
        val week: Int,
        val isCurrent: () -> Boolean,
    )

    data class TermReview(
        val accountId: String,
        val accountNamespace: String,
        val term: String,
        val termLabel: String,
        val summary: TermTimetableSummary,
        val plan: CalendarSyncBatchPlan,
        val desired: Map<CalendarSyncKey, CalendarSyncFields>,
        val managedSnapshots: Map<String, CalendarSyncFields>,
        val enableAutoSyncOnConfirm: Boolean,
        val totalWeeks: Int,
        val isCurrent: () -> Boolean,
    )

    var review by mutableStateOf<Review?>(null)
        private set
    var termReview by mutableStateOf<TermReview?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var autoSyncRunning by mutableStateOf(false)
        private set
    var prefs by mutableStateOf(CalendarSyncPreferences())
        private set
    var writableCalendars by mutableStateOf<List<CalendarSyncDestination>>(emptyList())
        private set
    var loadingCalendars by mutableStateOf(false)
        private set
    var calendarsNeedPermission by mutableStateOf(false)
        private set

    private val autoSyncMutex = Mutex()
    private var loadedAccountId: String = ""

    val hasWriter: Boolean get() = host.systemCalendarWriter != null
    val supportsTermSync: Boolean get() = host.systemCalendarWriter?.supportsTermSync == true
    val canRename: Boolean get() = host.systemCalendarWriter?.renameCalendar != null

    fun refreshPreferences() {
        val account = vm.accountId.ifEmpty { host.login.accountId }
        loadedAccountId = account
        prefs = if (account.isEmpty()) CalendarSyncPreferences() else CalendarSyncStateStore.readPreferences(account)
    }

    private fun currentPrefs(account: String): CalendarSyncPreferences {
        if (loadedAccountId != account) {
            loadedAccountId = account
            prefs = CalendarSyncStateStore.readPreferences(account)
        }
        return prefs
    }

    fun choices(): List<CalendarSyncOccurrence> {
        if (host.systemCalendarWriter == null || busy) return emptyList()
        val start = vm.startOfTerm ?: return emptyList()
        return vm.customCourses.mapNotNull {
            calendarSyncOccurrence(it, host.login.accountId, vm.selectedTermCode, start, vm.currentWeek)
        }.sortedBy { it.fields.startMs }
    }

    fun hasTimetable() = host.systemCalendarWriter != null && !busy && !vm.isLoading && !vm.isSwitching &&
        vm.startOfTerm != null && vm.accountId.isNotEmpty() && vm.accountId == host.login.accountId &&
        vm.courses.any { it.isTeachingIn(vm.currentWeek) }

    fun hasTermTimetable() = host.systemCalendarWriter?.supportsTermSync == true && !busy && !vm.isLoading && !vm.isSwitching &&
        vm.startOfTerm != null && vm.accountId.isNotEmpty() && vm.accountId == host.login.accountId &&
        CalendarSyncKey.isValidTermCode(vm.selectedTermCode) &&
        vm.courses.any { !it.isUserCreated && !it.isExam && !it.isSystemCalendar }

    fun currentTermSummary(): TermTimetableSummary? {
        if (vm.startOfTerm == null || !CalendarSyncKey.isValidTermCode(vm.selectedTermCode)) return null
        val weeks = vm.totalWeeks.coerceAtLeast(TermWeeks.DEFAULT_TOTAL_WEEKS)
        return CalendarSyncIds.summarizeTermTimetable(vm.courses, vm.selectedTermCode, weeks)
            .takeIf { it.sessionCount > 0 }
    }

    fun targetDisplayLabel(strings: ScheduleStringsTable = ScheduleStrings.current): String {
        val p = currentPrefs(vm.accountId.ifEmpty { host.login.accountId })
        return if (p.targetCalendarId == null) {
            strings.calTargetAppOwnedName
        } else {
            val name = p.targetCalendarName?.takeIf(String::isNotBlank) ?: strings.calTargetSelectedFallback
            val account = p.targetCalendarAccount?.takeIf(String::isNotBlank)
            if (account != null) strings.calTargetWithAccount(name, account) else name
        }
    }

    fun loadWritableCalendars(requestPermission: Boolean = false) {
        if (!supportsTermSync) return
        val writer = host.systemCalendarWriter ?: return
        val account = vm.accountId.ifEmpty { host.login.accountId }
        val captured = vm.captureScheduleSession()
        val current = { captured() && (account.isEmpty() || vm.accountId.ifEmpty { host.login.accountId } == account) }
        loadingCalendars = true
        calendarsNeedPermission = false
        scope.launch {
            try {
                val allowed = if (requestPermission) writer.authorize(readOnly = true)
                else writer.hasAuthorization(readOnly = true)
                if (!current()) return@launch
                if (!allowed) {
                    calendarsNeedPermission = true
                    writableCalendars = emptyList()
                    return@launch
                }
                val namespace = if (account.isNotEmpty()) CalendarSyncIds.knownNamespace(account) else null
                writableCalendars = writer.listWritableCalendars(namespace)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (current()) showFailure(FriendlyError.of(error, ScheduleStrings.current.calActionLoadList))
            } finally {
                loadingCalendars = false
            }
        }
    }

    fun selectTargetCalendar(destination: CalendarSyncDestination?) {
        val account = vm.accountId.ifEmpty { host.login.accountId }
        if (account.isEmpty()) return
        val updated = CalendarSyncStateStore.updatePreferences(account) { current ->
            if (destination == null || destination.isAppOwned) {
                current.copy(
                    targetCalendarId = null,
                    targetCalendarName = null,
                    targetCalendarAccount = null,
                    lastSyncedFingerprint = null,
                    lastSyncError = null,
                    lastSyncStatus = if (current.lastSyncStatus == CalendarSyncRunStatus.TARGET_MISSING) {
                        CalendarSyncRunStatus.IDLE
                    } else current.lastSyncStatus,
                )
            } else {
                current.copy(
                    targetCalendarId = destination.calendarId,
                    targetCalendarName = destination.displayName,
                    targetCalendarAccount = destination.accountName,
                    lastSyncedFingerprint = null,
                    lastSyncError = null,
                    lastSyncStatus = if (current.lastSyncStatus == CalendarSyncRunStatus.TARGET_MISSING) {
                        CalendarSyncRunStatus.IDLE
                    } else current.lastSyncStatus,
                )
            }
        }
        loadedAccountId = account
        prefs = updated
        rerunAutoSync()
    }

    /** 改了目标或提醒：正在跑的那次会自己停下，这里排一次新的接着做完。 */
    private fun rerunAutoSync() {
        if (prefs.autoSyncEnabled) scope.launch { runAutoSyncIfNeeded() }
    }

    val supportsReminders: Boolean get() = host.systemCalendarWriter?.supportsReminders == true
    val supportsColor: Boolean get() = host.systemCalendarWriter?.setCalendarColor != null

    /** 改课前提醒：自动同步开着就马上更新已有日程，否则等下次同步。 */
    fun setReminders(minutes: List<Int>?) {
        val account = vm.accountId.ifEmpty { host.login.accountId }
        val wanted = minutes?.distinct()?.sorted()?.take(MAX_CALENDAR_REMINDERS)
        if (account.isEmpty() || currentPrefs(account).reminderMinutes == wanted) return
        prefs = CalendarSyncStateStore.updatePreferences(account) { it.copy(reminderMinutes = wanted) }
        rerunAutoSync()
        if (!prefs.autoSyncEnabled && wanted != null && prefs.lastSyncAtMs != null) {
            showBriefMessage(ScheduleStrings.current.calReminderEffectiveOnResync)
        }
    }

    /** 改自建日历的颜色；日历还没建时先记下，建的时候用。 */
    fun setCalendarColor(color: Int?) {
        val writer = host.systemCalendarWriter ?: return
        val apply = writer.setCalendarColor ?: return
        val account = vm.accountId.ifEmpty { host.login.accountId }
        if (account.isEmpty()) return
        prefs = CalendarSyncStateStore.updatePreferences(account) { it.copy(calendarColor = color) }
        loadedAccountId = account
        val namespace = CalendarSyncIds.knownNamespace(account) ?: return
        scope.launch {
            try {
                if (writer.authorize(readOnly = false)) apply(namespace, color ?: DEFAULT_SYNC_CALENDAR_COLOR)
                else showBriefMessage(ScheduleStrings.current.calErrSetColorPerm)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                showFailure(FriendlyError.of(error, ScheduleStrings.current.calActionSetColor))
            }
        }
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        if (!supportsTermSync && enabled) return
        val account = vm.accountId.ifEmpty { host.login.accountId }
        if (account.isEmpty()) return
        if (!enabled) {
            prefs = CalendarSyncStateStore.updatePreferences(account) { it.copy(autoSyncEnabled = false) }
            loadedAccountId = account
            showBriefMessage(ScheduleStrings.current.calAutoSyncDisabledMsg)
            return
        }
        // 首次开启自动同步前先预览并请求读写权限；用户确认后才真正打开开关。
        prepareTermTimetable(enableAutoSyncOnConfirm = true)
    }

    fun prepareTermTimetable(enableAutoSyncOnConfirm: Boolean = false) {
        if (!supportsTermSync) return
        val writer = host.systemCalendarWriter ?: return
        val captured = vm.captureScheduleSession()
        val start = vm.startOfTerm ?: run {
            showBriefMessage(ScheduleStrings.current.calErrMissingStartDate)
            return
        }
        val account = vm.accountId
        val term = vm.selectedTermCode
        if (account.isEmpty() || account != host.login.accountId || !CalendarSyncKey.isValidTermCode(term)) return
        // 只取已按节假日过滤的本人教务课表，不含好友、考试与系统日历叠加。
        val courses = vm.courses
        val totalWeeks = vm.totalWeeks.coerceAtLeast(TermWeeks.DEFAULT_TOTAL_WEEKS)
        val summary = CalendarSyncIds.summarizeTermTimetable(courses, term, totalWeeks)
        if (summary.sessionCount == 0) {
            showBriefMessage(ScheduleStrings.current.calErrNoTermCourses)
            return
        }
        val termLabel = vm.termLabel(term)
        val current = {
            captured() && host.login.accountId == account && vm.accountId == account &&
                vm.selectedTermCode == term && vm.startOfTerm == start && vm.courses === courses
        }
        if (termReview?.isCurrent?.invoke() == true || review?.isCurrent?.invoke() == true) return
        review = null
        termReview = null
        run(current) {
            val needWriteUpfront = enableAutoSyncOnConfirm
            if (!writer.authorize(readOnly = !needWriteUpfront)) {
                val msg = if (needWriteUpfront) ScheduleStrings.current.calErrPermAutoSync
                else ScheduleStrings.current.calErrPermRead
                prefs = CalendarSyncStateStore.updatePreferences(account) {
                    it.copy(lastSyncStatus = CalendarSyncRunStatus.NO_PERMISSION, lastSyncError = msg)
                }
                loadedAccountId = account
                showBriefMessage(msg)
                return@run
            }
            val activePrefs = CalendarSyncStateStore.readPreferences(account)
            val namespace = withContext(host.io) { CalendarSyncIds.ensureNamespace(account, current) }
            val destination = writer.resolveTarget(namespace, activePrefs)
            if (destination == null) {
                val msg = ScheduleStrings.current.calErrTargetMissing
                prefs = CalendarSyncStateStore.updatePreferences(account) {
                    it.copy(lastSyncStatus = CalendarSyncRunStatus.TARGET_MISSING, lastSyncError = msg)
                }
                loadedAccountId = account
                showBriefMessage(msg)
                return@run
            }
            val desired = withContext(host.io) {
                CalendarSyncIds.termTimetable(courses, account, term, start, totalWeeks, current)
            }
            val termRead = writer.readTermDetailed(
                namespace, term, CalendarSyncKey.TIMETABLE, destination, activePrefs.reminderMinutes != null,
            )
            val reminders = withContext(host.io) {
                CalendarSyncStateStore.reminderPolicy(account, term, destination.calendarId, activePrefs)
            }
            val managed = withContext(host.io) {
                destination.calendarId?.let {
                    CalendarSyncStateStore.readManagedSnapshots(account, term, it)
                }.orEmpty()
            }
            val plan = withContext(host.io) {
                buildTermSyncPlan(
                    destination, desired, termRead.snapshots, managed, termRead.protectedKeys, reminders,
                    recurrenceAccountId = account.takeIf { writer.supportsRecurrence },
                )
            }
            if (!current()) return@run
            // 没有变更时可能只弹出改名框、不会走到确认，所以快照在这里就补上
            withContext(host.io) {
                CalendarSyncStateStore.prepareSnapshots(account, destination.calendarId, desired, plan)
            }
            if (!current()) return@run
            if (!plan.hasMutations && !enableAutoSyncOnConfirm && !(destination.isAppOwned && canRename)) {
                val now = nowMs()
                val fp = termSyncFingerprint(term, destination.calendarId, desired)
                prefs = CalendarSyncStateStore.updatePreferences(account) {
                    it.copy(
                        lastSyncTerm = term,
                        lastSyncAtMs = now,
                        lastSyncTargetName = destination.displayName,
                        lastSyncTargetId = destination.calendarId,
                        lastSyncStatus = CalendarSyncRunStatus.SUCCESS,
                        lastSyncSummary = upToDateSummary(plan, summary.sessionCount),
                        lastSyncError = null,
                        lastSyncedFingerprint = fp,
                    )
                }
                loadedAccountId = account
                showBriefMessage(upToDateSummary(plan, summary.sessionCount))
            } else {
                termReview = TermReview(
                    accountId = account,
                    accountNamespace = namespace,
                    term = term,
                    termLabel = termLabel,
                    summary = summary,
                    plan = plan,
                    desired = desired,
                    managedSnapshots = managed,
                    enableAutoSyncOnConfirm = enableAutoSyncOnConfirm,
                    totalWeeks = totalWeeks,
                    isCurrent = current,
                )
            }
        }
    }

    fun confirmTermSync(expected: TermReview, alias: String = "") {
        if (termReview !== expected || !expected.isCurrent()) {
            dismiss()
            return
        }
        val writer = host.systemCalendarWriter ?: return
        run(expected.isCurrent) {
            try {
                if (!writer.authorize(readOnly = false)) {
                    val msg = ScheduleStrings.current.calErrPermWrite
                    prefs = CalendarSyncStateStore.updatePreferences(expected.accountId) {
                        it.copy(lastSyncStatus = CalendarSyncRunStatus.NO_PERMISSION, lastSyncError = msg)
                    }
                    loadedAccountId = expected.accountId
                    showBriefMessage(msg)
                    return@run
                }
                val activePrefs = CalendarSyncStateStore.readPreferences(expected.accountId)
                val resolvedDest = writer.resolveTarget(expected.accountNamespace, activePrefs)
                if (resolvedDest == null) {
                    val msg = ScheduleStrings.current.calErrTargetMissingShort
                    prefs = CalendarSyncStateStore.updatePreferences(expected.accountId) {
                        it.copy(lastSyncStatus = CalendarSyncRunStatus.TARGET_MISSING, lastSyncError = msg)
                    }
                    loadedAccountId = expected.accountId
                    showBriefMessage(msg)
                    return@run
                }
                val targetDest = if (resolvedDest.isAppOwned && resolvedDest.calendarId == null && alias.isNotBlank()) {
                    val sampleKey = expected.desired.keys.first()
                    resolvedDest.copy(displayName = calendarSyncDisplayName(sampleKey, alias))
                } else resolvedDest

                // 写入前再复核一次系统日历，防止预览后用户手动修改了某条日程被覆盖。
                val latestRead = writer.readTermDetailed(
                    expected.accountNamespace, expected.term, CalendarSyncKey.TIMETABLE, targetDest,
                    activePrefs.reminderMinutes != null,
                )
                val reminders = withContext(host.io) {
                    CalendarSyncStateStore.reminderPolicy(
                        expected.accountId, expected.term, targetDest.calendarId, activePrefs,
                    )
                }
                val latestManaged = withContext(host.io) {
                    targetDest.calendarId?.let {
                        CalendarSyncStateStore.readManagedSnapshots(expected.accountId, expected.term, it)
                    }.orEmpty()
                }
                val latestPlan = withContext(host.io) {
                    buildTermSyncPlan(
                        targetDest, expected.desired, latestRead.snapshots, latestManaged, latestRead.protectedKeys, reminders,
                        recurrenceAccountId = expected.accountId.takeIf { writer.supportsRecurrence },
                    )
                }
                // 预览里没列出过的删除不直接执行，让用户重新看一遍
                if (latestPlan.removals.any { now -> expected.plan.removals.none { it.key == now.key && it.previous == now.previous } }) {
                    showBriefMessage(ScheduleStrings.current.calErrChangedRepreview)
                    return@run
                }
                withContext(host.io) {
                    CalendarSyncStateStore.prepareSnapshots(
                        expected.accountId, targetDest.calendarId, expected.desired, latestPlan,
                    )
                }
                if (latestPlan.hasMutations) {
                    writer.applyTermPlan(latestPlan, expected.isCurrent, CalendarSyncStateStore.recorder(expected.accountId, targetDest))
                    writer.colorNewCalendar(expected.accountId, targetDest)
                }
                if (!expected.isCurrent()) return@run

                val finalDest = writer.resolveTarget(expected.accountNamespace, activePrefs) ?: targetDest
                val finalCalendarId = finalDest.calendarId
                val now = nowMs()
                val summaryText = if (latestPlan.hasMutations) {
                    formatPlanSummary(latestPlan)
                } else {
                    upToDateSummary(latestPlan, expected.summary.sessionCount)
                }
                val fp = termSyncFingerprint(expected.term, finalCalendarId, expected.desired)
                prefs = CalendarSyncStateStore.updatePreferences(expected.accountId) {
                    it.copy(
                        autoSyncEnabled = it.autoSyncEnabled || expected.enableAutoSyncOnConfirm,
                        lastSyncTerm = expected.term,
                        lastSyncAtMs = now,
                        lastSyncTargetName = finalDest.displayName,
                        lastSyncTargetId = finalCalendarId,
                        lastSyncStatus = CalendarSyncRunStatus.SUCCESS,
                        lastSyncSummary = summaryText,
                        lastSyncError = null,
                        lastSyncedFingerprint = fp,
                    )
                }
                loadedAccountId = expected.accountId
                if (latestPlan.hasMutations) host.onSystemCalendarChanged()
                val strings = ScheduleStrings.current
                val toast = if (expected.enableAutoSyncOnConfirm) {
                    if (latestPlan.hasMutations || latestPlan.preservedReminderCount > 0) strings.calAutoSyncEnabledSummary(summaryText) else strings.calAutoSyncEnabledUpToDate
                } else {
                    if (latestPlan.hasMutations) strings.calTermSyncedSummary(summaryText) else summaryText
                }
                showBriefMessage(toast)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (expected.isCurrent()) {
                    val message = FriendlyError.of(error, ScheduleStrings.current.calActionSyncTerm)
                    prefs = CalendarSyncStateStore.updatePreferences(expected.accountId) {
                        it.copy(lastSyncStatus = CalendarSyncRunStatus.FAILED, lastSyncError = message)
                    }
                    loadedAccountId = expected.accountId
                    showBriefMessage(message)
                }
            } finally {
                termReview = null
            }
        }
    }

    fun renameTermCalendar(expected: TermReview, alias: String) {
        val writer = host.systemCalendarWriter ?: return
        val rename = writer.renameCalendar ?: return
        val destination = expected.plan.destination
        if (termReview !== expected || !destination.isAppOwned || destination.calendarId == null || alias.isBlank()) return
        val sampleKey = expected.desired.keys.firstOrNull() ?: return
        run(expected.isCurrent) {
            try {
                check(writer.authorize(readOnly = false)) { ScheduleStrings.current.calErrPermWriteSimple }
                rename(sampleKey, destination, alias, expected.isCurrent)
                if (expected.isCurrent()) {
                    val renamed = calendarSyncDisplayName(sampleKey, alias)
                    prefs = CalendarSyncStateStore.updatePreferences(expected.accountId) {
                        if (it.lastSyncTargetId == destination.calendarId) it.copy(lastSyncTargetName = renamed) else it
                    }
                    loadedAccountId = expected.accountId
                    showBriefMessage(ScheduleStrings.current.calRenamedMsg)
                }
            } finally {
                termReview = null
            }
        }
    }

    /** 由课表数据/节假日/学期变更触发（绝不监听系统日历 ContentObserver，避免自触发回环）。 */
    suspend fun runAutoSyncIfNeeded() {
        if (!supportsTermSync) return
        val writer = host.systemCalendarWriter ?: return
        if (busy || vm.isLoading || vm.isSwitching) return
        val start = vm.startOfTerm ?: return
        val account = vm.accountId
        val term = vm.selectedTermCode
        if (account.isEmpty() || account != host.login.accountId || !CalendarSyncKey.isValidTermCode(term)) return
        // 只自动写教务确认过的当前学期：翻看别的学期、或还不知道当前学期时都不碰日历
        if (term != vm.confirmedTermCode) return
        val activePrefs = CalendarSyncStateStore.readPreferences(account)
        loadedAccountId = account
        prefs = activePrefs
        if (!activePrefs.autoSyncEnabled) return
        val courses = vm.courses
        if (courses.none { !it.isUserCreated && !it.isExam && !it.isSystemCalendar }) return

        val captured = vm.captureScheduleSession()
        val totalWeeks = vm.totalWeeks.coerceAtLeast(TermWeeks.DEFAULT_TOTAL_WEEKS)
        val current = {
            captured() && host.login.accountId == account && vm.accountId == account &&
                vm.selectedTermCode == term && vm.confirmedTermCode == term &&
                vm.startOfTerm == start && vm.courses === courses &&
                CalendarSyncStateStore.readPreferences(account).let {
                    it.autoSyncEnabled && it.targetCalendarId == activePrefs.targetCalendarId &&
                        it.reminderMinutes == activePrefs.reminderMinutes
                }
        }
        if (!writer.hasAuthorization(readOnly = false)) {
            prefs = CalendarSyncStateStore.updatePreferences(account) {
                it.copy(
                    lastSyncStatus = CalendarSyncRunStatus.NO_PERMISSION,
                    lastSyncError = ScheduleStrings.current.calErrPermAutoSyncLost,
                )
            }
            return
        }
        autoSyncMutex.withLock {
            if (!current()) return
            autoSyncRunning = true
            try {
                val namespace = withContext(host.io) { CalendarSyncIds.ensureNamespace(account, current) }
                val destination = writer.resolveTarget(namespace, activePrefs)
                    ?: run {
                        prefs = CalendarSyncStateStore.updatePreferences(account) {
                            it.copy(
                                lastSyncStatus = CalendarSyncRunStatus.TARGET_MISSING,
                                lastSyncError = ScheduleStrings.current.calErrTargetMissingShort,
                            )
                        }
                        return
                    }
                val summary = CalendarSyncIds.summarizeTermTimetable(courses, term, totalWeeks)
                val desired = withContext(host.io) {
                    CalendarSyncIds.termTimetable(courses, account, term, start, totalWeeks, current)
                }
                val termRead = writer.readTermDetailed(
                    namespace, term, CalendarSyncKey.TIMETABLE, destination, activePrefs.reminderMinutes != null,
                )
                val reminders = withContext(host.io) {
                    CalendarSyncStateStore.reminderPolicy(account, term, destination.calendarId, activePrefs)
                }
                val managed = withContext(host.io) {
                    destination.calendarId?.let {
                        CalendarSyncStateStore.readManagedSnapshots(account, term, it)
                    }.orEmpty()
                }
                val plan = withContext(host.io) {
                    buildTermSyncPlan(
                        destination, desired, termRead.snapshots, managed, termRead.protectedKeys, reminders,
                        recurrenceAccountId = account.takeIf { writer.supportsRecurrence },
                    )
                }
                if (!current()) return
                withContext(host.io) {
                    CalendarSyncStateStore.prepareSnapshots(account, destination.calendarId, desired, plan)
                }
                if (plan.hasMutations) {
                    writer.applyTermPlan(plan, current, CalendarSyncStateStore.recorder(account, destination))
                    writer.colorNewCalendar(account, destination)
                    if (!current()) return
                }
                val finalDest = writer.resolveTarget(namespace, activePrefs) ?: destination
                val finalCalendarId = finalDest.calendarId
                val fp = termSyncFingerprint(term, finalCalendarId, desired)
                val summaryText = if (plan.hasMutations) formatPlanSummary(plan)
                else upToDateSummary(plan, summary.sessionCount)
                val now = nowMs()
                if (plan.hasMutations ||
                    activePrefs.lastSyncedFingerprint != fp ||
                    activePrefs.lastSyncTerm != term ||
                    activePrefs.lastSyncStatus != CalendarSyncRunStatus.SUCCESS
                ) {
                    prefs = CalendarSyncStateStore.updatePreferences(account) {
                        it.copy(
                            lastSyncTerm = term,
                            lastSyncAtMs = now,
                            lastSyncTargetName = finalDest.displayName,
                            lastSyncTargetId = finalCalendarId,
                            lastSyncStatus = CalendarSyncRunStatus.SUCCESS,
                            lastSyncSummary = summaryText,
                            lastSyncError = null,
                            lastSyncedFingerprint = fp,
                        )
                    }
                }
                if (plan.hasMutations) host.onSystemCalendarChanged()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (current()) {
                    prefs = CalendarSyncStateStore.updatePreferences(account) {
                        it.copy(
                            lastSyncStatus = CalendarSyncRunStatus.FAILED,
                            lastSyncError = FriendlyError.of(error, ScheduleStrings.current.calActionAutoSync),
                        )
                    }
                }
            } finally {
                autoSyncRunning = false
            }
        }
    }

    fun prepareTimetable() {
        if (hasTimetable()) prepare(null)
    }

    fun prepare(occurrence: CalendarSyncOccurrence?) {
        val writer = host.systemCalendarWriter ?: return
        val captured = vm.captureScheduleSession()
        val start = vm.startOfTerm ?: return
        val account = vm.accountId
        val term = vm.selectedTermCode
        val week = vm.currentWeek
        // 只取已按节假日过滤的本人教务课表，不使用含好友、考试和系统日历的展示层合并结果。
        val courses = vm.courses
        val course = occurrence?.course
        val current = {
            captured() && host.login.accountId == account && vm.accountId == account &&
                vm.selectedTermCode == term && vm.startOfTerm == start && vm.currentWeek == week &&
                (course != null || vm.courses === courses)
        }
        if (course != null && calendarSyncOccurrence(course, account, term, start, week) != occurrence) return
        if (review?.isCurrent?.invoke() == true || termReview?.isCurrent?.invoke() == true) return
        review = null
        termReview = null
        run(current) {
            if (!writer.authorize(readOnly = true)) {
                showBriefMessage(ScheduleStrings.current.calErrPermRead)
                return@run
            }
            requireSaved(course, current)
            val entries = withContext(host.io) {
                if (occurrence == null) CalendarSyncIds.timetable(courses, account, term, start, week, current)
                else mapOf(CalendarSyncIds.keyFor(occurrence, current) to occurrence.fields)
            }
            if (entries.isEmpty()) return@run
            val previews = entries.mapValues { writer.preview(it.key) }
            val target = previews.values.first().destination
            check(previews.values.all { it.destination == target }) { ScheduleStrings.current.calErrChangedRepreview }
            withContext(host.io) { writer.requireIndependentLessons(account, target, entries.keys) }
            val changes = mutableListOf<CalendarSyncChange>()
            val unchanged = mutableListOf<CalendarSyncFields>()
            entries.forEach { (key, fields) ->
                val change = reviewedChange(key, fields, previews.getValue(key))
                if (change == null) unchanged += fields else changes += change
            }
            if (!current()) return@run
            if (changes.isEmpty() && !canRename) showBriefMessage(ScheduleStrings.current.calAlreadyUpToDate)
            else review = Review(entries.keys.first(), target, changes, unchanged, course, week, current)
        }
    }

    fun dismiss() {
        if (!busy) {
            review = null
            termReview = null
        }
    }

    fun rename(expected: Review, alias: String) {
        val writer = host.systemCalendarWriter ?: return
        val rename = writer.renameCalendar ?: return
        val destination = expected.destination ?: return
        if (review !== expected || destination.calendarId == null || alias.isBlank()) return
        run(expected.isCurrent) {
            try {
                check(writer.authorize(readOnly = false)) { ScheduleStrings.current.calErrPermWriteSimple }
                requireSaved(expected.course, expected.isCurrent)
                rename(expected.key, destination, alias, expected.isCurrent)
                if (expected.isCurrent()) showBriefMessage(ScheduleStrings.current.calRenamedMsg)
            } finally {
                review = null
            }
        }
    }

    fun confirm(expected: Review, alias: String = "") {
        if (expected.changes.isEmpty()) return
        if (review !== expected || !expected.isCurrent()) {
            dismiss()
            return
        }
        val writer = host.systemCalendarWriter ?: return
        run(expected.isCurrent) {
            try {
                if (!writer.authorize(readOnly = false)) {
                    showBriefMessage(ScheduleStrings.current.calErrPermWrite)
                    return@run
                }
                requireSaved(expected.course, expected.isCurrent)
                val account = host.login.accountId
                val checkMembership: suspend () -> Unit = {
                    withContext(host.io) {
                        writer.requireIndependentLessons(account, expected.destination, expected.changes.map { it.key })
                    }
                }
                val confirmed = expected.changes.map { change ->
                    if (reviewedChange(change.key, change.fields, writer.preview(change.key)) != change) {
                        showBriefMessage(ScheduleStrings.current.calErrChangedRepreview)
                        return@run
                    }
                    val destination = change.destination
                    val target = if (destination != null && destination.calendarId == null && alias.isNotBlank()) {
                        destination.copy(displayName = calendarSyncDisplayName(change.key, alias))
                    } else destination
                    change.copy(destination = target, verifyIndependent = checkMembership)
                }
                writer.write(confirmed, expected.isCurrent, CalendarSyncStateStore.recorder(account, confirmed.first().destination))
                confirmed.first().destination?.let { writer.colorNewCalendar(account, it) }
                if (!expected.isCurrent()) return@run
                host.onSystemCalendarChanged()
                showBriefMessage(ScheduleStrings.current.calSyncedCount(confirmed.size))
            } finally {
                review = null
            }
        }
    }

    private fun reviewedChange(key: CalendarSyncKey, fields: CalendarSyncFields, preview: CalendarSyncReview) =
        calendarSyncChange(key, fields, preview.matches)?.copy(destination = preview.destination)

    private suspend fun requireSaved(course: CustomCourse?, current: () -> Boolean) {
        if (!current()) throw CancellationException("账号或学期已切换") // l10n-ignore
        if (course == null) return
        val matches = withContext(host.io) { host.customCourses.getByTerm(course.accountId, course.termCode) }
        if (!current()) throw CancellationException("账号或学期已切换") // l10n-ignore
        check(matches.singleOrNull { it.id == course.id } == course) { ScheduleStrings.current.calErrCustomChanged }
    }

    private fun run(isCurrent: () -> Boolean, action: suspend () -> Unit) {
        if (busy || !isCurrent()) return
        busy = true
        scope.launch {
            try {
                action()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (isCurrent()) showFailure(FriendlyError.of(error, ScheduleStrings.current.calActionSyncGeneric))
            } finally {
                busy = false
            }
        }
    }

    companion object {
        internal fun formatPlanSummary(plan: CalendarSyncBatchPlan, strings: ScheduleStringsTable = ScheduleStrings.current): String = buildList {
            if (plan.insertCount > 0) add(strings.calPlanAdded(plan.insertCount.toString()))
            if (plan.updateCount > 0) add(strings.calPlanUpdated(plan.updateCount.toString()))
            if (plan.removeCount > 0) add(strings.calPlanRemoved(plan.removeCount.toString()))
            if (plan.protectedCount > 0) add(strings.calPlanProtected(plan.protectedCount.toString()))
            if (plan.preservedReminderCount > 0) add(plan.reminderNotice(strings))
        }.joinToString(strings.diffCommaSep).ifEmpty { strings.calPlanUpToDate }

        private fun upToDateSummary(plan: CalendarSyncBatchPlan, sessionCount: Int, strings: ScheduleStringsTable = ScheduleStrings.current): String =
            if (plan.preservedReminderCount > 0) formatPlanSummary(plan, strings)
            else if (plan.protectedCount > 0) strings.calPlanUpToDateProtected(plan.protectedCount.toString())
            else strings.calPlanUpToDateCount(sessionCount.toString())
    }
}

private fun CalendarSyncBatchPlan.reminderNotice(strings: ScheduleStringsTable = ScheduleStrings.current) =
    strings.calPlanReminderNotice(preservedReminderCount)

@Composable
internal fun ScheduleTermCalendarSyncDialog(sync: ScheduleCalendarSync) {
    val review = sync.termReview?.takeIf { it.isCurrent() } ?: return
    val strings = ScheduleStrings.current
    val plan = review.plan
    val target = plan.destination
    val sampleKey = review.desired.keys.firstOrNull()
    var alias by remember(review) { mutableStateOf("") }
    val proposed = sampleKey?.let { calendarSyncDisplayName(it, alias) } ?: target.displayName
    val renaming = target.isAppOwned && target.calendarId != null && sync.canRename && alias.isNotBlank()
    BackHandler { sync.dismiss() }
    RoundSheet(
        halfFirst = false,
        show = true,
        title = if (review.enableAutoSyncOnConfirm) strings.calDialogTitleEnableAuto else strings.calDialogTitleSyncTerm,
        onDismissRequest = { sync.dismiss() },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val scroll = rememberScrollState()
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (target.isAppOwned && (target.calendarId == null || sync.canRename) && sampleKey != null) {
                    TextField(
                        value = alias,
                        onValueChange = { alias = it.take(32) },
                        singleLine = true,
                        label = strings.calDialogAliasLabel,
                        enabled = !sync.busy,
                    )
                }
                val destinationName = if (target.isAppOwned && target.calendarId == null && alias.isNotBlank()) {
                    proposed
                } else {
                    target.displayName
                }
                if (renaming) {
                    Text(strings.calDialogRenamePreview(target.displayName, proposed))
                } else {
                    val s = review.summary
                    val accountSuffix = target.accountName.takeIf { !target.isAppOwned && it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
                        FieldRow(strings.calFieldTermRange, strings.calTermRangeValue(review.termLabel, s.startWeek.toString(), s.endWeek.toString()))
                        FieldRow(strings.calFieldCourseCount, strings.calCourseCountValue(s.courseCount.toString(), s.sessionCount.toString()))
                        FieldRow(strings.calFieldTarget, "$destinationName$accountSuffix")
                        StatTiles(
                            listOf(
                                StatItem(strings.calStatAdd, "${plan.insertCount}"),
                                StatItem(strings.calStatUpdate, "${plan.updateCount}"),
                                StatItem(strings.calStatRemove, "${plan.removeCount}"),
                                StatItem(strings.calStatUnchanged, "${plan.unchangedCount}"),
                            ),
                            Modifier.padding(top = 8.dp), plain = true,
                        )
                    }
                    Text(
                        (if (plan.changes.isNotEmpty()) termPlanWriteSummary(plan, strings) + " " else "") +
                            (if (plan.protectedCount > 0) strings.calDialogProtectedNote(plan.protectedCount.toString()) else "") +
                            (if (plan.preservedReminderCount > 0) plan.reminderNotice(strings) + " " else "") +
                            strings.calDialogScopeNote,
                        Modifier.padding(top = 8.dp), color = DzhzTheme.colors.muted, fontSize = TextSizes.Note,
                    )
                    TermPlanDetails(plan, scroll)
                }
            }
            if (renaming) {
                PillButton(
                    text = strings.calBtnConfirmRename,
                    enabled = !sync.busy,
                    onClick = { sync.renameTermCalendar(review, alias) },
                    modifier = Modifier.fillMaxWidth(),
                    primary = true,
                )
            } else if (plan.hasMutations || review.enableAutoSyncOnConfirm) {
                PillButton(
                    text = when {
                        review.enableAutoSyncOnConfirm -> strings.calBtnConfirmEnableSync
                        else -> strings.calBtnConfirmSync
                    },
                    phase = if (sync.busy) ButtonPhase.Busy else ButtonPhase.Idle, busyText = strings.calBtnSyncing,
                    onClick = { sync.confirmTermSync(review, alias) },
                    modifier = Modifier.fillMaxWidth(),
                    primary = true,
                )
            }
            PillButton(
                text = strings.customActionCancel,
                enabled = !sync.busy,
                onClick = { sync.dismiss() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun ScheduleCalendarSyncDialog(sync: ScheduleCalendarSync) {
    val review = sync.review?.takeIf { it.isCurrent() } ?: return
    val strings = ScheduleStrings.current
    val changes = review.changes
    val updating = changes.count { it.previous != null }
    val target = review.destination
    var alias by remember(review) { mutableStateOf("") }
    val proposed = calendarSyncDisplayName(review.key, alias)
    val renaming = target?.calendarId != null && sync.canRename && alias.isNotBlank()
    BackHandler { sync.dismiss() }
    RoundSheet(
        halfFirst = false,
        show = true,
        title = if (review.course == null) strings.calDialogTitleSyncWeek(review.week.toString()) else strings.calDialogTitleSyncCustom,
        onDismissRequest = { sync.dismiss() },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                if (target != null && (target.calendarId == null || sync.canRename)) {
                    TextField(value = alias, onValueChange = { alias = it.take(32) }, singleLine = true,
                        label = strings.calDialogAliasLabel, enabled = !sync.busy)
                }
                val destination = if (target?.calendarId == null && alias.isNotBlank()) proposed
                    else target?.displayName ?: strings.calTargetAppOwnedShort
                if (renaming) {
                    Text(strings.calDialogRenamePreview(destination, proposed))
                } else {
                    SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
                        FieldRow(strings.calFieldTarget, destination)
                        StatTiles(listOf(StatItem(strings.calStatAdd, "${changes.size - updating}"), StatItem(strings.calStatUpdate, "$updating"), StatItem(strings.calStatUnchanged, "${review.unchanged.size}")), Modifier.padding(top = 8.dp), plain = true)
                    }
                    if (review.course == null) Text(strings.calDialogWeekRescheduleNote, Modifier.padding(top = 8.dp), color = DzhzTheme.colors.muted, fontSize = TextSizes.Note)
                    changes.forEach { change ->
                        change.previous?.let { Text("${strings.calDiffPrevious}\n${calendarSyncSummary(it.fields, strings)}") }
                        val action = if (change.previous == null) strings.calPlanActionAdd else strings.calDiffUpdateTo
                        Text("$action\n${calendarSyncSummary(change.fields, strings)}", modifier = Modifier.padding(top = 8.dp))
                    }
                    review.unchanged.forEach { Text(strings.calDiffUnchangedRow(it.title, calendarSyncDateTime(it.startMs))) }
                }
            }
            if (renaming) PillButton(
                text = strings.calBtnConfirmRename, enabled = !sync.busy, onClick = { sync.rename(review, alias) },
                modifier = Modifier.fillMaxWidth(),
                primary = true,
            ) else if (changes.isNotEmpty()) PillButton(
                text = strings.calBtnConfirmSync,
                phase = if (sync.busy) ButtonPhase.Busy else ButtonPhase.Idle, busyText = strings.calBtnSyncing,
                onClick = { sync.confirm(review, alias) },
                modifier = Modifier.fillMaxWidth(),
                primary = true,
            )
            PillButton(
                text = strings.customActionCancel, enabled = !sync.busy, onClick = { sync.dismiss() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 只计本次新增和更新，不把清理、未变和受保护的日程算进写入量。 */
internal fun termPlanWriteSummary(plan: CalendarSyncBatchPlan, strings: ScheduleStringsTable = ScheduleStrings.current): String {
    val sessions = plan.changes.sumOf { it.fields.recurrence?.count ?: 1 }
    return strings.calPlanWriteSummary(plan.changes.size.toString(), sessions.toString())
}

/** 同名散课仍汇总为一行，每个重复系列单列以保留自己的起点、频率和课次。 */
internal data class TermPlanRow(val action: String, val count: Int, val first: CalendarSyncFields, val isRemoval: Boolean = false) {
    val label: String get() = label(ScheduleStrings.current)

    fun label(strings: ScheduleStringsTable): String {
        val rule = first.recurrence
        return when {
            rule != null -> strings.calRowRecurrence(
                action,
                first.title,
                if (rule.intervalWeeks == 1) strings.calFreqWeekly else strings.calFreqBiweekly,
                rule.count.toString(),
            )
            count > 1 -> strings.calRowCount(action, first.title, count.toString())
            else -> strings.calRowSingle(action, first.title)
        }
    }
}

/** 顺序为新增、更新、清理，各自按最早上课时间排。 */
internal fun termPlanRows(plan: CalendarSyncBatchPlan, strings: ScheduleStringsTable = ScheduleStrings.current): List<TermPlanRow> {
    fun rows(action: String, fields: List<CalendarSyncFields>, isRemoval: Boolean = false): List<TermPlanRow> {
        val (single, series) = fields.partition { it.recurrence == null }
        val grouped = single.groupBy { it.title }.values.map { same ->
            TermPlanRow(action, same.size, same.minBy { it.startMs }, isRemoval)
        }
        return (grouped + series.map { TermPlanRow(action, 1, it, isRemoval) }).sortedBy { it.first.startMs }
    }
    val (added, updated) = plan.changes.partition { it.previous == null }
    return rows(strings.calPlanActionAdd, added.map { it.fields }) +
        rows(strings.calPlanActionUpdate, updated.map { it.fields }) +
        rows(strings.calPlanActionRemove, plan.removals.map { it.previous.fields }, isRemoval = true)
}

/** 逐门课的明细，默认收起；点一下展开，并把这一行滚到顶部。必须直接放在 [scroll] 滚动的那个 Column 里。 */
@Composable
internal fun TermPlanDetails(plan: CalendarSyncBatchPlan, scroll: ScrollState) {
    val strings = ScheduleStrings.current
    val rows = remember(plan, strings) { termPlanRows(plan, strings) }
    if (rows.isEmpty()) return
    var expanded by remember(plan) { mutableStateOf(false) }
    var top by remember { mutableIntStateOf(0) }
    LaunchedEffect(expanded) {
        if (!expanded) return@LaunchedEffect
        // 明细是慢慢撑开的，可滚动的范围跟着变大：够把这一行滚到顶了再滚。明细太短永远不够，等到撑完为止
        for (frame in 0 until 60) {
            withFrameNanos { }
            if (scroll.maxValue >= top) break
        }
        scroll.animateScrollTo(top)
    }
    TextLink(
        if (expanded) strings.calDetailsHide else strings.calDetailsShow(rows.distinctBy { it.first.title }.size), { expanded = !expanded },
        Modifier.onPlaced { top = it.positionInParent().y.roundToInt() }, style = DzhzTheme.type.note, expanded = expanded,
    )
    ExpandBody(expanded) {
        rows.forEach { row ->
            Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                Text(
                    row.label(strings),
                    fontSize = TextSizes.Small,
                    color = if (row.isRemoval) SemanticColors.current.warning.foreground
                        else DzhzTheme.colors.ink,
                )
                Text(
                    (if (row.count > 1 || row.first.recurrence != null) strings.calTimeFrom(calendarSyncDateTime(row.first.startMs)) else calendarSyncDateTime(row.first.startMs)) +
                        row.first.location.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty(),
                    fontSize = TextSizes.Note,
                    color = DzhzTheme.colors.muted,
                )
            }
        }
    }
}

private fun calendarSyncSummary(fields: CalendarSyncFields, strings: ScheduleStringsTable = ScheduleStrings.current): String = listOf(
    fields.title,
    strings.calTimeRange(calendarSyncDateTime(fields.startMs), calendarSyncDateTime(fields.endMs)),
    fields.location,
    fields.description,
).filter(String::isNotBlank).joinToString("\n")

internal fun calendarSyncDateTime(ms: Long): String = campusDateTimeOf(ms).let {
    "${it.date} ${formatTwoDigits(it.hour)}:${formatTwoDigits(it.minute)}"
}

private const val CALENDAR_LAUNCH_WINDOW_MS = 10_000L

/** 普通日程详情不涉及同步预览。即使是过去的日程，也可以去系统日历手动查找。 */
internal suspend fun SystemCalendarOpener.openFromDetails(
    event: SystemCalendarEvent,
    requestedAt: Long,
    current: () -> Boolean,
    now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
): String? {
    currentCoroutineContext().ensureActive()
    if (!current()) return null
    val opened = try {
        when (this) {
            is SystemCalendarOpener.Exact -> open(event)
            is SystemCalendarOpener.Home -> {
                val deadline = requestedAt + CALENDAR_LAUNCH_WINDOW_MS
                if (now() !in requestedAt until deadline) return null
                visit(requestedAt, deadline)
            }
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        false
    }
    currentCoroutineContext().ensureActive()
    if (opened || !current()) return null
    return when (this) {
        is SystemCalendarOpener.Exact -> ScheduleStrings.current.calendarOpenFailed
        is SystemCalendarOpener.Home -> ScheduleStrings.current.scheduleCalendarSyncCouldNotConfirmSystemCalendar
    }
}
