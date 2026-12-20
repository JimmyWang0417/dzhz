package com.xjtu.toolbox.lms

import java.io.IOException
import kotlin.test.*
import kotlinx.serialization.json.Json

class LmsCourseToolsTest {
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
            assertFailsWith<IOException>(bad) { courseCapabilities(Json.parseToJsonElement(bad), 3) }
        }
    }

    @Test fun recordsKeepTheirOwnIdentityAndLinkOnlyProvidedNotebooks() {
        val data = Json.parseToJsonElement("""{"correction_books":[
            {"id":1,"notebook_id":4},{"id":1},{"id":3,"title":"例题"}
        ]}""")
        assertEquals(listOf(LmsToolEntry(1, "错题 1", 4), LmsToolEntry(3, "例题")), toolEntries(data, "correction_books", 1))
        val nodes = Json.parseToJsonElement("""[{"id":2,"name":"导数","course_id":1}]""")
        assertEquals("导数", toolEntries(nodes, "knowledge_nodes", 1).single().title)
        assertFailsWith<IOException> { toolEntries(nodes, "knowledge_nodes", 2) }
    }

    @Test fun conflictingIdsAreRejected() {
        val data = Json.parseToJsonElement("""{"1":{"course_id":2,"airChatbot":true}}""")
        assertFailsWith<IOException> { courseCapabilities(data, 1) }
        val node = Json.parseToJsonElement("""{"knowledge_node":{"id":2,"name":"另一节点"}}""")
        assertFailsWith<IOException> { node.summary("knowledge_node", "id", 1, "name") }
    }

    @Test fun unknownFormatDoesNotLookEmpty() {
        val data = Json.parseToJsonElement("""{"error":"not available"}""")
        assertFailsWith<IOException> { toolEntries(data, "knowledge_nodes", 1) }
        assertFailsWith<IOException> { courseCapabilities(data, 1) }
        assertFailsWith<IOException> { courseCapabilities(Json.parseToJsonElement("""{"1":{"airSolver":1}}"""), 1) }
    }
}
