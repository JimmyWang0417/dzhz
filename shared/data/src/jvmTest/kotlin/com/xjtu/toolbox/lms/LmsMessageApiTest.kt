package com.xjtu.toolbox.lms

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class LmsMessageApiTest {
    @Test
    fun disabledMessageReminderSkipsListRequestAfterProfileLookup() = runBlocking {
        var enabled = true
        val paths = mutableListOf<String>()
        val api = LmsMessageApi(
            read = { path ->
                paths += path
                buildJsonObject { put("notifications", buildJsonArray {}) }
            },
            user = {
                enabled = false
                42
            },
            organization = { null },
            post = { 200 },
        )

        val result = api.notifications(0, enabled = { enabled })

        assertEquals(emptyList(), result)
        assertEquals(0, paths.size)
    }

    @Test
    fun enabledMessageReminderReadsTheRequestedNotificationPage() = runBlocking {
        val paths = mutableListOf<String>()
        val api = LmsMessageApi(
            read = { path ->
                paths += path
                buildJsonObject { put("notifications", buildJsonArray {}) }
            },
            user = { 42 },
            organization = { null },
            post = { 200 },
        )

        assertEquals(emptyList(), api.notifications(30, enabled = { true }))
        assertEquals(1, paths.size)
        assertEquals(true, paths.single().contains("offset=30"))
    }
}
