package com.xjtu.toolbox.schedule

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.theme.AppCorner
import com.xjtu.toolbox.ui.theme.AppFontSize
import com.xjtu.toolbox.ui.theme.SemanticColors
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
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import com.xjtu.toolbox.ui.components.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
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

    fun targetDisplayLabel(): String {
        val p = currentPrefs(vm.accountId.ifEmpty { host.login.accountId })
        return if (p.targetCalendarId == null) {
            "岱宗盒子课表（默认 · 应用专属）"
        } else {
            val name = p.targetCalendarName?.takeIf(String::isNotBlank) ?: "已选系统日历"
            val account = p.targetCalendarAccount?.takeIf(String::isNotBlank)
            if (account != null) "$name（$account）" else name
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
                if (current()) showBriefMessage(FriendlyError.of(error, "读取系统日历列表"))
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
            showBriefMessage("重新同步整学期课表后生效")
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
                else showBriefMessage("需要日历读写权限才能改颜色")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                showBriefMessage(FriendlyError.of(error, "修改日历颜色"))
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
            showBriefMessage("已关闭自动同步课表")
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
            showBriefMessage("还没拿到开学日期，请刷新课表后再同步")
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
            showBriefMessage("当前学期暂无可同步的教务课程")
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
                val msg = if (needWriteUpfront) "需要日历读写权限才能开启自动同步，可改用 ICS 文件"
                else "日历读取权限未授予，可改用 ICS 文件"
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
                val msg = "所选目标日历不存在或不可写，请重新选择目标日历"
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
                    val msg = "日历写入权限未授予，可改用 ICS 文件"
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
                    val msg = "所选目标日历不存在或不可写，请重新选择"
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
                    showBriefMessage("系统日历已变化，请重新预览")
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
                val toast = if (expected.enableAutoSyncOnConfirm) {
                    if (latestPlan.hasMutations || latestPlan.preservedReminderCount > 0) "已开启自动同步 · $summaryText" else "已开启自动同步，当前课表已是最新"
                } else {
                    if (latestPlan.hasMutations) "已同步整学期课表 · $summaryText" else summaryText
                }
                showBriefMessage(toast)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (expected.isCurrent()) {
                    val message = FriendlyError.of(error, "同步整学期课表")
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
                check(writer.authorize(readOnly = false)) { "日历写入权限未授予" }
                rename(sampleKey, destination, alias, expected.isCurrent)
                if (expected.isCurrent()) {
                    val renamed = calendarSyncDisplayName(sampleKey, alias)
                    prefs = CalendarSyncStateStore.updatePreferences(expected.accountId) {
                        if (it.lastSyncTargetId == destination.calendarId) it.copy(lastSyncTargetName = renamed) else it
                    }
                    loadedAccountId = expected.accountId
                    showBriefMessage("已修改日历名称，日程未变")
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
                    lastSyncError = "日历读写权限未授予，请打开「系统日历」重新授权",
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
                                lastSyncError = "所选目标日历不存在或不可写，请重新选择",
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
                            lastSyncError = FriendlyError.of(error, "自动同步课表"),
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
                showBriefMessage("日历读取权限未授予，可改用 ICS 文件")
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
            check(previews.values.all { it.destination == target }) { "系统日历已变化，请重新预览" }
            withContext(host.io) { writer.requireIndependentLessons(account, target, entries.keys) }
            val changes = mutableListOf<CalendarSyncChange>()
            val unchanged = mutableListOf<CalendarSyncFields>()
            entries.forEach { (key, fields) ->
                val change = reviewedChange(key, fields, previews.getValue(key))
                if (change == null) unchanged += fields else changes += change
            }
            if (!current()) return@run
            if (changes.isEmpty() && !canRename) showBriefMessage("已与系统日历一致")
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
                check(writer.authorize(readOnly = false)) { "日历写入权限未授予" }
                requireSaved(expected.course, expected.isCurrent)
                rename(expected.key, destination, alias, expected.isCurrent)
                if (expected.isCurrent()) showBriefMessage("已修改日历名称，日程未变")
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
                    showBriefMessage("日历写入权限未授予，可改用 ICS 文件")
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
                        showBriefMessage("系统日历已变化，请重新预览")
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
                showBriefMessage("已同步 ${confirmed.size} 条日程")
            } finally {
                review = null
            }
        }
    }

    private fun reviewedChange(key: CalendarSyncKey, fields: CalendarSyncFields, preview: CalendarSyncReview) =
        calendarSyncChange(key, fields, preview.matches)?.copy(destination = preview.destination)

    private suspend fun requireSaved(course: CustomCourse?, current: () -> Boolean) {
        if (!current()) throw CancellationException("账号或学期已切换")
        if (course == null) return
        val matches = withContext(host.io) { host.customCourses.getByTerm(course.accountId, course.termCode) }
        if (!current()) throw CancellationException("账号或学期已切换")
        check(matches.singleOrNull { it.id == course.id } == course) { "自建日程已变化，请重新预览" }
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
                if (isCurrent()) showBriefMessage(FriendlyError.of(error, "同步系统日历"))
            } finally {
                busy = false
            }
        }
    }

    companion object {
        internal fun formatPlanSummary(plan: CalendarSyncBatchPlan): String = buildList {
            if (plan.insertCount > 0) add("新增 ${plan.insertCount} 条")
            if (plan.updateCount > 0) add("更新 ${plan.updateCount} 条")
            if (plan.removeCount > 0) add("清理 ${plan.removeCount} 条")
            if (plan.protectedCount > 0) add("保留手动修改 ${plan.protectedCount} 条")
            if (plan.preservedReminderCount > 0) add(plan.reminderNotice())
        }.joinToString("，").ifEmpty { "已是最新" }

        private fun upToDateSummary(plan: CalendarSyncBatchPlan, sessionCount: Int): String =
            if (plan.preservedReminderCount > 0) formatPlanSummary(plan)
            else if (plan.protectedCount > 0) "已是最新（保留 ${plan.protectedCount} 条手动修改）"
            else "已是最新（共 $sessionCount 节）"
    }
}

