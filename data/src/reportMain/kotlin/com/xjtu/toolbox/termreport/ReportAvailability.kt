// l10n-ignore-file — 现有报告里的缺失项名称与补齐键的对应表。
package com.xjtu.toolbox.termreport

internal object ReportFillKey {
    const val SCHEDULE = "schedule"
    const val ATTENDANCE = "attendance"
    const val GRADES = "grades"
    const val CARD = "card"
    const val FITNESS = "fitness"
    val KEYS = listOf(SCHEDULE, ATTENDANCE, GRADES, CARD, FITNESS)
}

/** [UNAVAILABLE]：学校那边就没有这块（如新考勤系统里没有这个学期），记下来以后不再拉、也不提示去加载。 */
enum class FillState {
    WAITING, RUNNING, DONE, SKIPPED,
    /** 学校明确没有，记下来以后不再问。 */
    UNAVAILABLE,
    /** 查到了，只是暂时还没有（成绩没出、体测没录）：下次照样再问。 */
    EMPTY,
    FAILED;

    /** 问到了学校的答复，不管有没有东西；其余都是没取到。 */
    val answered get() = this == DONE || this == UNAVAILABLE || this == EMPTY
}

internal val unavailableStore get() = com.xjtu.toolbox.platform.keyValueStore("term_report_unavailable")
internal fun unavailableKey(account: String?, code: String, key: String) = "${account.orEmpty()}|$code|$key"

/** 这学期确认拿不到的几块（按补齐步骤的键）。 */
fun unavailableBlocks(account: String?, code: String): Set<String> =
    ReportFillKey.KEYS.filterTo(HashSet()) { key ->
        // 兼容旧版误记为永久不可用的体测结果。
        key != ReportFillKey.FITNESS && unavailableStore.getString(unavailableKey(account, code, key)) != null
    }

/** 总结里「还没读到 X」的 X → 补齐步骤的 key。 */
val MISSING_LABEL_KEYS = mapOf(
    "课表" to ReportFillKey.SCHEDULE, "考勤" to ReportFillKey.ATTENDANCE, "成绩" to ReportFillKey.GRADES,
    "校园卡" to ReportFillKey.CARD, "体测" to ReportFillKey.FITNESS,
)

data class FillStep(val key: String, val label: String, val state: FillState = FillState.WAITING, val note: String = "")

/** 一条待发的总结提醒，发出后由共享流程调用 commit。 */
class ReportReminder(val title: String, val text: String, val commit: () -> Unit)
