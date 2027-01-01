package com.xjtu.toolbox.notification

import android.content.Context

/** 发不了系统通知时，留给小岱气泡说的那条新通知。 */
internal object UnseenNotice {
    private const val PREFS = "home_stats_cursor"
    private const val KEY_LATEST = "proactive_latest_notice"
    private const val KEY_TITLE = "proactive_notice_unseen"
    private const val KEY_LINK = "proactive_notice_unseen_link"
    private const val KEY_SOURCE = "proactive_notice_unseen_source"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 只在标题变了时才记：通知每隔几小时抓一次，同一条不能反复说。 */
    fun put(context: Context, title: String, link: String?, source: NotificationSource?) {
        val prefs = prefs(context)
        if (prefs.getString(KEY_LATEST, null) == title) return
        prefs.edit().putString(KEY_LATEST, title).putString(KEY_TITLE, title)
            .putString(KEY_LINK, link?.takeIf { it.isNotBlank() }).putString(KEY_SOURCE, source?.name).apply()
    }

    /** 这条不用说，只记下见过。 */
    fun seen(context: Context, title: String) = prefs(context).edit().putString(KEY_LATEST, title).apply()

    fun title(context: Context): String? = prefs(context).getString(KEY_TITLE, null)

    /** 没有原文链接时气泡改为打开通知列表。 */
    fun link(context: Context): String? = prefs(context).getString(KEY_LINK, null)

    /** 旧版本没存来源。 */
    fun source(context: Context): NotificationSource? =
        prefs(context).getString(KEY_SOURCE, null)?.let { name -> NotificationSource.entries.firstOrNull { it.name == name } }

    fun clear(context: Context) = prefs(context).edit().remove(KEY_TITLE).remove(KEY_LINK).remove(KEY_SOURCE).apply()
}
