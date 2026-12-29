package com.xjtu.toolbox.attendance

import androidx.lifecycle.SavedStateHandle
import com.xjtu.toolbox.cache.SavedPages
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** 考勤编排（[AttendanceViewModel]）在 JVM 上的口径。 */
class AttendanceViewModelTest {

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
    }

    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
        Dispatchers.resetMain()
    }

    @Test
    fun `打开即加载：姓名、学期、流水、打卡流水、统计一次拉齐`() {
        val source = FakeAttendanceSource()
        val vm = AttendanceViewModel(source, SavedStateHandle())

        val state = vm.state.value
        assertEquals("示例同学（假）", state.studentName)
        assertEquals(listOf("646"), state.terms.map { it.bh })
        assertEquals("646", state.termBh)
        assertEquals(1, state.records.size)
        assertEquals("光电子学（假）", state.records.single().courseName)
        assertEquals(1, state.streams.size)
        assertEquals(1, state.stats.size)
        assertTrue(!state.loading)
        assertNull(state.error)
        assertEquals(
            listOf("getStudentInfo", "getTermList", "getTermBh", "getWaterRecords", "computeCourseStatsFromRecords", "getStreams"),
            source.calls,
            "统计按整学期流水算，不再调只有本周的 getKqtjCurrentWeek（#134）",
        )
    }

    @Test
    fun `选学期：记进 saved state 并按新学期重拉`() {
        val source = FakeAttendanceSource()
        val saved = SavedStateHandle()
        val vm = AttendanceViewModel(source, saved)

        vm.selectTerm("999")
        assertEquals("999", saved["termBh"], "选过的学期要写进 saved state（进程回收后还在）")
        assertEquals("999", vm.state.value.termBh)
        // 打开（646）+ 换学期（999）各拉一轮
        assertEquals(2, source.calls.count { it == "getWaterRecords" })
        val secondRecordsCall = source.recordsCalls.drop(1).first()
        assertEquals("999", secondRecordsCall)
    }

    @Test
    fun `会话失效：发 AuthExpired 事件而不是错误文案`() {
        val source = FakeAttendanceSource().apply { failAuth = true }
        val vm = AttendanceViewModel(source, SavedStateHandle())

        assertEquals(AttendanceEvent.AuthExpired, runBlocking { vm.events.first() })
        assertNull(vm.state.value.error, "会话失效不能落成错误文案")
    }

    @Test
    fun `打卡流水拉不到不影响其它栏，会话失效则照样报`() {
        val source = FakeAttendanceSource().apply { failStreams = true }
        val vm = AttendanceViewModel(source, SavedStateHandle())

        assertTrue(vm.state.value.streams.isEmpty(), "流水挂了给空表")
        assertNotNull(vm.state.value.streamsError, "要记下是失败，不能显示成「暂无打卡流水」")
        assertEquals(1, vm.state.value.records.size, "流水那一栏失败不连累考勤记录")
        assertNull(vm.state.value.error)

        source.failStreams = false
        vm.retryStreams()
        assertEquals(1, vm.state.value.streams.size)
        assertNull(vm.state.value.streamsError)
        assertEquals(1, source.recordsCalls.size, "只重拉流水，不重拉考勤记录")
    }

    @Test
    fun `仅从学校签到返回时刷新当天流水一次，保留历史和重复打卡，不改出勤结果`() {
        val source = FakeAttendanceSource()
        val old = AttendanceStream("s-1", "A", "2026-09-15 08:05:00", true)
        val today = AttendanceStream("", "A", "2026/09/16 08:05:00", true)
        source.streams = listOf(today, old)
        val vm = AttendanceViewModel(source, SavedStateHandle())
        val before = vm.state.value.records
        vm.onCheckInResume("2026-09-16")
        assertEquals(1, source.streamQueries.size)
        vm.leavingForCheckIn()
        source.streams = listOf(today, today)
        vm.onCheckInResume("2026-09-16")
        vm.onCheckInResume("2026-09-16")
        assertEquals(2, source.streamQueries.size)
        assertEquals("2026-09-16" to "2026-09-16", source.streamQueries.last())
        assertEquals(listOf(today, today, old), vm.state.value.streams)
        assertEquals(before, vm.state.value.records)
        assertEquals(1, source.recordsCalls.size)
    }

    @Test
    fun `签到返回不混入其他学期，刷新失败保留原流水`() = runBlocking {
        val source = FakeAttendanceSource()
        val vm = AttendanceViewModel(source, SavedStateHandle())
        val old = vm.state.value.streams
        vm.leavingForCheckIn()
        vm.onCheckInResume("2027-09-16")
        assertEquals(1, source.streamQueries.size)
        source.failStreams = true
        vm.leavingForCheckIn()
        vm.onCheckInResume("2026-09-16")
        assertTrue(vm.events.first() is AttendanceEvent.Message)
        assertEquals(old, vm.state.value.streams)
        assertTrue(!vm.state.value.streamsLoading)
    }

    @Test
    fun `签到返回时换学期尚未结束，失败后自动补拉当天一次`() {
        val source = FakeAttendanceSource()
        val vm = AttendanceViewModel(source, SavedStateHandle())
        val gate = CompletableDeferred<Unit>()
        source.gates["999"] = gate
        source.failRecordsFor += "999"
        vm.selectTerm("999")
        vm.leavingForCheckIn()
        vm.onCheckInResume("2026-09-16")
        assertEquals(1, source.streamQueries.size)
        gate.complete(Unit)
        vm.onCheckInResume("2026-09-16")
        assertEquals("646", vm.state.value.termBh)
        assertEquals(2, source.streamQueries.size)
        assertEquals("2026-09-16" to "2026-09-16", source.streamQueries.last())
        assertTrue(!vm.state.value.streamsLoading)
    }

    @Test
    fun `签到返回时流水重试尚未结束，重试后补拉当天一次`() {
        val source = FakeAttendanceSource().apply { failStreams = true }
        val vm = AttendanceViewModel(source, SavedStateHandle())
        val gate = CompletableDeferred<Unit>()
        source.failStreams = false
        source.streamGate = gate
        vm.retryStreams()
        vm.leavingForCheckIn()
        vm.onCheckInResume("2026-09-16")
        assertEquals(2, source.streamQueries.size)
        gate.complete(Unit)
        assertEquals(3, source.streamQueries.size)
        assertEquals("2026-09-16" to "2026-09-16", source.streamQueries.last())
        assertTrue(!vm.state.value.streamsLoading)
    }

    @Test
    fun `签到返回时刷新中途切换学期失败，自动补拉打卡流水`() {
        val source = FakeAttendanceSource()
        val vm = AttendanceViewModel(source, SavedStateHandle())
        val gate = CompletableDeferred<Unit>()
        source.streamGate = gate
        vm.leavingForCheckIn()
        vm.onCheckInResume("2026-09-16")
        assertTrue(vm.state.value.streamsLoading)
        source.failRecordsFor += "999"
        vm.selectTerm("999")
        assertEquals(3, source.streamQueries.size)
        assertEquals("2026-09-16" to "2026-09-16", source.streamQueries.last())
        val fresh = AttendanceStream("new", "A", "2026-09-16 10:00:00", true)
        source.streams = listOf(fresh)
        gate.complete(Unit)
        assertTrue(!vm.state.value.streamsLoading)
        assertEquals("646", vm.state.value.termBh)
        assertEquals(listOf(fresh), vm.state.value.streams)
        vm.onCheckInResume("2026-09-16")
        assertEquals(3, source.streamQueries.size)
    }

    @Test
    fun `换学期失败：留在原学期的数据和标题，提示失败，不写 saved state`() {
        val source = FakeAttendanceSource()
        val saved = SavedStateHandle()
        val vm = AttendanceViewModel(source, saved)
        source.failRecordsFor += "999"

        vm.selectTerm("999")
        val state = vm.state.value
        assertEquals("646", state.termBh, "数据还是 646 的，学期也得是 646")
        assertEquals("646", state.menuTermBh, "菜单勾选退回 646")
        assertEquals("646", saved["termBh"])
        assertEquals(1, state.records.size)
        assertNull(state.error, "已有数据时不换成整页错误")
        assertTrue(!state.refreshing && !state.loading)
        val event = runBlocking { vm.events.first() }
        assertTrue(event is AttendanceEvent.Message && "失败" in event.text)
    }

    @Test
    fun `首次加载失败：整页失败态，重试成功后正常显示`() {
        val source = FakeAttendanceSource().apply { failRecordsFor += "646" }
        val vm = AttendanceViewModel(source, SavedStateHandle())
        assertNotNull(vm.state.value.error)
        assertTrue(!vm.state.value.loaded)

        source.failRecordsFor.clear()
        vm.load()
        assertTrue(vm.state.value.loaded)
        assertNull(vm.state.value.error)
        assertEquals("646", vm.state.value.termBh)
    }

    @Test
    fun `快速 A→B→C：B 晚到也不落地，最后显示 C`() {
        val source = FakeAttendanceSource()
        val vm = AttendanceViewModel(source, SavedStateHandle())
        val gate = CompletableDeferred<Unit>()
        source.gates["999"] = gate

        vm.selectTerm("999")
        assertEquals("999", vm.state.value.switchingTo)
        vm.selectTerm("777")
        gate.complete(Unit)

        val state = vm.state.value
        assertEquals("777", state.termBh)
        assertNull(state.switchingTo)
        assertEquals("777", source.recordsCalls.last())
    }

    /** 第二次打开：先是上次的，标着是什么时候的；新的到了整份换掉。 */
    @Test
    fun `先显示上次的，再换成新的`() = runBlocking {
        val pages = SavedPages(MemoryCache())
        AttendanceViewModel(FakeAttendanceSource(), SavedStateHandle(), pages).state.first { it.loaded }
        waitUntil { pages.read<SavedAttendance>("attendance") != null }

        val gate = CompletableDeferred<Unit>()
        val source = FakeAttendanceSource().apply { gates["646"] = gate }
        val vm = AttendanceViewModel(source, SavedStateHandle(), pages)
        val old = vm.state.first { it.loaded }
        assertNotNull(old.savedAt); assertEquals(1, old.records.size); assertTrue(old.loading)
        gate.complete(Unit)
        val fresh = vm.state.first { !it.loading }
        assertNull(fresh.savedAt); assertEquals("646", fresh.termBh)
    }

    @Test
    fun `更新失败时留着上次的，翻看的旧学期不存`() = runBlocking {
        val pages = SavedPages(MemoryCache())
        val first = AttendanceViewModel(FakeAttendanceSource(), SavedStateHandle(), pages)
        waitUntil { pages.read<SavedAttendance>("attendance") != null }
        first.selectTerm("999")
        first.state.first { it.termBh == "999" }
        assertEquals("646", pages.read<SavedAttendance>("attendance")?.value?.termBh)

        val source = FakeAttendanceSource().apply { failRecordsFor += "646" }
        val vm = AttendanceViewModel(source, SavedStateHandle(), pages)
        val state = vm.state.first { !it.loading }
        assertTrue(state.loaded); assertNotNull(state.savedAt); assertNull(state.error)
    }

    /** 系统回收后恢复：记着的学期正好是存的那份就先摆出来，是别的学期就不拿它顶。 */
    @Test
    fun `恢复到某个学期时，只摆同一学期的`() = runBlocking {
        val pages = SavedPages(MemoryCache())
        AttendanceViewModel(FakeAttendanceSource(), SavedStateHandle(), pages)
        waitUntil { pages.read<SavedAttendance>("attendance") != null }
        suspend fun reopen(bh: String) = AttendanceViewModel(FakeAttendanceSource().apply { failRecordsFor += bh }, SavedStateHandle(mapOf("termBh" to bh)), pages)
            .state.first { !it.loading }
        assertNotNull(reopen("646").savedAt)
        assertTrue(!reopen("999").loaded)
    }

    private suspend fun waitUntil(ready: suspend () -> Boolean) = kotlinx.coroutines.withTimeout(5_000) { while (!ready()) kotlinx.coroutines.delay(5) }

    private class MemoryCache : ScheduleCacheStore {
        private val values = java.util.concurrent.ConcurrentHashMap<String, String>()
        override fun readJson(key: String, ttlMs: Long) = values[key]
        override fun writeJson(key: String, json: String) { values[key] = json }
        override fun readJsonStale(key: String) = values[key]
        override fun dropJson(key: String) { values.remove(key) }
        override fun ageMsOfJson(key: String): Long? = if (values.containsKey(key)) 60_000L else null
    }

    internal class FakeAttendanceSource : AttendanceSource {
        val calls = mutableListOf<String>()
        val recordsCalls = mutableListOf<String>()
        val streamQueries = mutableListOf<Pair<String, String>>()
        var streamGate: CompletableDeferred<Unit>? = null
        var streams = listOf(AttendanceStream("s-1", "西2楼-假-307", "2026-09-16 08:05:00", true))
        var failAuth = false
        var failStreams = false
        val failRecordsFor = mutableSetOf<String>()
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()

        private fun maybeExpire() {
            if (failAuth) throw FakeExpired()
        }

        override suspend fun getStudentInfo(): Map<String, Any> {
            calls += "getStudentInfo"
            maybeExpire()
            return mapOf("name" to "示例同学（假）")
        }

        override suspend fun getTermList(): List<TermInfo> {
            calls += "getTermList"
            maybeExpire()
            return listOf(TermInfo("646", "2026-2027 第一学期", "2026-09-14", "2027-02-21", "2026-2027-1"))
        }

        override suspend fun getTermBh(): String {
            calls += "getTermBh"
            maybeExpire()
            return "646"
        }

        override suspend fun getWaterRecords(termBh: String?, startDate: String, endDate: String): List<AttendanceWaterRecord> {
            calls += "getWaterRecords"
            recordsCalls += termBh.orEmpty()
            maybeExpire()
            gates[termBh]?.await()
            if (termBh in failRecordsFor) throw java.io.IOException("考勤服务超时（假）")
            return listOf(
                AttendanceWaterRecord(
                    sbh = "r-1", termString = "", startTime = 1, endTime = 2, week = 1,
                    location = "西2楼-假-307", courseName = "光电子学（假）", courseCode = "PHYS999999",
                    teacher = "高宏（假）", status = WaterType.NORMAL, date = "2026-09-16",
                ),
            )
        }

        override suspend fun getKqtjCurrentWeek(): List<CourseAttendanceStat> {
            calls += "getKqtjCurrentWeek"
            maybeExpire()
            return listOf(CourseAttendanceStat("光电子学（假）", "PHYS999999", 1, 0, 0, 0, 0, 1))
        }

        override suspend fun getKqtjByTime(startDate: String, endDate: String): List<CourseAttendanceStat> {
            calls += "getKqtjByTime"
            maybeExpire()
            return emptyList()
        }

        override suspend fun getStreams(startDate: String, endDate: String): List<AttendanceStream> {
            calls += "getStreams"
            streamQueries += startDate to endDate
            streamGate?.await()
            if (failStreams) throw java.io.IOException("打卡流水服务异常（假）")
            maybeExpire()
            return streams
        }

        override suspend fun computeCourseStatsFromRecords(records: List<AttendanceWaterRecord>): List<CourseAttendanceStat> {
            calls += "computeCourseStatsFromRecords"
            return records.groupBy { it.courseName }.map { (name, recs) ->
                CourseAttendanceStat(name, recs.first().courseCode, recs.size, 0, 0, 0, 0, recs.size)
            }
        }
    }

    private class FakeExpired : Exception("登录态已失效（假）"), SessionExpiredFailure
}
