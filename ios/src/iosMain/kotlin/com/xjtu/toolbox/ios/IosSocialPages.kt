package com.xjtu.toolbox.ios

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.bulletin.NoticeDetailScreen
import com.xjtu.toolbox.campus.IosCommunity
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.community.CommunityScreen
import com.xjtu.toolbox.demo.demoTipRouteIds
import com.xjtu.toolbox.feedback.AppFeedbackSource
import com.xjtu.toolbox.feedback.FeedbackScreen
import com.xjtu.toolbox.feedback.FeedbackStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.social.MatchHost
import com.xjtu.toolbox.social.MatchIdentity
import com.xjtu.toolbox.social.MatchScanOutcome
import com.xjtu.toolbox.social.MobileMatchScreen
import com.xjtu.toolbox.tips.TipsScreen
import io.github.dzhz.ui.feedback.ErrorState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 社区在 GitHub 上，与学校账号无关。[postNumber] 不为空时直接打开那一帖。 */
@Composable
internal fun IosCommunityPage(context: IosPageContext, postNumber: Int?) {
    if (context.demo != null) {
        IosPageBox { ErrorState(message = IosStrings.current.commonDemoUnsupported, modifier = Modifier.fillMaxSize()) }
        return
    }
    var attempt by remember { mutableIntStateOf(0) }
    val session = remember(attempt) { IosCommunity.session() }
    if (session == null) {
        IosPageBox {
            ErrorState(
                title = IosStrings.current.socialGithubReadFailed,
                message = IosStrings.current.commonKeychainUnlockRetry,
                onRetry = { attempt++ },
                modifier = Modifier.fillMaxSize(),
            )
        }
        return
    }
    CommunityScreen(
        session = session,
        deviceAuth = remember { IosCommunity.deviceAuth() },
        onBack = context.back,
        discussionNumber = postNumber,
    )
}

@Composable
internal fun IosFeedbackPage(context: IosPageContext) {
    val demo = context.demo != null
    FeedbackScreen(
        source = AppFeedbackSource,
        onOpenUrl = { url -> if (url.isNotBlank()) openInSafari(url) },
        onBack = context.back,
        onOpenCommunity = if (demo) null else ({ context.open(AppRoute.Community) }),
        store = if (demo) FeedbackStore.demo else FeedbackStore,
    )
}

/** 匹配交友全程离线，只读本机已经缓存的课表、学籍和校园卡流水。 */
@Composable
internal fun IosMatchPage(context: IosPageContext) {
    val workspace = context.workspace
    MobileMatchScreen(
        host = remember(workspace) { IosMatchHost(workspace) },
        camera = IosQrCamera,
        onBack = context.back,
        pickCodeFromImage = {
            val photo = readQrFromPhoto()
            when {
                !photo.picked -> MatchScanOutcome()
                photo.code == null -> MatchScanOutcome(reason = IosStrings.current.socialQrNotFoundInImage)
                else -> MatchScanOutcome(code = photo.code)
            }
        },
        isCurrent = workspace::isCurrent,
    )
}

private class IosMatchHost(private val workspace: IosWorkspace) : MatchHost {
    override fun cache(accountId: String?): ScheduleCacheStore = workspace.schedule.cache(accountId)

    override fun identity(): MatchIdentity? = workspace.session?.takeIf { it.isCurrent() }?.cachedProfile()?.let {
        MatchIdentity(
            name = it.name,
            sno = it.sno,
            grade = it.grade,
            professionName = it.professionName,
            departmentName = it.departmentName,
            academyName = it.academyName,
            campusName = it.campusName,
            className = it.className,
        )
    }

    override fun transactions(): List<Transaction> =
        if (workspace.session == null || !workspace.isCurrent()) emptyList() else IosCardCache(workspace).current()?.transactions.orEmpty()

    override val io: CoroutineDispatcher = Dispatchers.IO
}

@Composable
internal fun IosTipsPage(context: IosPageContext) {
    val demo = context.demo != null
    TipsScreen(
        onBack = context.back,
        onRoute = context.open,
        openableRouteIds = if (demo) demoTipRouteIds() else IOS_OPENABLE_ROUTE_IDS,
        history = if (demo) null else context.bulletins.history,
    )
}

@Composable
internal fun IosNoticeDetailPage(context: IosPageContext, route: AppRoute.NoticeDetail) {
    NoticeDetailScreen(
        notice = route,
        onBack = context.back,
        onOpenUrl = { url -> if (url.isNotBlank()) openInSafari(url) },
    )
}
