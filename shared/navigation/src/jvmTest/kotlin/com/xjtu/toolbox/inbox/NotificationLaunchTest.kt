package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.NoticePresentation
import com.xjtu.toolbox.notification.Notification
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NotificationLaunchTest {
    @Test
    fun onlyTheOpenedArticleIsAcknowledgedForItsOwner() {
        val previous = keyValueStoreRootOverride
        val dir = createTempDirectory().toFile()
        val owner = "notice-a-${dir.name}"
        val other = "notice-b-${dir.name}"
        keyValueStoreRootOverride = dir
        try {
            val article = Notification("课程", "https://example.invalid/a?x=1&y=2", NotificationSource.JWC)
            val second = article.copy(link = "https://example.invalid/b")
            fun route(vararg items: Notification) =
                requireNotNull(NoticePresentation.from(items.toList())).notificationRoute()
            val list = route(article, second)
            assertEquals(AppRoute.Notification, list)
            list.acknowledgeNotification(owner)
            route(article.copy(link = "")).acknowledgeNotification(owner)
            assertTrue(InboxStore.load(owner).readAt.isEmpty())
            val single = route(article)
            assertEquals(AppRoute.Browser(article.link), single)
            single.acknowledgeNotification(owner)
            val reads = InboxStore.load(owner).readAt
            assertEquals(setOf("notice:${article.link}"), reads.keys)
            single.acknowledgeNotification(owner)
            assertEquals(reads, InboxStore.load(owner).readAt)
            assertTrue(InboxStore.load(other).readAt.isEmpty())
        } finally {
            keyValueStoreRootOverride = previous
            dir.deleteRecursively()
        }
    }
}
