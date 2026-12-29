package com.xjtu.toolbox.nav

import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

/**
 * 深链、桌面快捷方式、通知存的都是路由字符串，换成 miuix-nav 以后要靠 [appRouteOf] 解析回来。
 * 这里把「字符串 → 对象 → 字符串」来回一圈钉死，尤其是三种带参数的写法。
 */
class AppRouteTest {
    @Test
    fun faceCheckInHasItsOwnAuthenticatedRoute() {
        assertEquals(AppRoute.FaceCheckIn, appRouteOf("face_check_in"))
        assertEquals(com.xjtu.toolbox.auth.LoginType.ATTENDANCE, AppRoute.FaceCheckIn.loginType)
        assertNull(XjtuDeepLink.linkFor(AppRoute.FaceCheckIn))
        assertNull(appRouteOf("face_check_in?url=https://example.org"))
    }

    @Test
    fun lmsInternalNotificationTargetsRoundTrip() {
        listOf(
            AppRoute.Lms(7, -42), AppRoute.Lms(7, bulletinId = 42),
            AppRoute.Lms(bulletinId = 42), AppRoute.Lms(messages = true),
        ).forEach { route ->
            assertEquals(route, appRouteOf(route.id))
            assertNull(XjtuDeepLink.linkFor(route))
        }
        assertEquals(AppRoute.Lms(messages = true), appRouteOf("lms?courseId=0&bulletinId=42"))
        assertEquals(AppRoute.Lms(messages = true), appRouteOf("lms?courseId=abc&bulletinId=42"))
        assertEquals(AppRoute.Lms(7), appRouteOf("lms?courseId=7&activityId=-2147483648"))
    }

    @Test
    fun `在读证明保留工作流参数并复用电子凭证认证`() {
        com.xjtu.toolbox.home.EnrollmentCertificate.entries.forEach { certificate ->
            val route = AppRoute.Browser(certificate.url)
            assertEquals(route, appRouteOf(route.id))
            assertEquals(com.xjtu.toolbox.auth.LoginType.DZPZ, route.loginType)
        }
        assertNull(AppRoute.Browser("https://dzpz.xjtu.edu.cn.example.org/").loginType)
    }

    @Test
    fun `本地 PDF 阅读不要登录且来回一致，全文库的书仍要登录`() {
        val local = AppRoute.Jiaocai1Reader("local:0123abcd", "讲义")
        assertNull(local.loginType)
        assertEquals(local, appRouteOf(local.id))
        assertEquals(com.xjtu.toolbox.auth.LoginType.JIAOCAI, AppRoute.Jiaocai1Reader("12345", "高数").loginType)
    }

    @Test
    fun `无参数路由来回一致`() {
        listOf(AppRoute.Main, AppRoute.Settings, AppRoute.Jiaocai1, AppRoute.Match, AppRoute.Game2048, AppRoute.QrScan, AppRoute.OfficialServices, AppRoute.SchoolLinks).forEach { route ->
            assertEquals(route, appRouteOf(route.id))
        }
    }

    /** 学校链接入口（#1056）：external 随路由字符串来回，且不走 dzpz 的登录门禁。 */
    @Test
    fun `学校链接浏览器路由保留 external 标记`() {
        val url = "https://jwxt.xjtu.edu.cn/cjcx?xq=2025-2026-1#top"
        val external = AppRoute.Browser(url, external = true)
        assertEquals(external, appRouteOf(external.id))
        assertTrue(external.id.contains("&external=1"))
        assertNotEquals(external.id, AppRoute.Browser(url).id)
        // 旧的 browser?url=… 字符串解析出来仍是应用内入口（external = false）
        assertEquals(AppRoute.Browser(url, external = false), appRouteOf(AppRoute.Browser(url).id))
        // 外部学校链接即使落在电子凭证平台也不先等 dzpz 登录门禁；应用内入口照旧
        assertNull(AppRoute.Browser("https://dzpz.xjtu.edu.cn/", external = true).loginType)
        assertEquals(com.xjtu.toolbox.auth.LoginType.DZPZ, AppRoute.Browser("https://dzpz.xjtu.edu.cn/").loginType)
        // 服务目录里有「学校链接」独立入口（不是设置页里的一行）
        val service = com.xjtu.toolbox.home.AppServices.all.firstOrNull { it.route == AppRoute.SchoolLinks }
        assertTrue(service != null && service.showOnHome)
    }

    @Test
    fun `校园地图带着地点来回一致`() {
        assertEquals(AppRoute.CampusMap(), appRouteOf("campus_map"))
        assertEquals(AppRoute.CampusMap("主楼A-403"), appRouteOf(AppRoute.CampusMap("主楼A-403").id))
    }

    @Test
    fun `社区帖子编号来回一致`() {
        assertEquals(AppRoute.CommunityPost(42), appRouteOf(AppRoute.CommunityPost(42).id))
        assertNull(appRouteOf("community/0"))
        assertNull(appRouteOf("community/abc"))
    }

