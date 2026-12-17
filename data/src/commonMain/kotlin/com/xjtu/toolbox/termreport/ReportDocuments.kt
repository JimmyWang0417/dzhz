package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.Serializable

/** 存档卡片展示用的轻量元信息（主称号 + 一行摘要）。 */
@Serializable
data class TermReportMeta(
    val title: String,
    val summary: String = "",
    val updatedAt: Long = 0L,
    /** 生成时成绩是否出齐；后续打开未完整的存档时可以按原流程重算。 */
    val gradesComplete: Boolean = false,
)

internal interface ReportDocuments {
    fun read(name: String): String?
    fun write(name: String, content: String)
    fun remove(name: String)
    fun names(): Set<String>
}

/** 按共享格式维护一份账号目录下的学期或年度成品。 */
internal class ReportArchive(private val documents: ReportDocuments) {
    fun saveTerm(code: String, html: String, meta: TermReportMeta?) {
        documents.write("$code.html", html)
        documents.remove("$code.txt")
        if (meta != null) runCatching { documents.write("$code.meta.json", AppJson.encodeToString(meta)) }
    }

    fun termMeta(code: String): TermReportMeta? = runCatching {
        documents.read("$code.meta.json")?.let { AppJson.decodeFromString<TermReportMeta>(it) }
    }.getOrNull()

    fun loadTerm(code: String): String? = documents.read("$code.html")

    fun termCodes(): List<String> = documents.names().mapNotNull(::htmlName).sortedDescending()

    fun saveYear(year: Int, html: String) = documents.write("$year.html", html)

    fun loadYear(year: Int): String? = documents.read("$year.html")

    fun years(): List<Int> = documents.names().mapNotNull { htmlName(it)?.toIntOrNull() }.sortedDescending()

    private fun htmlName(name: String): String? =
        name.takeIf { it.endsWith(".html") && it.length > ".html".length }?.removeSuffix(".html")
}
