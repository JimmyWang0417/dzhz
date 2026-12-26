package com.xjtu.toolbox.notification

import com.xjtu.toolbox.util.campusClockText
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/** The watcher's selected, deduplicated list, before push keyword filtering. */
@Serializable
data class NoticeCard(
    val entries: List<Entry>,
    val updatedAt: Long,
    val sources: Set<NotificationSource>,
    val revision: String,
) {
    @Serializable
    data class Entry(
        /** 原标题；选了多个来源时前面带「教务处 · 」。显示时用 [shortTitle] / [shortLabel]，缓存里一直存原文。 */
        val title: String,
        /** 发布日期（epochDay），不知道为 null。 */
        val day: Long?,
        val link: String? = null,
        val source: NotificationSource? = null,
    ) {
        /** 标题前面写着的来源；只选了一个来源时不写，为 null。 */
        val labelledSource: NotificationSource?
            get() = NotificationSource.entries.firstOrNull { title.startsWith(NoticeWatchRefresh.sourcePrefix(it)) }

        /** 短标题，不带来源。 */
        fun shortTitle(today: LocalDate): String {
            val labelled = labelledSource
            // 旧版本的缓存没存来源，从标题前缀里认
            return noticeShortTitle(
                if (labelled == null) title else title.removePrefix(NoticeWatchRefresh.sourcePrefix(labelled)),
                today, source = source ?: labelled,
            )
        }

        /** 短标题，原来带来源的照样带。 */
        fun shortLabel(today: LocalDate): String =
            labelledSource?.let(NoticeWatchRefresh::sourcePrefix).orEmpty() + shortTitle(today)

        fun dayLabel(today: LocalDate): String {
            val date = day?.let(LocalDate::fromEpochDays) ?: return ""
            return when (date.toEpochDays() - today.toEpochDays()) {
                0L -> "今天"
                -1L -> "昨天"
                else -> "${date.monthNumber}/${date.day}"
            }
        }
    }

    val timeText get() = if (updatedAt == 0L) "" else "更新 " + campusClockText(updatedAt)
    val emptyTitle get() = if (sources.isEmpty()) "还没选要看的栏目" else "暂时没有通知"
    val emptyDetail get() = if (sources.isEmpty()) "点这里去通知页选择" else "点这里打开通知页"

    fun reference(index: Int): String = if (entries.getOrNull(index)?.link == null) "" else "$revision-$index"
    fun resolve(ref: String): Entry? = if (ref.isEmpty()) null else
        entries.getOrNull(entries.indices.firstOrNull { reference(it) == ref } ?: -1)

    companion object {
        const val MAX_ROWS = 10
        fun entries(items: List<Notification>, multi: Boolean) = items.take(MAX_ROWS).map {
            Entry(NoticeWatchRefresh.formatTitle(it, multi), it.date.toEpochDays().takeIf { _ -> it.dated },
                it.link.takeIf { url -> url.startsWith("https://") || url.startsWith("http://") }, it.source)
        }
    }
}
