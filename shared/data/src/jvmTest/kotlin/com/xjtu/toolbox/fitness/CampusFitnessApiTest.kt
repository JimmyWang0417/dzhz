package com.xjtu.toolbox.fitness

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Test
import kotlin.test.*

class CampusFitnessApiTest {
    @Test fun noticeAttachmentsResolveAgainstSchoolPageAndRejectUnsafeSchemes() = runBlocking<Unit> {
        val api = CampusFitnessApi { _, _, _, _ ->
            Json.parseToJsonElement("""{"content":"<p>公告正文</p><a href='/uploads/notice.pdf'>附件</a><img src='../../../images/test.jpg'><a href='https://example.org/file.pdf'>外链</a><a href='http://example.org/plain'>明文</a><a href='javascript:alert(1)'>脚本</a>"}""")
        }
        val notice = api.notice("test")
        assertEquals(listOf(
            "https://tyxylp.xjtu.edu.cn/uploads/notice.pdf",
            "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/images/test.jpg",
            "https://example.org/file.pdf",
        ), notice.links)
        assertTrue(notice.information.fields.any { it.value.contains("公告正文") })
    }
    @Test fun graduationUsesSchoolScoreAndHandlesResultEnvelope() = runBlocking<Unit> {
        val api = CampusFitnessApi { path, _, legacy, write ->
            assertEquals("fitness/getGraduationScore", path)
            assertTrue(legacy)
            assertFalse(write)
            Json.parseToJsonElement("""{"result":true,"data":{"scoreTotal":"免测","scoreGrade":"免测","allScore":false,"score1":0}}""")
        }
        assertEquals(listOf(SportsField("毕业分数", "免测"), SportsField("毕业等级", "免测")), api.graduation().fields)
        val denied = CampusFitnessApi { _, _, _, _ -> Json.parseToJsonElement("""{"result":false,"msg":"尚未毕业"}""") }
        assertEquals("尚未毕业", assertFailsWith<CampusSportsFailure> { denied.graduation() }.message)
        val empty = CampusFitnessApi { _, _, _, _ -> Json.parseToJsonElement("""{"result":true,"data":[]}""") }
        assertEquals("学校暂未返回毕业分数", assertFailsWith<CampusSportsFailure> { empty.graduation() }.message)
        val blank = CampusFitnessApi { _, _, _, _ -> Json.parseToJsonElement("""{"result":true,"msg":"尚未毕业","data":{}}""") }
        assertEquals("尚未毕业", assertFailsWith<CampusSportsFailure> { blank.graduation() }.message)
    }

    @Test fun qrCodeUsesOfficialStudentNumberRatherThanOtherQrMetadata() = runBlocking<Unit> {
        val api = CampusFitnessApi { path, _, legacy, write ->
            assertEquals("WpLogin/UserInfo", path)
            assertFalse(legacy)
            assertFalse(write)
            Json.parseToJsonElement("""{"number":"test-student","qrcode_info":"not-the-code"}""")
        }
        assertEquals("test-student", api.qrCode())
    }

    @Test fun moduleLaunchRejectsForeignOriginsAndSignsOnlySchoolUrls() {
        val tokens = mapOf("uid" to "test-user", "token" to "test-token", "school_id" to "test-school", "student_num" to "test-student")
        val disallowed = listOf(
            "https://example.com/view", "//example.com/view", "javascript:alert(1)", "http://tyxylp.xjtu.edu.cn/test",
            "/bdlp_h5_fitness_test/view/../../outside",
            "/bdlp_h5_fitness_test/view/%2E%2e/%2E%2e/outside",
            "/bdlp_h5_fitness_test/view/test%2f..%2foutside",
        )
        for (url in disallowed) {
            assertFails { FitnessProtocol.buildModuleUrl(tokens, url) }
        }
        val url = FitnessProtocol.buildModuleUrl(tokens, "/bdlp_h5_fitness_test/view/fitness/homepage/graduation.html").toHttpUrl()
        assertEquals("test-user", url.queryParameter("uid"))
        assertEquals(32, url.queryParameter("sign")!!.length)
    }
}
