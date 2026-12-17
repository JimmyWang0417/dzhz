package com.xjtu.toolbox.notification

import android.content.Context

/**
 * 教务通知「盯梢」偏好的 Android 入口：开关、来源、已见链接都在共享的 [NoticeWatchState]，这里只转发；
 * 上次同步时间与标题缓存只服务本端的 TTL 与小组件，留在这里。
 */
internal object NoticeWatchStore {
    private const val PREFS = NoticeWatchState.PREFS
    private const val KEY_LAST_SYNC = "last_sync_at"
    private const val KEY_LAST_TITLES = "last_titles"

    const val DEFAULT_ENABLED = NoticeWatchState.DEFAULT_ENABLED
    val DEFAULT_SOURCES: Set<NotificationSource> = NoticeWatchState.DEFAULT_SOURCES

    private val state by lazy { NoticeWatchState() }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun state(): NoticeWatchState = state

    fun isEnabled(): Boolean = state.enabled

    fun setEnabled(value: Boolean) { state.enabled = value }

    fun sources(): Set<NotificationSource> = state.sources()

    fun setSources(sources: Set<NotificationSource>) = state.setSources(sources)

    fun sourceSummary(): String = state.sourceSummary()

    fun keywords(): List<String> = state.keywords()

    fun aiTagsEnabled(): Boolean = state.aiTagsEnabled

    fun setAiTagsEnabled(value: Boolean) { state.aiTagsEnabled = value }

    fun keywordsRaw(): String = state.keywordsRaw()

    fun setKeywords(raw: String) = state.setKeywords(raw)

    fun lastSyncAt(context: Context): Long = prefs(context).getLong(KEY_LAST_SYNC, 0L)

    fun setLastSyncAt(context: Context, time: Long) {
        prefs(context).edit().putLong(KEY_LAST_SYNC, time).apply()
    }

    fun lastTitles(context: Context): List<String> =
        prefs(context).getString(KEY_LAST_TITLES, "").orEmpty().split('\n').filter { it.isNotBlank() }

    fun setLastTitles(context: Context, titles: List<String>) {
        prefs(context).edit().putString(KEY_LAST_TITLES, titles.joinToString("\n")).apply()
    }
}
