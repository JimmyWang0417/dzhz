package com.xjtu.toolbox.bulletin

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.KeyValueStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 公告的本地状态（[BulletinStore]） */
class BulletinStoreJvmTest {

    private fun BulletinStore.cacheFeed(raw: String, version: String, code: Int? = null) = runBlocking {
        checkNotNull(refreshFeed(version, code) { raw }).history
    }

    @BeforeTest
    fun setUp() {
        keyValueStore(STORE_NAME).clear()
    }

    @Test
    fun `缓存：写进去读得回来，走的是搬前那个 store 名与键`() {
        val store = BulletinStore()
        store.cachedJson = PAYLOAD

        val raw = keyValueStore(STORE_NAME).getString("cached_json")
        assertEquals(PAYLOAD, raw, "键名逐字是 `cached_json`，store 名逐字是 `bulletin_store`")

        val peeked = BulletinStore().peekCached()
        assertEquals(listOf("tips"), peeked.map { it.id }, "另起一个实例也读得到（缝是共享的）")
        assertEquals(BulletinLevel.WARN, peeked.single().level)
    }

    @Test
    fun `坏缓存：为空或不是 JSON 时 peekCached 给空表，不抛`() {
        assertTrue(BulletinStore().peekCached().isEmpty(), "没写过 ⇒ 空表")

        val store = BulletinStore()
        store.cachedJson = "这不是 JSON"
        assertTrue(store.peekCached().isEmpty())
    }

    @Test
    fun `已关闭与已确认：落在两个 StringSet 键上，累加不覆盖`() {
        val store = BulletinStore()
        assertEquals(emptySet(), store.dismissedIds)
        assertEquals(emptySet(), store.ackedIds)

        store.dismiss("a")
        store.dismiss("b")
        store.ack("poll-1")

        assertEquals(setOf("a", "b"), store.dismissedIds)
        assertEquals(setOf("poll-1"), store.ackedIds)
        assertEquals(setOf("a", "b"), keyValueStore(STORE_NAME).getStringSet("dismissed_ids"))
        assertEquals(setOf("poll-1"), keyValueStore(STORE_NAME).getStringSet("acked_ids"))

        // 另起一个实例读的是同一份状态（用户关过的公告不会因为换实例又冒出来）
        assertEquals(setOf("a", "b"), BulletinStore().dismissedIds)
    }

    @Test
    fun `投过的选项以服务端为准：改投过的更新，没有票的作废，截止以后不作废`() {
        val store = BulletinStore()
        store.recordVote("p1", listOf("甲"))
        store.syncVote("p1", listOf("乙"), was = listOf("甲"), closed = false)
        assertEquals(listOf("乙"), store.myVote("p1"))

        store.syncVote("p1", emptyList(), was = listOf("乙"), closed = true)
        assertEquals(listOf("乙"), store.myVote("p1"), "截止以后票会被清理，不能当成没投过")
        store.syncVote("p1", emptyList(), was = null, closed = false)
        assertEquals(listOf("乙"), store.myVote("p1"), "等结果时刚投的，不能被旧结果盖掉")
        store.syncVote("p1", emptyList(), was = listOf("乙"), closed = false)
        assertEquals(null, store.myVote("p1"))

        // 在另一个盒子里投的：这边也算答过，首页不再提示
        store.syncVote("p2", listOf("甲"), was = null, closed = false)
        assertTrue("p2" in store.ackedIds)
    }

    @Test
    fun `force_update 的稍后：只在进程内，不落盘`() {
        val store = BulletinStore()
        assertTrue(!store.peekCached().any { it.id == "snoozed" })

        store.snooze("force-1")
        assertTrue("force-1" in BulletinStore.sessionSnoozedIds(), "这一次进程里算「稍后」")

        store.cachedJson = PAYLOAD
        assertTrue(
            keyValueStore(STORE_NAME).getStringSet("dismissed_ids").isNullOrEmpty(),
            "snooze 不该写进那条缝（下次冷启动要再出现）",
        )
    }

    @Test
    fun historyIncludesClosedNoticesWithoutResettingHomeState() {
        val store = BulletinStore()
        store.dismiss("old")
        store.ack("new")
        val now = kotlin.time.Instant.fromEpochSeconds(100)
        val old = BulletinRules.parsePayload(PAYLOAD).single().copy(id = "old", endsAt = now)
        val fresh = old.copy(id = "new", startsAt = now, endsAt = null)
        val items = listOf(
            old, fresh, fresh,
            old.copy(id = "poll", options = listOf("yes")),
            old.copy(id = "removed", active = false),
            fresh.copy(id = "future", startsAt = kotlin.time.Instant.fromEpochSeconds(101)),
            fresh.copy(id = "version", minVersion = "9.0"),
            fresh.copy(id = "code", targetVersionCode = 10),
            fresh.copy(id = "synthetic", synthesized = true),
        )
        assertEquals(listOf("new", "old"), bulletinHistory(items, "6.0", 10, now).map { it.id })
        assertEquals(setOf("old"), store.dismissedIds)
        assertEquals(setOf("new"), store.ackedIds)
    }

