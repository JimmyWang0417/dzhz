package com.xjtu.toolbox.sports

import com.xjtu.toolbox.core.l10n.CoreStrings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.xjtu.toolbox.browser.BrowserLeaveDialog
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.platform.KeepScreenOn
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.toPaddingValues
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.theme.MiuixTheme

data class SportsRunThemeColors(
    val bgArgb: Int,
    val fgArgb: Int,
    val primaryArgb: Int,
    val dark: Boolean,
)

interface MobileSportsRunController {
    val running: Boolean
    val failure: String?
    val pendingLeave: (() -> Unit)?
    val attempt: Int
    var bounds: Rect
    var darkCover: Boolean
    var bgLocationBridge: Boolean

    suspend fun show(): Boolean
    fun updateArea(dark: Boolean)
    fun syncPageScript()
    fun guardedBack()
    fun retry()
    fun dismissLeave()
    fun confirmLeave()
    fun leave()
}

@Composable
fun MobileSportsLiveRunHost(
    entryResult: Result<String>?,
    webUiLoaded: Boolean,
    initialBgLocationEnabled: Boolean,
    onBgLocationChanged: (Boolean) -> Unit,
    leaveMessage: String,
    onClose: (Boolean) -> Unit,
    createController: (entry: String, themeSnapshot: () -> SportsRunThemeColors, onClose: (Boolean) -> Unit) -> MobileSportsRunController,
) {
    var darkScreenActive by remember { mutableStateOf(true) }
    var bgLocationEnabled by remember { mutableStateOf(initialBgLocationEnabled) }
    var showBgBridgeConfirm by remember { mutableStateOf(false) }
    var runFailed by remember { mutableStateOf(false) }
    if (entryResult == null || !webUiLoaded) {
        LoadingState(modifier = Modifier.fillMaxSize())
        return
    }
    MobileSportsRunWebScreen(
        entry = { entryResult.getOrThrow() },
        onClose = onClose,
        darkScreenActive = darkScreenActive && !runFailed,
        onUnlockDarkScreen = { darkScreenActive = false },
    ) { entry ->
        val close by rememberUpdatedState(onClose)
        val colors = MiuixTheme.colorScheme
        val bgArgb = colors.background.toArgb()
        val fgArgb = colors.onSurface.toArgb()
        val primaryArgb = colors.primary.toArgb()
        val dark = LocalIsDarkTheme.current
        val latestBg by rememberUpdatedState(bgArgb)
        val latestFg by rememberUpdatedState(fgArgb)
        val latestPrimary by rememberUpdatedState(primaryArgb)
        val latestDark by rememberUpdatedState(dark)
        val controller = remember {
            createController(
                entry,
                { SportsRunThemeColors(latestBg, latestFg, latestPrimary, latestDark) },
                { close(it) },
            ).apply {
                darkCover = darkScreenActive
                bgLocationBridge = bgLocationEnabled
            }
        }
        KeepScreenOn(controller.running && controller.failure == null)
        BackHandler { controller.guardedBack() }
        LaunchedEffect(controller, controller.attempt) {
            snapshotFlow { controller.bounds }.first { !it.isEmpty }
            if (controller.show()) controller.leave()
        }
        LaunchedEffect(controller, controller.failure) {
            runFailed = controller.failure != null
        }
        LaunchedEffect(
            controller, dark, controller.pendingLeave, controller.bounds,
            controller.failure, darkScreenActive, bgLocationEnabled,
        ) {
            controller.darkCover = darkScreenActive && controller.failure == null
            controller.bgLocationBridge = bgLocationEnabled
            controller.updateArea(dark)
        }
        LaunchedEffect(controller, bgArgb, fgArgb, primaryArgb, dark, controller.failure) {
            if (controller.failure == null) controller.syncPageScript()
        }
        PageScaffold(
            title = CoreStrings.current.pluginsWebuiTargetRun,
            subtitle = if (bgLocationEnabled) CoreStrings.current.mobileSportsRunScreenBackgroundLocationEnabledExperimental else null,
            onBack = { controller.guardedBack() },
            actions = {
                SportsRunToolbarActions(
                    bgLocationEnabled = bgLocationEnabled,
                    onEnableDarkScreen = { darkScreenActive = true },
                    onToggleBgLocation = {
                        if (bgLocationEnabled) {
                            bgLocationEnabled = false
                            onBgLocationChanged(false)
                        } else {
                            showBgBridgeConfirm = true
                        }
                    },
                )
            },
        ) { padding ->
            Box(
                Modifier.fillMaxSize().padding(padding.toPaddingValues())
                    .onGloballyPositioned { controller.bounds = it.boundsInWindow() },
            ) {
                controller.failure?.let { ErrorState(it, controller::retry, modifier = Modifier.fillMaxSize()) }
            }
        }
        SportsBgLocationConfirmDialog(
            show = showBgBridgeConfirm,
            onDismiss = { showBgBridgeConfirm = false },
            onConfirm = {
                showBgBridgeConfirm = false
                bgLocationEnabled = true
                onBgLocationChanged(true)
            },
        )
        BrowserLeaveDialog(
            controller.pendingLeave != null,
            leaveMessage,
            controller::dismissLeave,
            controller::confirmLeave,
        )
    }
}
