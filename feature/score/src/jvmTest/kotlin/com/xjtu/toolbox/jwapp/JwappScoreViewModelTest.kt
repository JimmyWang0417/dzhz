package com.xjtu.toolbox.jwapp

import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.score.ReportedGrade
import com.xjtu.toolbox.score.ScoreReportException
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
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** 成绩屏编排（[JwappScoreViewModel]）在 JVM 上的口径。 */
class JwappScoreViewModelTest {

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ── 样本（编造值；课名与夹具那门课同一个，方便对着看）──

    private val coarseGrade = TermScore(
        termCode = TERM,
        termName = "2026-2027学年 第一学期",
        scoreList = listOf(
            ScoreItem(id = "SCORE-1", termCode = TERM, courseName = COURSE_NAME, score = "86", scoreValue = 86.0),
        ),
    )

    private val precise = listOf(
        CjcxScore(
            courseName = COURSE_NAME,
            termCode = TERM,
            zcj = 88.0,
            xfjd = 3.9,
            xf = 5.0,
            djcjlxdm = "",
            djcjmc = null,
            pscj = null,
            pscjxs = null,
            qmcj = null,
            qmcjxs = null,
            kch = "MATH1001",
            jxbid = "JXB-9101",
            passFlag = true,
            examProp = "必修",
            kclbdm = "必修",
        ),
    )

    @Test
    fun `打开即加载：缓存先秒显，随后 jwapp 的粗分被教务的精确总评替换掉`() {
        val source = FakeJwappScoreSource(grades = listOf(coarseGrade))
        val jwxt = FakeJwxtScoreSupplement(precise = precise)
        val cache = FakeJwappScoreCache(stored = listOf(coarseGrade))
        val vm = JwappScoreViewModel(source, jwxt, cache)

        assertTrue(awaitIdle(vm), "加载应当在超时前落地")
        // 教务的精确总评/绩点覆盖了 jwapp 那份粗分（按「学期 + 课名」对上）
        val item = vm.allTermScores.single().scoreList.single()
        assertEquals(88.0, item.scoreValue)
        assertEquals(3.9, item.gpa)
        assertEquals("MATH1001", item.courseCode, "课程号也照教务那份补上")
        // 缓存：先读过一次（TTL 是「有数据源」那一档），拉完再写回被替换过的那一份
        assertEquals(1, cache.readCalls)
        // 首屏不按 TTL 丢缓存：过期断网时也先显示本机成绩（#1026）
        assertEquals(Long.MAX_VALUE, cache.lastReadMaxAgeMs)
        val written = assertNotNull(cache.written)
        assertEquals(88.0, written.single().scoreList.single().scoreValue)
        assertNull(vm.errorMessage)
        // 两台上游都真拉过
        assertEquals(1, source.gradeCalls)
        assertEquals(1, jwxt.preciseCalls)
        assertNull(source.lastTermCode, "整表拉取就是 termCode = null（搬迁前的 body 也是 *）")
    }

    @Test
    fun `成绩缓存写完后才展示新成绩`() {
        val writeStarted = CompletableDeferred<Unit>()
        val allowWrite = CompletableDeferred<Unit>()
        val cache = object : JwappScoreCache {
            override suspend fun read(maxAgeMs: Long): List<TermScore>? = null
            override suspend fun write(scores: List<TermScore>) {
                writeStarted.complete(Unit)
                allowWrite.await()
            }
        }
        val vm = JwappScoreViewModel(FakeJwappScoreSource(grades = listOf(coarseGrade)), jwxt = null, cache = cache)

        assertTrue(writeStarted.isCompleted)
        assertTrue(vm.allTermScores.isEmpty())
        allowWrite.complete(Unit)
        assertTrue(awaitIdle(vm))
        assertEquals(listOf(coarseGrade), vm.allTermScores)
    }

