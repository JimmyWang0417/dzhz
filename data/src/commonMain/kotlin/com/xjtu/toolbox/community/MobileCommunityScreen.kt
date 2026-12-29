package com.xjtu.toolbox.community

import com.xjtu.toolbox.data.l10n.DataStrings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.feedback.AppFeedbackSource
import com.xjtu.toolbox.feedback.FeedbackPolls
import com.xjtu.toolbox.feedback.FeedbackScreen
import com.xjtu.toolbox.feedback.FeedbackStore
import com.xjtu.toolbox.nav.AppRoute

/** The list and deep-linked posts use the same GitHub session, independently of campus identity. */
@Composable
fun MobileCommunityScreen(client: GithubAuthClient, onBack: () -> Unit, discussionNumber: Int? = null) {
    val session = remember { SecureGithubSession.available() }
    if (session == null) {
        LaunchedEffect(Unit) {
            showBriefMessage(DataStrings.current.mobileCommunityScreenCannotReadGithubSignDetails)
            onBack()
        }
        return
    }
    CommunityScreen(
        session = session,
        deviceAuth = remember(client) { GithubOAuthDeviceAuthRepository(client, CommunityRepo.CLIENT_ID) },
        onBack = onBack,
        discussionNumber = discussionNumber,
    )
}

val AppRoute.isCommunityDestination: Boolean
    get() = this == AppRoute.Community || this is AppRoute.CommunityPost || this == AppRoute.Feedback

/** Feedback stays usable without opening the GitHub session. Only a discussion needs its client. */
@Composable
fun MobileCommunityPage(
    route: AppRoute,
    demo: Boolean,
    client: () -> GithubAuthClient,
    polls: @Composable () -> FeedbackPolls,
    onBack: () -> Unit,
    openUrl: (String) -> Unit,
    navigate: (AppRoute) -> Unit,
) {
    require(route.isCommunityDestination)
    if (route == AppRoute.Feedback) {
        FeedbackScreen(
            source = AppFeedbackSource,
            store = if (demo) FeedbackStore.demo else FeedbackStore,
            onOpenUrl = openUrl,
            onBack = onBack,
            onOpenCommunity = if (demo) null else ({ navigate(AppRoute.Community) }),
            polls = polls(),
        )
    } else {
        MobileCommunityScreen(client(), onBack, (route as? AppRoute.CommunityPost)?.number)
    }
}
