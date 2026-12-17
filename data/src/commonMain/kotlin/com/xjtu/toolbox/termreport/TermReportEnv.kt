package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.datetime.LocalDate
import java.io.File

/** 学籍里的年级（入学年份，如 2023）和学制年数（4、5、8…）。 */
data class StudentYears(val grade: Int, val schoolingYears: Int)

/** 学期总结里一次专业变化的原始记录：何时第一次见到、专业、学院。 */
data class TermMajorRecord(val at: Long, val profession: String, val department: String = "")

/**
 * 学期总结取数时「这一端有什么」：手机读 DataCache / Room / 后台会话，桌面读键值缓存与登录会话。
 * 取数、统计与 HTML 都在 `:data`，两端共用，只有这几处落点不同。
 */
interface TermReportEnv {

    /** 该账号的 JSON 缓存：课表、考试、成绩、补齐时存下的整学期校园卡流水都在里面。 */
    fun cache(account: String?): ScheduleCacheStore

    /** 存放生成过的总结（HTML）的目录。 */
    fun reportsDir(account: String?): File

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

    /** 后台可用的站点会话：没登录或需要验证时为 null，补齐就跳过这一项。 */
    suspend fun site(type: LoginType): SiteSession?

    suspend fun manager(): SessionManager?

    /** 本机存的年级、学制（智慧社区档案或个人档案页的公开字段）；这一端没有就 null。 */
    fun studentYears(account: String?): StudentYears? = null

    /** 学籍里的出生日期；读不到（桌面、serve、没拉过个人资料）是 null，报告就不提生日。 */
    fun birthday(account: String?): LocalDate? = null

    /** 本机没有时静默现拉一次（不发验证码、不弹窗）；拉不到 null。 */
    suspend fun refreshStudentYears(account: String?): StudentYears? = null
}