    @Test
    fun `最新学期看不到成绩的那行用报表填上，旧学期不动、不加新行`() {
        val older = TermScore("2025-2026-2", "2025-2026学年 第二学期", listOf(
            ScoreItem(id = "OLD", termCode = "2025-2026-2", courseName = "大学物理(PHYS100100)", score = "暂不能查看", coursePoint = 4.0),
        ))
        val latest = coarseGrade.copy(scoreList = coarseGrade.scoreList +
            ScoreItem(id = "HID", termCode = TERM, courseName = "大学物理(PHYS100100)", score = "暂不能查看", coursePoint = 4.0))
        val source = FakeJwappScoreSource(grades = listOf(latest, older))
        val jwxt = FakeJwxtScoreSupplement(
            reported = listOf(
                ReportedGrade(courseName = "大学物理", coursePoint = 4.0, score = "91", gpa = 4.1, term = TERM),
                ReportedGrade(courseName = "大学物理", coursePoint = 4.0, score = "80", gpa = 3.3, term = "2025-2026-2"),
            ),
        )
        val vm = JwappScoreViewModel(source, jwxt)

        assertTrue(awaitIdle(vm), "加载应当在超时前落地")
        val term = vm.allTermScores.first { it.termCode == TERM }
        assertEquals(2, term.scoreList.size, "只填成绩，不追加行")
        val filled = term.scoreList.single { it.id == "HID" }
        assertEquals(ScoreSource.REPORT, filled.source)
        assertEquals("91", filled.score)
        assertEquals("暂不能查看", vm.allTermScores.first { it.termCode == "2025-2026-2" }.scoreList.single().score, "旧学期不补")
        assertEquals(1, vm.reportGrades?.size, "抽屉只放最新学期")
        assertEquals("最新学期有 1 门看不到成绩，已从成绩报表补上 1 门", vm.reportHint)
        assertEquals(1, jwxt.reportCalls)
    }

    @Test
    fun `报表服务出错和报表里没有成绩分得开，重试成功后错误清掉`() {
        val hidden = coarseGrade.copy(scoreList = coarseGrade.scoreList +
            ScoreItem(id = "HID", termCode = TERM, courseName = "大学物理(PHYS100100)", score = "暂不能查看", coursePoint = 4.0))
        val jwxt = FakeJwxtScoreSupplement(reportFailure = ScoreReportException(ScoreReportException.Reason.SERVER_ERROR))
        val vm = JwappScoreViewModel(FakeJwappScoreSource(grades = listOf(hidden)), jwxt)

        assertTrue(awaitIdle(vm), "加载应当在超时前落地")
        assertNull(vm.reportGrades, "没取到不能落成空列表")
        assertEquals("学校成绩报表服务异常，请稍后重试", vm.reportError)
        assertEquals("最新学期有 1 门看不到成绩。学校成绩报表服务异常，请稍后重试", vm.reportHint)
        assertEquals(2, vm.allTermScores.single().scoreList.size, "报表坏了不影响成绩列表")

        jwxt.reportFailure = null
        vm.loadReport(force = true)
        assertNull(vm.reportError)
        assertEquals(emptyList(), vm.reportGrades)
    }

    @Test
    fun `报表没回来先显示成绩，回来再补上并更新缓存；刷新时报表出错，补过的成绩留着`() {
        val hidden = coarseGrade.copy(scoreList = coarseGrade.scoreList +
            ScoreItem(id = "HID", termCode = TERM, courseName = "大学物理(PHYS100100)", score = "暂不能查看", coursePoint = 4.0))
        val gate = CompletableDeferred<Unit>()
        val jwxt = FakeJwxtScoreSupplement(
            reported = listOf(ReportedGrade(courseName = "大学物理", coursePoint = 4.0, score = "91", gpa = 4.1, term = TERM)),
            reportGate = gate,
        )
        val cache = FakeJwappScoreCache()
        val vm = JwappScoreViewModel(FakeJwappScoreSource(grades = listOf(hidden)), jwxt, cache)
        fun score() = vm.allTermScores.single().scoreList.single { it.id == "HID" }.score

        assertTrue(awaitIdle(vm), "报表没回来也不能让整页一直转")
        assertEquals("暂不能查看", score())
        assertEquals("最新学期有 1 门看不到成绩，正在从成绩报表补全…", vm.reportHint)
        vm.load(silent = true)
        assertTrue(awaitIdle(vm))
        assertEquals(1, jwxt.reportCalls, "已有一份在路上，刷新不再发")

        gate.complete(Unit)
        assertEquals("91", score())
        assertEquals("最新学期有 1 门看不到成绩，已从成绩报表补上 1 门", vm.reportHint)
        assertEquals("91", cache.written?.single()?.scoreList?.single { it.id == "HID" }?.score)

        jwxt.reportFailure = ScoreReportException(ScoreReportException.Reason.SERVER_ERROR)
        vm.load(silent = true)
        assertTrue(awaitIdle(vm))
        assertEquals("91", score())
        assertEquals("最新学期有 1 门看不到成绩，其中 1 门显示此前补全的成绩。学校成绩报表服务异常，请稍后重试", vm.reportHint)
    }

