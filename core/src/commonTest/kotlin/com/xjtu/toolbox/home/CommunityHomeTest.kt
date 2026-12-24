package com.xjtu.toolbox.home

import com.xjtu.toolbox.community.*
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest

class CommunityHomeTest {
    @Test fun newestEightKeepNumbersAndReplyCounts() {
        assertNull(CommunityHome.summary(emptyList()))
        val posts = (1..10).map { n ->
            GithubDiscussion("id$n", n, "post$n", "body", "", if (n == 10) null else "author",
                GithubDiscussionCategory("category", "name", false), n, false, createdAt = "2026-01-${n.toString().padStart(2, '0')}")
        }
        val stat = assertNotNull(CommunityHome.summary(posts))
        assertEquals("post10", stat.value)
        assertEquals("社区最新发布", stat.detail)
        assertEquals((10 downTo 3).map { "app:${AppRoute.CommunityPost(it).id}" }, stat.lines.map { it.link })
        assertEquals("10 回复", stat.lines.first().detail)
        assertEquals("author · 9 回复", stat.lines[1].detail)
        assertEquals("10", stat.lines.first().badge)
    }

    @Test fun signedOutNeverReadsTheRepository() = runTest {
        val session = object : GithubSession {
            override val login = MutableStateFlow<String?>(null)
            override val repository: GithubDiscussionsRepository get() = error("unexpected request")
            override fun signOut() = error("unexpected logout")
            override suspend fun signIn(accessToken: GithubDeviceAccessToken) = error("unexpected login")
            override suspend fun get(path: String): GithubHttpResponse = error("unexpected request")
        }
        assertNull(CommunityHome.load(session))
    }

    @Test fun signedOutOrReplacedOwnerCannotPublishOrRefreshOldPosts() = runTest {
        val account = MutableStateFlow<String?>("first")
        var calls = 0
        val session = object : GithubSession {
            override val login = account
            override fun signOut() { account.value = null }
            override suspend fun signIn(accessToken: GithubDeviceAccessToken) = error("unexpected login")
            override suspend fun get(path: String): GithubHttpResponse = error("unexpected request")
            override val repository = object : GithubDiscussionsRepository by GraphQlGithubDiscussionsRepository(
                token = { null }, transport = GithubHttpTransport { _, _, _ -> error("unexpected transport") },
            ) {
                override suspend fun list(owner: String, name: String, cursor: String?, query: DiscussionQuery): Result<GithubDiscussionPage> {
                    calls++
                    assertEquals(CommunityRepo.OWNER, owner)
                    assertEquals(CommunityRepo.NAME, name)
                    assertNull(cursor)
                    assertEquals(DiscussionSort.CREATED, query.sort)
                    account.value = "second"
                    val post = GithubDiscussion("p", 1, "private", "", "", null, GithubDiscussionCategory("c", "", false), 0, false)
                    return Result.success(GithubDiscussionPage("r", listOf(post), null))
                }
            }
        }
        val round = CommunityHome.round(session, "first") { true }
        round.refresh(false)
        assertTrue(round.stats.isEmpty())
        round.refresh(true)
        session.signOut()
        round.refresh(true)
        assertEquals(1, calls)
    }
}
