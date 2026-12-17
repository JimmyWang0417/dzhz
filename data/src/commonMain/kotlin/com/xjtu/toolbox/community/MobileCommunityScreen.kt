package com.xjtu.toolbox.community

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.xjtu.toolbox.platform.showBriefMessage

/** The list and deep-linked posts use the same GitHub session, independently of campus identity. */
@Composable
fun MobileCommunityScreen(client: GithubAuthClient, onBack: () -> Unit, discussionNumber: Int? = null) {
    val session = remember { SecureGithubSession.available() }
    if (session == null) {
        LaunchedEffect(Unit) {
            showBriefMessage("无法读取 GitHub 登录信息，请解锁设备后重试")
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