    @Test
    fun `新报表里不再有的课，旧的补全成绩要撤掉`() {
        val hidden = coarseGrade.copy(scoreList = listOf(
            ScoreItem(id = "HID", termCode = TERM, courseName = "大学物理(PHYS100100)", score = "暂不能查看", coursePoint = 4.0)))
        val jwxt = FakeJwxtScoreSupplement(
            reported = listOf(ReportedGrade(courseName = "大学物理", coursePoint = 4.0, score = "91", gpa = 4.1, term = TERM)),
        )
        val vm = JwappScoreViewModel(FakeJwappScoreSource(grades = listOf(hidden)), jwxt)
        assertTrue(awaitIdle(vm))
        assertEquals("91", vm.allTermScores.single().scoreList.single().score)

        jwxt.reported = emptyList()
        vm.load(silent = true)
        assertTrue(awaitIdle(vm))
        assertEquals("暂不能查看", vm.allTermScores.single().scoreList.single().score)
    }

    @Test
    fun `刷新写缓存时报表回来，缓存留下的仍是补好的那份`() {
        val hidden = coarseGrade.copy(scoreList = listOf(
            ScoreItem(id = "HID", termCode = TERM, courseName = "大学物理(PHYS100100)", score = "暂不能查看", coursePoint = 4.0)))
        val reportGate = CompletableDeferred<Unit>()
        val jwxt = FakeJwxtScoreSupplement(
            reported = listOf(ReportedGrade(courseName = "大学物理", coursePoint = 4.0, score = "91", gpa = 4.1, term = TERM)),
            reportGate = reportGate,
        )
        var writeGate: CompletableDeferred<Unit>? = null
        var stored: List<TermScore>? = null
        val cache = object : JwappScoreCache {
            override suspend fun read(maxAgeMs: Long): List<TermScore>? = null
            override suspend fun write(scores: List<TermScore>) {
                // 只卡住下一次写，之后的写不等
                val gate = writeGate
                writeGate = null
                gate?.await()
                stored = scores
            }
        }
        val vm = JwappScoreViewModel(FakeJwappScoreSource(grades = listOf(hidden)), jwxt, cache)
        assertTrue(awaitIdle(vm))

        val blocked = CompletableDeferred<Unit>()
        writeGate = blocked
        vm.load(silent = true)
        reportGate.complete(Unit)
        blocked.complete(Unit)
        assertTrue(awaitIdle(vm))

        assertEquals("91", vm.allTermScores.single().scoreList.single().score)
        assertEquals(vm.allTermScores, stored)
    }

