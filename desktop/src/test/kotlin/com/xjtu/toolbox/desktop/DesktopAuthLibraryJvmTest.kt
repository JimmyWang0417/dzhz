package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.SessionExpiredException
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.calendar.SchoolCalendarApi
import com.xjtu.toolbox.calendar.SchoolCalendarFakeUpstream
import com.xjtu.toolbox.calendar.defaultTermIndex
import com.xjtu.toolbox.emptyroom.AppEmptyRoomSource
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream
import com.xjtu.toolbox.emptyroom.RoomSource
import com.xjtu.toolbox.fitness.FitnessApi
import com.xjtu.toolbox.fitness.FitnessFakeUpstream
import com.xjtu.toolbox.inbox.AppInboxSource
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxData
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.fitness.FitnessProtocol
import com.xjtu.toolbox.fitness.FitnessYear
import com.xjtu.toolbox.judge.JudgeCard
import com.xjtu.toolbox.judge.QmsJudgeApi
import com.xjtu.toolbox.judge.QmsJudgeSource
import com.xjtu.toolbox.qms.QmsFakeUpstream
import com.xjtu.toolbox.card.AppCampusCardSource
import com.xjtu.toolbox.card.CampusCardFakeUpstream
import com.xjtu.toolbox.card.allTransactions
import com.xjtu.toolbox.auth.CampusCardLogin
import com.xjtu.toolbox.jwxt.JwxtFakeUpstream
import com.xjtu.toolbox.auth.VenueLogin
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.desktop.venue.DesktopSlideCaptchaHost
import com.xjtu.toolbox.desktop.venue.encodeDesktopSlideResult
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.venue.CaptchaData
import com.xjtu.toolbox.venue.TrackPoint
import com.xjtu.toolbox.venue.VenueCaptchaFixture
import com.xjtu.toolbox.dzpz.AppTranscriptSource
import com.xjtu.toolbox.dzpz.DzpzDocuments
import com.xjtu.toolbox.coupon.AppCouponSource
import com.xjtu.toolbox.coupon.CouponFilter
import com.xjtu.toolbox.coupon.CouponFakeUpstream
import com.xjtu.toolbox.dzpz.DzpzFakeUpstream
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.attendance.AttendanceFakeUpstream
import com.xjtu.toolbox.attendance.WaterType
import com.xjtu.toolbox.auth.AttendanceSession
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.notification.AppNoticeSource
import com.xjtu.toolbox.notification.NotificationFakeUpstream
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.auth.YwtbLogin
import com.xjtu.toolbox.ywtb.YwtbFakeUpstream
import com.xjtu.toolbox.venue.AppVenueSource
import com.xjtu.toolbox.venue.VenueFakeUpstream
import com.xjtu.toolbox.faculty.FacultyApi
import com.xjtu.toolbox.schedule.AppSchoolCourseSource
import com.xjtu.toolbox.schedule.SchoolCourseQuery
import com.xjtu.toolbox.score.scoreReportSource
import com.xjtu.toolbox.library.LibraryCampus
import com.xjtu.toolbox.library.LibraryFakeUpstream
import com.xjtu.toolbox.library.LibraryPages
import com.xjtu.toolbox.library.LibrarySource
import com.xjtu.toolbox.library.SeatResult
import com.xjtu.toolbox.library.TestRsaKey
import com.xjtu.toolbox.network.PersistentCookieJar
import com.xjtu.toolbox.platform.JvmCredentialStore
import com.xjtu.toolbox.platform.dataRootOverride
import com.xjtu.toolbox.platform.wipeSecureStore
import com.xjtu.toolbox.yellowpage.YellowPageApi
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

/** 图书馆在桌面端的装配验收。 */
class DesktopAuthLibraryJvmTest {

    private lateinit var fake: FakeCampusProxy

    /** 起假上游（当代理用）+ 把落盘存储指到临时目录，并在里面跑 [block]。 */
    private fun withFakeCampus(block: () -> Unit) {
        fake = FakeCampusProxy(casEnabled = true)

        dataRootOverride = Files.createTempDirectory("xjtu-desktop-test").toFile()
        val suffix = AccountContext.suffixFor(LibraryFakeUpstream.USERNAME)
        for (base in listOf("cookies_normal", "cookies_webvpn", "sites_normal", "sites_webvpn")) {
            wipeSecureStore("${base}_default")
            wipeSecureStore("$base$suffix")
        }
        // 凭据文件也要清：它是进程级缓存的 KeyValueStore（`stores` 那张表）
        wipeSecureStore(JvmCredentialStore.FILE_NAME)
        wipeSecureStore(AccountStore.FILE_NAME)
        // 清 in-memory：`PersistentCookieJar` 按文件名全进程共享一份内存表，只删文件不够
        for (name in listOf(
            "cookies_normal_default", "cookies_webvpn_default",
            "cookies_normal$suffix", "cookies_webvpn$suffix",
        )) {
            PersistentCookieJar(name).clear()
        }
        // 这条也复位：`AccountContext` 是进程级的，上一条测试登录完会把它留着
        AccountContext.activeAccountId = null

        FakeCampusProxy.installFakeUpstreams()
        fake.start()
        try {
            block()
        } finally {
            fake.close()
            dataRootOverride = null
        }
    }

    /** 照真机的路径建一份「已经缓存过 RSA 公钥」的凭据存储 + 桌面装配。 */
    private fun newAuth(): Pair<DesktopAuth, JvmCredentialStore> {
        val store = JvmCredentialStore()
        store.rsaPublicKey = TestRsaKey.publicKeyBase64
        return DesktopAuth(store) to store
    }

