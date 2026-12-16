package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.desktop.jiaocai1.desktopCacheRoot
import com.xjtu.toolbox.iclassface.AppIclassfaceSource
import com.xjtu.toolbox.iclassface.IclassfaceFakeUpstream
import com.xjtu.toolbox.jiaocai.AppJiaocaiSource
import com.xjtu.toolbox.jiaocai1.AppJiaocai1Source
import com.xjtu.toolbox.jiaocai1.Jiaocai1FakeUpstream
import com.xjtu.toolbox.jiaocai1.Jiaocai1FakeUpstream.Companion.BOOK_TITLE
import com.xjtu.toolbox.jiaocai1.Jiaocai1FakeUpstream.Companion.SSNO
import com.xjtu.toolbox.jiaocai1.Jiaocai1SearchField
import com.xjtu.toolbox.jwapp.AppJwappScoreSource
import com.xjtu.toolbox.jwapp.JwappFakeUpstream
import com.xjtu.toolbox.jwapp.ScoreSource
import com.xjtu.toolbox.jwxt.JwxtFakeUpstream
import com.xjtu.toolbox.lms.AppLmsSource
import com.xjtu.toolbox.lms.LmsFakeUpstream
import com.xjtu.toolbox.desktop.lms.DesktopLmsSaver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * 站点在桌面端的装配验收（参数化）：同一条主干——真登录 → 路由进门那条路（`ensureSession`）按需建会话
 * → 会话真的建起来——对 iclassface / jiaocai / jiaocai1 / jwapp / lms 各跑一遍，
 * 每个站点各自的取数断言在 [SiteCase.verify] 里。
 */
@RunWith(Parameterized::class)
class DesktopAuthSiteLoginJvmTest(private val case: SiteCase) {

