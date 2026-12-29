package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.util.decodeUrlComponentOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LmsCourseCatalogTest {
    @Test
    fun outlineUsesCurrentSubmissionStatusBeforeHistoricalCount() = runBlocking {
        val catalog = LmsCourseCatalog { path ->
            if ("/homework-activities?" in path) json(
                """{"homework_activities":[
                    {"id":1,"type":"homework","submission_status":"submitted"},
                    {"id":2,"type":"homework","status":"returned","user_submit_count":1},
                    {"id":3,"type":"homework","is_draft":true,"submitted":true},
                    {"id":4,"type":"homework","submitted":false,"user_submit_count":1}
                ]}""",
            ) else json("""{"activities":[]}""")
        }
        assertEquals(mapOf(1 to true, 2 to false, 3 to false, 4 to false), catalog.outline(7).homeworkSubmitted)
    }

    @Test
    fun schoolSectionsPageAndClaimExactlyTheApkActivities() = runBlocking {
        val visited = mutableListOf<String>()
        val catalog = LmsCourseCatalog { path ->
            visited += path
            when (path.substringBefore('?')) {
                "api/courses/7/activities" -> json(
                    """{"activities":[null,{"id":1,"type":"material"},{"id":2,"type":"vendor-live"},{"id":9,"type":"other"}]}""",
                )
                "api/courses/7/exams" -> json("""{"exams":[{"id":1}]}""")
                "api/course/7/coursewares" -> when {
                    "page=1&" in path -> json("""{"activities":[{"id":1,"type":"material"}],"pages":2}""")
                    "page=2&" in path -> json("""{"activities":[{"id":3,"type":"material"}],"pages":2}""")
                    else -> error("Unexpected page")
                }
                "api/courses/7/homework-activities" -> json(
                    """{"homework_activities":[{"id":4,"type":"homework","user_submit_count":2},{"id":5,"type":"homework"}]}""",
                )
                "api/courses/7/live-activities" -> json("""{"items":[{"id":2},{"id":99}]}""")
                else -> error("Unexpected activity request")
            }
        }
        val result = catalog.outline(7)
        assertEquals(listOf(1, 2, 9, -1, 3, 4, 5), result.activities.map { it.id })
        assertEquals("exam", result.activities.single { it.id == -1 }.typeValue)
        assertEquals(
            listOf("courseware" to listOf(1, 3), "homework" to listOf(4, 5), "exam" to listOf(-1),
                "liveVideo" to listOf(2), "other" to listOf(9)),
            result.categories.map { it.key to it.activityIds },
        )
        assertEquals(mapOf(4 to true, 5 to false), result.homeworkSubmitted)
        val courseware = visited.first { "/coursewares?" in it }.substringAfter("conditions=")
        assertEquals("""{"category":"all","itemsSortBy":{"predicate":"chapter","reverse":false}}""",
            decodeUrlComponentOrNull(courseware))
        val liveQuery = visited.last().substringAfter('?')
        assertEquals("page=1&page_size=100&types[]=vendor-live&types[]=other", decodeUrlComponentOrNull(liveQuery))
    }

    @Test
    fun tabFailureFallsBackWithoutTreatingMissingHomeworkAsCompleted() = runBlocking {
        val partial = LmsCourseCatalog { path ->
            if (path == "api/courses/4/activities") {
                json("""{"activities":[{"id":4,"type":"homework"},{"id":8,"type":"lecture_live"}]}""")
            } else null
        }.outline(4)
        assertEquals(mapOf("homework" to listOf(4), "liveVideo" to listOf(8)),
            partial.categories.associate { it.key to it.activityIds })
        assertTrue(partial.homeworkComplete)
        val unreadable = LmsCourseCatalog { null }.outline(4)
        assertFalse(unreadable.homeworkComplete)
        assertTrue(unreadable.activities.isEmpty())
    }

    @Test
    fun tabFetchPropagatesCancellationAndAccountSwitch() = runBlocking {
        for (error in listOf(CancellationException(), AccountSwitchedException("思源学堂"))) {
            val requests = mutableListOf<String>()
            val catalog = LmsCourseCatalog { path ->
                requests += path
                if (path.endsWith("/activities")) json("""{"activities":[]}""") else throw error
            }
            val thrown = assertFailsWith<Exception> { catalog.outline(1) }
            assertTrue(thrown === error)
            assertEquals(2, requests.size)
        }
    }

    @Test
    fun pagedCategoryStopsAtOriginalLimit() = runBlocking {
        val calls = mutableListOf<Int>()
        val catalog = LmsCourseCatalog { path ->
            when (path.substringBefore('?')) {
                "api/courses/1/homework-activities" -> {
                    val number = path.substringAfter("page=").substringBefore('&').toInt()
                    calls += number
                    json("""{"homework_activities":[{"id":$number,"type":"homework"}],"pages":70}""")
                }
                else -> null
            }
        }
        assertEquals((1..50).toList(), catalog.outline(1).activities.map { it.id })
        assertEquals((1..50).toList(), calls)
    }

    private fun json(source: String) = Json.parseToJsonElement(source).jsonObject
}
