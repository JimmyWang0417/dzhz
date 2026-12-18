package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock

/**
 * 「日程里出现过的课名」这张小表。
 *
 * 收纳里给自建待办挑颜色时，快捷色片要的是**日程里看得见的那些颜色**：用户给课程挑的
 * 自选色，加上没挑过的课按课名哈希算出来的默认色。只列自选色会漏掉后者，而日程里明明
 * 看得见它们 —— 所以把课名记下来，颜色怎么算交给 designsystem 的 `CourseColors`。
 *
 * 记两处，都只在真实数据到手时：
 * - 读到课表缓存时（[ScheduleCache.readCourses]：首页统计、日程页、屁岱都走它）；
 * - 用户加 / 改自建日程时（日程页的 `ScheduleViewModel`；自建日程不在课表缓存里）。
 *
 * 只增不减（上限 200 个课名），跨学期留着 —— 换回去还能接着挑同几个色。
 * 按账号分开存（`course_colors_seen<账号后缀>`），和 `course_colors` 同一个规矩。
 */
object ScheduleColorSeen {
    fun names(): List<String> = CourseColorOwner.current().names()
    fun note(courses: Collection<String>) = CourseColorOwner.current().note(courses)
}

/** Capture the destination before reading a timetable or opening a picker. */
class CourseColorOwner(accountId: String?, private val isCurrent: () -> Boolean) {
    private val suffix = AccountContext.scheduleSuffix(accountId)

    companion object {
        private const val LIMIT = 200
        private const val KEY = "names"
        private val lock = Any()

        fun current(): CourseColorOwner {
            val epoch = AccountContext.switchEpoch
            val account = AccountContext.activeAccountId
            return CourseColorOwner(account) {
                epoch == AccountContext.switchEpoch && account == AccountContext.activeAccountId
            }
        }

        fun clearAccount(accountId: String) = synchronizedBlock(lock) {
            require(accountId.isNotEmpty())
            val suffix = AccountContext.scheduleSuffix(accountId)
            keyValueStore("course_colors_seen$suffix").clear()
            keyValueStore("course_colors$suffix").clear()
        }
    }

    private fun readNames() = keyValueStore("course_colors_seen$suffix")
        .getString(KEY)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    fun names(): List<String> = if (isCurrent()) readNames().takeIf { isCurrent() }.orEmpty() else emptyList()

    fun note(courses: Collection<String>) {
        val clean = courses.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (clean.isEmpty()) return
        synchronizedBlock(lock) {
            if (!isCurrent()) return@synchronizedBlock
            val before = readNames()
            val fresh = clean.filterNot { it in before }
            if (fresh.isNotEmpty() && isCurrent()) {
                keyValueStore("course_colors_seen$suffix").putString(KEY, (before + fresh).takeLast(LIMIT).joinToString("\n"))
            }
        }
    }

    fun saveColor(name: String, argb: Int?): Boolean = synchronizedBlock(lock) {
        if (!isCurrent()) return@synchronizedBlock false
        val store = keyValueStore("course_colors$suffix")
        if (argb == null) store.remove(name.trim()) else store.putInt(name.trim(), argb)
        true
    }
}
