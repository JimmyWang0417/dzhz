package com.xjtu.toolbox.lms

import kotlin.test.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

class LmsCourseToolsTest {
    @Test fun toolsUseOnlyTheirReadPaths() = runBlocking {
        val responses = linkedMapOf(
            "api/air-credit/user/courses/ai-ability" to """{"7":["airSolver"]}""",
            "api/air-agent/courses/7/persona" to """{"course_id":7,"name":"课程助手"}""",
            "api/course/7/knowledge-nodes" to """[{"id":12,"course_id":7,"name":"导数"}]""",
            "api/knowledge-node/12" to """{"id":12,"name":"导数"}""",
            "api/courses/7/correction-books" to """[{"id":23,"notebook_id":34}]""",
            "api/correction-books/23/subject" to """{"correction_book_id":23,"title":"例题"}""",
            "api/notebooks/34" to """{"id":34,"title":"练习"}""",
        )
        val requests = mutableListOf<String>()
        val tools = LmsCourseToolsApi { path ->
            assertTrue(LmsPath.isReadPath("/$path"), path)
            requests.add(path)
            Json.parseToJsonElement(responses.getValue(path))
        }

        assertFailsWith<IllegalArgumentException> { tools.aiCapabilities(0) }
        assertFailsWith<IllegalArgumentException> { tools.nodeDetail(-1) }
        assertTrue(requests.isEmpty())
        assertEquals(listOf("AI 答疑"), tools.aiCapabilities(7))
        assertEquals("课程助手", tools.assistant(7))
        assertEquals("导数", tools.nodeDetail(tools.nodes(7).single().id))
        val correction = tools.corrections(7).single()
        assertEquals("例题", tools.subject(correction.id))
        assertEquals("练习", tools.notebook(assertNotNull(correction.notebookId)))
        assertEquals(responses.keys.toList(), requests)
        assertFalse(LmsPath.isReadPath("/api/air-agent/courses/7/chat"))
    }

    @Test fun abilitiesAreScopedToSelectedCourse() {
        val data = Json.parseToJsonElement("""{"courses":[
            {"course_id":1,"abilities":{"airChatbot":true,"videoAiTopic":false}},
            {"course_id":2,"abilities":["knowledgeGraph","airSolver","videoAiCaption"]}
        ]}""")
        assertEquals(listOf("AI 对话"), courseCapabilities(data, 1))
        assertEquals(listOf("知识图谱", "AI 答疑", "视频智能字幕"), courseCapabilities(data, 2))
        assertTrue(courseCapabilities(data, 3).isEmpty())
    }

    @Test fun absentCourseNeedsARecognizableCourseMap() {
        val map = Json.parseToJsonElement("""{"1":["airSolver"],"2":{"abilities":{"airChatbot":true}}}""")
        assertTrue(courseCapabilities(map, 3).isEmpty())
        assertEquals(listOf("AI 答疑"), courseCapabilities(map, 1))
        for (bad in listOf(
            """{}""", """{"1":{"course_id":2,"airSolver":true}}""",
            """{"1":{"airSolver":0}}""", """{"1":[],"error":"invalid"}""",
            """{"course_id":1,"airChatbot":true}""", """{"03":["airSolver"]}""",
        )) {
            assertFailsWith<LmsCourseToolsResponseException>(bad) { courseCapabilities(Json.parseToJsonElement(bad), 3) }
        }
    }

    @Test fun recordsKeepTheirOwnIdentityAndLinkOnlyProvidedNotebooks() {
        val data = Json.parseToJsonElement("""{"correction_books":[
            {"id":1,"notebook_id":4},{"id":1},{"id":3,"title":"例题"}
        ]}""")
        assertEquals(listOf(LmsToolEntry(1, "错题 1", 4), LmsToolEntry(3, "例题")), toolEntries(data, "correction_books", 1))
        val nodes = Json.parseToJsonElement("""[{"id":2,"name":"导数","course_id":1}]""")
        assertEquals("导数", toolEntries(nodes, "knowledge_nodes", 1).single().title)
        assertFailsWith<LmsCourseToolsResponseException> { toolEntries(nodes, "knowledge_nodes", 2) }
    }

    @Test fun conflictingIdsAreRejected() {
        val data = Json.parseToJsonElement("""{"1":{"course_id":2,"airChatbot":true}}""")
        assertFailsWith<LmsCourseToolsResponseException> { courseCapabilities(data, 1) }
        val node = Json.parseToJsonElement("""{"knowledge_node":{"id":2,"name":"另一节点"}}""")
        assertFailsWith<LmsCourseToolsResponseException> { node.summary("knowledge_node", "id", 1, "name") }
    }

    @Test fun unknownFormatDoesNotLookEmpty() {
        val data = Json.parseToJsonElement("""{"error":"not available"}""")
        assertFailsWith<LmsCourseToolsResponseException> { toolEntries(data, "knowledge_nodes", 1) }
        assertFailsWith<LmsCourseToolsResponseException> { courseCapabilities(data, 1) }
        assertFailsWith<LmsCourseToolsResponseException> { courseCapabilities(Json.parseToJsonElement("""{"1":{"airSolver":1}}"""), 1) }
    }
}
