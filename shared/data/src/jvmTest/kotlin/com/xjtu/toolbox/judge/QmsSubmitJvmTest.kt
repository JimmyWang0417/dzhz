package com.xjtu.toolbox.judge

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteReply
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class QmsSubmitJvmTest {
    private class Site(private val code: Int) : SiteChannel {
        val calls = mutableListOf<Pair<String?, SiteCall>>()
        override val siteName = "评教"
        override val loginEpoch = 0L
        override fun token(name: String): String? = null
        override suspend fun ensureLogin(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean) = Unit
        override suspend fun image(url: String, referer: String?): ByteArray? = null
        override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply {
            calls += method to call
            return if (method == "GET") SiteReply(200, request.url, """{"data":{"response":{},"labelSurvey":[{"survey":{"id":1,"questions":[]}}]}}""".encodeToByteArray())
            else SiteReply(code, request.url, ByteArray(0))
        }
    }

    private val questionnaire = QmsQuestionnaire(
        responseId = "r1", planTitle = "期末评教", courseName = "高等数学", lecturers = emptyList(), status = "DRAFT",
    )

    @Test
    fun `提交后被跳转走不算交上`() {
        val site = Site(302)
        runBlocking { assertFailsWith<QmsException> { QmsJudgeApi(site).submitBest(questionnaire) } }
        assertEquals("PUT" to SiteCall.SUBMIT, site.calls.last())
        runBlocking { QmsJudgeApi(Site(204)).submitBest(questionnaire) }
    }
}
