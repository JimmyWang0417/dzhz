package com.xjtu.toolbox.notification

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking

/** 年度手账提醒只发给有年度手账页的那一端。 */
class YearReportNoticeTest {

    private class Host(override val account: String?, override val supportsYearReport: Boolean) : ReminderHost {
        val delivered = mutableListOf<String>()
        override suspend fun site(type: LoginType): SiteSession? = null
        override suspend fun manager(): SessionManager? = null
        override val cache: ScheduleCacheStore get() = error("unused")
        override fun deliver(message: ReminderMessage): Boolean = delivered.add(message.tag)
    }

    /** 北京时间 2026 年 12 月 27 日中午，在提醒窗口里。 */
    private fun check(host: Host) = runBlocking {
        ReminderChecks(host, clock = { Instant.parse("2026-12-27T04:00:00Z") }).yearReport()
    }

    @Test
    fun hostWithoutYearReportNeitherDeliversNorMarksAsNotified() {
        val account = "year-report-unsupported-test"
        val unsupported = Host(account, supportsYearReport = false)
        check(unsupported)
        assertEquals(emptyList(), unsupported.delivered)

        // 没有记成已提醒：同一账号换到支持的宿主上仍会发，且只发一次
        val supported = Host(account, supportsYearReport = true)
        check(supported)
        check(supported)
        assertEquals(listOf(ReminderMessage.YEAR_REPORT), supported.delivered)
    }
}
