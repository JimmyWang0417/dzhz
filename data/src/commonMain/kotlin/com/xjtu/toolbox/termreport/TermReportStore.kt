package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.account.AccountContext
import java.io.File

private class FileReportDocuments(private val directory: File) : ReportDocuments {
    override fun read(name: String): String? = File(directory, name).takeIf { it.isFile }?.readText()

    override fun write(name: String, content: String) {
        directory.mkdirs()
        File(directory, name).writeText(content)
    }

    override fun remove(name: String) {
        File(directory, name).delete()
    }

    override fun names(): Set<String> = directory.list()?.toSet().orEmpty()
}

object TermReportStore {
    private fun archive(env: TermReportEnv) =
        ReportArchive(FileReportDocuments(env.reportsDir(AccountContext.activeAccountId)))

    fun save(env: TermReportEnv, code: String, html: String, meta: TermReportMeta? = null) =
        archive(env).saveTerm(code, html, meta)

    fun meta(env: TermReportEnv, code: String): TermReportMeta? = meta(env, AccountContext.activeAccountId, code)

    internal fun meta(env: TermReportEnv, account: String?, code: String): TermReportMeta? =
        ReportArchive(FileReportDocuments(env.reportsDir(account))).termMeta(code)

    fun load(env: TermReportEnv, code: String): String? = archive(env).loadTerm(code)

    fun codes(env: TermReportEnv): List<String> = archive(env).termCodes()
}

object YearReportStore {
    private fun archive(env: TermReportEnv, account: String? = AccountContext.activeAccountId) =
        ReportArchive(FileReportDocuments(File(env.reportsDir(account), "year")))

    /** 始终使用开始生成时的账号分区。 */
    fun save(env: TermReportEnv, account: String?, year: Int, html: String) = archive(env, account).saveYear(year, html)

    fun load(env: TermReportEnv, year: Int): String? = archive(env).loadYear(year)

    fun years(env: TermReportEnv): List<Int> = archive(env).years()
}

/** 「2025-2026-1」→「2025-2026 第一学期」。 */
fun termLabel(code: String): String {
    val year = code.substringBeforeLast('-')
    return when (code.substringAfterLast('-')) {
        "1" -> "$year 第一学期"
        "2" -> "$year 第二学期"
        "3" -> "$year 小学期"
        else -> code
    }
}
