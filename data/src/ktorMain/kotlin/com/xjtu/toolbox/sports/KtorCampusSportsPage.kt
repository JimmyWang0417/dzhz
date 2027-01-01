package com.xjtu.toolbox.sports

import com.xjtu.toolbox.account.timetable

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.account.KtorSports
import com.xjtu.toolbox.agent.PidaiHideOrb
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.fitness.CampusSportsSource
import com.xjtu.toolbox.fitness.FitnessScore
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.fitness.FitnessYear
import com.xjtu.toolbox.fitness.SportsRunWeb
import com.xjtu.toolbox.fitness.SportsTerm
import com.xjtu.toolbox.home.MobileHomeSummaries
import com.xjtu.toolbox.home.fitnessHomeStat
import com.xjtu.toolbox.liveview.CampusLiveActivityPolicy
import com.xjtu.toolbox.mobile.KtorCampusLiveActivity
import com.xjtu.toolbox.mobile.KtorNoDemoPage
import com.xjtu.toolbox.mobile.KtorPageBox
import com.xjtu.toolbox.mobile.KtorPageContext
import com.xjtu.toolbox.mobile.KtorSiteGate
import com.xjtu.toolbox.mobile.KtorWorkspace
import com.xjtu.toolbox.mobile.rememberKtorPlugins
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.plugin.VerifiedWebUiScript
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import io.github.dzhz.ui.theme.SemanticColors
import kotlin.math.abs
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

private val OLED_UNLOCK_DRAG_DP = 120.dp

/** 鸿蒙端校园体育适配层：复用 `:feature:campus` 的 [SharedCampusSportsScreen]，保留防误触黑屏、后台定位实验桥与实况窗。 */
@Composable
internal fun KtorCampusSportsPage(context: KtorPageContext) {
    if (context.isDemo) return KtorNoDemoPage(DataStrings.current.ktorSportsTitleHome, context)
    KtorSiteGate(context, LoginType.FITNESS) { workspace ->
        KtorCampusSportsContent(context, workspace)
    }
}

