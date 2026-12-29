package com.xjtu.toolbox.home

import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.community.*
import com.xjtu.toolbox.nav.AppRoute

/** The same read-only, newest-first summary as the mobile discussion list. */
object CommunityHome {
    const val TTL_MS = 30 * 60 * 1000L

    internal fun round(session: GithubSession, owner: String, online: () -> Boolean?) = PublicHomeRound(
        listOf(HomeFeed(HomeFeedSpec.COMMUNITY) { load(session) }),
        current = { session.login.value == owner },
        online = online,
    )

    suspend fun load(session: GithubSession): HomeStat? {
        val owner = session.login.value ?: return null
        val page = session.repository.list(
            CommunityRepo.OWNER, CommunityRepo.NAME, null, DiscussionQuery(sort = DiscussionSort.CREATED),
        ).getOrThrow()
        if (owner != session.login.value) return null
        return summary(page.items)
    }

    internal fun summary(items: List<GithubDiscussion>): HomeStat? {
        val posts = items.sortedByDescending { it.createdAt }.take(PublicHomeCards.TILE_LINES)
        val first = posts.firstOrNull() ?: return null
        return HomeStat(first.title, CoreStrings.current.homeCommunityLatest, posts.map {
            HomeLine(
                it.title, "app:${AppRoute.CommunityPost(it.number).id}",
                listOfNotNull(it.author, CoreStrings.current.homeCommunityReplies(it.comments)).joinToString(" · "), badge = "${it.comments}",
            )
        })
    }
}
