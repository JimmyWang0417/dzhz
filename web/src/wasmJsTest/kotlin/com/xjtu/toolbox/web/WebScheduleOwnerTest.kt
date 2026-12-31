package com.xjtu.toolbox.web

import com.xjtu.toolbox.core.net.ApiMode
import com.xjtu.toolbox.core.net.createToolboxClient
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleCapability
import com.xjtu.toolbox.schedule.ScheduleChangeEvent
import com.xjtu.toolbox.schedule.ScheduleChangesMissing
import com.xjtu.toolbox.schedule.SourceSchedule
import com.xjtu.toolbox.util.Sha256
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class WebScheduleOwnerTest {
    private val alice = WebScheduleOwner("web:serve:alice", "同一打码")
    private val bob = WebScheduleOwner("web:serve:bob", "同一打码")

    @Test
    fun changesSurviveReopeningAndMissingResponseUntilSuccessfulEmptySync() = runTest {
        val store = keyValueStore("test-web-schedule-changes")
        store.clear()
        val cache = KeyValueScheduleCacheStore(store)
        fun reopen(owner: WebScheduleOwner) = WebScheduleSession(null, cache, owner.key) { true }
        val events = listOf(ScheduleChangeEvent(kind = ScheduleChangeEvent.Kind.MOVED))
        var result = SourceSchedule(emptyList(), events)
        createToolboxClient(engine = MockEngine { error("不应联网") }).use { client ->
            val source = object : JwxtScheduleSource by WebScheduleSource(client, ApiMode.SERVE) {
                override suspend fun schedule(term: String?) = result
            }
            reopen(alice).fetchSchedule(source, "A", false)
            assertTrue(reopen(bob).changeEvents("A").isEmpty())
            assertTrue(reopen(alice).changeEvents("B").isEmpty())
            val restored = reopen(alice)
            assertEquals(events, restored.changeEvents("A"))
            result = SourceSchedule(emptyList(), changesMissing = true)
            assertFailsWith<ScheduleChangesMissing> { restored.fetchSchedule(source, "A", false) }
            assertEquals(events, restored.changeEvents("A"))
            assertEquals(events, reopen(alice).changeEvents("A"))
            result = SourceSchedule(emptyList())
            restored.fetchSchedule(source, "A", false)
            assertTrue(reopen(alice).changeEvents("A").isEmpty())
        }
    }

    /** 首页的自建日程跟着本机课表缓存的归属走；没记下归属时不给。 */
    @Test
    fun homeOnlyReadsCustomCoursesOfTheCachedOwner() = runTest {
        val cache = keyValueStore("test-web-home-owner")
        val rows = keyValueStore("test-web-home-courses")
        try {
            cache.clear()
            rows.clear()
            val store = KeyValueCustomCourseStore(WebCourseRowsStore(rows))
            fun course(owner: String, name: String, term: String = "t") = CustomCourse(
                accountId = owner, courseName = name, weekBits = "1", dayOfWeek = 1, startSection = 1, endSection = 2, termCode = term,
            )
            store.insert(course(alice.key, "自己的"))
            store.insert(course(alice.key, "别的学期的", "other"))
            store.insert(course(bob.key, "别人的"))
            store.insert(course("", "没归属的"))
            assertTrue(cachedOwnerCourses("t", cache, rows).isEmpty())
            cache.putString("web_schedule_owner", Sha256.hex(alice.key))
            assertEquals(listOf("自己的"), cachedOwnerCourses("t", cache, rows).map { it.courseName })
        } finally {
            cache.clear()
            rows.clear()
        }
    }

    @Test
    fun weatherPanelOnlyAcceptsMatchingCacheWithoutClaimingOrClearingIt() {
        val cache = keyValueStore("test-web-weather-schedule-owner")
        try {
            cache.remove("web_schedule_owner")
            assertFalse(ownsScheduleCache(alice, cache))
            assertNull(cache.getString("web_schedule_owner"))
            cache.putString("web_schedule_owner", Sha256.hex(alice.key))
            cache.putString("course", "cached")
            assertFalse(ownsScheduleCache(bob, cache))
            assertTrue(ownsScheduleCache(alice, cache))
            assertEquals("cached", cache.getString("course"))
        } finally {
            cache.clear()
        }
    }

    @Test
    fun resolutionTimeoutLeavesCachedTimetableReadableAndCustomCoursesHidden() = runTest {
        val pending = async(start = CoroutineStart.UNDISPATCHED) { resolveScheduleOwner { awaitCancellation() } }
        createToolboxClient(engine = MockEngine { error("缓存模式不应联网") }).use { client ->
            val host = WebScheduleHost(client, ApiMode.SERVE, cacheOnly = true)
            val cache = host.cache(null)
            val key = "test-web-identity-loading"
            try {
                cache.writeJson(key, "cached")
                assertFalse(pending.isCompleted)
                assertEquals("cached", host.cache(null).readJsonStale(key))
                assertNull(host.session.source)
                assertFalse(ScheduleCapability.CUSTOM_COURSE_EDIT in host.honored)
                assertTrue(host.customCourses.observeByTerm(alice.key, "term").first().isEmpty())
                assertNull(pending.await())
                assertEquals(alice, resolveScheduleOwner { alice })
            } finally {
                cache.dropJson(key)
            }
        }
    }

    @Test
    fun resumeKeepsSameOwnerAndDiscardsResponsesAfterAnotherTabInvalidatesTheHost() = runTest {
        val response = CompletableDeferred<WebScheduleOwner>()
        var delayed = false
        val changes = mutableListOf<WebScheduleOwner?>()
        val access = WebScheduleAccess(alice, { if (delayed) response.await() else alice }) { changes += it }
        access.verify()
        assertTrue(access.current())
        delayed = true
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            assertFailsWith<CancellationException> { access.verify() }
        }
        access.close()
        response.complete(bob)
        pending.await()
        assertFalse(access.current())
        assertTrue(changes.isEmpty())
    }

    @Test
    fun refreshChecksOwnerBeforeFetchingAndAgainBeforeReturning() = runTest {
        var active = bob
        var calls = 0
        val changes = mutableListOf<WebScheduleOwner?>()
        val engine = MockEngine { request ->
            assertEquals("/api/jwxt/schedule", request.url.encodedPath)
            calls++
            active = bob
            respond("""{"code":0,"data":{"courses":[],"changes":[]}}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        createToolboxClient(engine = engine).use { client ->
            fun source() = WebScheduleSource(client, ApiMode.SERVE, WebScheduleAccess(alice, { active }) { changes += it })
            assertFailsWith<CancellationException> { source().schedule("term") }
            assertEquals(0, calls)
            active = alice
            assertFailsWith<CancellationException> { source().schedule("term") }
            assertEquals(1, calls)
            assertEquals(listOf<WebScheduleOwner?>(bob, bob), changes)
        }
    }

    @Test
    fun everyMutationRechecksTheServerEvenWithoutATabNotification() = runTest {
        val storage = keyValueStore("test-web-schedule-validation")
        storage.clear()
        try {
            val store = KeyValueCustomCourseStore(storage)
            val original = CustomCourse(
                accountId = alice.key, courseName = "A", weekBits = "10",
                dayOfWeek = 1, startSection = 1, endSection = 2, termCode = "term",
            )
            var active: WebScheduleOwner? = alice
            val changes = mutableListOf<WebScheduleOwner?>()
            fun courses() = WebCustomCourses(store, WebScheduleAccess(alice, { active }) { changes += it })
            val existing = original.copy(id = courses().insert(original))
            active = bob
            assertFailsWith<CancellationException> { courses().insert(original) }
            assertFailsWith<CancellationException> { courses().update(existing.copy(courseName = "X")) }
            assertFailsWith<CancellationException> { courses().saveTogether(listOf(original), listOf(existing)) }
            assertFailsWith<CancellationException> { courses().delete(existing) }
            active = null
            assertFailsWith<CancellationException> { courses().deleteByAccount(alice.key) }
            assertEquals(listOf(bob, bob, bob, bob, null), changes)
            assertEquals(listOf(existing), store.getAll(alice.key))
            assertTrue(store.getAll(bob.key).isEmpty())
        } finally {
            storage.clear()
        }
    }

    @Test
    fun switchRefreshAndBackendChangesNeverShowAnotherOwnersRows() = runTest {
        var key = "alice"
        val engine = MockEngine { request ->
            val json = when (request.url.encodedPath) {
                "/api/accounts" -> """{"code":0,"data":{"authenticated":true,"activeScheduleKey":"$key",
                    "accounts":[{"id":"same****mask","active":true}]}}"""
                "/api/status" -> """{"authenticated":true,"username":"$key"}"""
                else -> error("Unexpected path")
            }
            respond(json, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val storage = keyValueStore("test-web-schedule-owners")
        storage.clear()
        try {
            createToolboxClient(engine = engine).use { client ->
                suspend fun open(mode: ApiMode = ApiMode.SERVE): WebScheduleHost =
                    WebScheduleHost(client, mode, assertNotNull(readScheduleOwner(client, mode)))
                // 每次打开重新构造 Store，模拟本地表在浏览器刷新后重新读入。
                suspend fun read(host: WebScheduleHost) =
                    KeyValueCustomCourseStore(storage).observeByTerm(host.login.accountId, "term").first().map { it.courseName }
                suspend fun add(host: WebScheduleHost, name: String) {
                    assertTrue(ScheduleCapability.CUSTOM_COURSE_EDIT in host.honored)
                    KeyValueCustomCourseStore(storage).insert(CustomCourse(
                        accountId = host.login.accountId, courseName = name, weekBits = "10",
                        dayOfWeek = 1, startSection = 1, endSection = 2, termCode = "term",
                    ))
                }

                add(open(), "A")
                key = "bob"
                assertTrue(read(open()).isEmpty())
                add(open(), "B")
                assertEquals(listOf("B"), read(open()))
                assertTrue(read(open(ApiMode.CAMPUS_API)).isEmpty())
                add(open(ApiMode.CAMPUS_API), "Campus B")
                key = "alice"
                assertEquals(listOf("A"), read(open()))
                assertTrue(read(open(ApiMode.CAMPUS_API)).isEmpty())
                key = "bob"
                assertEquals(listOf("Campus B"), read(open(ApiMode.CAMPUS_API)))
                assertEquals(listOf("B"), read(open()))
            }
        } finally {
            storage.clear()
        }
    }

    @Test
    fun unresolvedServerMustNotFallbackToDisplayIdOrLegacyRows() = runTest {
        val engine = MockEngine {
            respond("""{"code":0,"data":{"authenticated":true,"accounts":[{"id":"masked","active":true}]}}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        createToolboxClient(engine = engine).use { client ->
            assertNull(readScheduleOwner(client, ApiMode.SERVE))
            val host = WebScheduleHost(client, ApiMode.SERVE)
            assertTrue(host.login.accountId.isNotBlank())
            assertFalse(ScheduleCapability.CUSTOM_COURSE_EDIT in host.honored)
        }
    }
}
