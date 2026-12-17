package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

/**
 * 讨论区数据解析与合并逻辑单元测试（全部采用脱敏与匿名模拟数据）
 */
class LmsForumTest {

    private fun parseJson(raw: String) = AppJson.parseToJsonElement(raw).jsonObject

    @Test
    fun forumUser_roleLabel() {
        assertEquals("教师", LmsForumUser(name = "测试教师A", role = "teacher").roleLabel)
        assertEquals("教师", LmsForumUser(name = "测试教师B", role = "TEACHER").roleLabel)
        assertEquals("学生", LmsForumUser(name = "测试学生A", role = "student").roleLabel)
        assertEquals("助教", LmsForumUser(name = "测试助教A", role = "ta").roleLabel)
        assertEquals("助教", LmsForumUser(name = "测试助教B", role = "assistant").roleLabel)
        assertEquals("管理员", LmsForumUser(name = "Admin", role = "管理员").roleLabel)
        assertNull(LmsForumUser(name = "无角色用户", role = null).roleLabel)
        assertNull(LmsForumUser(name = "空角色用户", role = "   ").roleLabel)
    }

    @Test
    fun forumTopic_isTopped() {
        val normal = LmsForumTopic(id = 1, title = "普通帖子")
        assertFalse(normal.isTopped)

        val teacherTop = LmsForumTopic(id = 2, title = "教师置顶帖", isTeacherTop = true)
        assertTrue(teacherTop.isTopped)

        val sortTop = LmsForumTopic(id = 3, title = "排序置顶帖", topicToppedSort = 1)
        assertTrue(sortTop.isTopped)
    }

    @Test
    fun activity_mergeBrief_preservesTopicCategoryAndCount() {
        val brief = LmsActivity(
            id = 10001,
            type = LmsActivityType.FORUM,
            title = "课程讨论区",
            topicCategoryId = 20001,
            topicCount = 2,
        )

        val detailWithoutBrief = LmsActivity(
            id = 10001,
            type = LmsActivityType.FORUM,
            title = "课程讨论区",
            topicCategoryId = null,
            topicCount = 0,
        )

        val merged = detailWithoutBrief.mergeBrief(brief)
        assertEquals(20001, merged.topicCategoryId)
        assertEquals(2, merged.topicCount)
    }

    @Test
    fun activity_mergeBrief_keepsExistingDetailCategoryAndCount() {
        val brief = LmsActivity(
            id = 10001,
            type = LmsActivityType.FORUM,
            title = "课程讨论区",
            topicCategoryId = 20001,
            topicCount = 2,
        )

        val detailWithCategory = LmsActivity(
            id = 10001,
            type = LmsActivityType.FORUM,
            title = "课程讨论区",
            topicCategoryId = 20001,
            topicCount = 5,
        )

        val merged = detailWithCategory.mergeBrief(brief)
        assertEquals(20001, merged.topicCategoryId)
        assertEquals(5, merged.topicCount)
    }

