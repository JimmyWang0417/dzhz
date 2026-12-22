package com.xjtu.toolbox.feedback

import com.xjtu.toolbox.bulletin.BulletinRules
import com.xjtu.toolbox.bulletin.BulletinStore
import com.xjtu.toolbox.bulletin.PollResult
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class MobileFeedbackPollsTest {
    private val data = """{"bulletins":[
        {"id":"p","title":"Example","body":"Question","options":["A","B"]},
        {"id":"notice","title":"Announcement","body":"Body"},
        {"id":"disabled","active":false,"title":"Hidden","body":"Question","options":["A","B"]}
    ]}"""
    private val polls = MobileFeedbackPolls("1.0.0", 1, separateFeed = true)

    @BeforeTest fun reset() = keyValueStore("bulletin_store").clear()

    @Test fun separatePollFeedDoesNotPublishRawNoticesButSharesTheVoteLedger() = runBlocking {
        BulletinStore().refreshFeed("1.0.0", 1) { """{"bulletins":[]}""" }
        BulletinStore("poll_feed").refreshFeed("1.0.0", 1) { data }
        assertTrue(BulletinStore().peekArchived().isEmpty())
        assertEquals(listOf("p"), polls.cached().map { it.id })
        assertTrue(BulletinStore().peekCached().isEmpty())
        BulletinStore().recordVote("p", listOf("B"))
        assertEquals(listOf("B"), polls.myVote("p"))
    }

    @Test fun liveTalliesIncludeCustomOptionsAndRetainStaticFallback() {
        val poll = BulletinRules.parsePayload(data).first()
        val summary = FeedbackApi.PollLiveSummary(5, mapOf("A" to 1, "custom" to 4), 0)
        val merged = polls.overlayLiveResults(listOf(poll), mapOf("p" to summary)).single()
        assertEquals(5, merged.voters)
        assertEquals(listOf(PollResult("A", 1), PollResult("B", 0), PollResult("其他", 4)), merged.results)
        val empty = summary.copy(voters = 0, counts = emptyMap())
        assertEquals(merged, polls.overlayLiveResults(listOf(merged), mapOf("p" to empty)).single())
    }
}
