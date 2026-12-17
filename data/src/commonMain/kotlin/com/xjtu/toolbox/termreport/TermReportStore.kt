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
    internal fun archive(env: TermReportEnv, account: String? = AccountContext.activeAccountId) =
        ReportArchive(FileReportDocuments(env.reportsDir(account)))

    fun save(env: TermReportEnv, code: String, html: String, meta: TermReportMeta? = null) =
        archive(env).saveTerm(code, html, meta)

    fun meta(env: TermReportEnv, code: String): TermReportMeta? = archive(env).termMeta(code)

    fun load(env: TermReportEnv, code: String): String? = archive(env).loadTerm(code)

    fun codes(env: TermReportEnv): List<String> = archive(env).termCodes()
}

object YearReportStore {
    internal fun archive(env: TermReportEnv, account: String? = AccountContext.activeAccountId) =
        ReportArchive(FileReportDocuments(File(env.reportsDir(account), "year")))

    /** 始终使用开始生成时的账号分区。 */
    fun save(env: TermReportEnv, account: String?, year: Int, html: String) = archive(env, account).saveYear(year, html)

    fun load(env: TermReportEnv, year: Int): String? = archive(env).loadYear(year)

    fun years(env: TermReportEnv): List<Int> = archive(env).years()
}
