// l10n-ignore-file (developer-only options menu)
package com.xjtu.toolbox.dev

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.community.CommunityRepo
import com.xjtu.toolbox.community.GithubNetwork
import com.xjtu.toolbox.community.GithubOAuthDeviceAuthRepository
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.demo.DeveloperOptions
import com.xjtu.toolbox.prwatch.PrPackage
import com.xjtu.toolbox.prwatch.PrWatchHost
import com.xjtu.toolbox.prwatch.PrWatchScreen
import com.xjtu.toolbox.prwatch.PullRequest
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import com.xjtu.toolbox.update.AppUpdateInfo
import com.xjtu.toolbox.update.AutoUpdateDialog
import com.xjtu.toolbox.update.PrBuild

@Composable
internal fun DeveloperOptionsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var watching by rememberSaveable { mutableStateOf(false) }
    if (watching) {
        PrWatch(onBack = { watching = false })
        return
    }
    DeveloperOptions(remember(context) { DemoOptions.settings(context) }, forced = DemoOptions.ALWAYS_ON, onBack = onBack) {
        // 正式版和测试版不列：装 PR 测试包、盯 CI 是 Dev 应用的事
        if (DemoOptions.ALWAYS_ON) SettingsCard {
            ArrowPreference(
                title = "PR 与 CI",
                summary = "看检查过没过，装某个 PR 的测试包",
                onClick = { watching = true },
            )
        }
        DemoNotificationScriptCard()
    }
}

@Composable
private fun PrWatch(onBack: () -> Unit) {
    val context = LocalContext.current
    var installing by remember { mutableStateOf<AppUpdateInfo?>(null) }
    val host = remember(context) {
        object : PrWatchHost {
            override fun installed() = PrBuild.installed(context)
            override val ownPr = PrBuild.current?.number
            override val onInstall: (PullRequest, PrPackage) -> Unit = { pull, build -> installing = PrBuild.toUpdateInfo(pull, build) }
        }
    }
    PrWatchScreen(
        account = remember { SecureGithubSession.get() },
        deviceAuth = remember { GithubOAuthDeviceAuthRepository(GithubNetwork.client, CommunityRepo.CLIENT_ID) },
        host = host,
        onBack = onBack,
    )
    installing?.let { update ->
        AutoUpdateDialog(update, onDismiss = { installing = null }, title = "安装 ${update.version}", dismissText = "取消")
    }
}