    @Test
    fun parseForumTopics_mockResponse() {
        val sampleJson = """
        {
          "activity_id": 10001,
          "id": 20001,
          "result": {
            "end": 2,
            "page": 1,
            "page_size": 10,
            "pages": 1,
            "start": 1,
            "total": 2,
            "topics": [
              {
                "content": "<p>测试帖子正文内容1</p>",
                "created_at": "2026-10-09T14:33:15Z",
                "created_by": {
                  "comment": null,
                  "id": 101,
                  "name": "测试学生A",
                  "nickname": null
                },
                "current_user_liked": false,
                "current_user_read": true,
                "enrollments": [
                  {
                    "aliases": [null],
                    "roles": ["student"]
                  }
                ],
                "group_id": 0,
                "has_matched_replies": true,
                "id": 30001,
                "in_common_category": false,
                "is_hot_topic": false,
                "is_teacher_top": false,
                "like_count": 0,
                "read_replies": [
                  { "reply_id": 40001 }
                ],
                "reply_count": 1,
                "title": "测试讨论主题一",
                "topic_topped_sort": 0,
                "unread_reply_count": 0,
                "updated_at": null,
                "uploads": [
                  {
                    "id": 50001,
                    "name": "mock_attachment_1.png",
                    "type": "image",
                    "size": 102400,
                    "reference_id": 60001,
                    "status": "ready"
                  }
                ],
                "user_visits_number": 10
              },
              {
                "content": "<p>测试帖子正文内容2</p>",
                "created_at": "2026-10-09T05:58:23Z",
                "created_by": {
                  "id": 102,
                  "name": "测试学生B"
                },
                "current_user_liked": false,
                "current_user_read": true,
                "enrollments": [
                  {
                    "roles": ["student"]
                  }
                ],
                "id": 30002,
                "like_count": 0,
                "reply_count": 0,
                "title": "测试讨论主题二",
                "uploads": [],
                "user_visits_number": 5
              }
            ]
          }
        }
        """.trimIndent()

        // 真跑生产解析（以前这里手搓了一个 LmsForumTopic 再断言它自己，解析坏了也照样绿）
        val topics = parseJson(sampleJson)["result"]!!.jsonObject["topics"]!!.jsonArray
            .map { extractForumTopic(it.jsonObject, categoryId = 20001) }
        assertEquals(2, topics.size)
        val topic1 = topics[0]
        assertEquals(30001, topic1.id)
        assertEquals(20001, topic1.categoryId)
        assertEquals("测试讨论主题一", topic1.title)
        assertEquals("测试学生A", topic1.createdBy.name)
        assertEquals("学生", topic1.createdBy.roleLabel)
        assertEquals(1, topic1.replyCount)
        assertEquals(10, topic1.userVisitsNumber)
        assertTrue(topic1.currentUserRead)
        assertEquals(1, topic1.uploads.size)
        assertEquals("mock_attachment_1.png", topic1.uploads.first().name)
        assertFalse(topic1.isTopped)
        // 第二条缺了 nickname / updated_at / 置顶字段：照样解析，取缺省值
        val topic2 = topics[1]
        assertEquals("测试讨论主题二", topic2.title)
        assertNull(topic2.updatedAt)
        assertTrue(topic2.uploads.isEmpty())
        assertFalse(topic2.isTopped)
    }

    @Test
    fun parseTopicReplies_mockResponse() {
        val replyJson = """
        {
          "id": 30001,
          "result": [
            {
              "comments": [
                {
                  "content": "<p>收到回复，谢谢！</p>",
                  "created_at": "2026-10-10T08:00:00Z",
                  "created_by": {
                    "id": 101,
                    "name": "测试学生A"
                  },
                  "id": 501,
                  "like_count": 0
                }
              ],
              "content": "<p>测试回帖正文解答</p>",
              "created_at": "2026-10-10T07:38:00Z",
              "created_by": {
                "id": 103,
                "name": "测试学生C",
                "user_no": "2026000001"
              },
              "current_user_liked": true,
              "id": 40001,
              "like_count": 1,
              "reply_count": 1,
              "unread_reply_count": 0,
              "user_visits_number": 7
            }
          ]
        }
        """.trimIndent()

        val replies = parseJson(replyJson)["result"]!!.jsonArray
            .map { extractForumReply(it.jsonObject, topicId = 30001) }
        assertEquals(1, replies.size)
        val reply = replies.single()
        assertEquals(40001, reply.id)
        assertEquals(30001, reply.topicId)
        assertEquals("<p>测试回帖正文解答</p>", reply.content)
        assertEquals("测试学生C", reply.createdBy.name)
        assertEquals("2026000001", reply.createdBy.userNo)
        assertTrue(reply.currentUserLiked)
        assertEquals(1, reply.likeCount)
        assertEquals(1, reply.comments.size)
        assertEquals("测试学生A", reply.comments.first().createdBy.name)
        assertEquals("<p>收到回复，谢谢！</p>", reply.comments.first().content)
    }
}