    /** 走一次「用户在登录页敲字然后按登录」。 */
    private fun login(auth: DesktopAuth): Boolean {
        auth.username = LibraryFakeUpstream.USERNAME
        auth.password = LibraryFakeUpstream.PASSWORD
        return runBlocking { auth.login().also { auth.awaitPrewarm() } }
    }

    // ══════ 真登录 ══════

    @Test
    fun `真登录：凭据经 RSA 加密提交到 CAS，TGC 与站点会话落盘，凭据写进 0600 的文件`() = withFakeCampus {
        val (auth, store) = newAuth()
        assertTrue(login(auth), "用假下游的账号密码应当登得上：${auth.loginState}")

        // 走的是表单 POST，不是 SSO 直通：用户名对得上，密码解得出来（即真是 __RSA__ 加密过的）
        assertEquals(1, fake.library.credentialPosts.get(), "应恰好提交一次凭据")
        assertEquals(LibraryFakeUpstream.USERNAME, fake.library.lastPostedUsername)
        assertEquals(LibraryFakeUpstream.PASSWORD, fake.library.lastPostedPassword)

        val site = auth.librarySite
        assertTrue(site.hasLogin, "登录后站点应是已登录态")
        val jar = auth.sessionManager.backend(com.xjtu.toolbox.auth.AccessMode.NORMAL).cookieJar
        assertNotNull(jar.findCookieByName("TGC"), "统一认证的 TGC 应落在本端 cookie 存储里")
        assertNotNull(jar.findCookieByName("JSESSIONID"), "座位系统自己的会话 cookie 也应落盘")

        assertEquals(LibraryFakeUpstream.PASSWORD, AccountStore().get(LibraryFakeUpstream.USERNAME)?.password)
        assertEquals(LibraryFakeUpstream.USERNAME, AccountStore().activeAccountId())
        assertEquals("", auth.password, "登录成功后界面上的密码字段应被清空")
        assertEquals("", auth.username, "登录成功后界面上的学号字段也应清空")

        val root = requireNotNull(dataRootOverride)
        val file = File(root, "${AccountStore.FILE_NAME}.properties")
        assertTrue(file.exists(), "账号表应落成文件：$file")
        // 0600 只在 posix 文件系统上断言：Windows 上 getPosixFilePermissions 抛 UnsupportedOperationException。
        if (file.toPath().fileSystem.supportedFileAttributeViews().contains("posix")) {
            assertEquals(
                setOf(
                    java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                    java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
                ),
                Files.getPosixFilePermissions(file.toPath()),
                "账号表只该给本用户读写",
            )
        }
        val legacy = File(root, "${JvmCredentialStore.FILE_NAME}.properties")
        val legacyText = if (legacy.exists()) legacy.readText() else ""
        assertTrue(
            !legacyText.contains(LibraryFakeUpstream.PASSWORD),
            "单账号凭据文件里不该再写账号密码（账号表是唯一真相）",
        )
    }

    @Test
    fun `登不上：不落盘凭据，命名空间退回匿名，界面拿到的是中文短文案`() = withFakeCampus {
        val (auth, store) = newAuth()
        auth.username = LibraryFakeUpstream.USERNAME
        auth.password = "definitely-not-the-password"
        val ok = runBlocking { auth.login() }

        assertTrue(!ok, "错密码不该登得上")
        assertTrue(AccountStore().list().isEmpty(), "失败一次就不该记住任何账号")
        assertNull(AccountContext.activeAccountId, "失败后命名空间应退回匿名")
        assertTrue(!auth.loggedIn, "失败后仍是未登录态")
        val state = auth.loginState
        assertIs<com.xjtu.toolbox.auth.LoginUiState.Failed>(state, "界面应拿到失败态")
        assertTrue(state.message.isNotBlank(), "失败文案不该是空的")
        assertTrue(
            !state.message.contains(LibraryFakeUpstream.USERNAME),
            "失败文案里不得出现学号（红线）：${state.message}",
        )
    }

    // ══════ 真登录之后：桌面端自己那份取数读得出数据 ══════