    @Test
    fun upgradeAndRemovalKeepPreviouslyEligibleContentOnly() {
        val oldVersion = """[
            {"id":"old","title":"旧版","maxVersion":"6.0","body":"旧正文","url":"https://example.invalid"},
            {"id":"other","title":"其他版本","minVersion":"9.0"},
            {"id":"code","title":"版本号限制","targetVersionCode":10},
            {"id":"future","title":"未发布","startsAt":"2099-01-01"},
            {"id":"poll","title":"投票","options":["yes","no"]}
        ]"""
        val store = BulletinStore()
        store.cacheFeed(oldVersion, "6.0", 10)
        store.dismiss("old")
        val updated = """[{"id":"old","title":"仅对旧版发布的改动","maxVersion":"6.0"}]"""
        assertEquals("旧版", store.cacheFeed(updated, "7.0", 11).single().title)
        val notice = BulletinStore().cacheFeed("[]", "7.0", 11).single()
        assertEquals("旧正文", notice.body)
        assertEquals("https://example.invalid", notice.url)
        assertEquals(setOf("old"), store.dismissedIds)
        assertTrue(store.peekCached().isEmpty())
    }

    @Test
    fun withdrawalOverridesDuplicateAndSurvivesAnEmptyFeed() {
        val store = BulletinStore()
        for (blocked in listOf(
            """{"id":"tips","active":false}""",
            """{"id":"tips","title":"失效","active":false}""",
            """{"id":"tips","title":"改成投票","options":["a"]}""",
            """{"id":"tips","title":"重新定时","startsAt":"2099-01-01"}""",
        )) {
            store.cacheFeed(PAYLOAD, "6.0")
            val update = """{"bulletins":[$blocked,{"id":"tips","title":"重复记录"}]}"""
            assertTrue(store.cacheFeed(update, "6.0").isEmpty())
            assertTrue(BulletinStore().cacheFeed("[]", "6.0").isEmpty())
        }
    }

    @Test
    fun migrateOnlyAcknowledgedLegacyNoticesOutsideCurrentVersion() {
        val store = BulletinStore()
        store.cachedJson = """[
            {"id":"read","title":"已确认","maxVersion":"5.0"},
            {"id":"unseen","title":"旧版本","maxVersion":"5.0"}
        ]"""
        store.ack("read")
        assertEquals("read", store.cacheFeed("[]", "6.0").single().id)
    }

    @Test
    fun historyRefreshUpdatesContentAndPersistsAcrossOfflineReentry() = kotlinx.coroutines.runBlocking {
        val source = BulletinHistorySource("6.0", 10) { PAYLOAD }
        assertEquals("示例公告（假）", source.refresh()!!.single().title)
        val changed = BulletinHistorySource("6.0", 10) { PAYLOAD.replace("夹具正文", "新正文") }
        assertEquals("新正文", changed.refresh()!!.single().body)
        val offline = BulletinHistorySource("7.0", 11) { null }
        assertEquals(null, offline.refresh())
        assertEquals("新正文", offline.cached().single().body)
        assertEquals("新正文", BulletinStore().peekCached().single().body)
    }

    @Test
    fun malformedFeedDoesNotReplaceCacheOrHistory() = runBlocking {
        val store = BulletinStore()
        store.refreshFeed("6.0") { PAYLOAD }
        for (invalid in listOf("not json", """{"bulletins":null}""", """{"error":1}""")) {
            val source = BulletinHistorySource("6.0") { invalid }
            assertEquals(null, source.refresh())
            assertEquals("tips", source.cached().single().id)
            assertEquals(PAYLOAD, store.cachedJson)
        }
    }

    @Test
    fun staleReplyCannotUndoWithdrawalAcrossSources() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val store = BulletinStore()
        store.refreshFeed("6.0") { PAYLOAD }
        val late = async {
            BulletinHistorySource("6.0") {
                started.complete(Unit)
                resume.await()
                PAYLOAD
            }.refresh()
        }
        started.await()
        val revoked = """[{"id":"tips","active":false}]"""
        val applied = store.refreshFeed("6.0") { revoked }
        resume.complete(Unit)
        assertEquals(null, late.await())
        assertTrue(applied!!.history.isEmpty())
        assertEquals(revoked, store.cachedJson)
        assertTrue(store.cachedHistory("6.0", null).isEmpty())
        assertTrue(BulletinHistorySource("6.0") { "[]" }.refresh()!!.isEmpty())
    }

    @Test
    fun failedPersistenceStillReturnsReadableNotices() = runBlocking {
        val prefs = keyValueStore(STORE_NAME)
        prefs.putString("cached_json", PAYLOAD)
        val store = BulletinStore(object : KeyValueStore by prefs {
            override fun putString(key: String, value: String?) = error("disk full")
        })
        assertEquals("tips", store.cachedHistory("6.0", null).single().id)
        val result = store.refreshFeed("6.0") { PAYLOAD.replace("夹具正文", "新正文") }
        assertEquals("新正文", result!!.history.single().body)
    }

    private companion object {
        /** 与 `BulletinStore.PREFS` 同名（Android 上就是那个 SharedPreferences 文件）。 */
        const val STORE_NAME = "bulletin_store"

        val PAYLOAD = """
            {"bulletins":[{"id":"tips","title":"示例公告（假）","level":"warn","body":"夹具正文"}]}
        """.trimIndent()
    }
}
