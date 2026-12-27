package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.safeParseJsonObject
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class HarmonyLmsMessageApiTest {
    @Test
    fun ktorFilterUsesTheCurrentCourseAndExcludesDeadlineReceipts() = runTest {
        val identity = KtorLmsIdentity()
        val writes = mutableListOf<String>()
        var changePage = false
        val source = KtorLmsSource(
            http = { url, form ->
                assertNull(form)
                when (url) {
                    "$LMS_SITE_URL/${LmsIndexProfile.PROFILE}" -> """{"id":11}"""
                    "$LMS_SITE_URL/api/courses/7/homework-activities?page=1&page_size=100" -> {
                        if (changePage) identity.beginWeb()
                        """{"homework_activities":[{"id":1,"submitted":true},{"id":2,"status":"returned"}]}"""
                    }
                    else -> fail("Unexpected LMS request: $url")
                }
            },
            identity = identity,
            postReceipt = { writes += it.path; 200 },
            rmsRequest = { fail("Unexpected replay request") },
        )
        assertEquals(setOf(1), source.completedHomework(7))
        assertTrue(writes.isEmpty())
        assertTrue(source.markNonDeadlineNotificationsRead())
        assertTrue(writes.single().startsWith("ntf/users/11/notifications/read?types="))
        assertTrue("types=homework_redo" in writes.single())
        assertFalse("homework_expiring" in writes.single())
        assertTrue(source.markNotificationsRead())
        assertTrue("types=homework_expiring" in writes.last())

        changePage = true
        assertFailsWith<KtorLmsBusyException> { source.completedHomework(7) }
        assertEquals(2, writes.size)
    }

    @Test
    fun listsNeverSendReadReceipts() = runTest {
        val requests = mutableListOf<String>()
        val api = LmsMessageApi(read = { path ->
            requests += path
            """{"bulletins":[],"notifications":[],"unread_count":3}""".safeParseJsonObject()
        }, user = { 10 }, organization = { fail("unnecessary lookup") }, post = { fail("implicit write") })
        assertTrue(api.bulletins(true, 2).isEmpty())
        assertTrue(api.unreadBulletinIds(false).isEmpty())
        assertTrue(api.notifications(20, 10).isEmpty())
        assertEquals(3, api.unreadNotificationCount())
        assertTrue(requests[0].startsWith("api/org-bulletin/bulletins?page=2&"))
        assertTrue(requests[1].startsWith("api/course-bulletins?fields=id&"))
        assertContains(requests[2], "limit=10&offset=20&additionalFields=total_count&removed=only_mobile")
        assertTrue(requests[3].startsWith("ntf/users/10/notifications/unread-count?types="))
    }

    @Test
    fun readScopeAndStatusMatchOriginalEndpoints() = runTest {
        val writes = mutableListOf<String>()
        var org: Int? = null
        val api = LmsMessageApi({ fail(it) }, { 11 }, { org }) {
            writes += it.path
            if (writes.size == 1) 403 else 201
        }
        val course = LmsBulletin(id = 8, courseId = 7)
        assertFalse(api.markBulletinRead(course))
        assertTrue(writes.isEmpty())
        org = LmsIndexProfile.parse("""var globalData={user:{id:11,orgId:45},dept:{id:4},locale:"zh"}""").orgId
        assertFalse(api.markBulletinRead(course))
        assertTrue(api.markBulletinRead(LmsBulletin(id = 9)))
        assertFalse(api.markNotificationsRead(emptyList()))
        assertTrue(api.markNotificationsRead(listOf("alpha", "a&b")))
        assertEquals(listOf("api/bulletins/8/read?org_id=45", "api/org-bulletin/bulletins/9/read",
            "ntf/users/11/notifications/read?types=alpha&types=a%26b"), writes)
    }

    @Test
    fun courseRowsRecoverIndividuallyAndInvalidResponsesDoNotExposeContent() {
        fun courses(body: String) = parseLmsCourses(
            parseLmsResponse(body, { error("expired") }) { error(it) }
        ) { error(it) }
        assertEquals(listOf(4, 6), courses("""{"courses":[{"id":4},null,3,{"id":6}]}""").map { it.id })
        assertTrue(courses("""{"courses":[]}""").isEmpty())
        for (body in listOf("{}", """{"courses":{}}""", "secret", """{"error":"secret","courses":[]}""")) {
            val failure = assertFailsWith<IllegalStateException> { courses(body) }
            assertFalse("secret" in failure.message.orEmpty())
            assertNull(failure.cause)
        }
    }

    @Test
    fun profileLookupOnlyFillsMissingIdentityAndPreservesOrganization() = runTest {
        val page = """user:{orgId:23},dept:{},locale:"zh" """
        val info = LmsIndexProfile.resolve(page) { """{"id":17,"name":"sample"}""".safeParseJsonObject() }
        assertEquals(17, info.id)
        assertEquals(23, info.orgId)
        assertEquals("sample", info.name)
        assertEquals(9, LmsIndexProfile.resolve(page.replace("orgId", "id:9,orgId")) { fail("extra lookup") }.id)
    }
}
