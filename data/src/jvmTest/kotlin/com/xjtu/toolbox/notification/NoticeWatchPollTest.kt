package com.xjtu.toolbox.notification

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.runBlocking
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

    @Test fun `爬虫抓不到页面时算这个来源失败，不推进水位也不建基线`() = runBlocking {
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

    @Test fun `推送用短标题，存的仍是原标题，旧通知不会再推一次`() = runBlocking {
        val today = todayOnCampus()
        fun notice(id: Int, title: String) =
            Notification(title, "https://example.invalid/$id", NotificationSource.GS, date = today)
        val old = notice(1, "【C3创新型项目】关于做好校园地国家助学贷款还款确认工作的通知")
        val new = notice(2, "【C3创新型项目】关于开展第十三届大学生物理学术竞赛的通知")
        val state = NoticeWatchState(MemoryStore())
        state.setSources(setOf(NotificationSource.GS, NotificationSource.JWC))
        var synced = 0L
        val refresh = NoticeWatchRefresh(state, lastSync = { synced }, saveSync = { synced = it }, cardRevision = { "r" })
        suspend fun round(vararg items: Notification): List<Notification> {
            var pushed = emptyList<Notification>()
            refresh.refresh(
                force = true, publishIfCurrent = { it() }, post = {},
                published = { poll, _ -> pushed = poll?.toPush.orEmpty() },
            ) { source -> NotificationPage(items.filter { it.source == source }, hasMore = false) }
            return pushed
        }

        assertEquals(emptyList(), round(old))
        val pushed = round(new, old)
        assertEquals(listOf(new), pushed)
        assertEquals(emptyList(), round(new, old))

        val push = NoticePresentation.from(pushed)!!
        assertEquals("第十三届大学生物理学术竞赛", push.text)
        assertEquals(new.title, push.fullText)
        assertEquals(listOf(new, old).map { "研究生院 · ${it.title}" }, state.cachedTitles())
        val card = state.card().entries.first()
        assertEquals("研究生院 · ${new.title}", card.title)
        assertEquals("研究生院 · 第十三届大学生物理学术竞赛", card.shortLabel(today))
    }

    @Test fun `旧版本的小组件缓存没存来源，照样能变短`() {
        val title = "【C3创新型项目】关于开展第十三届大学生物理学术竞赛的通知"
        val entry = NoticeCard.Entry("研究生院 · $title", day = null)
        assertEquals("第十三届大学生物理学术竞赛", entry.shortTitle(LocalDate(2026, 12, 26)))
        assertEquals(NotificationSource.GS, entry.labelledSource)
    }
}