    @Test
    fun `最新学期换了：上一学期的报表、补全标记一起清掉，抽屉不会在新学期标题下放旧课`() {
        val hiddenA = coarseGrade.copy(scoreList = coarseGrade.scoreList +
            ScoreItem(id = "HID", termCode = TERM, courseName = "大学物理(PHYS100100)", score = "暂不能查看", coursePoint = 4.0))
        val source = FakeJwappScoreSource(grades = listOf(hiddenA))
        val jwxt = FakeJwxtScoreSupplement(
            reported = listOf(ReportedGrade(courseName = "大学物理", coursePoint = 4.0, score = "91", gpa = 4.1, term = TERM)),
        )
        val vm = JwappScoreViewModel(source, jwxt)
        assertTrue(awaitIdle(vm))
        assertEquals(1, vm.reportGrades?.size)

        val next = TermScore("2026-2027-2", "2026-2027学年 第二学期", listOf(
            ScoreItem(id = "NEW", termCode = "2026-2027-2", courseName = "线性代数(MATH100200)", score = "90", scoreValue = 90.0),
        ))
        source.grades = listOf(next, hiddenA)
        vm.load(silent = true)
        assertTrue(awaitIdle(vm))

        assertNull(vm.reportGrades, "新学期还没拉过报表")
        assertTrue(vm.reportFilled.isEmpty())
        assertNull(vm.reportHint)
        vm.loadReport()
        assertTrue(vm.reportGrades.orEmpty().none { it.term == TERM }, "抽屉只放新学期的课")
    }

    @Test
    fun `两门课的分项乱序回来：各管各的加载标志，重开不重复请求`() {
        val source = FakeJwappScoreSource(grades = listOf(coarseGrade))
        val gateA = CompletableDeferred<Unit>()
        val gateB = CompletableDeferred<Unit>()
        source.detailGates = mapOf("A" to gateA, "B" to gateB)
        val vm = JwappScoreViewModel(source, jwxt = null)
        assertTrue(awaitIdle(vm))
        val a = ScoreItem(id = "A", termCode = TERM, courseName = "课A", score = "90")
        val b = ScoreItem(id = "B", termCode = TERM, courseName = "课B", score = "80")

        vm.loadDetail(a)
        vm.loadDetail(b)
        gateA.complete(Unit)
        assertEquals(setOf("B"), vm.detailLoading, "A 先回来不能把 B 的加载态收掉")
        vm.loadDetail(b)
        assertEquals(1, source.detailCalls.count { it == "B" }, "B 还在拉，重开不再发")
        gateB.complete(Unit)
        assertTrue(vm.detailLoading.isEmpty())
        assertEquals(setOf("A", "B"), vm.courseDetails.keys)
    }

    @Test
    fun `最新学期没有看不到的成绩时不拉报表`() {
        val jwxt = FakeJwxtScoreSupplement(precise = precise)
        val vm = JwappScoreViewModel(FakeJwappScoreSource(grades = listOf(coarseGrade)), jwxt)

        assertTrue(awaitIdle(vm), "加载应当在超时前落地")
        assertEquals(0, jwxt.reportCalls)
        assertNull(vm.reportHint)
    }

    @Test
    fun `教务那一站拿不到时不早退失败：只出 jwapp 那一份（与搬迁前的 null 早退同义）`() {
        val source = FakeJwappScoreSource(grades = listOf(coarseGrade))
        val vm = JwappScoreViewModel(source, jwxt = null)

        assertTrue(awaitIdle(vm), "加载应当在超时前落地")
        val item = vm.allTermScores.single().scoreList.single()
        assertEquals(86.0, item.scoreValue, "没有教务那一份时显示 jwapp 的粗分")
        assertNull(vm.errorMessage)
        assertTrue(!vm.canOpenReport, "没有教务会话就不给报表入口")
    }

    @Test
    fun `会话失效：有缓存时只提示「同步暂不可用」，没缓存时落成错误文案`() {
        // 有缓存 + jwapp 挂了 ⇒ 缓存照显示，只发一句提示（不弹回主页）
        val withCache = JwappScoreViewModel(
            FakeJwappScoreSource(failure = FakeSessionExpired()),
            jwxt = null,
            cache = FakeJwappScoreCache(stored = listOf(coarseGrade)),
        )
        assertTrue(awaitIdle(withCache), "加载应当在超时前落地")
        assertEquals(86.0, withCache.allTermScores.single().scoreList.single().scoreValue)
        assertNull(withCache.errorMessage, "有缓存时不落成错误页")
        val message = runCatching { kotlinx.coroutines.runBlocking { withTimeout1(withCache) } }.getOrNull()
        assertTrue(message == "成绩同步暂不可用，显示缓存数据。下拉刷新可重试", "实际提示：$message")

        // 没缓存 + jwapp 挂了 ⇒ 错误文案（屏上那张错误页）
        val noCache = JwappScoreViewModel(
            FakeJwappScoreSource(failure = FakeSessionExpired()),
            jwxt = null,
        )
        assertTrue(awaitIdle(noCache), "加载应当在超时前落地")
        assertTrue(noCache.allTermScores.isEmpty())
        assertNotNull(noCache.errorMessage, "没缓存时要给出错误文案")
        assertTrue(noCache.canRefresh, "有源就允许下拉刷新")
    }

