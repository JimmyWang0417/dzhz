package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.Serializable

/** 存档卡片展示用的轻量元信息（主称号 + 一行摘要）。 */
@Serializable
data class TermReportMeta(
    val title: String,
    val summary: String = "",
    val updatedAt: Long = 0L,
    /** 生成时这学期的成绩出齐没有：没出齐的存档，等成绩出齐后打开会自动重算成完整的一份。 */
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

/**
 * 生成过的学期总结，存成 HTML（目录由 [TermReportEnv.reports] 给，换包清缓存不会丢），按账号分目录。
 * 存的是成品页面而不是数据，以后改了模板或数据结构，旧总结照样能打开。
 */
object TermReportStore {
    private fun dir(env: TermReportEnv) = env.reports(AccountContext.activeAccountId)

    /** [meta] 存称号与摘要给往期列表展示。 */
    fun save(env: TermReportEnv, code: String, html: String, meta: TermReportMeta? = null) {
        val d = dir(env)
        d.write("$code.html", html)
        // 旧版本还另存过一份给小岱的纯文本摘要，这里顺手清掉
        d.delete("$code.txt")
        if (meta != null) {
            runCatching { d.write("$code.meta.json", AppJson.encodeToString(meta)) }
        }
    }

    fun meta(env: TermReportEnv, code: String): TermReportMeta? =
        runCatching { dir(env).read("$code.meta.json")?.let { AppJson.decodeFromString<TermReportMeta>(it) } }.getOrNull()

    fun load(env: TermReportEnv, code: String): String? =
        dir(env).read("$code.html")

    /** 存过的学期码，新的在前。 */
    fun codes(env: TermReportEnv): List<String> =
        dir(env).pages().sortedDescending()
}

/** 这一层里存着的网页，去掉后缀。 */
private fun ReportFiles.pages(): List<String> = names().filter { it.endsWith(".html") }.map { it.removeSuffix(".html") }

/** 生成过的年度总结：和学期总结同一个目录下的 `year/` 子目录，按年份存。 */
object YearReportStore {
    private fun dir(env: TermReportEnv, account: String? = AccountContext.activeAccountId) = env.reports(account).folder("year")

    /** [account]：开始生成时的账号。生成到一半切了账号，也写回原账号的目录，不覆盖新账号同一年的存档。 */
    fun save(env: TermReportEnv, account: String?, year: Int, html: String) {
        dir(env, account).write("$year.html", html)
    }

    fun load(env: TermReportEnv, year: Int): String? = dir(env).read("$year.html")

    /** 存过的年份，新的在前。 */
    fun years(env: TermReportEnv): List<Int> =
        dir(env).pages().mapNotNull { it.toIntOrNull() }.sortedDescending()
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
