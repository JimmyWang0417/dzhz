package com.xjtu.toolbox.main

import com.xjtu.toolbox.core.l10n.CoreStrings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import kotlin.time.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun rememberMobileAuthExpiryHandler(
    resetKey: Any?,
    accountId: String?,
    isCurrent: () -> Boolean,
    invalidateSite: suspend (LoginType) -> Unit,
    openRoute: (AppRoute) -> Unit,
): (AppRoute, () -> Unit) -> Unit {
    val scope = rememberCoroutineScope()
    val authReopenAt = remember(resetKey) { mutableMapOf<String, Long>() }
    return { route, onBack ->
        val type = route.loginType
        val now = Clock.System.now().toEpochMilliseconds()
        val last = authReopenAt[route.id]
        when {
            type == null || accountId == null -> onBack()
            last != null && now - last <= 2_000L -> onBack()
            last != null && now - last <= 30_000L -> {
                scope.launch { invalidateSite(type) }
                showBriefMessage(CoreStrings.current.authReloginFailed)
                onBack()
            }
            else -> {
                authReopenAt[route.id] = now
                onBack()
                scope.launch {
                    invalidateSite(type)
                    if (isCurrent()) {
                        delay(250L)
                        if (isCurrent()) openRoute(route)
                    }
                }
            }
        }
    }
}
