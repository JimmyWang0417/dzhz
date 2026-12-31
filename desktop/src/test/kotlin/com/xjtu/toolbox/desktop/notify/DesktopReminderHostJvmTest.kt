package com.xjtu.toolbox.desktop.notify

import com.xjtu.toolbox.desktop.newDesktopAuth
import com.xjtu.toolbox.desktop.withDesktopFakeCampus
import com.xjtu.toolbox.notification.ReminderChecks
import com.xjtu.toolbox.notify.DesktopNotice
import com.xjtu.toolbox.notify.DesktopNotifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking

class DesktopReminderHostJvmTest {

    @Test
    fun `桌面没有年度手账页，到了日子也不发年度手账通知`() = withDesktopFakeCampus("year-report") {
        val sent = mutableListOf<DesktopNotice>()
        val notifier = object : DesktopNotifier {
            override val available = true
            override fun notify(notice: DesktopNotice): Boolean = sent.add(notice)
        }
        val checks = ReminderChecks(
            DesktopReminderHost(newDesktopAuth(), notifier),
            clock = { Instant.parse("2026-12-27T04:00:00Z") },
        )

        runBlocking { checks.yearReport() }

        assertEquals(emptyList(), sent)
    }
}