    @Test
    fun `重试：先强制重登一枪，再重新拉一遍`() {
        val source = FakeJwappScoreSource(failure = FakeSessionExpired())
        val vm = JwappScoreViewModel(source, jwxt = null)
        assertTrue(awaitIdle(vm), "第一次加载应当在超时前落地")
        assertEquals(1, source.gradeCalls)

        // 重登之后假上游「好了」：第二次应当成功
        source.failure = null
        vm.retry()
        assertTrue(awaitIdle(vm), "重试应当在超时前落地")
        assertEquals(1, source.reauthCalls, "重试要先强制重登一次")
        assertEquals(2, source.gradeCalls, "重登之后再拉一遍")
        assertNull(vm.errorMessage)
    }

    // ── 测试内的等待：VM 里那一层 withContext(Dispatchers.IO) 落地 ──

    private fun awaitIdle(vm: JwappScoreViewModel, timeoutMs: Long = 3_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!vm.isLoading && !vm.isRefreshing) return true
            Thread.sleep(5)
        }
        return false
    }

    private suspend fun withTimeout1(vm: JwappScoreViewModel): String? =
        kotlinx.coroutines.withTimeoutOrNull(1_000L) { vm.messages.first() }?.text

    private class FakeJwappScoreSource(
        var grades: List<TermScore> = emptyList(),
        var failure: Throwable? = null,
    ) : JwappScoreSource {
        var gradeCalls = 0
        var reauthCalls = 0
        var lastTermCode: String? = null

        override suspend fun getGrade(termCode: String?): List<TermScore> {
            gradeCalls++
            lastTermCode = termCode
            failure?.let { throw it }
            return grades
        }

        var detailGates: Map<String, CompletableDeferred<Unit>> = emptyMap()
        val detailCalls = mutableListOf<String>()

        override suspend fun getScoreDetail(courseId: String): ScoreDetail {
            detailCalls += courseId
            val gate = detailGates[courseId] ?: error("这个用例不拉分项成绩（id=$courseId）")
            gate.await()
            throw NoScoreDetailException()
        }

        override suspend fun reAuthenticate() {
            reauthCalls++
        }
    }

    private class FakeJwxtScoreSupplement(
        var precise: List<CjcxScore> = emptyList(),
        var reported: List<ReportedGrade> = emptyList(),
        var reportFailure: Exception? = null,
        var reportGate: CompletableDeferred<Unit>? = null,
    ) : JwxtScoreSupplement {
        var preciseCalls = 0
        var reportCalls = 0

        override suspend fun preciseScores(): List<CjcxScore> {
            preciseCalls++
            return precise
        }

        override suspend fun reportedGrades(): List<ReportedGrade> {
            reportCalls++
            reportGate?.await()
            reportFailure?.let { throw it }
            return reported
        }
    }

    private class FakeJwappScoreCache(var stored: List<TermScore>? = null) : JwappScoreCache {
        var readCalls = 0
        var lastReadMaxAgeMs: Long = -1
        var written: List<TermScore>? = null

        override suspend fun read(maxAgeMs: Long): List<TermScore>? {
            readCalls++
            lastReadMaxAgeMs = maxAgeMs
            return stored
        }

        override suspend fun write(scores: List<TermScore>) {
            written = scores
        }
    }

    private class FakeSessionExpired : RuntimeException("登录态已失效"), SessionExpiredFailure

    private companion object {
        const val TERM = "2026-2027-1"
        const val COURSE_NAME = "高等数学（上）"
    }
}