@Composable
private fun KtorCampusSportsContent(
    context: KtorPageContext,
    workspace: KtorWorkspace,
) {
    val sports = remember(workspace) { KtorSports(workspace.accounts, workspace.epoch) }
    val plugins = rememberKtorPlugins(context)
    val authExpiry = LocalAuthExpiry.current
    val scope = rememberCoroutineScope()
    val dataStrings = DataStrings.current
    val commonStrings = CommonStrings.current

    val calendar = remember(workspace) {
        SportsScheduleCalendar(
            cache = workspace.cache,
            source = { workspace.accounts.timetable(workspace.epoch, interactive = false) },
            isCurrent = { workspace.isCurrent() },
        )
    }

    var activeRunEntry by remember(workspace) { mutableStateOf<String?>(null) }
    var startingRun by remember(workspace) { mutableStateOf(false) }
    var bgBridgeEnabled by remember(workspace) { mutableStateOf(workspace.platform.sportsBgLocationBridgeEnabled()) }
    var confirmEnableBgBridge by remember { mutableStateOf(false) }

    val startLiveRun: () -> Unit = {
        if (!startingRun) {
            startingRun = true
            scope.launch {
                try {
                    val result = sports.runEntry(workspace.accountId)
                    if (!workspace.isCurrent()) return@launch
                    result.fold(
                        onSuccess = { entry -> activeRunEntry = entry },
                        onFailure = { err -> showFailure(err.message ?: dataStrings.ktorActionFailedRetry) },
                    )
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    if (e is SessionExpiredFailure) {
                        authExpiry.onAuthExpired(AppRoute.Fitness, context.back)
                    } else {
                        showFailure(FriendlyError.of(e, dataStrings.ktorSportsStartRunAction))
                    }
                } finally {
                    startingRun = false
                }
            }
        }
    }

    val openPortalWeb: () -> Unit = {
        context.open(AppRoute.Browser(SportsRunWeb.ORIGIN))
    }

    val onToggleBgBridge: (Boolean) -> Unit = { enabled ->
        if (enabled) confirmEnableBgBridge = true
        else {
            workspace.platform.setSportsBgLocationBridgeEnabled(false)
            bgBridgeEnabled = false
        }
    }

    val latestEntry by rememberUpdatedState(activeRunEntry)
    val latestBgEnabled by rememberUpdatedState(bgBridgeEnabled)
    val latestNote by rememberUpdatedState(dataStrings.ktorSportsDirLiveRunNote)
    val latestStart by rememberUpdatedState(startLiveRun)
    val latestOpenPortal by rememberUpdatedState(openPortalWeb)
    val latestToggleBg by rememberUpdatedState(onToggleBgBridge)

    val host = remember(workspace, sports, calendar) {
        object : CampusSportsHost {
            override val sports: CampusSportsSource = sports.sports
            override val fitness: FitnessSource = sports.fitness
            override val accountKey: String = workspace.accountId
            override val onBack: () -> Unit = context.back

            override fun onScoreLoaded(year: FitnessYear, score: FitnessScore) {
                val stat = fitnessHomeStat(year.name, score)
                MobileHomeSummaries.push(workspace.cache, AppRoute.Fitness, stat.value, stat.detail, stat.lines)
            }

            override fun onOpenWeb(url: String) = context.openWeb(url)
            override val onOpenPortalWeb: () -> Unit = { latestOpenPortal() }

            override suspend fun loadTermStart(term: SportsTerm): LocalDate? = calendar.start(term)
            override suspend fun loadEnrollYear(): Int? =
                runCatching { workspace.platform.enrollYearOf(workspace.epoch, workspace.accountId) }.getOrNull()

            override fun isCurrent(): Boolean = workspace.isCurrent()

            override val liveRunNote: String get() = latestNote
            override val onStartLiveRun: () -> Unit = { latestStart() }
            override val liveRunActive: Boolean get() = latestEntry != null
            override val liveRunContent: @Composable (onClose: (ran: Boolean) -> Unit) -> Unit = { onRefreshAfterRun ->
                val entry = latestEntry
                if (entry != null) {
                    KtorSportsRunView(
                        workspace = workspace,
                        entry = entry,
                        readWebUi = { runCatching { plugins.readSportsRunUi() }.getOrNull() },
                        bgBridgeEnabled = latestBgEnabled,
                        onRequestEnableBgBridge = { confirmEnableBgBridge = true },
                        onDisableBgBridge = {
                            workspace.platform.setSportsBgLocationBridgeEnabled(false)
                            bgBridgeEnabled = false
                        },
                        onOpenWebFallback = latestOpenPortal,
                        onClose = { ran ->
                            activeRunEntry = null
                            onRefreshAfterRun(ran)
                        },
                    )
                }
            }

            override val runOverviewExtras: @Composable () -> Unit = {
                val s = DataStrings.current
                val enabled = latestBgEnabled
                SolidCard(Modifier.fillMaxWidth()) {
                    SwitchPreference(
                        title = s.ktorSportsBgBridgeTitle,
                        summary = if (enabled) s.ktorSportsBgBridgeOn else s.ktorSportsBgBridgeOff,
                        checked = enabled,
                        onCheckedChange = latestToggleBg,
                        startAction = {
                            Icon(
                                Icons.Outlined.LocationOn,
                                contentDescription = null,
                                tint = if (enabled) DzhzTheme.colors.accent else DzhzTheme.colors.muted,
                            )
                        },
                    )
                }
            }

            override val onAuthExpired: (hasContent: () -> Boolean) -> Unit = { _ ->
                authExpiry.onAuthExpired(AppRoute.Fitness, context.back)
            }
        }
    }

    SharedCampusSportsScreen(host)

    // ── 实验性后台定位桥确认对话框（HarmonyOS 特有） ──
    RoundDialog(
        show = confirmEnableBgBridge,
        title = dataStrings.ktorSportsBgBridgeDialogTitle,
        summary = dataStrings.ktorSportsBgBridgeDialogBody,
        onDismissRequest = { confirmEnableBgBridge = false },
    ) {
        DialogButtons(
            confirm = dataStrings.ktorSportsBgBridgeConfirm,
            onConfirm = {
                confirmEnableBgBridge = false
                workspace.platform.setSportsBgLocationBridgeEnabled(true)
                bgBridgeEnabled = true
            },
            cancel = commonStrings.cancel,
            onCancel = { confirmEnableBgBridge = false },
        )
    }
}