    class SiteCase(
        val name: String,
        val siteKey: String,
        val verify: (site: SiteSession, auth: DesktopAuth, fake: FakeCampusProxy) -> Unit,
    ) {
        override fun toString(): String = name
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun cases(): List<SiteCase> = listOf(
            SiteCase("iclassface", DesktopAuth.ICLASSFACE_SITE_KEY) { site, _, fake -> verifyIclassface(site, fake) },
            SiteCase("jiaocai", DesktopAuth.JIAOCAI_SITE_KEY) { site, _, fake -> verifyJiaocai(site, fake) },
            SiteCase("jiaocai1", DesktopAuth.JIAOCAI_SITE_KEY) { site, _, fake -> verifyJiaocai1(site, fake) },
            SiteCase("jwapp", DesktopAuth.JWAPP_SITE_KEY) { _, auth, fake -> verifyJwapp(auth, fake) },
            SiteCase("lms", DesktopAuth.LMS_SITE_KEY) { site, _, _ -> verifyLms(site) },
        )

        private fun verifyIclassface(site: SiteSession, fake: FakeCampusProxy) {
            assertTrue(fake.iclassface.orgCallbacks.get() > 0, "应当经过开放平台 authorizesw 那一跳")

            val source = AppIclassfaceSource(site)
            val records = runBlocking { source.fetchRecords(LocalDate(2026, 6, 4)) }
            assertEquals(1, records.size, "夹具一行六格算一条（残缺行不计）")
            assertEquals(IclassfaceFakeUpstream.RECORD_LOCATION, records.single().location)
            assertEquals("2026-06-04", fake.iclassface.lastDate)

            // 当天没有记录：空表是「那天没有任何记录」，不是错误
            fake.iclassface.emptyRecords = true
            assertTrue(runBlocking { source.fetchRecords(LocalDate(2026, 6, 5)) }.isEmpty())
        }

        private fun verifyJiaocai(site: SiteSession, fake: FakeCampusProxy) {
            val source = AppJiaocaiSource(site)
            val books = runBlocking { source.search("高等数学") }
            val book = assertNotNull(books.singleOrNull(), "假上游给一行书目")
            assertEquals(Jiaocai1FakeUpstream.SEARCH_BOOK_TITLE, book.title, "书名取 `title` 里的富文本（标签已剥）")
            assertEquals(Jiaocai1FakeUpstream.SEARCH_BOOK_AUTHOR, book.author)
            assertEquals("高等数学", fake.jiaocai1.lastJiaocaiKeyword, "关键词原样进 `keyWord=`")

            // 列表里的 `content` 只有「获取方式一：本地全文」这句文字（与真站一致）
            assertTrue(book.hasFullText, "有那条文字 ⇒ 屏上会亮「本地全文」")
            assertEquals(null, book.ssno, "列表接口不给 ssno")

            // 进详情才补 ssno（`PortalRedirect` 那一套在这条链上同样跑得通）
            assertEquals(
                Jiaocai1FakeUpstream.SSNO,
                runBlocking { source.fetchSsno(book) },
                "详情页里的 `本地全文` 链接带着 jiaocai1 的 ssno",
            )
            assertTrue(fake.jiaocai1.jiaocaiSearchCalls.get() > 0, "检索真打过上游")
            assertTrue(fake.jiaocai1.jiaocaiDetailCalls.get() > 0, "详情真打过上游")
        }

        private fun verifyJiaocai1(site: SiteSession, @Suppress("UNUSED_PARAMETER") fake: FakeCampusProxy) {
            assertEquals("jiaocai", DesktopAuth.JIAOCAI_SITE_KEY, "站点 key 就是教材中心那一个")

            // 桌面这份装配：取数 + 页字节（缓存根目录走 XDG，测试里跟着临时数据根）
            val source = AppJiaocai1Source(site, desktopCacheRoot())
            val result = runBlocking { source.search(keyword = "电路", field = Jiaocai1SearchField.BOOK_NAME, cls = "", page = 1) }
            assertEquals(BOOK_TITLE, result.books.single().title)

            val handle = assertNotNull(runBlocking { source.openBook(SSNO) }, "应当打开那本书")
            assertEquals(34, handle.pages.size)
            val bytes = assertNotNull(runBlocking { source.pageBytes(handle, handle.pages.first()) })
            assertTrue(bytes.size > 8 && bytes[0] == 0xFF.toByte(), "页字节是 JPEG")
            assertTrue(
                java.io.File(desktopCacheRoot(), "jiaocai1/$SSNO/cov001.img").isFile,
                "页图应当落在 `${desktopCacheRoot()}` 下面（不碰用户真实缓存）",
            )
            source.closePages()
        }

        private fun verifyJwapp(auth: DesktopAuth, fake: FakeCampusProxy) {
            // 成绩屏的两台上游：jwapp 那份粗分 + 教务的精确总评（两个站点各一份会话）
            val source = AppJwappScoreSource(auth.sessionManager)
            val terms = runBlocking { source.getGrade(null) }
            val coarse = terms.single().scoreList.single()
            assertEquals(JwappFakeUpstream.COURSE_NAME, coarse.courseName)
            assertEquals(JwappFakeUpstream.COURSE_SCORE.toDouble(), coarse.scoreValue, "jwapp 给的是粗分")
            assertEquals(ScoreSource.JWAPP, coarse.source)
            // 业务请求带的是回跳 URL 里抠出来的那枚令牌（登录落点那一枪不带 Authorization，所以这里才判）
            assertEquals(JwappFakeUpstream.TOKEN, fake.jwapp.lastAuthorization, "业务请求要带回调 URL 里那枚令牌")

            val precise = runBlocking { source.preciseScores() }
            val exact = precise.first { it.courseName == JwappFakeUpstream.COURSE_NAME }
            assertEquals(JwxtFakeUpstream.CJCX_ZCJ, exact.zcj, "教务给的是精确总评")
            assertEquals(JwxtFakeUpstream.CJCX_XFJD, exact.xfjd)
            // ⚠️ 桌面这一屏 `cache` 传 null（没有按账号分文件的 `DataCache`）—— 由
            // `ToolboxDesktopApp` 那一条路由传，这里验的是**取数与两个站点**而不是屏的装配。
        }

        private fun verifyLms(site: SiteSession) {
            // 桌面那份装配：取数 + 落盘槽位
            val source = AppLmsSource(site, DesktopLmsSaver)
            assertEquals("~/Downloads/", source.publicPathLabel())
            assertFalse(source.supportsVideoQueue, "桌面没有回放下载队列")

            val courses = runBlocking { source.myCourses() }
            val course = courses.firstOrNull { it.name == LmsFakeUpstream.COURSE_NAME }
            assertNotNull(course, "课程列表应当读出夹具那门课")
            assertEquals(LmsFakeUpstream.COURSE_CODE, course.courseCode)

            val activities = runBlocking { source.courseActivities(course.id) }
            val homework = activities.firstOrNull { it.id == LmsFakeUpstream.HOMEWORK_ID }
            assertNotNull(homework, "活动列表应当读出夹具那条作业")
            assertEquals(LmsFakeUpstream.HOMEWORK_DEADLINE, homework.deadline)

            val detail = runBlocking { source.activityDetail(homework.id, homework) }
            assertEquals(LmsFakeUpstream.HOMEWORK_DEADLINE, detail.deadline)
            assertEquals(1, detail.userSubmitCount)
            assertNotNull(detail.submissionList)
        }
    }

    @Test
    fun `真登录之后：路由进门那条路按需建会话，各站点自己的取数读得出夹具样本`() = withDesktopFakeCampus(case.name) { fake ->
        val auth = newDesktopAuth()
        assertTrue(loginDesktop(auth), "用假上游的账号密码应当登得上：${auth.loginState}")
        assertTrue(fake.library.credentialPosts.get() > 0, "应当真提交过一次凭据")

        // 路由进门的那条路（ToolboxDesktopApp 的 DesktopSiteGate）：站点会话按需建
        runBlocking { auth.ensureSession(case.siteKey) }
        val site = assertNotNull(
            auth.sessionManager.getSiteOrNull(case.siteKey),
            "${case.name} 站点应已注册并拿到会话（站点 key = `${case.siteKey}`）",
        )
        assertTrue(site.hasLogin, "${case.name} 会话应当真的建起来")

        case.verify(site, auth, fake)
    }
}
