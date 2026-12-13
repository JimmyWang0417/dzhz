package com.xjtu.toolbox.notification

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xjtu.toolbox.termreport.YearReportSchedule
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant
import java.util.concurrent.TimeUnit

/**
 * 年度总结的提醒：只读本机、不联网，每年每个账号只发一次（发过的记在 YearReportReminder 里）。
 * 不挂在查成绩那一轮里：没开成绩提醒、或者那轮查成绩失败的人也要收得到（查成绩那轮也会顺带看一眼）。
 */
class YearReportReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        withContext(Dispatchers.IO) { ReminderChecks(AndroidReminderHost(applicationContext)).yearReport() }
        return Result.success()
    }
}

/**
 * 两个一次性任务，跑完都不自己续排（App 每次启动调一次 [apply]）：
 * - 定时：排在下一个北京时间 12 月 26 日 9 点；
 * - 补发：启动时正处在提醒窗口里（12 月 26 日到次年 1 月底），马上查一次——那天手机关机、App 刚装上都能补上。
 */
object YearReportReminderScheduler {
    private const val SCHEDULED = "year_report_reminder"
    private const val CATCH_UP = "year_report_reminder_now"

    fun apply(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)
        val today = todayOnCampus()
        val now = System.currentTimeMillis()
        fun nineAm(year: Int) = LocalDateTime(year, YearReportSchedule.UNLOCK_MONTH, YearReportSchedule.UNLOCK_DAY, 9, 0)
            .toInstant(CampusTimeZone).toEpochMilliseconds()
        val next = nineAm(today.year).takeIf { it > now } ?: nineAm(today.year + 1)
        wm.enqueueUniqueWork(
            SCHEDULED, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<YearReportReminderWorker>().setInitialDelay(next - now, TimeUnit.MILLISECONDS).build(),
        )
        val year = YearReportSchedule.availableYear(today)
        if (today >= YearReportSchedule.unlockDate(year) && today <= LocalDate(year + 1, 1, 31)) {
            wm.enqueueUniqueWork(CATCH_UP, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<YearReportReminderWorker>().build())
        }
    }
}
