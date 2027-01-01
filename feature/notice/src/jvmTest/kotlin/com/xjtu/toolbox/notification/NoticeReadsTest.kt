package com.xjtu.toolbox.notification

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

class NoticeReadsTest {
    private val start = LocalDate(2027, 1, 1)
    private val later = LocalDate(2027, 1, 9)
    private var previousRoot: File? = null

    @BeforeTest fun setup() {
        previousRoot = keyValueStoreRootOverride
        keyValueStoreRootOverride = Files.createTempDirectory("notice-reads-").toFile()
    }

    @AfterTest fun teardown() { keyValueStoreRootOverride = previousRoot }

    private fun notice(id: String, date: LocalDate, dated: Boolean = true) =
        Notification(id, "https://example.invalid/$id", NotificationSource.JWC, date = date, dated = dated)

    @Test fun onlyDatedNoticesFromTheStartDayOnAreUnread() {
        val reads = NoticeReads(start)
        assertFalse(reads.isUnread(notice("旧", LocalDate(2026, 12, 31))))
        assertTrue(reads.isUnread(notice("当天", start)))
        assertFalse(reads.isUnread(notice("没写日期", later, dated = false)))
    }

    /** 新加的来源从加入那天算起，原有的来源不变。 */
    @Test fun aSourceAddedLaterStartsFromTheDayItWasAdded() {
        val reads = NoticeReads(start).join(setOf(NotificationSource.EE), later)
        val before = notice("before", LocalDate(2027, 1, 5))
        assertFalse(reads.isUnread(before.copy(source = NotificationSource.EE)))
        assertTrue(reads.isUnread(before))
        assertTrue(reads.isUnread(notice("after", later).copy(source = NotificationSource.EE)))
    }

    /** 起始日、来源加入的日子和开过的重进都还在，另一个账号不受影响。 */
    @Test fun readNoticesPersistPerAccount() {
        val opened = notice("opened", LocalDate(2027, 1, 3))
        val other = notice("other", LocalDate(2027, 1, 3))
        val mine = keyValueStore("notification_sources_a")
        val theirs = keyValueStore("notification_sources_b")
        NoticeReadStore(theirs).update(start) { it }
        NoticeReadStore(mine).update(start) { it.join(setOf(NotificationSource.EE), later).open(opened.link, later) }

        val reopened = NoticeReadStore(mine).load(later)
        assertFalse(reopened.isUnread(opened))
        assertTrue(reopened.isUnread(other))
        assertFalse(reopened.isUnread(other.copy(source = NotificationSource.EE)))
        assertTrue(NoticeReadStore(theirs).load(later).isUnread(opened))
    }

    @Test fun reachingTheLimitNeverTurnsReadNoticesUnread() {
        val opened = (1..5).map { notice("$it", LocalDate(2027, 1, it)) }
        val reads = opened.fold(NoticeReads(start)) { reads, item -> reads.open(item.link, item.date, limit = 3) }
        assertTrue(reads.opened.size <= 3)
        assertEquals(emptyList(), opened.filter(reads::isUnread))
        assertTrue(reads.isUnread(notice("new", LocalDate(2027, 1, 6))))
    }
}
