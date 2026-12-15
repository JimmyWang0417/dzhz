package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.auth.AccessMode
import com.xjtu.toolbox.auth.FitnessSession
import com.xjtu.toolbox.auth.withSiteLoginAndManager
import com.xjtu.toolbox.library.LibraryFakeUpstream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** 体测站点真登录链与 [FitnessApi] 取数的字段级口径（原在桌面端 `DesktopAuthLibraryJvmTest`，#988 挪到这里）。 */
class FitnessApiJvmTest {

    @Test
    fun `夹具与生产都指向同一个体测站点`() {
        // URL 漂了的话，下面这些断言测的就不是真协议
        assertEquals(FitnessProtocol.TARGET_HOST, FitnessFakeUpstream.HOST)
        assertEquals(FitnessProtocol.LOGIN_URL, FitnessFakeUpstream.LOGIN_URL)
        assertEquals(FitnessProtocol.H5_HOME_URL, FitnessFakeUpstream.H5_HOME_URL)
        assertEquals(FitnessProtocol.API_V3, FitnessFakeUpstream.API_V3)
        assertEquals(FitnessProtocol.USER_INFO_URL, FitnessFakeUpstream.USER_INFO_URL)
        assertEquals(FitnessProtocol.LEGACY_API_ROOT, FitnessFakeUpstream.LEGACY_API_ROOT)
    }

    /** 会话是从 CAS 回跳的那个 URL 里解出来的（不是往快照里塞的）。 */
    @Test
    fun `真登录：体测站点自己走完 CAS 回跳，快照里落着 launch 的会话字段`() {
        withSiteLoginAndManager(FitnessSession(), "fitness") { site, fake, _ ->
            assertTrue(site.hasLogin, "体测站点应是已登录态")
            assertEquals(1, fake.fitness.launchCallbacks.get(), "CAS 回跳只该发出一次 launch 回调")
            assertTrue(fake.fitness.casRedirects.get() >= 1, "没带 ticket 时应当被交给统一认证")
            assertTrue(fake.fitness.userInfoCalls.get() >= 1, "postLogin 里那一枪 UserInfo 应当打到夹具")
            assertTrue(fake.library.tickets.get() >= 1, "统一认证应当真签过 ticket")

            // ⚠️ `user_type` 被 `extractLaunch` 换算成 `role` 后不保留，所以按 `role` 断言。
            for (field in FitnessProtocol.SESSION_FIELDS) {
                assertTrue(site.localToken[field]?.isNotBlank() == true, "快照里缺 $field：${site.localToken}")
            }
            for (field in FitnessProtocol.REQUIRED_LAUNCH_FIELDS - "user_type") {
                assertTrue(site.localToken[field]?.isNotBlank() == true, "快照里缺 $field：${site.localToken}")
            }
            assertEquals(FitnessFakeUpstream.UID, site.localToken["uid"])
            assertEquals(FitnessFakeUpstream.TOKEN, site.localToken["token"])
            assertEquals(FitnessFakeUpstream.STUDENT_NUM, site.localToken["student_num"])
            assertEquals(FitnessFakeUpstream.CARD_ID, site.localToken["card_id"])
            assertEquals(FitnessFakeUpstream.NONCE, site.localToken["nonce"])
            // role 由 user_type 换算（ROLE_BY_USER_TYPE），referer 取的是回调的碎片路径
            assertEquals(
                FitnessProtocol.ROLE_BY_USER_TYPE.getValue(FitnessFakeUpstream.USER_TYPE).toString(),
                site.localToken["role"],
            )
            assertEquals(FitnessProtocol.H5_HOME_URL, site.localToken["referer_url"])
        }
    }

    @Test
    fun `取数：学年与成绩逐项读出，v3 挂了由 legacy 给出同一份，清掉 cookie 后能自己重登`() {
        withSiteLoginAndManager(FitnessSession(), "fitness") { site, fake, manager ->
            val api = FitnessApi(site)
            val years = runBlocking { api.years() }
            assertEquals(
                listOf(
                    FitnessYear(FitnessFakeUpstream.YEAR_OLD, FitnessFakeUpstream.YEAR_OLD_NAME, checked = false),
                    FitnessYear(FitnessFakeUpstream.YEAR_NEW, FitnessFakeUpstream.YEAR_NEW_NAME, checked = true),
                ),
                years,
            )

            val score = runBlocking { api.score(FitnessFakeUpstream.YEAR_NEW) }
            assertTrue(fake.fitness.v3Calls.get() >= 2, "v3 端点应当真被打过（学年 + 成绩）")
            assertEquals(FitnessFakeUpstream.STUDENT_NUM, score.studentNumber)
            assertEquals(FitnessFakeUpstream.STUDENT_NAME, score.studentName)
            assertEquals("78.80", score.totalScore, "总分要过 `formatFitnessScore`（两位小数）")
            assertEquals("良好", score.totalGrade)
            assertEquals(FitnessFakeUpstream.SEX, score.sex)
            assertEquals(FitnessFakeUpstream.GRADE, score.grade)
            assertEquals(FitnessFakeUpstream.REPORT_STATUS, score.reportStatus)

            assertEquals(
                listOf("身高 / 体重", "肺活量", "立定跳远", "坐位体前屈", "引体向上", "50 米", "1000 米"),
                score.items.map { it.name },
            )
            assertEquals(
                listOf("85.00", "4123.00", "2.31", "12.50", "9.00", "未测", "4.12"),
                score.items.map { it.value },
            )
            assertEquals(
                listOf("良好", "优秀", "良好", "优秀", "及格", "缺项", "良好"),
                score.items.map { it.grade },
            )
            assertEquals(
                listOf("good", "excellent", "good", "excellent", "pass", "", "good"),
                score.items.map { it.tone },
            )

            // ── legacy 那一路（`FitnessApi` 的兜底）：两路必须给出同一份业务数据 ──
            fake.fitness.v3Down.set(true)
            val viaLegacy = runBlocking { api.score(FitnessFakeUpstream.YEAR_NEW) }
            assertEquals(score, viaLegacy, "v3 挂了应当由 legacy 给出同一份成绩")
            assertTrue(fake.fitness.legacyCalls.get() >= 1, "应当真打到 legacy 端点")
            fake.fitness.v3Down.set(false)

            // ── 体测这条链自己就能登进来：把 cookie（含 TGC）全清掉再强制重登一次 ──
            manager.backend(AccessMode.NORMAL).cookieJar.clear()
            val postsBefore = fake.library.credentialPosts.get()
            runBlocking {
                site.ensureLogin(
                    LibraryFakeUpstream.USERNAME,
                    LibraryFakeUpstream.PASSWORD,
                    force = true,
                    userInitiated = true,
                )
            }
            assertEquals(
                postsBefore + 1,
                fake.library.credentialPosts.get(),
                "TGC 被清掉后，体测这次登录应当自己提交一次凭据（CAS 表单 POST）",
            )
            assertEquals(2, fake.fitness.launchCallbacks.get(), "并且又走了一遍 CAS 回的 launch 回调")
            assertEquals(FitnessFakeUpstream.TOKEN, site.localToken["token"], "快照里的 token 应当是夹具发的那份")
            assertEquals(years, runBlocking { FitnessApi(site).years() }, "重登之后取数照样读得出")
        }
    }
}
