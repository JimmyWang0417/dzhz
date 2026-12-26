package com.xjtu.toolbox.widget

import android.content.Context
import com.xjtu.toolbox.notification.NoticeCard
import com.xjtu.toolbox.notification.NotificationSource

/**
 * NoticeWidget 的轻量缓存：最近几条通知（标题 + 发布日期）和更新时间戳。
 *
 * 写入方：[com.xjtu.toolbox.notification.NoticeWatchSync]（通知页加载、首页刷新、后台抓取都走它）。
 * 读取方：[NoticeWidgetUpdater]。
 *
 * 不放入 Auto Backup 白名单：通知标题是临时信息，重装后由应用重新拉取，
 * 没必要把缓存一起还原。
 */
internal object NoticeWidgetStore {
    private const val PREFS = "notice_widget_cache"
    const val MAX_ENTRIES = WidgetScale.MAX_ROWS
    private const val KEY_TIME = "updated_at"

    data class Snapshot(val entries: List<NoticeCard.Entry>, val updatedAt: Long)

    fun read(context: Context): Snapshot {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val entries = (0 until MAX_ENTRIES).mapNotNull { i ->
            p.getString("title_$i", null)?.takeIf { it.isNotBlank() }
                ?.let {
                    NoticeCard.Entry(
                        it, p.getLong("day_$i", -1L).takeIf { d -> d >= 0 }, p.getString("link_$i", null),
                        p.getString("source_$i", null)?.let { name -> NotificationSource.entries.firstOrNull { s -> s.name == name } },
                    )
                }
        }
        return Snapshot(entries, p.getLong(KEY_TIME, 0L))
    }

    fun write(context: Context, entries: List<NoticeCard.Entry>) {
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        // 多余的槽位清空，避免上次写满后下次写得少时残留旧数据
        for (i in 0 until MAX_ENTRIES) {
            val entry = entries.getOrNull(i)
            if (entry != null) {
                editor.putString("title_$i", entry.title)
                entry.day?.let { editor.putLong("day_$i", it) } ?: editor.remove("day_$i")
                editor.putString("link_$i", entry.link)
                editor.putString("source_$i", entry.source?.name)
            } else {
                editor.remove("title_$i").remove("day_$i").remove("link_$i").remove("source_$i")
            }
        }
        editor.putLong(KEY_TIME, System.currentTimeMillis())
        editor.apply()
    }
}
