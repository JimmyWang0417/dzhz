package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteReply
import com.xjtu.toolbox.auth.read
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class KtorLmsBrowserIdentityTest {
    @Test
    fun realSiteChannelBlocksDuringWebAndChecksAccountAgainAfterClose() = runTest {
        val identity = KtorLmsIdentity()
        var user = 11
        var profileReads = 0
        var requests = 0
        var openDuringResponse = false
        val backend = object : SiteChannel {
            override val siteName = "LMS"
            override val loginEpoch = 0L
            override fun token(name: String) = null
            override suspend fun ensureLogin(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean) = Unit
            override suspend fun image(url: String, referer: String?) = byteArrayOf(1)
            override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply {
                val body = if (request.url.endsWith(LmsIndexProfile.PROFILE)) {
                    profileReads++
                    """{"id":$user}"""
                } else {
                    requests++
                    if (openDuringResponse) identity.beginWeb()
                    "{}"
                }
                return SiteReply(200, request.url, body.encodeToByteArray())
            }
        }
        val background = KtorLmsChannel(backend, identity)
        val foreground = KtorLmsChannel(backend, identity)
        val request = CasRequest("$LMS_SITE_URL/api/courses")
        background.read(request)
        foreground.read(request)
        assertEquals(1, profileReads)
        openDuringResponse = true
        assertFailsWith<KtorLmsBusyException> { foreground.read(request) }
        assertFailsWith<KtorLmsBusyException> { background.read(request) }
        assertFailsWith<KtorLmsBusyException> { background.image(request.url) }
        identity.endWeb()
        user = 22
        assertFailsWith<KtorLmsExpired> { background.read(request) }
        assertEquals(2, profileReads)
        assertEquals(3, requests)
    }

    @Test
    fun staleProfileCannotReadOtherUsersSubmissionsOrSendReceipt() = runTest {
        var user = 11
        var wrongRead = false
        var posted = false
        val source = KtorLmsSource(
            http = { url, _ ->
                when {
                    url.endsWith(LmsIndexProfile.PROFILE) -> """{"id":$user}"""
                    url.endsWith(LmsIndexProfile.PATH) -> ""
                    url.endsWith("/activities/7") -> """{"id":7,"type":"homework"}"""
                    else -> {
                        wrongRead = true
                        "{}"
                    }
                }
            },
            identity = KtorLmsIdentity(),
            postReceipt = { posted = true; 200 },
            rmsRequest = { null },
        )
        assertEquals(11, source.currentUserId())
        user = 22
        assertFailsWith<KtorLmsExpired> { source.currentUserId() }
        assertFailsWith<KtorLmsExpired> { source.markBulletinRead(LmsBulletin(id = 1, courseId = 2)) }
        source.activityDetail(7, null)
        assertFalse(wrongRead)
        assertFalse(posted)
    }
}