private fun CalendarSyncBatchPlan.reminderNotice() = "${preservedReminderCount} 条日程的提醒未同步，请在系统日历核对"

@Composable
internal fun ScheduleTermCalendarSyncDialog(sync: ScheduleCalendarSync) {
    val review = sync.termReview?.takeIf { it.isCurrent() } ?: return
    val plan = review.plan
    val target = plan.destination
    val sampleKey = review.desired.keys.firstOrNull()
    var alias by remember(review) { mutableStateOf("") }
    val proposed = sampleKey?.let { calendarSyncDisplayName(it, alias) } ?: target.displayName
    val renaming = target.isAppOwned && target.calendarId != null && sync.canRename && alias.isNotBlank()
    BackHandler { sync.dismiss() }
    WindowDialog(
        show = true,
        title = if (review.enableAutoSyncOnConfirm) "开启自动同步并同步整学期课表" else "同步整学期课表",
        onDismissRequest = { sync.dismiss() },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val scroll = rememberScrollState()
            Column(
                Modifier.heightIn(max = 280.dp).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (target.isAppOwned && (target.calendarId == null || sync.canRename) && sampleKey != null) {
                    TextField(
                        value = alias,
                        onValueChange = { alias = it.take(32) },
                        singleLine = true,
                        label = "日历备注（可选，在系统日历中可见）",
                        enabled = !sync.busy,
                    )
                }
                val destinationName = if (target.isAppOwned && target.calendarId == null && alias.isNotBlank()) {
                    proposed
                } else {
                    target.displayName
                }
                if (renaming) {
                    Text("仅将「${target.displayName}」改名为「$proposed」，不更改日程。")
                } else {
                    val s = review.summary
                    Text("学期范围：${review.termLabel}（第 ${s.startWeek}–${s.endWeek} 周）")
                    Text("课表：${s.courseCount} 门课程 · 共 ${s.sessionCount} 次课")
                    if (plan.changes.isNotEmpty()) Text(termPlanWriteSummary(plan))
                    val accountSuffix = target.accountName.takeIf { !target.isAppOwned && it.isNotBlank() }?.let { "（$it）" }.orEmpty()
                    Text("目标日历：$destinationName$accountSuffix")
                    Text(
                        buildString {
                            append("新增 ${plan.insertCount} 条，更新 ${plan.updateCount} 条，清理 ${plan.removeCount} 条，未变 ${plan.unchangedCount} 条")
                            if (plan.protectedCount > 0) append("，跳过手动修改 ${plan.protectedCount} 条")
                            if (plan.preservedReminderCount > 0) append("，${plan.reminderNotice()}")
                        },
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        fontSize = AppFontSize.Footnote,
                    )
                    Text(
                        "仅更新和清理本应用创建的课表日程，不会修改你手动创建或编辑的日历事件。",
                        color = SemanticColors.current.info.foreground,
                        fontSize = AppFontSize.Footnote,
                    )
                    TermPlanDetails(plan, scroll)
                }
            }
            if (renaming) {
                TextButton(
                    text = "确认改名",
                    enabled = !sync.busy,
                    onClick = { sync.renameTermCalendar(review, alias) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            } else if (plan.hasMutations || review.enableAutoSyncOnConfirm) {
                TextButton(
                    text = when {
                        sync.busy -> "同步中…"
                        review.enableAutoSyncOnConfirm -> "确认开启并同步"
                        else -> "确认同步"
                    },
                    enabled = !sync.busy,
                    onClick = { sync.confirmTermSync(review, alias) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
            TextButton(
                text = "取消",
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
    val changes = review.changes
    val updating = changes.count { it.previous != null }
    val target = review.destination
    var alias by remember(review) { mutableStateOf("") }
    val proposed = calendarSyncDisplayName(review.key, alias)
    val renaming = target?.calendarId != null && sync.canRename && alias.isNotBlank()
    BackHandler { sync.dismiss() }
    WindowDialog(
        show = true,
        title = if (review.course == null) "同步第${review.week}周的教务课表" else "同步自建日程",
        onDismissRequest = { sync.dismiss() },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState())) {
                if (target != null && (target.calendarId == null || sync.canRename)) {
                    TextField(value = alias, onValueChange = { alias = it.take(32) }, singleLine = true,
                        label = "日历备注（可选，在系统日历中可见）", enabled = !sync.busy)
                }
                val destination = if (target?.calendarId == null && alias.isNotBlank()) proposed
                    else target?.displayName ?: "岱宗盒子课表"
                if (renaming) {
                    Text("仅将「$destination」改名为「$proposed」，不更改日程。")
                } else {
                    Text("目标日历：$destination")
                    Text("新增 ${changes.size - updating} 条，更新 $updating 条，未变 ${review.unchanged.size} 条")
                    if (review.course == null) Text("调课后新时段会新增日程，旧日程需自行移除。")
                    changes.forEach { change ->
                        change.previous?.let { Text("原日程\n${calendarSyncSummary(it.fields)}") }
                        val action = if (change.previous == null) "新增" else "更新为"
                        Text("$action\n${calendarSyncSummary(change.fields)}", modifier = Modifier.padding(top = 8.dp))
                    }
                    review.unchanged.forEach { Text("未变 · ${it.title} · ${calendarSyncDateTime(it.startMs)}") }
                }
            }
            if (renaming) TextButton(
                text = "确认改名", enabled = !sync.busy, onClick = { sync.rename(review, alias) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            ) else if (changes.isNotEmpty()) TextButton(
                text = if (sync.busy) "处理中…" else "确认同步",
                enabled = !sync.busy,
                onClick = { sync.confirm(review, alias) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
            TextButton(
                text = "取消", enabled = !sync.busy, onClick = { sync.dismiss() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 只计本次新增和更新，不把清理、未变和受保护的日程算进写入量。 */
internal fun termPlanWriteSummary(plan: CalendarSyncBatchPlan): String {
    val sessions = plan.changes.sumOf { it.fields.recurrence?.count ?: 1 }
    return "本次写入 ${plan.changes.size} 条日程，覆盖 $sessions 次课"
}

/** 同名散课仍汇总为一行，每个重复系列单列以保留自己的起点、频率和课次。 */
internal data class TermPlanRow(val action: String, val count: Int, val first: CalendarSyncFields) {
    val label: String get() = buildString {
        append("$action · ${first.title}")
        val rule = first.recurrence
        if (rule != null) {
            val frequency = if (rule.intervalWeeks == 1) "每周" else "隔周"
            append(" · $frequency，共 ${rule.count} 次")
        } else if (count > 1) append(" ×$count")
    }
}

/** 顺序为新增、更新、清理，各自按最早上课时间排。 */
internal fun termPlanRows(plan: CalendarSyncBatchPlan): List<TermPlanRow> {
    fun rows(action: String, fields: List<CalendarSyncFields>): List<TermPlanRow> {
        val (single, series) = fields.partition { it.recurrence == null }
        val grouped = single.groupBy { it.title }.values.map { same ->
            TermPlanRow(action, same.size, same.minBy { it.startMs })
        }
        return (grouped + series.map { TermPlanRow(action, 1, it) }).sortedBy { it.first.startMs }
    }
    val (added, updated) = plan.changes.partition { it.previous == null }
    return rows("新增", added.map { it.fields }) + rows("更新", updated.map { it.fields }) +
        rows(REMOVE_ACTION, plan.removals.map { it.previous.fields })
}

/** 逐门课的明细，默认收起；点一下展开，并把这一行滚到顶部。必须直接放在 [scroll] 滚动的那个 Column 里。 */
@Composable
internal fun TermPlanDetails(plan: CalendarSyncBatchPlan, scroll: ScrollState) {
    val rows = remember(plan) { termPlanRows(plan) }
    if (rows.isEmpty()) return
    var expanded by remember(plan) { mutableStateOf(false) }
    var top by remember { mutableIntStateOf(0) }
    val arrow by animateFloatAsState(if (expanded) 90f else 0f, label = "detailsArrow")
    LaunchedEffect(expanded) {
        if (!expanded) return@LaunchedEffect
        // 明细排好版后可滚动的范围才变大
        repeat(2) { withFrameNanos { } }
        scroll.animateScrollTo(top)
    }
    Row(
        Modifier
            .onPlaced { top = it.positionInParent().y.roundToInt() }
            .clip(RoundedCornerShape(AppCorner.Inset))
            .clickable(role = Role.Button) { expanded = !expanded }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MiuixTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp).rotate(arrow),
        )
        Text(
            if (expanded) "收起明细" else "查看明细（${rows.distinctBy { it.first.title }.size} 门课）",
            fontSize = AppFontSize.Footnote,
            color = MiuixTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 2.dp, end = 8.dp),
        )
    }
    if (!expanded) return
    rows.forEach { row ->
        Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text(
                row.label,
                fontSize = AppFontSize.Body,
                color = if (row.action == REMOVE_ACTION) SemanticColors.current.warning.foreground
                    else MiuixTheme.colorScheme.onSurface,
            )
            Text(
                calendarSyncDateTime(row.first.startMs) + (if (row.count > 1 || row.first.recurrence != null) " 起" else "") +
                    row.first.location.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty(),
                fontSize = AppFontSize.Footnote,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

private const val REMOVE_ACTION = "清理"

private fun calendarSyncSummary(fields: CalendarSyncFields): String = listOf(
    fields.title,
    "${calendarSyncDateTime(fields.startMs)} 至 ${calendarSyncDateTime(fields.endMs)}",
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
        is SystemCalendarOpener.Exact -> "没有能打开这条日程的日历应用"
        is SystemCalendarOpener.Home -> "未能确认系统日历已打开，请手动查找这条日程"
    }
}