// ── Live Run Embedded WebView (HarmonyOS OLED cover + bg bridge + LiveView + PidaiHideOrb) ──

@Composable
private fun KtorSportsRunView(
    workspace: KtorWorkspace,
    entry: String,
    readWebUi: suspend () -> VerifiedWebUiScript?,
    bgBridgeEnabled: Boolean,
    onRequestEnableBgBridge: () -> Unit,
    onDisableBgBridge: () -> Unit,
    onOpenWebFallback: () -> Unit,
    onClose: (Boolean) -> Unit,
) {
    // 跑步时隐藏小岱悬浮球，避免遮挡地图与操作按钮
    PidaiHideOrb()

    val dark = LocalIsDarkTheme.current
    val colors = DzhzTheme.colors
    val s = DataStrings.current
    val commonStrings = CommonStrings.current
    val themeSnapshot by rememberUpdatedState(
        SportsRunThemeColors(
            bgArgb = colors.card.toArgb(),
            fgArgb = colors.ink.toArgb(),
            primaryArgb = colors.accent.toArgb(),
            dark = dark,
        ),
    )

    var webUiLoaded by remember(entry) { mutableStateOf(false) }
    var webUi by remember(entry) { mutableStateOf<VerifiedWebUiScript?>(null) }
    LaunchedEffect(entry) {
        webUi = readWebUi()
        webUiLoaded = true
    }

    if (!webUiLoaded) {
        KtorPageBox {
            LoadingState(s.ktorSportsRunPreparing, Modifier.fillMaxSize())
        }
        return
    }

    val controller = remember(workspace, entry, webUi) {
        workspace.platform.browser.createSportsRunController(
            entry = entry,
            epoch = workspace.epoch,
            accountId = workspace.accountId,
            webUi = webUi,
            themeSnapshot = { themeSnapshot },
            onClose = onClose,
        ).also {
            it.bgLocationBridge = bgBridgeEnabled
        }
    }

    var darkCover by remember(controller) { mutableStateOf(false) }
    var dragDistancePx by remember(controller) { mutableFloatStateOf(0f) }
    val unlockDragPx = with(LocalDensity.current) { OLED_UNLOCK_DRAG_DP.toPx() }
    if (!workspace.isCurrent()) {
        KtorPageBox {
            ErrorState(message = s.ktorAccountSwitched, onRetry = null, modifier = Modifier.fillMaxSize())
        }
        return
    }
    val runTime = remember(controller) { RunTime() }

    LaunchedEffect(controller, bgBridgeEnabled) {
        controller.bgLocationBridge = bgBridgeEnabled
        controller.updateArea(dark)
    }
    LaunchedEffect(controller, darkCover, dark) {
        controller.darkCover = darkCover
        controller.updateArea(dark)
    }
    LaunchedEffect(controller, dark, colors) {
        controller.syncPageScript()
    }
    LaunchedEffect(controller, controller.attempt, controller.bounds.isEmpty) {
        if (!controller.bounds.isEmpty) {
            val ready = controller.show()
            if (!ready) return@LaunchedEffect
        }
    }
    val running = controller.running
    LaunchedEffect(controller, running) {
        runTime.transition(running)
        if (!runTime.started) return@LaunchedEffect
        while (workspace.isCurrent()) {
            KtorCampusLiveActivity.setActiveRun(
                workspace.accountId,
                CampusLiveActivityPolicy.Snapshot.SportsRun(
                    elapsedSeconds = runTime.seconds(),
                    distanceText = s.ktorSportsRunLiveTiming,
                    paused = !running,
                ),
            )
            if (!running) break
            delay(5_000L)
        }
    }
    DisposableEffect(controller) {
        onDispose {
            controller.darkCover = false
            controller.dismissLeave()
            controller.leave()
            KtorCampusLiveActivity.setActiveRun(workspace.accountId, null)
        }
    }

    BackHandler(enabled = true) {
        if (!darkCover) controller.guardedBack()
    }

    Box(Modifier.fillMaxSize().background(colors.page)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth()
                    .background(colors.card)
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AppIconButton(onClick = controller::guardedBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = commonStrings.back)
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            s.ktorSportsDirRun,
                            style = DzhzTheme.type.body,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (controller.running) {
                            Tag(text = s.ktorSportsRunActiveTag, color = SemanticColors.current.success.foreground)
                        }
                    }
                    if (bgBridgeEnabled) {
                        Text(
                            s.ktorSportsBgBridgeEnabledHint,
                            style = DzhzTheme.type.note,
                            color = colors.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                AppIconButton(
                    onClick = {
                        darkCover = true
                        dragDistancePx = 0f
                    },
                ) {
                    Icon(Icons.Filled.DarkMode, contentDescription = s.ktorSportsOledCoverDesc)
                }
                AppIconButton(
                    onClick = {
                        if (bgBridgeEnabled) onDisableBgBridge() else onRequestEnableBgBridge()
                    },
                ) {
                    Icon(
                        Icons.Outlined.LocationOn,
                        contentDescription = s.ktorSportsBgBridgeTitle,
                        tint = if (bgBridgeEnabled) colors.accent else colors.muted,
                    )
                }
            }

            Box(
                Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { coords ->
                    controller.bounds = coords.boundsInWindow()
                },
            ) {
                controller.failure?.let { msg ->
                    Box(Modifier.fillMaxSize().background(colors.page).padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ErrorState(message = msg, onRetry = controller::retry)
                            PillButton(
                                text = s.ktorSportsOpenInWeb,
                                onClick = onOpenWebFallback,
                                icon = Icons.Outlined.OpenInNew,
                            )
                        }
                    }
                }
            }
        }

        // OLED 防误触纯黑遮罩：长按或水平滑动 >= 120.dp 解锁
        if (darkCover) {
            val unlock = {
                darkCover = false
                dragDistancePx = 0f
            }
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black)
                    .pointerInput(controller) {
                        detectTapGestures(onLongPress = { unlock() })
                    }
                    .pointerInput(controller, unlockDragPx) {
                        detectHorizontalDragGestures(
                            onDragStart = { dragDistancePx = 0f },
                            onDragEnd = { dragDistancePx = 0f },
                            onDragCancel = { dragDistancePx = 0f },
                            onHorizontalDrag = { _, dragAmount ->
                                dragDistancePx += dragAmount
                                if (abs(dragDistancePx) >= unlockDragPx) unlock()
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                val progress = (abs(dragDistancePx) / unlockDragPx).coerceIn(0f, 1f)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(32.dp),
                ) {
                    Text(
                        if (controller.running) s.ktorSportsOledActiveRunning else s.ktorSportsOledActive,
                        color = Color.White.copy(alpha = 0.24f + progress * 0.36f),
                        style = DzhzTheme.type.body,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        s.ktorSportsOledUnlockHint,
                        color = Color.White.copy(alpha = 0.18f + progress * 0.32f),
                        style = DzhzTheme.type.note,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }

    RoundDialog(
        show = controller.pendingLeave != null,
        title = s.ktorSportsRunLeaveTitle,
        summary = s.ktorSportsRunLeaveMsg,
        onDismissRequest = controller::dismissLeave,
    ) {
        DialogButtons(
            confirm = s.ktorSportsRunLeaveConfirm,
            onConfirm = controller::confirmLeave,
            cancel = commonStrings.cancel,
            onCancel = controller::dismissLeave,
            danger = true,
        )
    }
}

private class RunTime {
    private var startedAt: kotlin.time.TimeMark? = null
    private var elapsed = kotlin.time.Duration.ZERO
    var started = false
        private set

    fun transition(running: Boolean) {
        if (running && startedAt == null) {
            startedAt = TimeSource.Monotonic.markNow()
            started = true
        } else if (!running) {
            startedAt?.let { elapsed += it.elapsedNow() }
            startedAt = null
        }
    }

    fun seconds(): Long = (elapsed + (startedAt?.elapsedNow() ?: kotlin.time.Duration.ZERO)).inWholeSeconds
}