    @Test
    fun `真登录之后：桌面端自己的取数读得出校区、区域、座位与我的预约`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth))
        val source: LibrarySource = auth.librarySource

        assertEquals(LibraryCampus.XINGQING, runBlocking { source.campus() })

        val areas = runBlocking { source.areas("xingqing2floor") }
        assertEquals(
            mapOf("north2east" to "北楼二层外文库（东）", "north2west" to "北楼二层外文库（西）"),
            areas,
        )

        val seats = assertIs<SeatResult.Success>(runBlocking { source.seats("north2east") })
        assertEquals(listOf("A01", "A02", "A10"), seats.seats.map { it.seatId })
        assertEquals(listOf(true, false, true), seats.seats.map { it.available })

        val booking = runBlocking { source.myBooking() }.getOrThrow()
        assertEquals("A01", booking?.seatId)
        assertEquals("已预约", booking?.statusText)
        assertContains(booking?.actionUrls.orEmpty().keys, "取消预约")

        assertTrue(source.canBook, "桌面端直连站点 ⇒ 写路径是真的")
        assertTrue(source.hasSeatPlan, "座位布局与平面图端点都在")
    }


    /** 体测站点的真登录链与 `FitnessApi` 取数的断言在 `:shared:data` 的 `FitnessApiJvmTest`；这里只验桌面登录页那一步把它预热起来了。 */
    @Test
    fun `真登录之后：登录页那一步把体测站点也预热起来，CAS 回跳只发一次 launch 回调`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth), "用假下游的账号密码应当登得上：${auth.loginState}")

        assertTrue(auth.fitnessSite.hasLogin, "登录页那一步应当把体测站点也登起来")
        assertEquals(1, fake.fitness.launchCallbacks.get(), "CAS 回跳只该发出一次 launch 回调")
    }

    // ══════ 全校课表与成绩：同一个教务站点的两条路由 ══════

    /** 从真登录链（窗口里输凭据 → CAS 表单 POST → 回跳教务）走到「全校课表」那一屏的取数。 */
    @Test
    fun `真登录之后：教务自己走完 CAS，全校课表与成绩报表都读得出夹具样本`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth), "用假下游的账号密码应当登得上：${auth.loginState}")

        // 夹具与生产必须指同一个站点：URL 漂了的话，下面这些断言测的就不是真协议
        assertEquals(com.xjtu.toolbox.auth.XJTULogin.JWXT_URL, JwxtFakeUpstream.HOME_URL)

        // ── 会话是 CAS 回跳那条链里拿到的（不是往快照里塞的）──
        val site = auth.jwxtSite
        assertTrue(site.hasLogin, "登录页那一步应当把教务站点也登起来（尽力预热）")
        assertTrue(fake.jwxt.casRedirects.get() >= 1, "没带 ticket 时应当被交给统一认证")
        assertEquals(1, fake.jwxt.ticketLandings.get(), "CAS 回跳只该落在教务首页一次")
        assertTrue(fake.library.tickets.get() >= 1, "统一认证应当真签过 ticket")

        // ── 全校课表（`AppRoute.SchoolCourse` 那一屏用的就是这个源）──
        val courses = AppSchoolCourseSource(site)
        assertEquals(
            listOf(
                JwxtFakeUpstream.TERM_NEW to JwxtFakeUpstream.TERM_NEW_NAME,
                JwxtFakeUpstream.TERM_OLD to JwxtFakeUpstream.TERM_OLD_NAME,
                // 夹具第三行只有 DM ⇒ 名字退回 DM
                JwxtFakeUpstream.TERM_BARE to JwxtFakeUpstream.TERM_BARE,
            ),
            runBlocking { courses.terms() }.map { it.code to it.name },
        )
        assertEquals(JwxtFakeUpstream.TERM_NEW, runBlocking { courses.currentTerm() })
        assertEquals(
            listOf(JwxtFakeUpstream.DEPT_MATH, JwxtFakeUpstream.DEPT_MECH, JwxtFakeUpstream.DEPT_PHYSICS),
            runBlocking { courses.departments() }.map { it.name },
        )

        // 筛条件留空（界面上就是「不限」），学期用当前学期
        val page = runBlocking {
            courses.query(SchoolCourseQuery(termCode = JwxtFakeUpstream.TERM_NEW), page = 1, pageSize = 20)
        }
        assertEquals(JwxtFakeUpstream.TOTAL_SIZE, page.totalSize)
        assertEquals(
            listOf(
                JwxtFakeUpstream.COURSE_1_NAME,
                JwxtFakeUpstream.COURSE_2_NAME,
                JwxtFakeUpstream.COURSE_3_NAME,
            ),
            page.courses.map { it.courseName },
        )
        assertEquals(5.0, page.courses[0].credit)
        assertEquals(30, page.courses[0].remaining, "150 容量 - 120 已选")
        // 夹具刻意没给第二行的选课人数 ⇒ `safeInt` 的默认值 0（不是「猜一个」）
        assertEquals(0, page.courses[1].enrollCount)

        // ── 成绩报表：学号用登录时写进去的那个（桌面端屏上就是这么取的）──
        val studentId = assertNotNull(AccountContext.activeAccountId, "登录之后应当有账号 id")
        val grades = runBlocking { scoreReportSource(site, studentId).grades() }
        assertEquals(JwxtFakeUpstream.STUDENT_ID, fake.jwxt.lastReportStudentId, "报表请求该带登录那个学号")
        assertEquals(
            listOf(
                JwxtFakeUpstream.SCORE_1_NAME to "95",
                JwxtFakeUpstream.SCORE_2_NAME to "优秀",
                JwxtFakeUpstream.SCORE_3_NAME to "88",
            ),
            grades.map { it.courseName to it.score },
        )
        assertEquals(
            listOf(JwxtFakeUpstream.SCORE_TERM_SUMMER, JwxtFakeUpstream.SCORE_TERM_SPRING),
            grades.map { it.term }.distinct().sortedDescending(),
        )
    }

    /** 两条路由共用一份站点会话：进门时那一发 `ensureSession("jwxt")` 是幂等的 —— 第二条路由（同一轮里已登过）不再多打一次 CAS。 */
    @Test
    fun `教务那两条路由共用一份会话：第二条进门不再重登`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth))
        val landings = fake.jwxt.ticketLandings.get()
        val posts = fake.library.credentialPosts.get()

        runBlocking { auth.ensureSession(DesktopAuth.JWXT_SITE_KEY) }
        runBlocking { auth.ensureSession(DesktopAuth.JWXT_SITE_KEY) }

        assertEquals(landings, fake.jwxt.ticketLandings.get(), "会话还在新鲜窗口内，不该再走一遍 CAS")
        assertEquals(posts, fake.library.credentialPosts.get(), "也不该再提交一次凭据")
    }


    /** QMS 取数、卡片口径与一键评教的断言在 `:shared:data` 的 `QmsJudgeSourceJvmTest`；这里只验桌面的预热与账号类型。 */
    @Test
    fun `真登录之后：评教走 QMS，登录时已预热，账号类型是本科`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth))
        val postsAfterLogin = fake.library.credentialPosts.get()

        runBlocking { auth.ensureSession(DesktopAuth.QMS_SITE_KEY) }
        assertEquals(postsAfterLogin, fake.library.credentialPosts.get(), "登录时已预热 QMS，不该再提交一次凭据")

        assertEquals(AccountType.UNDERGRADUATE, AccountContext.activeAccountType)
    }


    /** 卡面与流水的字段级断言在 `:shared:data` 的 `CampusCardApiJvmTest`；这里只验桌面登录页那一步的预热与进门幂等。 */
    @Test
    fun `真登录之后：校园卡自己走完 CAS，登录页预热过它，进门不再重登`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth), "用假下游的账号密码应当登得上：${auth.loginState}")

        // 夹具与生产必须指同一个站点：URL 漂了的话，下面这些断言测的就不是真协议
        assertEquals(CampusCardLogin.LOGIN_URL, CampusCardFakeUpstream.HOME_URL)

        // ── 登录页那一步应当已经把这个站点预热起来（尽力预热，失败只记不抛）──
        assertTrue(fake.campusCard.casRedirects.get() >= 1, "没带 ticket 时应当被交给统一认证")
        assertEquals(1, fake.campusCard.ticketLandings.get(), "CAS 回跳只该落在 ncard 入口一次")
        assertEquals(1, fake.campusCard.tokenCalls.get(), "ticket 只该换一次 JWT")
        assertTrue(fake.campusCard.userInfoCalls.get() >= 1, "登录链上应当拉过一次用户资料")
        assertTrue(fake.library.tickets.get() >= 1, "统一认证应当真签过 ticket")

        // 进门那一发（Gate 干的事）是幂等的：会话还新鲜，不该再走一遍 CAS
        val landings = fake.campusCard.ticketLandings.get()
        val posts = fake.library.credentialPosts.get()
        val site = auth.campusCardSite
        runBlocking { auth.ensureSession(DesktopAuth.CAMPUS_CARD_SITE_KEY) }
        assertTrue(site.hasLogin, "登录页那一步应当把校园卡站点也登起来")
        assertEquals(landings, fake.campusCard.ticketLandings.get(), "会话还在新鲜窗口内，不该再走一遍 CAS")
        assertEquals(posts, fake.library.credentialPosts.get(), "也不该再提交一次凭据")
    }


    /** 三档取数的字段级断言在 `:shared:data` 的 `EmptyRoomSourceJvmTest`；这里只验桌面的装配：登录页不碰智慧教室，进屏后实时状态那一档自己把会话登起来。 */
    @Test
    fun `真登录之后：空闲教室自己把智慧教室会话登起来（登录页不预热它）`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth), "用假下游的账号密码应当登得上：${auth.loginState}")

        // ── 登录页那一步不该碰这个站点（它不在 SESSION_SITE_KEYS 里）──
        val js = assertNotNull(
            auth.sessionManager.getSiteOrNull(DesktopAuth.JS_SITE_KEY),
            "js 站点得注册好 —— AppEmptyRoomSource 构造时就按它取会话，没注册那一档永远不可用",
        )
        assertTrue(!js.hasLogin, "登录页那一步没有预热它（只有这一屏的一档要它）")
        assertEquals(0, fake.emptyRoom.tokenCalls.get(), "没进那一屏就不该走这一趟 CAS + 换令牌")

        // ── 进屏：`AppRoute.EmptyRoom` 用的就是这个源；第一枪实时状态自己 `ensureSite("js")` ⇒ 走完整 CAS + 用票换令牌 ──
        val source = AppEmptyRoomSource(auth.sessionManager)
        runBlocking { source.liveSnapshot(EmptyRoomFakeUpstream.LIVE_CAMPUS, force = true) }
        assertTrue(js.hasLogin, "实时状态那一档自己把智慧教室会话登起来了")
        assertEquals(1, fake.emptyRoom.ticketLandings.get(), "CAS 回跳只该落在 js 入口一次")
        assertEquals(1, fake.emptyRoom.tokenCalls.get(), "票据只该换一次令牌")
        assertTrue(fake.library.tickets.get() >= 1, "统一认证应当真签过 ticket")
    }


    /** 场馆列表、时段、订单、收藏的字段级断言在 `:data` 的 `VenueApiJvmTest`；这里只验桌面装配：登录页预热、进门幂等，以及桌面拖动编码合成的轨迹能被服务端认。 */
    @Test
    fun `真登录之后：体育场馆走完 OAuth 与 CAS，桌面滑块编码拖到缺口能下单成功`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth), "用假下游的账号密码应当登得上：${auth.loginState}")

        // 夹具与生产必须指同一个站点：URL 漂了的话，下面这些断言测的就不是真协议
        assertEquals(VenueLogin.BASE_URL, VenueFakeUpstream.ORIGIN)
        assertEquals(VenueLogin.VENUE_OAUTH_URL, VenueFakeUpstream.OAUTH_URL)

        // ── 登录页那一步已经尽力预热过它（它在 SESSION_SITE_KEYS 里）──
        assertTrue(fake.venue.oauthCalls.get() >= 1, "OAuth 入口那一跳应当被打开过")
        assertEquals(1, fake.venue.ticketLandings.get(), "CAS 回跳只该落在那个回调上一次")
        assertTrue(fake.library.tickets.get() >= 1, "统一认证应当真签过 ticket")

        // 进门那一发（Gate 干的事）：会话已经新鲜，不该再走一遍 CAS
        runBlocking { auth.ensureSession(DesktopAuth.VENUE_SITE_KEY) }
        val landings = fake.venue.ticketLandings.get()
        val posts = fake.library.credentialPosts.get()
        val site = auth.venueSite
        assertTrue(site.hasLogin, "登录页那一步应当把场馆站点也登起来")
        runBlocking { auth.ensureSession(DesktopAuth.VENUE_SITE_KEY) }
        assertEquals(landings, fake.venue.ticketLandings.get(), "会话还在新鲜窗口内，不该再走一遍 CAS")
        assertEquals(posts, fake.library.credentialPosts.get(), "也不该再提交一次凭据")

        // ── 下单：`AppRoute.Venue` 那一屏用的就是这个源；桌面能下单（滑块宿主就绪）、取消照旧能做 ──
        val source = AppVenueSource(site, canBook = true)
        val date = "2026-10-12"
        val slots = runBlocking { source.slots(VenueFakeUpstream.VENUE_A_ID, date) }

        fake.venue.captchaScript = true
        val captcha = runBlocking { source.captcha(VenueFakeUpstream.VENUE_A_ID) }
        assertEquals(1, fake.venue.captchaCalls.get())
        assertTrue(captcha.backgroundImage.length > 100, "剧本打开后 /gen 发的是真图（base64 可长）")

        val pending = source.prepareOrder(VenueFakeUpstream.VENUE_A_ID, listOf(slots.first()))
        // 模拟桌面拖动：把偏移量推到缺口处（夹具已知缺口，见 VenueCaptchaFixture）
        val now = System.currentTimeMillis()
        val dragged = encodeDesktopSlideResult(
            serverSliderHeight = 50,
            offsetXPx = VenueCaptchaFixture.EXPECTED_SOLVE_TARGET_X.toFloat(),
            cumulativeYPx = 0f,
            displayWidthPx = 260f,
            dragStartTime = now - 1600,
            dragEndTime = now,
            trackPoints = listOf(
                TrackPoint(0, 0, "down", 900),
                TrackPoint(70, 0, "move", 1300),
                TrackPoint(VenueCaptchaFixture.EXPECTED_SOLVE_TARGET_X, 0, "move", 2200),
            ),
        )
        val booking = runBlocking {
            source.submitBooking(VenueFakeUpstream.VENUE_A_ID, pending, captcha.id, dragged.toJson())
        }
        assertTrue(booking.success, "拖到缺口应当下单成功：${booking.message}")
        assertEquals(VenueFakeUpstream.BOOKED_ORDER_ID, booking.orderId)
        assertEquals(1, fake.venue.tobookCalls.get(), "一次提交、无重试")
        assertTrue(
            fake.venue.lastYzm.orEmpty().contains("synjones${captcha.id}synjones"),
            "yzm 带的是这次拿到的验证码 id",
        )
    }


    /** 不点开窗口也能钉住的宿主半边。 */
    @Test
    fun `桌面滑块宿主：拖动编码合成为服务端协议，识别委托共享路径`() = withFakeCampus {
        // ── 拖动编码：260 坐标系 + ISO 时刻 + up 点 ──
        val now = 1_730_000_000_000L
        val result = encodeDesktopSlideResult(
            serverSliderHeight = 50,
            offsetXPx = 130f,
            cumulativeYPx = 0f,
            displayWidthPx = 260f,
            dragStartTime = now - 1600,
            dragEndTime = now,
            trackPoints = listOf(TrackPoint(0, 0, "down", 900), TrackPoint(100, 0, "move", 1500)),
        )
        assertEquals(260, result.bgImageWidth)
        assertEquals(0, result.bgImageHeight)
        assertEquals(0, result.sliderImageWidth)
        assertEquals(50, result.sliderImageHeight)
        assertEquals(java.time.Instant.ofEpochMilli(now - 1600), java.time.Instant.parse(result.startSlidingTime))
        assertEquals(java.time.Instant.ofEpochMilli(now), java.time.Instant.parse(result.entSlidingTime))
        assertEquals(3, result.trackList.size)
        assertEquals("up", result.trackList.last().type)
        assertEquals(130, result.trackList.last().x, "(130 * 260 / 260) 落在 260 坐标系")
        assertEquals(900L + 1600L, result.trackList.last().t, "up 点时刻 = 出现延迟 + 真实拖动时长")
    }


    /** 真登录之后走「消息收纳」那一屏用的那个源（`:data` 的 `AppInboxSource`，桌面端 `AppRoute.Inbox`就是它）。 */
    @Test
    fun `真登录之后：消息收纳自己登上一网通办，四路取数都读得出夹具样本`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth), "用假下游的账号密码应当登得上：${auth.loginState}")

        // 夹具与生产必须指同一个门户（登录入口的 service 参数就是它）
        assertTrue(
            YwtbLogin.YWTB_LOGIN_URL.contains(YwtbFakeUpstream.HOST),
            "一网通办登录入口回的就是夹具那个门户：${YwtbLogin.YWTB_LOGIN_URL}",
        )

        // ── 登录页那一步已经尽力预热过它（它在 SESSION_SITE_KEYS 里）──
        assertTrue(fake.ywtb.portalLandings.get() >= 1, "登录页那一步应当把一网通办也登起来")
        runBlocking { auth.ensureSession(DesktopAuth.YWTB_SITE_KEY) }
        val landings = fake.ywtb.portalLandings.get()
        val posts = fake.library.credentialPosts.get()
        assertTrue(auth.sessionManager.getSite(DesktopAuth.YWTB_SITE_KEY).hasLogin, "登录页那一步应当把一网通办站点也登起来")
        runBlocking { auth.ensureSession(DesktopAuth.YWTB_SITE_KEY) }
        assertEquals(landings, fake.ywtb.portalLandings.get(), "会话还在新鲜窗口内，不该再走一遍 CAS")
        assertEquals(posts, fake.library.credentialPosts.get(), "也不该再提交一次凭据")

        // ── 取数：`AppRoute.Inbox` 那一屏用的就是这个源 ──
        val source = AppInboxSource(auth.sessionManager)
        val account = AccountContext.activeAccountId
        assertEquals(LibraryFakeUpstream.USERNAME, account, "进门那一发按登录账号分命名空间")
        assertTrue(source.isDue(account, System.currentTimeMillis()), "第一次进屏还没拉过 ⇒ 该拉")
        runBlocking { source.refresh(account) }

        assertEquals(1, fake.ywtb.messageCalls.get(), "消息那一路应当恰好被打一次")
        assertEquals(1, fake.ywtb.todoCalls.get(), "事务中心那一路应当恰好被打一次")
        assertEquals(1, fake.ywtb.bookingCalls.get(), "预约中心那一路应当恰好被打一次")
        assertEquals(1, fake.ywtb.busCalls.get(), "校车那一路应当恰好被打一次")
        assertEquals(YwtbFakeUpstream.BUS_URL, fake.ywtb.lastBusinessUrl.get(), "最后一枪就是校车那一条 URL")
        assertEquals(YwtbFakeUpstream.ID_TOKEN, fake.ywtb.lastIdToken.get(), "四路都只认 CAS 换来那颗 x-id-token")
        assertTrue(!source.isDue(account, System.currentTimeMillis()), "刚拉过 ⇒ TTL 内不再拉")

        // 桌面端没有图书馆座位那一路 ⇒ 有座位待办也只是空转（不抛、不用 Context）
        runBlocking {
            source.afterRefresh(
                InboxData(
                    todos = mapOf(
                        InboxCategories.LIBRARY to listOf(
                            InboxItem(id = "library:入馆签到", category = InboxCategories.LIBRARY, source = "图书馆", title = "座位 A01 待入馆签到"),
                        ),
                    ),
                ),
            )
        }

        // ── 屏读的就是 InboxStore（收纳按账号存）──
        val data = InboxStore.load(account)
        assertEquals(
            listOf("school:${YwtbFakeUpstream.MESSAGE_SIGNED_ID}", "school:${YwtbFakeUpstream.MESSAGE_BARE_ID}"),
            data.messages.map { it.id },
            "四条消息样本里两条该被滤掉（事务中心那条、座位那条）",
        )
        assertEquals(YwtbFakeUpstream.MESSAGE_SIGNED_SOURCE, data.messages.first().source, "来源取正文末尾的落款")
        assertEquals(
            2,
            data.todos.getValue(InboxCategories.SCHOOL_TODO).size,
            "事务中心两条：一条有 taskId、一条没有（id 回落成「标题@addTime」）",
        )
        assertEquals(
            "todo:${YwtbFakeUpstream.TODO_ID}",
            data.todos.getValue(InboxCategories.SCHOOL_TODO).first().id,
        )
        val booking = data.todos.getValue(InboxCategories.BOOKING).single()
        assertEquals(
            "预约中心 有 ${YwtbFakeUpstream.BOOKING_RESERVATION_TOTAL} 个待使用的预约",
            booking.title,
            "预约与校车只报数量（校车 0 条 ⇒ 一条都不出）",
        )

        val now = System.currentTimeMillis()
        assertEquals(2, InboxRules.groups(data, now).size, "两条消息两类")
        assertEquals(3, InboxRules.todos(data, now).size, "两条事务中心待办 + 一条预约")
    }


    /** 通知公告的字段级断言（教务处、化工学院含挑战、OA、合并、检索）在 `:shared:data` 的 `NotificationApiJvmTest`；`AppNoticeSource` 只是转调，这里只留桌面路由表那一行。 */
    @Test
    fun `通知公告在「真能用」那一栏里`() {
        assertTrue(
            DESKTOP_SUPPORTED_ROUTES.any { it.first == AppRoute.Notification },
            "通知公告该在「真能用」那一栏里",
        )
    }

    // ══════ 校历：免登录的那条路 ══════
    @Test
    fun `校历：免登录就能取到学期与假期（桌面端第二条真能用的路由）`() = withFakeCampus {
        // 公开门户接口，不登录；基址指向假上游（假代理给不了 https 的 CONNECT 隧道）。
        val terms = runBlocking { SchoolCalendarApi(SchoolCalendarFakeUpstream.URL).terms() }

        assertEquals(2, terms.size, "假上游给了两个学期")
        val first = terms.first()
        assertEquals("2026-2027学年第一学期", first.termName)
        assertEquals(LocalDate.parse("2026-09-07"), first.startDate)
        assertEquals(LocalDate.parse("2027-01-15"), first.endDate)
        assertEquals(19, first.totalWeeks, "2027-01-15 是第 19 周的周五")
        assertEquals(listOf("中秋节", "国庆节", "元旦"), first.events.map { it.name })
        // 国庆节那条要带上 specialEvents 里的说明文字（按标题对上）
        assertEquals("放假 7 天；调休与补课安排以教务处通知为准。", first.events[1].remark)

        // 默认选中哪一学期：今天（2026-10-09）在第一学期内 ⇒ 选它，而不是"最后一个"或"最老的"
        assertEquals(0, defaultTermIndex(terms, LocalDate.parse("2026-10-09")))
        assertEquals(5, first.currentWeek(LocalDate.parse("2026-10-09")))
    }

    // ══════ 「某个子系统挂了」不该把整个客户端挡在门外 ══════

    /** 体测服务历史上真的返回过 502（见 `:data` 的 `FitnessSession` KDoc）。 */
    @Test
    fun `体测服务挂了也不阻塞登录（主站照常，进那一屏才报错）`() = withFakeCampus {
        fake.fitness.outage = true
        val (auth, _) = newAuth()

        assertTrue(login(auth), "体测挂了不该让登录失败：${auth.loginState}")
        assertTrue(auth.loggedIn, "登录态应当照常建立")

        // 图书馆由登录后的预热建好会话，照常能用
        val seats = assertIs<SeatResult.Success>(runBlocking { auth.librarySource.seats("north2east") })
        assertEquals(listOf("A01", "A02", "A10"), seats.seats.map { it.seatId })

        // 体测那一屏自己失败（Gate 会把这条失败画成「重试」页），但不影响登录态
        assertTrue(
            runCatching { runBlocking { auth.ensureSession(DesktopAuth.FITNESS_SITE_KEY) } }.isFailure,
            "体测服务挂着时，补登它应当失败",
        )
        assertTrue(auth.loggedIn, "体测失败不该把登录态弄坏")
        assertEquals(0, fake.fitness.launchCallbacks.get(), "服务挂着时不该有成功的 launch 回调")
    }

    // ══════ 冷启动 ══════

    @Test
    fun `冷启动：同一个数据目录里新开一个 DesktopAuth，恢复之后不再提交密码`() = withFakeCampus {
        val (first, _) = newAuth()
        assertTrue(login(first))
        val postsAfterLogin = fake.library.credentialPosts.get()

        // 模拟冷启动：同一个落盘目录、全新的装配（新的 SessionManager、新的站点实例）
        val (restarted, store) = newAuth()
        assertEquals(1, fake.library.credentialPosts.get(), "新建装配本身不该触发任何登录")
        restarted.restore()

        assertTrue(restarted.loggedIn, "有落盘凭据 ⇒ 直接进已登录态，不该再让用户输一遍")
        assertEquals("", restarted.username, "恢复不该把学号填进登录页的输入框（红线）")
        assertEquals(LibraryFakeUpstream.PASSWORD, AccountStore().get(LibraryFakeUpstream.USERNAME)?.password)
        assertEquals(LibraryFakeUpstream.USERNAME, AccountStore().activeAccountId())

        val site: SiteSession = restarted.librarySite
        val seats = assertIs<SeatResult.Success>(runBlocking { restarted.librarySource.seats("north2east") })
        assertEquals(listOf("A01", "A02", "A10"), seats.seats.map { it.seatId })
        assertEquals(postsAfterLogin, fake.library.credentialPosts.get(), "恢复 + 取数都不该再提交密码")
    }


    @Test
    fun `会话失效时内核自动重登并重放，调用方拿到正确结果`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth))
        val site = auth.librarySite
        val epochBefore = site.loginEpoch
        val postsBefore = fake.library.credentialPosts.get()
        val ticketsBefore = fake.library.tickets.get()

        // 让下一枪业务请求回一个**真的 CAS 登录页**（`CasLoginPages` 认得出）：
        // 内核应判定认证失效 → 重认证 → 重放同一条请求。
        fake.library.expireNextBusinessRequest()
        val areas = runBlocking { auth.librarySource.areas("xingqing2floor") }
        assertEquals(2, areas.size, "重放之后应拿到真数据：$areas")

        assertTrue(site.loginEpoch > epochBefore, "应真的重认证过一次")
        assertTrue(fake.library.tickets.get() > ticketsBefore, "重认证走的是真链路（CAS 又签了 ticket）")
        assertEquals(postsBefore, fake.library.credentialPosts.get(), "TGC 还在 ⇒ 重认证应当免密，不再提交密码")
    }

    @Test
    fun `重新认证：会话还新鲜也重新登录一遍`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth))
        val site = auth.librarySite
        val epochBefore = site.loginEpoch
        assertTrue(site.recentlyValidated, "刚登录完，会话应当在新鲜窗口内")

        runBlocking { auth.reAuthenticate(DesktopAuth.LIBRARY_SITE_KEY) }

        assertEquals(epochBefore + 1, site.loginEpoch, "应当真的重新登录一次")
        assertTrue(site.hasLogin)
    }

    @Test
    fun `一直回登录页：抛共享基类的会话失效异常，由共享屏捕获去重登`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth))

        fake.library.loginMode.set(true)
        val e = assertFailsWith<SessionExpiredException> {
            runBlocking { auth.librarySource.areas("xingqing2floor") }
        }
        assertEquals("图书馆", e.siteName)
        assertEquals("图书馆登录态已失效", e.message)
    }

    // ══════ 退出登录 ══════

    @Test
    fun `退出登录：凭据、cookie、站点快照一起删（共享机器上不留登录态）`() = withFakeCampus {
        val (auth, store) = newAuth()
        assertTrue(login(auth))
        val suffix = AccountContext.suffixFor(LibraryFakeUpstream.USERNAME)
        assertNotNull(AccountStore().get(LibraryFakeUpstream.USERNAME))

        runBlocking { auth.logout() }

        assertTrue(!auth.loggedIn, "退出后应回到登录页")
        assertTrue(AccountStore().list().isEmpty(), "退出登录要把这条账号的记录一并删掉")
        assertNull(AccountStore().activeAccountId(), "激活指针也要清掉，否则下次冷启动会把它恢复回来")
        assertEquals("", auth.username, "退出后界面字段也清空")
        // 这条账号的 cookie 与站点快照都被删（不是「留着下次免密」——桌面是可分发客户端）
        val jarName = "cookies_normal$suffix"
        assertNull(PersistentCookieJar(jarName).findCookieByName("TGC"), "退出后不该还留着 TGC")
        val root = requireNotNull(dataRootOverride)
        assertTrue(!File(root, "$jarName.properties").exists(), "退出后 cookie 文件应被删掉")
        assertTrue(
            !File(root, "sites_normal$suffix.properties").exists(),
            "退出后站点快照文件应被删掉（否则下一个人点一下就能 SSO 直通）",
        )
        // 账号表里连这条记录都没了（多账号之后「退出登录」就是删这一条，见 `DesktopAuth.logout`），
        // 而那份单账号凭据文件里也不该残留密码明文。
        val legacy = File(root, "${JvmCredentialStore.FILE_NAME}.properties")
        val legacyText = if (legacy.exists()) legacy.readText() else ""
        assertTrue(
            !legacyText.contains(LibraryFakeUpstream.PASSWORD),
            "凭据文件里不应再残留密码明文",
        )
        // 再登一次走完整 CAS；`logout()` 抹了 RSA 公钥，假上游给不了 https，所以直接摆好。
        store.rsaPublicKey = TestRsaKey.publicKeyBase64
        assertTrue(login(auth), "退出后应当还能重新登进来：${auth.loginState}")
        assertEquals(2, fake.library.credentialPosts.get(), "第二次登录应重新提交凭据（不是靠残留会话直通）")
    }

    /** `LibraryPages.BASE_URL` 与夹具的 `LIBRARY_BASE` 必须一致 —— 不一致说明有人改了生产基址。 */
    @Test
    fun `夹具与生产都指向同一个座位系统基址`() {
        assertEquals(LibraryFakeUpstream.LIBRARY_BASE, LibraryPages.BASE_URL)
    }

    // ══════ 电子成绩单（dzpz）：自己走 OAuth2 + CAS 的那条路 ══════

    /** 成绩单七步与 PDF 下载的断言在 `:shared:data` 的 `TranscriptApiJvmTest`；这里只验桌面的进门与路由表。 */
    @Test
    fun `真登录之后：电子凭证走桌面进门那一发登得上，且在「真能用」那一栏`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth), "用假下游的账号密码应当登得上：${auth.loginState}")

        // 登录页那一步只是「尽力预热」，所以这里显式确保一次（这正是 `DesktopSiteGate` 干的事：
        // 它调的就是 `auth.ensureSession(siteKey)` → `SessionManager.ensureSite(...)`）
        runBlocking { auth.ensureSession(DesktopAuth.DZPZ_SITE_KEY) }
        assertTrue(auth.sessionManager.getSite(DesktopAuth.DZPZ_SITE_KEY).hasLogin, "dzpz 应当在假上游上登得上")

        // 路由那一行：这条也进了「真能用」
        assertTrue(
            DESKTOP_SUPPORTED_ROUTES.any { it.first == AppRoute.Transcript },
            "电子成绩单该在「真能用」那一栏里",
        )
    }

    // ══════ 加餐券（egc.xjtu.edu.cn）：自己走 OAuth2 + 开放平台那条路 ══════

    @Test
    fun `真登录之后：加餐券自己走完 OAuth2 与开放平台，查券读出夹具样本`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth), "用假下游的账号密码应当登得上：${auth.loginState}")

        // 登录页那一步只是「尽力预热」，这里显式确保一次（这正是 `DesktopSiteGate` 干的事）
        runBlocking { auth.ensureSession(DesktopAuth.COUPON_SITE_KEY) }
        val site = auth.sessionManager.getSite(DesktopAuth.COUPON_SITE_KEY)
        assertTrue(site.hasLogin, "egc 应当在假上游上登得上")
        assertEquals(
            CouponFakeUpstream.AUTH_TOKEN,
            site.localToken["auth_token"],
            "auth_token 来自 SSO 换令牌那一枪（CouponSession.onLoginSuccess 那两行）",
        )

        val source = AppCouponSource(site)
        val pages = runBlocking {
            listOf(
                source.queryCoupons(CouponFilter.USABLE),
                source.queryCoupons(CouponFilter.AVAILABLE),
            )
        }
        val usable = pages[0]
        assertEquals(2, usable.records.size)
        assertEquals(CouponFakeUpstream.USABLE_NAME, usable.records.first().voucherName)
        assertEquals(500L, usable.records.first().amountFen)
        assertEquals("https://egc.xjtu.edu.cn${CouponFakeUpstream.PIC_PATH}", usable.records.first().imageUrl)
        assertEquals(1, pages[1].records.size)
        assertEquals(CouponFakeUpstream.AVAILABLE_NAME, pages[1].records.single().voucherName)
        // 业务请求带着 Authorization（`CouponSession.decorateRequest`）
        assertEquals(CouponFakeUpstream.AUTH_TOKEN, fake.coupon.lastBusinessAuthorization)

        // 路由那一行：这条也进了「真能用」
        assertTrue(
            DESKTOP_SUPPORTED_ROUTES.any { it.first == AppRoute.Coupon },
            "加餐券该在「真能用」那一栏里",
        )
    }

    // ══════ 考勤（bk-kq.xjtu.edu.cn）：自己走直连业务站那条链 ══════

    /** 学期、流水、打卡流水的字段级断言在 `:shared:data` 的 `AttendanceApiJvmTest`；这里只验桌面的进门与路由表。 */
    @Test
    fun `真登录之后：考勤走桌面进门那一发登得上，且在「真能用」那一栏`() = withFakeCampus {
        val (auth, _) = newAuth()
        assertTrue(login(auth), "用假下游的账号密码应当登得上：${auth.loginState}")

        // 登录页那一步只是「尽力预热」，这里显式确保一次（这正是 `DesktopSiteGate` 干的事）
        runBlocking { auth.ensureSession(DesktopAuth.ATTENDANCE_SITE_KEY) }
        assertTrue(auth.sessionManager.getSite(DesktopAuth.ATTENDANCE_SITE_KEY).hasLogin, "考勤应当在假上游上登得上")

        // 路由那一行：这条也进了「真能用」
        assertTrue(
            DESKTOP_SUPPORTED_ROUTES.any { it.first == AppRoute.Attendance },
            "考勤该在「真能用」那一栏里",
        )
    }
}
