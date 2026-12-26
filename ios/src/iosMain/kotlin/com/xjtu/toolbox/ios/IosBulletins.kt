package com.xjtu.toolbox.ios

import androidx.compose.runtime.snapshotFlow
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.BulletinApi
import com.xjtu.toolbox.bulletin.BulletinHistorySource
import com.xjtu.toolbox.feedback.FeedbackApi
import com.xjtu.toolbox.feedback.FeedbackStore
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.main.LaunchBulletins
import com.xjtu.toolbox.main.LaunchUpdateHost
import kotlinx.coroutines.CoroutineScope

/** iOS 的公告：首页公告条、启动弹框、投票，做法在公共层。应用不能自己更新，更新类的公告打开发布页。 */
internal class IosBulletins(scope: CoroutineScope) {
    val launch = LaunchBulletins(
        versionName = IOS_VERSION,
        // 打包时和安卓取同一个数（见 .github/workflows/ios.yml）
        versionCode = IOS_BUILD,
        scope = scope,
        updates = object : LaunchUpdateHost {
            override fun heroNotice(): Bulletin? = null
            override fun dismissHeroNotice(id: String) = Unit
            override fun openUpdate(fallbackUrl: String?) =
                openInSafari(fallbackUrl?.takeIf { it.isNotBlank() } ?: IOS_RELEASES_URL)
        },
        fetch = ::fetchFeed,
        vote = { pollId, selected -> FeedbackApi.vote(pollId = pollId, selected = selected, anonId = FeedbackStore.anonId()) },
        openUrl = ::openInSafari,
    )
    val history = BulletinHistorySource(IOS_VERSION, IOS_BUILD, ::fetchFeed)

    /** 冷启动查一次，先用上次存下来的铺着；之后跟着收纳，那边清掉一条，首页跟着撤下。 */
    suspend fun check() {
        launch.showCached()
        launch.present(launch.refresh())
        snapshotFlow { InboxStore.version }.collect { launch.onInboxChanged() }
    }

    private suspend fun fetchFeed(): String? = BulletinApi.fetch(IOS_VERSION)?.rawJson
}
