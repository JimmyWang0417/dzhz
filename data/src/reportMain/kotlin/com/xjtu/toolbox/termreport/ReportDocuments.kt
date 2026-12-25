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
    /** 生成时缺了哪几块（学业、花销……）；null 是早先存的，没记。 */
    val missing: List<String>? = null,
) {
    companion object {
        /**
         * 重新生成的这份该不该让位给原来的存档：有哪一块这次没取到（断网、点了跳过、登不上），而原来那份是有的。
         * 查过了、学校那边就没有的不算，不然没有体测的人永远存不进新的。
         * 缓存在更新 App 后会清空，毕业后也登不上学校系统，盖掉就再也补不回来。
         */
        fun keepsOld(exists: Boolean, old: TermReportMeta?, missing: List<String>, steps: List<FillStep>): Boolean =
            exists && steps.filterNot { it.state.answered }.map { it.key }.let { failed ->
                missing.any { MISSING_LABEL_KEYS[it] in failed && it !in old?.missing.orEmpty() }
            }
    }
}

interface ReportDocuments {
    fun read(name: String): String?
    fun write(name: String, content: String)
    fun remove(name: String)
    fun names(): Set<String>
}

/** 按共享格式维护一份账号目录下的学期或年度成品。 */
class ReportArchive(private val documents: ReportDocuments) {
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
