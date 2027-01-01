package com.xjtu.toolbox.notification

import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.datetime.LocalDate
import kotlin.test.*

class NoticeHandoffTest {
    private val store = keyValueStore("test_notice_handoff").also { it.clear() }
    private val handoff = NoticeHandoff(store)
    private var serial = 0
    private val actions = NoticeActions { (++serial).toString() }
    private fun target(count: Int) = actions.prepare("xjtu://notification",
        checkNotNull(NoticePresentation.from((1..count).map {
            Notification("标题$it", "https://example.invalid/$it", NotificationSource.JWC,
                "不保存正文", listOf("分类"), date = LocalDate(2026, 12, 1))
        })))

    @Test fun coldStartRestoresOnlyDisplayedRowsAndConsumesBothActionsTogether() {
        val next = target(8)
        handoff.save(next)
        val raw = assertNotNull(store.getString("pending"))
        assertFalse("不保存正文" in raw)
        assertFalse("标题6" in raw)
        assertNull(handoff.consume(next.click + "&extra"))
        val restored = assertNotNull(NoticeHandoff(store).consume(next.ask))
        assertEquals(next.batch.inboxIds, restored.batch.inboxIds)
        assertNull(restored.batch.singleLink)
        assertNull(handoff.consume(next.click))
    }

    @Test fun replacingOrDisablingInvalidatesOldReferences() {
        val first = target(1)
        val second = target(1)
        handoff.save(first)
        handoff.save(second)
        assertNull(handoff.consume(first.ask))
        assertEquals(second.batch.singleLink, handoff.consume(second.click)?.batch?.singleLink)
        handoff.save(first)
        handoff.clear()
        assertNull(handoff.consume(first.click))
    }

    @Test fun unknownOwnersAndCorruptedStorageFailClosed() {
        val first = target(1)
        handoff.save(first)
        val other = NoticeHandoff(keyValueStore("test_notice_other").also { it.clear() })
        assertNull(other.consume(first.click))
        store.putString("pending", "{")
        assertNull(handoff.consume(first.ask))
    }
}
