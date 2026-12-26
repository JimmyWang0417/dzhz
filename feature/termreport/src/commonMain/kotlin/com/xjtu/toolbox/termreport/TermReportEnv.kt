package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.attendance.AttendanceApi
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.datetime.LocalDate

/** 学籍里的年级（入学年份，如 2023）和学制年数（4、5、8…）。 */
data class StudentYears(val grade: Int, val schoolingYears: Int)

/** 学期总结里一次专业变化的原始记录：何时第一次见到、专业、学院。 */
data class TermMajorRecord(val at: Long, val profession: String, val department: String = "")

/** 放存档的一个目录。读不到返回 null；写的时候目录不存在要自己建。 */
interface ReportFiles {
    fun read(name: String): String?
    fun write(name: String, text: String)
    fun delete(name: String)

    /** 这一层的文件名，不含子目录。 */
    fun names(): List<String>

    /** 下一层目录。 */
    fun folder(name: String): ReportFiles
}

/**
 * 学期总结取数时「这一端有什么」：手机读自己的缓存、数据库和后台会话，桌面读键值缓存与登录会话。
 * 统计、文案和网页都在这个模块里，各端共用，只有这几处落点不同。
 *
 * 「联网取数」那几个都一样：没登录、或登录要用户输验证码时返回 null，补齐就跳过这一项；取的时候出错照常抛。
 */
interface TermReportEnv {

    /** 该账号的 JSON 缓存：课表、考试、成绩、补齐时存下的整学期校园卡流水都在里面。 */
    fun cache(account: String?): ScheduleCacheStore

    /** 存放生成过的总结（HTML）的目录，按账号分开。不能放在系统会清的缓存目录里。 */
    fun reports(account: String?): ReportFiles

    /** 这个学期里自建的日程条数。 */
    suspend fun customCourseCount(account: String?, termCode: String): Int

    /** 体测摘要（没取过为 null）；补齐时 [saveFitness] 写进去。 */
    fun fitness(account: String?): HomeStat?

    fun saveFitness(stat: HomeStat, account: String?)

    /** 本机第一次装上的日期；拿不到为 null。 */
    fun installDate(): LocalDate?

    fun majorHistory(account: String?): List<TermMajorRecord>

    /** 校园卡页那份快照（可能只有最近几页）；这一端没有就 null。 */
    suspend fun cardSnapshot(account: String?): CampusCardSnapshot?

    /** 联网取数：教务的课表、学分、开学日期。 */
    suspend fun jwxt(): JwxtScheduleSource?

    /** 用 [jwxt] 把 [termCode] 的课表取回来写进 [cache]。[isCurrent] 变成 false（切了账号）就别再写。 */
    suspend fun cacheSchedule(jwxt: JwxtScheduleSource, cache: ScheduleCacheStore, termCode: String, isCurrent: () -> Boolean)

    /** 联网取数：考勤。 */
    suspend fun attendance(): AttendanceApi?

    /**
     * 联网取数：全部学期的成绩。
     * 和成绩页一样要换上教务的精确总评（等级制也有具体分），否则会把成绩页存的精确分覆盖掉。
     */
    suspend fun scores(): List<TermScore>?

    /** 联网取数：校园卡流水。 */
    suspend fun campusCard(): CampusCardSource?

    /** 联网取数：体测成绩。 */
    suspend fun fitnessSource(): FitnessSource?

    /** 本机存的年级、学制（智慧社区档案或个人档案页的公开字段）；这一端没有就 null。 */
    fun studentYears(account: String?): StudentYears? = null

    /** 学籍里的出生日期；读不到（桌面、serve、没拉过个人资料）是 null，报告就不提生日。 */
    fun birthday(account: String?): LocalDate? = null

    /** 本机没有时静默现拉一次（不发验证码、不弹窗）；拉不到 null。 */
    suspend fun refreshStudentYears(account: String?): StudentYears? = null
}
