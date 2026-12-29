package com.xjtu.toolbox.feedback

import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.BulletinApi
import com.xjtu.toolbox.bulletin.BulletinRules
import com.xjtu.toolbox.bulletin.BulletinStore
import com.xjtu.toolbox.bulletin.PollResult
import kotlin.time.Clock

/** 反馈页投票区的移动端实现：投票来自公告缓存，票写进 Cloudflare D1 并实时汇总结果。 */
open class MobileFeedbackPolls(
    private val versionName: String,
    private val versionCode: Int,
    separateFeed: Boolean = false,
) : FeedbackPolls {
    private val store by lazy { if (separateFeed) BulletinStore("poll_feed") else BulletinStore() }

    /** 进行中的（按版本、时间窗筛过），加往期最近 [HISTORY] 条。 */
    private fun select(all: List<Bulletin>): List<Bulletin> {
        val now = Clock.System.now()
        val polls = all.filter { it.isPoll && it.active }
        val open = polls.filter {
            !it.isClosedAt(now) && BulletinRules.isActive(it, now, versionName, versionCode)
        }.sortedByDescending { it.id }
        val closed = polls.filter { it.isClosedAt(now) }.sortedByDescending { it.endsAt }.take(HISTORY)
        return open + closed
    }

    private companion object {
        const val HISTORY = 10
        const val OTHER_OPTION = "其他" // l10n-ignore — 已发布内容中的固定标记
    }

    override fun cached(): List<Bulletin> = select(store.peekCached())

    override suspend fun refresh(): List<Bulletin>? {
        val fetched = optional {
            store.refreshFeed(versionName, versionCode) { BulletinApi.fetch(versionName)?.rawJson }
        } ?: return null
        val selected = select(fetched.items)
        val ids = selected.map { it.id }
        val live = if (FeedbackApi.isConfigured && ids.isNotEmpty()) {
            optional { FeedbackApi.pollResults(ids) }.orEmpty()
        } else {
            emptyMap()
        }
        return overlayLiveResults(selected, live)
    }

    private suspend fun <T> optional(block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    internal fun overlayLiveResults(
        polls: List<Bulletin>,
        live: Map<String, FeedbackApi.PollLiveSummary>,
    ): List<Bulletin> {
        if (live.isEmpty()) return polls
        return polls.map { poll ->
            val summary = live[poll.id] ?: return@map poll
            // 实时结果有人投票（或公告里还没有写回静态结果）时用实时统计覆盖
            if (summary.voters == 0 && poll.results.isNotEmpty()) return@map poll
            val known = poll.options.toSet()
            val otherVotes = summary.counts.entries
                .filter { (opt, _) -> opt !in known }
                .sumOf { it.value }
            val merged = poll.options.map { opt -> PollResult(opt, summary.counts[opt] ?: 0) } +
                if (poll.allowOther || otherVotes > 0) listOf(PollResult(OTHER_OPTION, otherVotes)) else emptyList()
            poll.copy(
                results = merged,
                voters = summary.voters,
            )
        }
    }

    override fun myVote(id: String): List<String>? = store.myVote(id)

    override suspend fun vote(poll: Bulletin, selected: List<String>) {
        FeedbackApi.vote(
            pollId = poll.id,
            selected = selected,
            anonId = FeedbackStore.anonId(),
        )
        store.recordVote(poll.id, selected)
    }
}
