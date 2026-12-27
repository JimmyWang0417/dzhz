package com.xjtu.toolbox.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreOwner
import com.xjtu.toolbox.demo.AccountPageScope
import com.xjtu.toolbox.legal.EulaScreen
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.onboarding.FirstRunOnboarding
import com.xjtu.toolbox.settings.SettingsStore
import io.github.dzhz.ui.adaptive.LocalIsWideLayout
import io.github.dzhz.ui.adaptive.calculateIsWideLayout
import io.github.dzhz.ui.motion.LocalReducedEffects
import io.github.dzhz.ui.glass.LocalGlassStyle
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack

/** The enclosing account or page key owns the models. Never inherit another account's saved state. */
@Composable
fun rememberMobilePageOwner() = rememberViewModelStoreOwner(parent = null, savedStateRegistryOwner = null)

/** Account pages, the saved stack and tab history share one lifetime on both mobile hosts. */
@Composable
fun MobileAppRoot(
    session: Any?,
    initialTab: () -> String,
    initialBar: () -> List<BarTab>,
    demo: Boolean = false,
    focusOwner: Any? = null,
    createNavigator: (NavBackStack) -> AppNavigator = { AppNavigator(it) },
    content: @Composable (AppNavigator, MainTabState) -> Unit,
) {
    AccountPageScope(session, demo) {
        // Serialise the route family, not just the Main singleton. Demo history is ephemeral.
        val stack = if (demo) remember { navBackStackOf(AppRoute.Main) }
            else rememberNavBackStack<AppRoute>(AppRoute.Main)
        val navigator = remember(stack, focusOwner) { createNavigator(stack) }
        val tabs = if (demo) remember {
            MainTabState(initialTab()).apply {
                if (!isDemoTabAvailable(initialBar().firstOrNull { it.id == selectedId })) jumpHome()
            }
        } else rememberSaveable(saver = MainTabState.Saver) { MainTabState(initialTab()) }
        // Launch intents may arrive before the main screen begins collecting bar changes.
        remember(tabs) { tabs.bar = initialBar() }
        content(navigator, tabs)
    }
}

/** Return false while the original agreement owns the screen. Persist before advancing. */
@Composable
fun mobileAgreementAccepted(isAccepted: () -> Boolean, accept: () -> Unit): Boolean {
    var accepted by remember { mutableStateOf(isAccepted()) }
    if (!accepted) {
        EulaScreen(onAccept = {
            accept()
            accepted = true
        })
    }
    return accepted
}

@Composable
fun FirstRunLogin(
    onboarding: FirstRunOnboarding,
    gateReady: Boolean,
    hasCredentials: () -> Boolean,
    open: (AppRoute) -> Unit,
) {
    LaunchedEffect(onboarding, gateReady) {
        if (gateReady && onboarding.consumeAccountsRedirect(gateReady, hasCredentials())) {
            open(AppRoute.Accounts)
        }
    }
}

@Composable
fun MobileWindow(navStyle: String, reducedEffects: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalIsWideLayout provides calculateIsWideLayout(),
        LocalGlassStyle provides (navStyle == SettingsStore.NAV_STYLE_FLOATING),
        LocalReducedEffects provides reducedEffects,
        content = content,
    )
}

fun isDemoTabAvailable(tab: BarTab?): Boolean = when (tab?.core) {
    BottomTab.HOME, BottomTab.COURSES, BottomTab.PROFILE -> true
    else -> tab?.route?.let(mobileRoutePolicy::isAvailableInDemo) == true
}
