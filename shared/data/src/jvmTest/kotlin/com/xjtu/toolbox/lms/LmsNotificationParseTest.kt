package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LmsNotificationParseTest {
    private fun notification(type: String, fields: String) = extractNotification(
        AppJson.parseToJsonElement("""{"type":"$type","payload":{$fields}}""").jsonObject,
    )

    @Test
    fun groupChoosesTargetEvenWhenPayloadContainsMultipleIds() {
        val fields = """"course_id":7,"homework_id":1,"exam_id":2,"activity_id":3,"bulletin_id":4,"homework_title":"作业","exam_title":"测试""""
        val homework = notification("homework_expiring", fields)
        assertEquals(1, homework.activityId)
        assertEquals("作业", homework.title)
        val exam = notification("exam_submit_started", fields)
        assertEquals(lmsExamActivityId(2), exam.activityId)
        assertEquals("测试", exam.title)
        assertNull(exam.bulletinId)
        for (type in listOf("topic_replies", "learning_activity_alert", "video_generated", "activity_opened")) {
            assertEquals(3, notification(type, fields).activityId)
        }
    }

    @Test
    fun missingTargetLeavesCourseOnly() {
        val n = notification("homework_redo", """"course_id":7,"activity_id":4,"homework_id":0""")
        assertEquals(7, n.courseId)
        assertNull(n.activityId)
        assertNull(notification("exam_expiring", """"course_id":7,"activity_id":4""").activityId)
    }

    @Test
    fun bulletinScopeUsesCourseNameAndNeverConfusesMissingCourseIdWithOrg() {
        val org = notification("bulletin_created", """"course_id":7,"bulletin_id":5,"activity_id":4""")
        assertEquals(0, org.courseId)
        assertEquals(5, org.bulletinId)
        assertNull(org.activityId)
        val blank = notification("bulletin_created", """"course_name":"  ","course_id":7,"bulletin_id":5""")
        assertEquals(0, blank.courseId)
        assertEquals(5, blank.bulletinId)
        val course = notification("bulletin_updated", """"course_name":"数学","course_id":7,"bulletin_id":5""")
        assertEquals(7, course.courseId)
        assertEquals(5, course.bulletinId)
        assertNull(notification("bulletin_updated", """"course_name":"数学","bulletin_id":5""").bulletinId)
    }

    @Test
    fun unrecognizedOrgDetailCannotBeMarkedAsRead() {
        fun parse(json: String) = extractOrgBulletinDetail(
            AppJson.parseToJsonElement(json).jsonObject, 5, "https://example.invalid",
        )
        assertNull(parse("""{"id":5,"message":"error"}"""))
        assertNull(parse("""{"id":6,"title":"公告","content":"正文"}"""))
        assertNull(parse("""{"id":5,"course_id":7,"title":"公告","content":"正文"}"""))
        assertEquals("正文", parse("""{"id":5,"title":"公告","content":"正文"}""")?.content)
    }

    @Test
    fun optionalClassificationsAreScopedAndCanFailIndependently() = runBlocking {
        val raw = AppJson.parseToJsonElement("""{"id":3,"classification_id":7}""").jsonObject
        val org = extractBulletin(raw, 0)
        val course = extractBulletin(raw, 1)
        assertNull(course.classificationId)
        var calls = 0
        listOf(course).withOrgClassifications { calls++; emptyMap() }
        assertEquals(0, calls)
        val rows = listOf(org, course)
        val labels = parseOrgClassifications(AppJson.parseToJsonElement(
            """[{"id":7,"name":"教务"},{"id":8,"name":" "},null,{}]""",
        ))
        assertEquals(mapOf(7 to "教务"), labels)
        assertEquals(listOf("教务", null), rows.withOrgClassifications { labels }.map { it.classificationName })
        assertEquals(rows, rows.withOrgClassifications { error("offline") })
        assertEquals(rows, rows.withOrgClassifications { parseOrgClassifications(raw) })
    }
}