    @Test
    fun `思源学堂带不带课程号都认`() {
        assertEquals(AppRoute.Lms(null), appRouteOf("lms"))
        assertEquals(AppRoute.Lms(123), appRouteOf("lms?courseId=123"))
        assertEquals("lms?courseId=123", AppRoute.Lms(123).id)
        // 并存期「新思源」存下的 id 落到思源学堂
        assertEquals(AppRoute.Lms(), appRouteOf("lms_new"))
        assertEquals(AppRoute.Lms(7, 42), appRouteOf("lms_new?courseId=7&activityId=42"))
    }

    @Test
    fun `浏览器链接里的特殊字符来回不走样`() {
        val url = "https://example.com/a?b=1&c=中文#frag"
        val route = appRouteOf(AppRoute.Browser(url).id)
        assertEquals(AppRoute.Browser(url), route)
        assertEquals(AppRoute.Browser(""), appRouteOf("browser"))
    }

    @Test
    fun `教材阅读器的书号和书名`() {
        val id = AppRoute.Jiaocai1Reader("12345", "高等数学（第七版）上册").id
        assertEquals(AppRoute.Jiaocai1Reader("12345", "高等数学（第七版）上册"), appRouteOf(id))
        assertNull(appRouteOf("jiaocai1_reader/"))
    }

    @Test
    fun `公告详情把标题正文链接随路由带走`() {
        val route = AppRoute.NoticeDetail(
            noticeId = "notice-1",
            level = "warn",
            title = "校园网维护通知",
            body = "10 月 2 日 0:00-6:00 断网，影响 & 全部宿舍区。\n请提前保存。",
            url = "https://example.com/a?b=1&c=中文",
        )
        assertEquals(route, appRouteOf(route.id))
        // body / url 为空时不写进 id，解析回来是默认值
        val brief = AppRoute.NoticeDetail(noticeId = "notice-2", level = "info", title = "短公告")
        assertEquals(brief, appRouteOf(brief.id))
        assertNull(appRouteOf("notice_detail/"))
    }

    @Test
    fun `返回栈能序列化再读回来`() {
        // miuix-nav 用 kotlinx.serialization 把返回栈存进 rememberSaveable，切到后台时才触发；
        // 这里提前在单测里走一遍，插件没生效或者哪个路由漏了 @Serializable 会在这里就挂。
        val stack = listOf(
            AppRoute.Main, AppRoute.Settings, AppRoute.Lms(7),
            AppRoute.Browser("https://a.b/?c=中"), AppRoute.Jiaocai1Reader("1", "书"),
            AppRoute.DownloadManager(focusFileUri = "content://media/external/downloads/42"),
        )
        val ser = kotlinx.serialization.serializer<List<AppRoute>>()
        val json = kotlinx.serialization.json.Json.encodeToString(ser, stack)
        assertEquals(stack, kotlinx.serialization.json.Json.decodeFromString(ser, json))
    }

    @Test
    fun `旧返回栈和快捷方式还能打开下载管理`() {
        val previous = """{"type":"com.xjtu.toolbox.nav.AppRoute.DownloadManager"}"""
        val restored = kotlinx.serialization.json.Json.decodeFromString(AppRoute.serializer(), previous)
        assertEquals(AppRoute.DownloadManager(), restored)
        assertEquals(restored, appRouteOf("download_manager"))
    }

    @Test
    fun `下载管理路由保留 focusFileUri 且固定持久化 ID`() {
        val fileUri = "file://docs/storage/Users/currentUser/Download/课件%201.pdf"
        val focused = AppRoute.DownloadManager(focusFileUri = fileUri)
        val emptyFocus = AppRoute.DownloadManager(focusFileUri = "")
        val plain = AppRoute.DownloadManager()

        assertEquals("download_manager", focused.id)
        assertEquals("download_manager", emptyFocus.id)
        assertEquals("download_manager", plain.id)
        assertNotEquals(plain, focused)
        assertNotEquals(plain, emptyFocus)
        assertEquals(plain, appRouteOf("download_manager"))

        val json = kotlinx.serialization.json.Json
        assertEquals(focused, json.decodeFromString(AppRoute.serializer(), json.encodeToString(AppRoute.serializer(), focused)))
        assertEquals(emptyFocus, json.decodeFromString(AppRoute.serializer(), json.encodeToString(AppRoute.serializer(), emptyFocus)))
        assertNull(json.decodeFromString(AppRoute.serializer(), json.encodeToString(AppRoute.serializer(), plain)).let {
            (it as AppRoute.DownloadManager).focusFileUri
        })
    }

    @Test
    fun `不认识的字符串返回 null 而不是抛异常`() {
        assertNull(appRouteOf("no_such_route"))
        assertNull(appRouteOf(""))
    }

    @Test
    fun `持久化过的字符串 ID 一个都不能变`() {
        // 服务表、首页统计、深链、快捷方式、小组件都存了这些字符串，改了老用户的数据就对不上
        assertEquals("new_attendance", AppRoute.Attendance.id)
        assertEquals("schedule_match", AppRoute.Match.id)
        assertEquals("payment_code", AppRoute.PaymentCode.id)
        assertEquals(AppRoute.PaymentCode, appRouteOf("payment_code"))
        assertEquals(AppRoute.Agent, appRouteOf("agent"))
    }
}
