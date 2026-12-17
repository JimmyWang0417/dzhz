package com.xjtu.toolbox.termreport

interface ReportPageEnv : ReportFillEnv {
    val calendar: TermReportCalendar

    fun termArchive(account: String? = reportAccountId): ReportArchive

    fun yearArchive(account: String? = reportAccountId): ReportArchive
}
