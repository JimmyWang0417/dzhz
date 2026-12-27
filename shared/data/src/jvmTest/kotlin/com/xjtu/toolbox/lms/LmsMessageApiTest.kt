package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LmsMessageApiTest {
    private val posted = mutableListOf<String>()
    private fun api(json: String, org: Int? = 7) = LmsMessageApi(
        read = { AppJson.parseToJsonElement(json).jsonObject },
        user = { 1 },
        organization = { org },
        post = { posted += it.path; 201 },
    )

    @Test
    fun `课程公告缺课程编号时报错，不混成全校公告`() = runTest {
        for (row in listOf("""{"id":5,"title":"公告"}""", """{"id":5,"title":"公告","course_id":null}""")) {
            val api = api("""{"bulletins":[$row]}""")
            assertFailsWith<IllegalStateException> { api.bulletins(org = false, page = 1) }
            assertEquals(0, api.bulletins(org = true, page = 1).single().courseId)
        }
    }

    @Test
    fun `课程编号为 null 的公告仍能从消息点开`() = runTest {
        val api = api("""{"bulletins":[{"id":5,"title":"公告","content":"正文","course_id":null}]}""")
        assertEquals(5, api.bulletinDetail(5, 9)?.id)
    }

    @Test
    fun `过滤截止提醒时已读回执保留其他类型但不包含作业截止`() = runTest {
        assertTrue(api("{}").markNotificationsRead(LMS_NON_DEADLINE_TYPES))
        val types = posted.single().substringAfter('?').split('&').map { it.substringAfter('=') }
        assertEquals(LMS_NOTIFICATION_TYPES - "homework_expiring", types)
    }

    @Test
    fun `机构编号是 0 时照样回执已读`() = runTest {
        val bulletin = api("""{"bulletins":[{"id":5,"title":"公告","course_id":9}]}""").bulletins(org = false, page = 1).single()
        assertTrue(api("{}", org = 0).markBulletinRead(bulletin))
        assertTrue(posted.single().endsWith("org_id=0"), posted.toString())
    }

    @Test
    fun `仅明确返回零才视为未提交，缺失次数不能据此重发作业`() = runTest {
        for (row in listOf("""{"id":3}""", """{"id":3,"user_submit_count":null}""")) {
            val reader = LmsActivityReader({ AppJson.parseToJsonElement(row).jsonObject }, { 1 }, { _, _ -> emptyList() })
            assertFailsWith<IllegalStateException> { reader.submitCount(3) }
        }
        val zero = LmsActivityReader({ AppJson.parseToJsonElement("""{"id":3,"user_submit_count":0}""").jsonObject }, { 1 }, { _, _ -> emptyList() })
        assertEquals(0, zero.submitCount(3))
    }

    @Test
    fun `纯文本认得公式符号，只有零宽空格的段落算空`() {
        assertEquals("∑x ∈ R", htmlToPlainText("<p>&sum;x &isin; R</p><p>\u200B</p>"))
    }
}
