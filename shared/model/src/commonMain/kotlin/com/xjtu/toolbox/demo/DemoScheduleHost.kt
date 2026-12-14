package com.xjtu.toolbox.demo

import com.xjtu.toolbox.schedule.CourseLinkAccess
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.HolidaySource
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleCapability
import com.xjtu.toolbox.schedule.ScheduleHost
import com.xjtu.toolbox.schedule.ScheduleLogin
import com.xjtu.toolbox.schedule.ScheduleSession
import com.xjtu.toolbox.schedule.ServedSchedule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.datetime.LocalDate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlin.time.Clock

/** 每次进入演示新建一份。构造参数不包含真实宿主或任何平台存储。 */
class DemoScheduleHost(clock: Clock = Clock.System) : ScheduleHost {
    private val source = DemoScheduleSource(clock)
    val schoolCalendar = DemoSchoolCalendarSource(source)
    val student = DemoStudent(source, clock)
    val emptyRooms = DemoEmptyRoomSource(clock)
    val degree = DemoDegreeSource(student, source)
    val lms = DemoLmsSource(clock)
    val library = DemoLibrarySource(clock)
    private val cache = DemoScheduleCache(clock)
    init {
        val schedule = source.currentSchedule()
        ScheduleCache.writeCurrentTerm(cache, schedule.term)
        ScheduleCache.writeStartDate(cache, schedule.term, schedule.start, schedule.weeks)
        ScheduleCache.writeRawCourses(cache, schedule.term, schedule.courses)
        ScheduleCache.writeExams(cache, schedule.term, schedule.exams)
    }

    override val honored = setOf(ScheduleCapability.CUSTOM_COURSE_EDIT, ScheduleCapability.ATTENDANCE, ScheduleCapability.LMS_LINK)
    override val friendTimetables = null
    override val rememberCourseNames: Boolean get() = false
    override val trackScheduleSource: Boolean get() = false
    override val attendanceBadgeEnabled: Boolean get() = com.xjtu.toolbox.settings.SettingsStore().scheduleAttendanceBadge
    override val courseLinks: CourseLinkAccess = object : CourseLinkAccess {
        override suspend fun attendanceMarks(termCode: String, finishedTerms: Collection<String>, userInitiated: Boolean) =
            com.xjtu.toolbox.schedule.attendanceMarksOf(student.attendance.getWaterRecords(termCode, "", ""))

        override suspend fun lmsCourseFor(course: com.xjtu.toolbox.schedule.CourseItem) = lms.myCourses().firstOrNull {
            it.name == course.courseName || (course.courseCode.isNotBlank() && course.courseCode in it.courseCode)
        }
    }
    override val customCourses: CustomCourseStore = KeyValueCustomCourseStore(DemoCoursePreferences())
    override val login: ScheduleLogin = object : ScheduleLogin {
        override val accountId = DemoScheduleSource.STUDENT_ID
        override val studentId = DemoScheduleSource.STUDENT_ID
        override val hasCredentials = false
    }
    override val session: ScheduleSession = object : ScheduleSession {
        override val source = this@DemoScheduleHost.source
        override val isLoggedIn = true
        override suspend fun ensureLogin(userInitiated: Boolean) = source
        override suspend fun reAuthenticate(userInitiated: Boolean) = source
        override suspend fun fetchSchedule(source: JwxtScheduleSource, termCode: String, userInitiated: Boolean) =
            ServedSchedule(this.source.schedule(termCode).courses, "demo")
    }
    override val holidays: HolidaySource = object : HolidaySource {
        override fun peekCached(cache: ScheduleCacheStore): Map<LocalDate, String> = emptyMap()
        override suspend fun refresh(cache: ScheduleCacheStore, force: Boolean): Map<LocalDate, String> = emptyMap()
    }

    var scheduleRevision by mutableIntStateOf(0)
        private set

    override fun onScheduleSynced() { scheduleRevision++ }

    fun currentSchedule() = source.currentSchedule()

    override fun cache(accountId: String?): ScheduleCacheStore = cache
}

private class DemoScheduleCache(private val clock: Clock) : ScheduleCacheStore {
    private data class Entry(val json: String, val timeMs: Long)
    private val entries = MutableStateFlow<Map<String, Entry>>(emptyMap())

    override fun readJson(key: String, ttlMs: Long): String? {
        val entry = entries.value[key] ?: return null
        if (clock.now().toEpochMilliseconds() - entry.timeMs <= ttlMs) return entry.json
        entries.update { if (it[key] === entry) it - key else it }
        return null
    }

    override fun writeJson(key: String, json: String) {
        val entry = Entry(json, clock.now().toEpochMilliseconds())
        entries.update { it + (key to entry) }
    }

    override fun readJsonStale(key: String): String? = entries.value[key]?.json
    override fun dropJson(key: String) { entries.update { it - key } }
    override fun ageMsOfJson(key: String): Long? = entries.value[key]?.let { clock.now().toEpochMilliseconds() - it.timeMs }
}

private class DemoCoursePreferences : KeyValueStore {
    private val entries = MutableStateFlow<Map<String, Any>>(emptyMap())

    override fun getString(key: String) = entries.value[key] as? String
    override fun putString(key: String, value: String?) {
        if (value == null) remove(key) else put(key, value)
    }
    override fun getBoolean(key: String, default: Boolean) = entries.value[key] as? Boolean ?: default
    override fun putBoolean(key: String, value: Boolean) = put(key, value)
    override fun getInt(key: String, default: Int) = entries.value[key] as? Int ?: default
    override fun putInt(key: String, value: Int) = put(key, value)
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String) = entries.value[key] as? Set<String>
    override fun putStringSet(key: String, value: Set<String>) = put(key, value.toSet())
    override fun contains(key: String) = key in entries.value
    override fun keys() = entries.value.keys
    override fun remove(key: String) { entries.update { it - key } }
    override fun clear() { entries.value = emptyMap() }

    private fun put(key: String, value: Any) { entries.update { it + (key to value) } }
}
