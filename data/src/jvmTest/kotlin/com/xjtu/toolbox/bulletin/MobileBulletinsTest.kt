package com.xjtu.toolbox.bulletin

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.nav.AppRoute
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
        keyValueStore("bulletin_store").clear()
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

    @Test fun restoredDetailCannotBypassVersionOrUpdaterChecks() {
        val stale = AppRoute.NoticeDetail("one", title = "旧标题", body = "旧正文", url = "https://example.invalid/old")
        val ordinary = result.items.first { it.id == "one" }
        assertEquals(AppRoute.NoticeDetail.of(ordinary), initialBulletinDetail(stale, "1.0", 1, false) { result.items })
        assertEquals(stale, initialBulletinDetail(stale, "1.0", 1, false) { emptyList() })
        for (id in listOf("pkg", "upgrade", "poll", "expired", "later")) {
            val route = stale.copy(noticeId = id)
            assertEquals(AppRoute.NoticeDetail(id), initialBulletinDetail(route, "1.0", 1, false) { result.items })
        }
        val targeted = ordinary.copy(targetVersionCode = 2)
        assertEquals(AppRoute.NoticeDetail("one"), initialBulletinDetail(stale, "1.0", 2, false) { listOf(targeted) })
        assertEquals(targeted, targeted.forMobileDetail("1.0", 1, false))
        assertNull(targeted.forMobileDetail("1.0", 2, false))
    }

    @Test fun offlineUpdateSnapshotRequiresAnUpdaterAndAndroidKeepsInlineContent() {
        for (level in listOf("update", "upgrade", "force_update", "force-update")) {
            val route = AppRoute.NoticeDetail("pkg", level, "旧更新", "请升级", "https://example.invalid/pkg")
            assertEquals(AppRoute.NoticeDetail("pkg"), initialBulletinDetail(route, "1.0", 1, false) { emptyList() })
            assertEquals(route, initialBulletinDetail(route, "1.0", 1, true) { error("不应读取缓存") })
        }
    }

    @Test fun readingDetailWaitsForInboxAndDoesNotDismissOrAcknowledge() = runBlocking {
        val read = BulletinRead()
        assertFalse(read.markWhenPresent("critical"))
        assertTrue(InboxStore.load().readAt.isEmpty())
        val feed = controller()
        feed.refresh()
        feed.finishLaunch()
        assertTrue(read.markWhenPresent("critical"))
        val marked = InboxStore.load().readAt
        assertEquals(setOf("bulletin:critical"), marked.keys)
        assertTrue(read.markWhenPresent("critical"))
        assertEquals(marked, InboxStore.load().readAt)
        assertTrue(BulletinStore().ackedIds.isEmpty())
        assertTrue(BulletinStore().dismissedIds.isEmpty())
        assertTrue(feed.visible.any { it.id == "critical" })
    }

    @Test fun aLateDetailCannotMarkMessagesAfterSwitchingAwayAndBack() = runBlocking {
        val previous = AccountContext.switchEpoch
        val read = BulletinRead()
        try {
            controller().refresh()
            AccountContext.advanceSwitchEpoch()
            read.markWhenPresent("one")
            assertTrue(InboxStore.load().readAt.isEmpty())
        } finally {
            AccountContext.switchEpoch = previous
        }
    }

    @Test fun coldDetailCanRetryAnUnavailableFeedAndRejectsExpiredContent() = runBlocking {
        val store = BulletinStore()
        suspend fun resolve(id: String, response: BulletinApi.FetchResult?) =
            resolveMobileBulletin(id, "1.0", 1, false, store) { response }
        assertFailsWith<IllegalStateException> { resolve("one", null) }
        assertNull(store.cachedJson)
        assertEquals("one", resolve("one", result)?.id)
        assertEquals(raw, store.cachedJson)
        assertNull(resolve("absent", result))
        assertNull(resolve("expired", result))
        assertFailsWith<CancellationException> {
            resolveMobileBulletin("one", "1.0", 1, false, store) { throw CancellationException() }
        }
        Unit
    }

    @Test fun failedMarketCheckNeedsExplicitRetryAndNeverFallsBackToThePackageUrl() = runBlocking {
        val store = BulletinStore()
        val payload = """[
            {"id":"required","title":"更新","forceBelow":"2.0","url":"https://example.invalid/app.apk"},
            {"id":"expired","title":"过期","level":"update","endsAt":"2001-01-01"},
            {"id":"later","title":"高版本","level":"update","minVersion":"9.0"},
            {"id":"poll","title":"调查","level":"update","options":["甲","乙"]},
            {"id":"ordinary","title":"普通","url":"https://example.invalid/app.apk"}
        ]"""
        val response = BulletinApi.FetchResult(BulletinRules.parsePayload(payload), payload)
        var checks = 0
        val updates = MobileUpdates("1.0", 1, MarketUpdateChannel("fixture", {
            checks++
            if (checks < 3) error("offline")
            """{"version":"2.0","code":2}"""
        }, { opened += "market"; true }))
        suspend fun resolve(id: String, retry: Boolean = false) =
            resolveMobileBulletin(id, "1.0", 1, false, store, updates, retry) { response }
        repeat(2) { assertFailsWith<BulletinUpdateCheckFailed> { resolve("required") } }
        assertNull(updates.synthetic())
        assertFalse(updates.openBulletin(store, "required"))
        for (id in listOf("missing", "expired", "later", "poll")) assertNull(resolve(id, true))
        assertNull(assertNotNull(resolve("ordinary", true)).url)
        assertEquals(1, checks)
        assertFailsWith<BulletinUpdateCheckFailed> { resolve("required", true) }
        assertEquals(2, checks)
        val recovered = assertNotNull(resolve("required", true))
        assertEquals(BulletinLevel.FORCE_UPDATE, recovered.level)
        assertNull(recovered.url)
        assertEquals(3, checks)
        assertTrue(opened.isEmpty())
        assertTrue(updates.openBulletin(store, "required"))
        assertEquals(listOf("market"), opened)
    }

    @Test fun disabledChannelAndWithdrawnOrNoLongerApplicableUpdatesDoNotOfferRetry() = runBlocking {
        val store = BulletinStore()
        val disabled = MobileUpdates("1.0", 1, null)
        assertNull(resolveMobileBulletin("pkg", "1.0", 1, false, store, disabled, true) { result })
        assertEquals(MobileUpdateStatus.Unavailable, disabled.status.value)
        var checks = 0
        val updates = MobileUpdates("1.0", 1, MarketUpdateChannel("fixture", {
            if (++checks == 1) error("offline")
            "current"
        }, { false }))
        assertFailsWith<BulletinUpdateCheckFailed> {
            resolveMobileBulletin("pkg", "1.0", 1, false, store, updates) { result }
        }
        assertNull(resolveMobileBulletin("pkg", "1.0", 1, false, store, updates, true) {
            BulletinApi.FetchResult(emptyList(), "[]")
        })
        assertEquals(1, checks)
        assertNull(resolveMobileBulletin("pkg", "1.0", 1, false, store, updates, true) { result })
        assertEquals(2, checks)
        assertEquals(MobileUpdateStatus.Current, updates.status.value)
    }

    @Test fun retryRechecksTheCommittedFeedAfterWaitingForTheMarket() = runBlocking {
        val store = BulletinStore()
        var offline = true
        val updates = MobileUpdates("1.0", 1, MarketUpdateChannel("fixture", {
            if (offline) error("offline")
            store.refreshFeed("1.0", 1) { "[]" }
            """{"version":"2.0","code":2}"""
        }, { false }))
        assertFailsWith<BulletinUpdateCheckFailed> {
            resolveMobileBulletin("pkg", "1.0", 1, false, store, updates) { result }
        }
        offline = false
        assertNull(resolveMobileBulletin("pkg", "1.0", 1, false, store, updates, true) { result })
        assertFalse(updates.openBulletin(store, "pkg"))
    }

    @Test fun failedSyntheticOpenRetriesOnlyItsVerifiedIdAndNeverOpensAutomatically() = runBlocking {
        var checks = 0
        var opens = 0
        val updates = MobileUpdates("1.0", 1, MarketUpdateChannel("fixture", {
            checks++
            """{"version":"2.0","code":2}"""
        }, { opens++; false }))
        updates.check()
        val original = assertNotNull(updates.synthetic())
        assertFalse(updates.open(original))
        assertNull(updates.synthetic())
        val store = BulletinStore()
        assertNull(resolveMobileBulletin(original.id + "other", "1.0", 1, false, store, updates, true) { result })
        assertEquals(1, checks)
        assertFailsWith<BulletinUpdateCheckFailed> {
            resolveMobileBulletin(original.id, "1.0", 1, false, store, updates) { error("no feed needed") }
        }
        val resolved = resolveMobileBulletin(original.id, "1.0", 1, false, store, updates, true) { error("no feed needed") }
        assertEquals(original.id, resolved?.id)
        assertEquals(2, checks)
        assertEquals(1, opens)
    }

    @Test fun channelOwnsUpdateClicksEvenWhenRestoredRouteContainsAnApk() = runBlocking {
        val channel = object : MobileUpdateChannel {
            override val id = "fixture"
            override suspend fun latest() = MobileRelease("2.0", 2)
            override suspend fun open(release: MobileRelease): Boolean {
                opened += release.version
                return true
            }
        }
        val updates = MobileUpdates("1.0", 1, channel)
        val feed = MobileBulletins("1.0", 1, this, { error("external update URL") },
            updates = updates, fetch = { result })
        val history = feed.history
        feed.refresh()
        assertSame(history, feed.history)
        feed.finishLaunch()
        val forced = feed.visible.first()
        assertEquals(BulletinLevel.FORCE_UPDATE, forced.level)
        assertTrue(feed.showing)
        assertTrue(opened.isEmpty())
        val stale = AppRoute.NoticeDetail("upgrade", "force_update", "旧标题", "", "https://example.invalid/app.apk")
        val detail = initialBulletinDetail(stale, "1.0", 1, false, updates) { result.items }
        assertTrue(detail.url.isEmpty())
        assertEquals("force_update", detail.level)
        feed.confirmDialog(forced)
        yield()
        assertEquals(listOf("2.0"), opened)
    }

    @Test fun archivedTextCanRestoreExpiredOrdinaryAnnouncementsOnly() {
        val updates = MobileUpdates("1.0", 1, null)
        val old = result.items.first { it.id == "expired" }
        val route = AppRoute.NoticeDetail.of(old)
        fun restore(notice: AppRoute.NoticeDetail) =
            initialBulletinDetail(notice, "1.0", 1, false, updates, { result.items }) { result.items }
        assertEquals(route, restore(route))
        assertEquals(AppRoute.NoticeDetail(old.id), restore(route.copy(title = "改写")))
        val upgrade = result.items.first { it.id == "upgrade" }
        assertEquals(AppRoute.NoticeDetail(upgrade.id), restore(AppRoute.NoticeDetail.of(upgrade)))
    }

    @Test fun historyUsesTheCurrentChannelAndNeverPromotesAnArchivedUpdateOnItsOwn() = runBlocking {
        var market = """{"version":"2.0","code":2}"""
        var payload = """[
            {"id":"old","title":"历史通知","endsAt":"2000-01-01"},
            {"id":"required","title":"更新","forceBelow":"2.0","url":"https://example.invalid/app.apk"},
            {"id":"later","title":"尚未发布","level":"update","targetVersionCode":3}
        ]"""
        val updates = MobileUpdates("1.0", 1, MarketUpdateChannel("fixture", { market }, { false }))
        val feed = MobileBulletins("1.0", 1, this, { error("external") }, updates = updates,
            fetch = { BulletinApi.FetchResult(BulletinRules.parsePayload(payload), payload) })
        val source = feed.history
        val fresh = assertNotNull(source.refresh())
        assertEquals(setOf("old", "required"), fresh.map { it.id }.toSet())
        val forced = fresh.single { it.id == "required" }
        assertEquals(BulletinLevel.FORCE_UPDATE, forced.level)
        assertNull(forced.url)
        assertEquals(fresh, source.cached())
        val route = AppRoute.NoticeDetail.of(forced)
        fun detail() = initialBulletinDetail(route, "1.0", 1, false, updates,
            archived = { BulletinStore().peekArchived() },
            cached = { BulletinStore().peekCached() })
        assertEquals(route, detail())
        assertFalse(updates.open(forced))
        assertEquals(listOf("old"), source.cached().map { it.id })
        assertEquals(AppRoute.NoticeDetail("required"), detail())
        market = "current"
        updates.check()
        assertEquals(listOf("old"), source.cached().map { it.id })
        market = """{"version":"2.0","code":2}"""
        updates.check()
        payload = "[]"
        assertEquals(listOf("old"), source.refresh()?.map { it.id })
        assertEquals(AppRoute.NoticeDetail("required"), detail())
        assertFalse(updates.openBulletin(BulletinStore(), "required"))
        val generated = assertNotNull(updates.synthetic())
        val generatedRoute = AppRoute.NoticeDetail.of(generated)
        assertEquals(generatedRoute, initialBulletinDetail(generatedRoute, "1.0", 1, false, updates) { emptyList() })
    }

    @Test fun restoredHistoryDetailsRespectExplicitWithdrawalOnEveryHost() = runBlocking {
        val store = BulletinStore()
        val route = AppRoute.NoticeDetail.of(
            assertNotNull(store.refreshFeed("1.0", 1) { raw }).history.first { it.id == "expired" },
        )
        val updates = MobileUpdates("1.0", 1, null)
        fun detail(legacyUpdater: Boolean, policy: MobileUpdates?): AppRoute.NoticeDetail {
            val reopened = BulletinStore()
            return initialBulletinDetail(
                route, "1.0", 1, legacyUpdater, policy,
                archived = { reopened.peekArchived() },
                withdrawn = { reopened.isWithdrawn(route.noticeId) },
                cached = reopened::peekCached,
            )
        }
        assertNotNull(store.refreshFeed("1.0", 1) { "[]" })
        assertEquals(route, detail(false, updates))
        assertEquals(route, detail(true, null))
        val withdrawn = """[{"id":"expired","title":"旧副本"},{"id":"expired","active":false}]"""
        assertNotNull(store.refreshFeed("1.0", 1) { withdrawn })
        assertEquals(AppRoute.NoticeDetail("expired"), detail(false, updates))
        assertNotNull(store.refreshFeed("1.0", 1) { "[]" })
        assertEquals(AppRoute.NoticeDetail("expired"), detail(false, updates))
        assertEquals(AppRoute.NoticeDetail("expired"), detail(true, null))
        assertNull(resolveMobileBulletin("expired", "1.0", 1, true, BulletinStore()) { null })
    }

    @Test fun anInvalidatedSessionCannotCommitHistoryOrColdDetails() = runBlocking {
        var current = true
        val updates = MobileUpdates("1.0", 1, null) { current }
        val feed = MobileBulletins("1.0", 1, this, { error("external") }, updates = updates,
            fetch = { current = false; result })
        assertNull(feed.history.refresh())
        assertNull(BulletinStore().cachedJson)
        current = true
        assertNull(resolveMobileBulletin("one", "1.0", 1, false, BulletinStore(), updates) {
            current = false
            result
        })
        assertNull(BulletinStore().cachedJson)
        assertTrue(feed.history.cached().isEmpty())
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
