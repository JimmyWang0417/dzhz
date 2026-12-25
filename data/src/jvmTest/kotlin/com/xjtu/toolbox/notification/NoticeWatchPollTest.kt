package com.xjtu.toolbox.notification

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.platform.KeyValueStore
import kotlinx.datetime.LocalDate
import okhttp3.OkHttpClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NoticeWatchPollTest {

    private class MemoryStore : KeyValueStore {
        private val map = mutableMapOf<String, Any>()
        override fun getString(key: String): String? = map[key] as? String
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
        override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
        override fun putBoolean(key: String, value: Boolean) { map[key] = value }
        override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
        override fun putInt(key: String, value: Int) { map[key] = value }
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String): Set<String>? = map[key] as? Set<String>
        override fun putStringSet(key: String, value: Set<String>) { map[key] = value.toSet() }
        override fun remove(key: String) { map.remove(key) }
        override fun clear() { map.clear() }
        override fun contains(key: String): Boolean = key in map
        override fun keys(): Set<String> = map.keys.toSet()
    }

    @Test fun `爬虫抓不到页面时算这个来源失败，不推进水位也不建基线`() {
        FakeCampusProxy.installFakeUpstreams()
        // 普通 IOException 不会进域名失败缓存，不影响同进程里别的测试
        val offline = OkHttpClient.Builder()
            .addInterceptor { throw java.io.IOException("synthetic offline") }
            .build()
        val api = NotificationApi(offline)
        assertEquals(true, api.getNotificationPage(NotificationSource.JWC, 1).failed)

        val state = NoticeWatchState(MemoryStore())
        val before = LocalDate(2026, 10, 1)
        state.setLatestDates(mapOf(NotificationSource.JWC to before))
        val failures = mutableListOf<NotificationSource>()
        val poll = state.poll(api, setOf(NotificationSource.JWC), LocalDate(2026, 10, 21)) { s, _ -> failures += s }

        assertNull(poll)
        assertEquals(listOf(NotificationSource.JWC), failures)
        assertEquals(before, state.latestDates()[NotificationSource.JWC])
        assertEquals(emptySet(), state.baselinedSources())
    }

    @Test fun `已见链接截断时留够本轮看到的那些`() {
        val state = NoticeWatchState(MemoryStore())
        val links = (1..400).map { "https://example.invalid/$it" }
        state.setSeenLinks(links)
        assertEquals(links.takeLast(300), state.seenLinks())
        state.setSeenLinks(links, keepAtLeast = 350)
        assertEquals(links.takeLast(350), state.seenLinks())
    }
}
