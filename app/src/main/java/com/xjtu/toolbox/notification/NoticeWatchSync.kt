package com.xjtu.toolbox.notification

import android.content.Context
import android.util.Log
import com.xjtu.toolbox.home.HomeStats
import com.xjtu.toolbox.widget.NoticeWidgetStore
import com.xjtu.toolbox.widget.NoticeWidgetUpdater
import kotlinx.coroutines.Dispatchers
import com.xjtu.toolbox.notification.NoticeWatchRefresh.Companion.formatTitle
import kotlinx.coroutines.withContext

/**
 * 按用户勾选的来源抓一页通知，写小组件，必要时弹系统通知。
 *
 * 首页刷新和 WorkManager 走同一条路，避免两套去重。
 * 抓取串行：通知站不需要登录，但并发二十几个域名既费电也容易被站点当爬虫。
 */
internal object NoticeWatchSync {
    private const val TAG = "NoticeWatch"
    @Volatile private var instance: NoticeWatchRefresh? = null
    private fun refresh(appContext: Context) = instance ?: synchronized(this) {
        instance ?: NoticeWatchRefresh(
            NoticeWatchStore.state(),
            lastSync = { NoticeWatchStore.lastSyncAt(appContext) },
            saveSync = { NoticeWatchStore.setLastSyncAt(appContext, it) },
        ).also { instance = it }
    }

    suspend fun sync(
        context: Context,
        notify: Boolean,
        force: Boolean = false,
    ): NoticeWatchResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val api by lazy { NotificationApi() }
        refresh(app).refresh(
            force = force,
            publishIfCurrent = { it() },
            post = { fresh ->
                // A background worker may run before the process has restored its active account.
                val account = com.xjtu.toolbox.account.AccountContext.activeAccountId
                    ?: runCatching { com.xjtu.toolbox.account.AccountStore().activeAccountId() }.getOrNull()
                if (account != null) com.xjtu.toolbox.inbox.InboxStore.post(fresh.map(com.xjtu.toolbox.inbox.OwnInbox::notice), account)
            },
            published = { poll, multi ->
                if (poll == null) NoticeWidgetUpdater.publish(app, emptyList())
                else publish(app, notify, poll, multi)
            },
            onFailure = { source, e -> Log.w(TAG, "source ${source.displayName}: ${e.message}") },
        ) { api.getNotificationPage(it, 1) }
    }

    private suspend fun publish(app: Context, notify: Boolean, poll: NoticeWatchState.Poll, multi: Boolean) {
        val items = poll.items
        NoticeWidgetUpdater.publish(
            app,
            items.take(NoticeWidgetStore.MAX_ENTRIES).map { NoticeWidgetStore.Entry(formatTitle(it, multi), it.date.toEpochDays(), it.link.takeIf { l -> l.startsWith("http") }) },
        )

        val newest = items.firstOrNull()?.title
        val toPush = poll.toPush
        var posted = false
        if (notify && toPush.isNotEmpty() && NoticeWatchStore.isEnabled()) {
            posted = NoticeNotifier.canPost(app)
            if (posted) {
                val tags = NoticeAiTagger.tag(app, toPush.take(NoticeNotifier.MAX_SHOWN))
                NoticeNotifier.notifyNew(app, toPush, tags)
            }
        }
        val bubble = toPush.firstOrNull()
        if (bubble != null && notify && !posted) {
            HomeStats.putLatestNoticeTitle(
                app,
                bubble.title,
                markUnseen = true,
                unseenLink = bubble.link,
            )
        } else if (!newest.isNullOrBlank()) {
            HomeStats.putLatestNoticeTitle(app, newest, markUnseen = false)
        }
    }
}
