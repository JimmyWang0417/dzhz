package com.xjtu.toolbox.ios

import io.github.dzhz.ui.glass.glassBarSupported
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.auth.MfaDialogHost
import com.xjtu.toolbox.demo.AccountPageScope
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.demo.LocalDemoAccountSettings
import com.xjtu.toolbox.game.board.LeaderboardHost
import com.xjtu.toolbox.legal.EulaScreen
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.SettingsStore
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.ThemedLoader
import io.github.dzhz.ui.glass.GlassWindow
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.UIKit.UIUserInterfaceStyle
import com.xjtu.toolbox.main.BriefMessageHost
import com.xjtu.toolbox.ios.l10n.IosStrings

/** iOS 的设置偏好存储（进程一份）。 */
internal val iosSettings: SettingsStore by lazy { SettingsStore(keyValueStore(SettingsStore.APP_SETTINGS_FILE)) }

/** iOS 外壳的最外层：主题、提示、协议，再按账号状态画登录页或主界面。 */
@Composable
internal fun IosRoot() {
    // iOS 上没有 Activity，自己给一个 ViewModelStoreOwner（同桌面）
    val owner = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
    val links = remember {
        object : UriHandler {
            override fun openUri(uri: String) = openInSafari(uri)
        }
    }
    var appearanceTick by remember { mutableIntStateOf(0) }
    val refreshAppearance: () -> Unit = remember { { appearanceTick++ } }
    val look = remember(appearanceTick) { IosLook() }
    // 状态栏文字、键盘、系统面板的深浅。「跟随系统」必须撤掉覆盖，否则读到的「系统深浅」是自己上次设的
    LaunchedEffect(look.darkMode) {
        iosKeyWindow?.overrideUserInterfaceStyle = when (look.darkMode) {
            SettingsStore.DARK_MODE_DARK -> UIUserInterfaceStyle.UIUserInterfaceStyleDark
            SettingsStore.DARK_MODE_LIGHT -> UIUserInterfaceStyle.UIUserInterfaceStyleLight
            else -> UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified
        }
    }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalUriHandler provides links) {
        XJTUToolBoxTheme(
            useHomeWallpaperSeed = true,
            darkModeOverride = look.darkMode,
            dynamicColor = look.dynamicColor,
            customColorHex = look.colorHex,
            customDarkColorHex = look.darkColorHex,
        ) {
            GlassWindow(glass = glassBarSupported, reducedEffects = look.reducedEffects) {
                IosWindow(appearanceTick, look, refreshAppearance)
            }
        }
    }
}

/** 一次读齐外观设置，设置页改完整份重读。 */
internal class IosLook {
    val darkMode = iosSettings.darkMode
    val dynamicColor = iosSettings.dynamicColor
    val wideNavigationOnRight = iosSettings.wideNavigationOnRight
    val reducedEffects = iosSettings.reducedEffects
    val colorHex = iosSettings.themeSeedHex(dark = false)
    val darkColorHex = iosSettings.themeSeedHex(dark = true)
}

@Composable
private fun IosWindow(appearanceTick: Int, look: IosLook, refreshAppearance: () -> Unit) {
    var eulaAccepted by remember { mutableStateOf(iosSettings.eulaAccepted) }
    Box(Modifier.fillMaxSize()) {
        if (!eulaAccepted) {
            EulaScreen(onAccept = {
                iosSettings.eulaAccepted = true
                eulaAccepted = true
            })
        } else {
            IosAccountRoot(appearanceTick, look, refreshAppearance)
        }
    }
}

@Composable
private fun IosAccountRoot(
    appearanceTick: Int,
    look: IosLook,
    refreshAppearance: () -> Unit,
) {
    val accounts = iosAccounts
    val options = remember { LocalDemoAccountSettings() }
    val state by accounts.changes.collectAsState(accounts.current())
    val scope = rememberCoroutineScope()
    val bulletins = remember { IosBulletins(scope) }
    LaunchedEffect(accounts) { withContext(Dispatchers.Default) { accounts.restore() } }
    LaunchedEffect(options.demo) {
        // 进入演示时作废真实账号的待执行探测，离开时再按当前网络复查。
        if (accounts.current().committed) IosNetwork.recheckPath()
        if (!options.demo) bulletins.check()
    }

    // 演示账号不碰真实账号，两边的数据、页面都分开
    val demo = remember(options.demo) { if (options.demo) DemoScheduleHost() else null }
    val session = if (demo == null) remember(state) { accounts.session(state) } else null

    when {
        demo != null || session != null -> AccountPageScope(demo ?: session, demo != null) {
            val accountScope = rememberCoroutineScope()
            val workspace = remember {
                IosWorkspace(accounts, options, session, demo, accountScope, refreshAppearance)
            }
            IosMainShell(workspace, bulletins, appearanceTick, look)
        }
        !state.ready -> IosPageBox {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ThemedLoader() }
        }
        state.unavailable -> IosPageBox {
            ErrorState(
                title = IosStrings.current.commonKeychainReadAccountFailed,
                message = IosStrings.current.commonKeychainUnlockRetry,
                onRetry = { scope.launch { accounts.restore() } },
                modifier = Modifier.fillMaxSize(),
            )
        }
        // 账号还在，会话正在重建（切账号、换连接方式）
        state.active != null -> IosPageBox {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ThemedLoader() }
        }
        else -> IosGuest(accounts, options, refreshAppearance)
    }

    // 主界面自己带着短提示，别的画面在这里补一个
    if (demo == null && session == null) BriefMessageHost(dockVisible = false)
    if (demo == null) IosDialogs(bulletins)
}

/** 压在所有页面上面的弹窗。登录页也要挂：登录本身就可能要短信验证。 */
@Composable
private fun IosDialogs(bulletins: IosBulletins) {
    MfaDialogHost(iosAccounts.mfa)
    LeaderboardHost()
    bulletins.launch.Dialog()
}
