package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.safeParseJsonObject
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class LmsMessageApiTest {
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
}
