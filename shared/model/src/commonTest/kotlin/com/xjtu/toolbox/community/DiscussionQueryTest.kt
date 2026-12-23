package com.xjtu.toolbox.community

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiscussionQueryTest {
    private val general = GithubDiscussionCategory("c1", "综合讨论", false, "general")
    private val notice = GithubDiscussionCategory(ANNOUNCEMENT_CATEGORY_ID, "通知公告", false, "通知公告")

    @Test
    fun searchTextCombinesStateAuthorCategoryAndSort() {
        val text = discussionSearchText(
            "o", "r",
            DiscussionQuery(categoryNames = listOf("综合\"讨论", "闲聊"), state = DiscussionStateFilter.CLOSED, sort = DiscussionSort.CREATED, author = "@a b-1"),
        )
        assertEquals("repo:o/r is:discussion is:closed author:ab-1 category:\"综合讨论\" category:\"闲聊\" sort:created-desc", text)
    }

    @Test
    fun searchTextDefaultsToOpenAndRecentlyUpdated() {
        assertEquals("repo:o/r is:discussion is:open sort:updated-desc", discussionSearchText("o", "r", DiscussionQuery()))
        assertEquals(
            "repo:o/r is:discussion sort:updated-desc",
            discussionSearchText("o", "r", DiscussionQuery(state = DiscussionStateFilter.ALL)),
        )
    }

    @Test
    fun legacyAnnouncementCategoryIsReadOnlyForEveryone() {
        for (perm in listOf("ADMIN", "MAINTAIN", "WRITE", "TRIAGE", "READ", null)) {
            assertFalse(canPostIn(notice, perm), perm.toString())
        }
    }

    @Test
    fun otherCategoriesAreOpenToEveryone() {
        for (perm in listOf("ADMIN", "WRITE", "READ", null)) assertTrue(canPostIn(general, perm), perm.toString())
    }

    @Test
    fun postableCategoriesNeverOfferLegacyAnnouncementCategory() {
        val all = listOf(general, notice)
        for (perm in listOf("ADMIN", "MAINTAIN", "WRITE", "TRIAGE", "READ", null)) {
            assertEquals(listOf(general), postableCategories(all, perm), perm.toString())
        }
    }
}
