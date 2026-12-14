package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.card.CampusCardStore
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.emptyroom.EmptyRoomStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.yellowpage.YellowPageSource
import com.xjtu.toolbox.zyxf.ZyxfSaver

/**
 * 小岱工具层（[AgentToolRegistry]）要的「这一端有什么」：会话、缓存、存储与那几处只能各端自己做的事
 * （读文档、存文件、系统分享以外的落盘、小组件刷新）。取数与格式化都在 [AgentToolRegistry]，两端共用。
 */
interface AgentToolEnv {

    val sessionManager: SessionManager?

    /** 当前登录的账号（学号 / 手机号）；没登录是空串。 */
    val activeUsername: String

    val accountType: AccountType

    /** 课表族 JSON 缓存（也存各工具最近一次的成功结果，联网失败时兜底）。 */
    val cache: ScheduleCacheStore

    /** 自建日程的存储（写日程、读课表时合并用）。 */
    val customCourses: CustomCourseStore

    /** 校园卡页那份快照的存储；null = 这一端不缓存。 */
    val cardStore: CampusCardStore?

    /** 空教室的落盘缓存；null = 这一端不缓存。 */
    val emptyRoomStore: EmptyRoomStore?

    fun yellowPage(): YellowPageSource

    /** 本机记着的昵称。 */
    fun nickname(): String?

    /** 校园卡快照里的持卡人信息（姓名、学院）。 */
    fun cardInfo(): CardInfo?

    /** 一网通办里的 (姓名, 学院)；这一端没有这条通路时 null。 */
    suspend fun ywtbIdentity(site: SiteSession): Pair<String, String>?

    /** 学籍档案（学院、书院、专业、班级、校区、辅导员……）写成画像里的行；这一端没有档案时空表。[collegeKnown] 为 true 就不再补学院。 */
    fun profileLines(collegeKnown: Boolean): List<String>

    /** 辅导员、班主任的电话和办公室（学籍档案里的）。不进系统提示，模型要用时经 `advisor_contact` 现取。 */
    fun advisorContacts(): List<String> = emptyList()

    /** 通知按身份挑来源用的学籍档案里的学院、书院；没有档案时 null。 */
    fun profileOrgs(): Pair<String?, String?>

    /** 学籍档案里的校区；没有档案时 null。 */
    fun profileCampus(): String? = null

    /** 此刻位置（WGS-84 纬度、经度）；这一端不能定位、没授权或没定到时 null。 */
    suspend fun locate(): Pair<Double, Double>? = null

    /** 文档里 PDF 与图片的读法（其余格式共用）。 */
    val docBackend: AgentDocBackend

    /** 学辅资料的落盘（下载目录）。 */
    val zyxfSaver: ZyxfSaver

    /** 把字节存进下载目录并登记，返回引用；失败 null。 */
    fun saveDownload(name: String, bytes: ByteArray): String?

    /** 图书馆平面图：这一端有磁盘缓存就走缓存，没有就直接取。 */
    suspend fun planImage(name: String, download: suspend (String) -> ByteArray?): ByteArray? = download(name)

    /** 这一端打不打得开这个页面（打不开的 open_page 当作没有）。 */
    fun canOpen(route: AppRoute): Boolean = true

    /** 系统日历里 [from]..[to] 的日程；用户没允许小岱读、或这一端没有系统日历时空表。 */
    suspend fun systemCalendar(from: kotlin.time.Instant, to: kotlin.time.Instant): List<com.xjtu.toolbox.schedule.SystemCalendarEvent> = emptyList()

    /** 写入自建日程后：刷新这一端依赖它的东西（小组件、系统提醒排程）。 */
    fun onScheduleEventAdded() {}
}
