package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.app.l10n.AppStrings
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.home.HomeSignals
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.LmsDueStore
import com.xjtu.toolbox.widget.ScheduleWidgetUpdater
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

/** Android 侧的日程页宿主面。 */
internal class AppScheduleHost(
    private val context: Context,
    private val loginState: AppLoginState,
    override val systemCalendarWriter: SystemCalendarWriter? = null,
) : MobileScheduleHost {

    private val app get() = context.applicationContext

    /** 日程页的缓存读写走 `Dispatchers.IO`。 */
    override val io: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO

    override fun captureSession(): () -> Boolean = com.xjtu.toolbox.dev.DemoOptions.captureNormalSession()

    override val honored: Set<ScheduleCapability> = ScheduleCapability.entries.toSet()

    override fun enrollYear(): Int? =
        com.xjtu.toolbox.termreport.AndroidTermReportEnv(app).studentYears(loginState.accountId.ifEmpty { null })?.grade

    override fun cache(accountId: String?): ScheduleCacheStore = DataCache(app, accountId)

    override val customCourses: CustomCourseStore =
        RoomCustomCourseStore(AppDatabase.getInstance(app).customCourseDao()) { onCustomCoursesChanged(app) }

    override val autoDnd: AutoDndAccess = com.xjtu.toolbox.notification.AndroidAutoDnd(app)

    override val login: ScheduleLogin = object : ScheduleLogin {
        override val accountId: String get() = loginState.accountId
        override val studentId: String get() = loginState.activeUsername
        override val hasCredentials: Boolean get() = loginState.hasCredentials
    }

    override val session: ScheduleSession = DataScheduleSession(
        manager = { loginState.sessionManager },
        credentials = { loginState.savedUsername.takeIf { it.isNotEmpty() }?.let { it to loginState.savedPassword } },
    )

    override val holidays: HolidaySource = DataHolidaySource()

    override val courseLinks: CourseLinkAccess = DataCourseLinkAccess(
        manager = loginState.sessionManager,
        accountType = loginState.accountType,
    )

    override suspend fun dueHomeworks(accountId: String): List<LmsDue> = LmsDueStore.load(accountId)

    override suspend fun systemCalendarEvents(from: kotlin.time.Instant, to: kotlin.time.Instant): List<SystemCalendarEvent> =
        com.xjtu.toolbox.calendar.SystemCalendar.events(app, from, to)

    override fun systemCalendarChanges(): Flow<Unit> = com.xjtu.toolbox.calendar.SystemCalendar.changes(app)

    override val systemCalendarOpener = SystemCalendarOpener.Exact { event ->
        com.xjtu.toolbox.calendar.SystemCalendar.open(app, event)
    }

    override fun onSystemCalendarChanged() = com.xjtu.toolbox.calendar.SystemCalendar.refreshSurfaces(app)

    override suspend fun roomSeatCount(location: String): Int? =
        com.xjtu.toolbox.emptyroom.EmptyRoomApi().getRoomSeatCount(location)


    override fun isOnline(): Boolean {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(network)
            ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    override fun onScheduleSynced() {
        HomeSignals.scheduleVersion++
        ScheduleWidgetUpdater.requestUpdate(app)
        com.xjtu.toolbox.notification.DynamicScheduleScheduler.requestRefresh(app)
    }

    override suspend fun shareFile(content: String, fileName: String, mimeType: String, current: () -> Boolean): Boolean {
        if (!current()) return false
        return try {
            shareScheduleFile(app.cacheDir, fileName, content) { file ->
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                // 从 Application 启动：NEW_TASK 要加在真正启动的选择器上，加在里层 intent 上不算
                app.startActivity(Intent.createChooser(intent, AppStrings.current.scheduleExportTitle(fileName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            true
        } catch (e: Exception) {
            com.xjtu.toolbox.platform.showFailure(FriendlyError.of(e, AppStrings.current.scheduleExportCalendar))
            false
        }
    }

    override fun postScheduleChange(message: String, owner: String?) {
        if (owner.isNullOrBlank() || owner != login.accountId) return
        InboxStore.post(OwnInbox.scheduleChange(message), owner)
    }
}

/** A receiver may still hold the first URI when another account exports the same term. */
internal fun shareScheduleFile(cache: File, fileName: String, content: String, launch: (File) -> Unit) {
    require(com.xjtu.toolbox.util.safeDocumentName(fileName) == fileName)
    val root = java.nio.file.Files.createDirectories(File(cache, "exports").toPath())
    val dir = java.nio.file.Files.createTempDirectory(root, "ics-").toFile()
    val file = File(dir, fileName)
    try {
        file.writeText(content, Charsets.UTF_8)
        launch(file)
    } catch (e: Exception) {
        file.delete()
        dir.delete()
        throw e
    }
}

private val customChangeScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
private var pendingCustomRefresh: kotlinx.coroutines.Job? = null

/**
 * 自建日程增删改之后：首页磁贴、桌面小组件、上课提醒跟着重排，不用等定时刷新或手动刷新。
 * 合并 300ms 内的连续写入（导入 ics 一次写几十条），只重排一次；失败不影响已写入的数据。
 */
@Synchronized
private fun onCustomCoursesChanged(context: Context) {
    pendingCustomRefresh?.cancel()
    pendingCustomRefresh = customChangeScope.launch {
        kotlinx.coroutines.delay(300)
        runCatching {
            HomeSignals.scheduleVersion++
            ScheduleWidgetUpdater.requestUpdate(context, resetToToday = false)
            com.xjtu.toolbox.notification.DynamicScheduleScheduler.requestRefresh(context)
        }
    }
}

/** `CustomCourseStore` 的 Android 实现，转发给 `CustomCourseDao`；写入后调 [onChanged]（只读场景不传）。 */
internal class RoomCustomCourseStore(
    private val dao: CustomCourseDao,
    private val onChanged: () -> Unit = {},
) : CustomCourseStore {

    override fun observeByTerm(accountId: String, termCode: String): Flow<List<CustomCourse>> =
        dao.observeByTerm(accountId, termCode).map { rows -> rows.map { it.toCustomCourse() } }

    override suspend fun getByTerm(accountId: String, termCode: String): List<CustomCourse> =
        dao.getByTerm(accountId, termCode).map { it.toCustomCourse() }

    override suspend fun getConflicts(
        accountId: String,
        termCode: String,
        dayOfWeek: Int,
        startSection: Int,
        endSection: Int,
    ): List<CustomCourse> = dao.getConflicts(accountId, termCode, dayOfWeek, startSection, endSection)
        .map { it.toCustomCourse() }

    override suspend fun insert(course: CustomCourse): Long = dao.insert(course.toEntity()).also { onChanged() }

    override suspend fun saveTogether(
        courses: List<CustomCourse>,
        replacing: List<CustomCourse>,
        conflictsToReview: (List<CustomCourse>) -> List<CustomCourse>?,
    ): List<CustomCourse>? {
        val conflicts = dao.saveTogether(courses.map { it.toEntity() }, replacing.map { it.toEntity() }, conflictsToReview)
        if (conflicts == null) onChanged()
        return conflicts
    }

    override suspend fun update(course: CustomCourse) = dao.update(course.toEntity()).also { onChanged() }

    override suspend fun delete(course: CustomCourse) = dao.delete(course.toEntity()).also { onChanged() }

    override suspend fun getAll(accountId: String): List<CustomCourse> =
        dao.getAll(accountId).map { it.toCustomCourse() }

    override suspend fun deleteByAccount(accountId: String) = dao.deleteByAccount(accountId).also { onChanged() }
}
