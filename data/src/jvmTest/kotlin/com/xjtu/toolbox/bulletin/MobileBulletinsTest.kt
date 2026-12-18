package com.xjtu.toolbox.bulletin

import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.*
import kotlin.test.*

class MobileBulletinsTest {
    private val raw = """[
        {"id":"one","title":"公告","url":"https://example.invalid/one"},
        {"id":"critical","title":"重要","level":"critical"},
        {"id":"poll","title":"调查","options":["甲","乙"]},
        {"id":"expired","title":"已过期","endsAt":"2001-01-01"},
        {"id":"later","title":"未生效","minVersion":"9.0"},
        {"id":"pkg","title":"更新","level":"update"},
        {"id":"upgrade","title":"升级","forceBelow":"2.0"}
    ]"""
    private val result = BulletinApi.FetchResult(BulletinRules.parsePayload(raw), raw)
    private val submitted = mutableListOf<Pair<String, List<String>>>()
    private val opened = mutableListOf<String>()
    private fun CoroutineScope.controller(
        updater: ((String?) -> Unit)? = null,
        current: () -> Boolean = { true },
        response: suspend (String) -> BulletinApi.FetchResult? = { result },
    ) = MobileBulletins("1.0", 1, this, { opened += it }, updater,
        commit = { if (current()) it() }, fetch = response, vote = { id, choices -> submitted += id to choices })

    @BeforeTest fun reset() {
        keyValueStore("bulletin_store").clear()
        InboxStore.clearAccount(null)
    }

    @Test fun startupUsesTargetedFeedAndRecoversOffline() = runBlocking {
        val feed = controller()
        feed.refresh()
        feed.finishLaunch()
        assertEquals(setOf("one", "critical", "poll"), feed.visible.map { it.id }.toSet())
        assertEquals(setOf("bulletin:one", "bulletin:critical"), InboxStore.load().messages.map { it.id }.toSet())
        assertTrue(feed.showing)
        feed.confirmDialog(feed.visible.first { it.id == "critical" })
        assertFalse(feed.showing)
        assertTrue("bulletin:critical" in InboxStore.load().readAt)
        val offline = controller(response = { error("offline") })
        offline.refresh()
        offline.finishLaunch()
        assertEquals(setOf("one", "poll"), offline.visible.map { it.id }.toSet())
        assertFalse(offline.showing)
    }

    @Test fun damagedResponsesCannotMasqueradeAsEmptyFeeds() {
        for (body in listOf("[", "{}", "[{}]", """{"bulletins":false}""", """{"code":-1}""")) {
            assertNull(BulletinRules.parseFeedOrNull(body))
        }
        assertEquals(emptyList(), BulletinRules.parseFeedOrNull("[]"))
        assertEquals(emptyList(), BulletinRules.parseFeedOrNull("""{"bulletins":[]}"""))
    }

    @Test fun missingCacheAndOfflineDoesNotEraseInboxButConfirmedEmptyDoes() = runBlocking {
        controller().refresh()
        val expected = InboxStore.load().messages
        assertTrue(expected.isNotEmpty())
        BulletinStore().cachedJson = null
        controller(response = { null }).refresh()
        assertEquals(expected, InboxStore.load().messages)
        controller(response = { BulletinApi.FetchResult(emptyList(), "[]") }).refresh()
        assertTrue(InboxStore.load().messages.isEmpty())
    }

    @Test fun inboxClearAndHeroDismissReconcileBothWays() = runBlocking {
        val feed = controller()
        feed.refresh()
        feed.finishLaunch()
        feed.dismiss(feed.visible.first { it.id == "one" })
        assertTrue("bulletin:one" in InboxStore.load().readAt)
        InboxStore.clearMessages(listOf("bulletin:critical"))
        feed.onInboxChanged()
        assertEquals(listOf("poll"), feed.visible.map { it.id })
        assertTrue("critical" in BulletinStore().ackedIds)
    }

    @Test fun openingAndDismissingAPollNeverSubmits() = runBlocking {
        val feed = controller()
        feed.refresh()
        feed.finishLaunch()
        val poll = feed.visible.first { it.id == "poll" }
        feed.onHeroTap(poll)
        feed.dismissDialog(poll)
        yield()
        assertTrue(submitted.isEmpty())
        feed.onHeroTap(poll)
        feed.submitPoll(poll, listOf("乙"))
        yield()
        assertEquals(listOf("poll" to listOf("乙")), submitted)
        assertEquals(listOf("乙"), BulletinStore().myVote("poll"))
        assertFalse(feed.visible.any { it.isPoll })
        feed.onHeroTap(feed.visible.first { it.id == "one" })
        assertEquals(listOf("https://example.invalid/one"), opened)
    }

    @Test fun updaterHostKeepsForceBelowAndEscalatesOnConfirmationOnly() = runBlocking {
        val upgrades = mutableListOf<String?>()
        val feed = controller(updater = { upgrades += it })
        feed.refresh()
        feed.finishLaunch()
        assertEquals(BulletinLevel.FORCE_UPDATE, feed.visible.first().level)
        assertTrue(feed.visible.any { it.id == "pkg" })
        assertTrue(upgrades.isEmpty())
        feed.confirmDialog(feed.visible.first())
        assertEquals(1, upgrades.size)
    }

    @Test fun lateOrCancelledFetchCannotPublish() = runBlocking {
        var current = true
        val feed = controller(current = { current }, response = { current = false; result })
        feed.refresh()
        feed.finishLaunch()
        assertTrue(feed.visible.isEmpty())
        assertNull(BulletinStore().cachedJson)
        assertTrue(InboxStore.load().messages.isEmpty())
        assertFailsWith<CancellationException> {
            controller(response = { throw CancellationException() }).refresh()
        }
        Unit
    }
}
