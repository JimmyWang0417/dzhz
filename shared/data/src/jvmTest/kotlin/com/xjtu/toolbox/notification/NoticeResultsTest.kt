package com.xjtu.toolbox.notification

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.LocalDate

class NoticeResultsTest {
    private fun page(source: NotificationSource, hasMore: Boolean, vararg dates: String) = source to Result.success(
        NotificationPage(dates.map { Notification(it, "https://example.invalid/$source/$it", source, date = LocalDate.parse(it)) }, hasMore),
    )

    /** 置顶的旧通知不算翻到了那天；翻完的、没取到的来源不在里面。 */
    @Test fun reachedIsWhereEachUnfinishedSourceStopped() {
        val merged = NoticeResults.merge(
            listOf(
                page(NotificationSource.JWC, true, "2024-03-01", "2026-12-10", "2026-12-02"),
                page(NotificationSource.EE, false, "2026-06-01"),
                NotificationSource.GS to Result.failure(IllegalStateException()),
            ),
        )
        assertEquals(mapOf(NotificationSource.JWC to LocalDate(2026, 12, 2)), merged.reached)
    }
}
