package com.xjtu.toolbox.core.net

import com.xjtu.toolbox.notification.NotificationSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class CampusNoticeApiTest {
    /** campus-api 没写日期的跟着同一来源前一条走，不当成今天的，也不跟着别的来源。 */
    @Test fun undatedNoticesFollowTheirNeighbourInTheSameSource() = runTest {
        val body = """{"code":0,"data":{"hasMore":false,"items":[
            {"source":"JWC","title":"教务一","url":"https://example.invalid/1","date":"2026-12-10"},
            {"source":"EE","title":"电气一","url":"https://example.invalid/2","date":"2026-12-05"},
            {"source":"JWC","title":"没写日期","url":"https://example.invalid/3","date":null},
            {"source":"JWC","title":"教务二","url":"https://example.invalid/4","date":"2026-12-02"}]}}"""
        val api = CampusNoticeApi(HttpClient(MockEngine { respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json")) }))

        val items = api.merged(listOf(NotificationSource.JWC, NotificationSource.EE), 1).items

        assertEquals(listOf("教务一", "没写日期", "电气一", "教务二"), items.map { it.title })
        val undated = items[1]
        assertEquals("2026-12-10" to false, undated.date.toString() to undated.dated)
    }
}
