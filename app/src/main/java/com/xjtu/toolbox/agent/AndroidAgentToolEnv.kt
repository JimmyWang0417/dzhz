// l10n-ignore-file (LLM agent tool output formatted for model)
package com.xjtu.toolbox.agent

import android.content.Context
import android.webkit.MimeTypeMap
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.card.CampusCardCache
import com.xjtu.toolbox.card.CampusCardStore
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.card.appCampusCardStore
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.emptyroom.EmptyRoomCache
import com.xjtu.toolbox.emptyroom.EmptyRoomStore
import com.xjtu.toolbox.hello.HelloProfileStore
import com.xjtu.toolbox.lms.LmsDownloadStore
import com.xjtu.toolbox.library.libraryPlanCache
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.RoomCustomCourseStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.yellowpage.YellowPageSource
import com.xjtu.toolbox.yellowpage.appYellowPageApi
import com.xjtu.toolbox.ywtb.YwtbApi
import com.xjtu.toolbox.zyxf.AndroidZyxfSaver
import com.xjtu.toolbox.zyxf.ZyxfSaver

/** 小岱工具层在 Android 上的落点：DataCache、Room、学籍档案、公共 Downloads 与小组件。 */
class AndroidAgentToolEnv(
    context: Context,
    private val loginState: AppLoginState,
    account: String? = AccountContext.activeAccountId,
) : AgentToolEnv {

    private val context = context.applicationContext

    override val sessionManager: SessionManager? get() = loginState.sessionManager

    override val activeUsername: String get() = loginState.activeUsername

    /** 当前登录账号的身份（随切账号、学校识别更新），不是不分账号的旧偏好。 */
    override val accountType: AccountType
        get() = loginState.accountType

    // DataCache 构造时绑账号：换账号必须重建，否则工具读写的是旧账号缓存（见 AgentViewModel）。
    override val cache: ScheduleCacheStore = DataCache(this.context, account)

    override val customCourses: CustomCourseStore = RoomCustomCourseStore(AppDatabase.getInstance(this.context).customCourseDao())

    override val cardStore: CampusCardStore get() = appCampusCardStore(context)

    override val emptyRoomStore: EmptyRoomStore get() = EmptyRoomCache(context)

    override fun yellowPage(): YellowPageSource = appYellowPageApi(context)

    override fun nickname(): String? = CredentialStore(context).loadNickname()

    override fun cardInfo(): CardInfo? = CampusCardCache.load(context)?.cardInfo

    override suspend fun ywtbIdentity(site: SiteSession): Pair<String, String>? =
        YwtbApi(site).getUserInfo()?.let { it.userName to it.organizationName }

    override fun profileLines(collegeKnown: Boolean): List<String> {
        val p = HelloProfileStore.cached(context)?.takeIf { it.hasContent() } ?: return emptyList()
        return buildList {
            if (!collegeKnown) p.departmentName.takeIf { it.isNotBlank() }?.let { add("- 学院：$it") }
            p.academyName.takeIf { it.isNotBlank() }?.let { add("- 书院：$it") }
            p.professionName.takeIf { it.isNotBlank() }?.let { add("- 专业：$it") }
            p.className.takeIf { it.isNotBlank() }?.let { add("- 班级：$it") }
            p.campusName.takeIf { it.isNotBlank() }?.let { add("- 校区：$it") }
            if (p.grade > 0) add("- 年级：${p.grade} 级")
            // 系统提示每段对话都发给服务商：辅导员、班主任只带名字，电话、办公室要用时经学生资料工具（逐次确认）读
            if (p.counselorName.isNotBlank()) add("- 辅导员：${p.counselorName}")
            if (p.classTeacherName.isNotBlank()) add("- 班主任：${p.classTeacherName}")
        }
    }

    // 请假、证明、心情不好时最该找的人；「我辅导员电话多少」黄页里查不到
    override fun advisorContacts(): List<String> {
        val p = HelloProfileStore.cached(context) ?: return emptyList()
        return buildList {
            if (p.counselorName.isNotBlank()) {
                val office = p.counselorOffice.takeIf { it.isNotBlank() }?.let { "办公室：$it" }
                add("辅导员：" + listOfNotNull(p.counselorName, p.counselorPhone, office).filter { it.isNotBlank() }.joinToString("｜"))
            }
            if (p.classTeacherName.isNotBlank()) {
                add("班主任：" + listOf(p.classTeacherName, p.classTeacherPhone).filter { it.isNotBlank() }.joinToString("｜"))
            }
        }
    }

    override fun profileOrgs(): Pair<String?, String?> {
        val p = HelloProfileStore.cached(context)
        return p?.departmentName to p?.academyName
    }

    override fun profileCampus(): String? = HelloProfileStore.cached(context)?.campusName?.takeIf { it.isNotBlank() }

    override suspend fun locate(): Pair<Double, Double>? = AgentLocation.current(context)

    override val docBackend: AgentDocBackend = AndroidDocBackend(this.context)

    override val zyxfSaver: ZyxfSaver = AndroidZyxfSaver(this.context)

    override fun saveDownload(name: String, bytes: ByteArray): String? {
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(AgentDocReader.ext(name)).orEmpty()
        return LmsDownloadStore.saveBytes(context, name, mime, bytes, LmsDownloadStore.CATEGORY_LMS)
    }

    override suspend fun planImage(name: String, download: suspend (String) -> ByteArray?): ByteArray? =
        libraryPlanCache(context.cacheDir).get(name, download)

    override suspend fun systemCalendar(from: kotlin.time.Instant, to: kotlin.time.Instant) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (com.xjtu.toolbox.calendar.SystemCalendar.shareWithAgent(context)) {
                com.xjtu.toolbox.calendar.SystemCalendar.events(context, from, to)
            } else {
                emptyList()
            }
        }

    override fun onScheduleEventAdded() {
        // 日程页经 Room 的 Flow 自动刷新；桌面小组件得单独叫一声
        com.xjtu.toolbox.widget.ScheduleWidgetUpdater.requestUpdate(context)
        com.xjtu.toolbox.notification.DynamicScheduleScheduler.requestRefresh(context)
    }
}
