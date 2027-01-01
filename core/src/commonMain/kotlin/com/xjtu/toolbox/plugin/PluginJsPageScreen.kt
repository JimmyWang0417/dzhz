package com.xjtu.toolbox.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.plugin.api.UiNode
import io.github.dzhz.ui.controls.Glyphs
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.rememberReportedScrollState
import io.github.dzhz.ui.glass.reportScrollToTopBar
import io.github.dzhz.ui.glass.toPaddingValues
import io.github.dzhz.ui.platform.BackHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Shared screen hosting a live [PluginJsPageSession] rendered through [PluginUiTree].
 *
 * Note: [PluginJsPageSession] currently invokes its `onTreeJson` and `onFault` callbacks provided
 * at `runtime.openPageSession(...)` time without exposing a public listener API. Callers should
 * pass those updates via [treeJson] and [faultReason], or use the [PluginJsRuntime] overload below.
 */
@Composable
fun PluginJsPageScreen(
    title: String,
    session: PluginJsPageSession,
    screenUxLeases: PluginScreenUxLeases? = null,
    onBack: () -> Unit,
    onReload: (() -> Unit)? = null,
    treeJson: String? = null,
    faultReason: String? = null,
) {
    val strings = CoreStrings.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val scrollState = rememberReportedScrollState(scrollBehavior)
    val currentOnBack by rememberUpdatedState(onBack)

    var localFault by remember(session) { mutableStateOf<String?>(null) }
    var backInFlight by remember(session) { mutableStateOf(false) }
    var backPopped by remember(session) { mutableStateOf(false) }

    val decodedResult = remember(treeJson) {
        if (treeJson == null) {
            null
        } else {
            runCatching { UiNodeWireCodec.decodeFromString(treeJson, strict = false) }
        }
    }
    val decodedNode: UiNode? = decodedResult?.getOrNull()
    val decodeError: String? = decodedResult?.exceptionOrNull()?.let { err ->
        err.message?.takeIf { it.isNotBlank() } ?: strings.pluginJsErrorGeneric
    }
    val effectiveFault: String? = faultReason ?: localFault ?: decodeError

    LaunchedEffect(session) {
        localFault = null
        localFault = startJsSession(session, strings.pluginJsErrorGeneric)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(session, screenUxLeases, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            val name = when (event) {
                Lifecycle.Event.ON_START -> "start"
                Lifecycle.Event.ON_RESUME -> "resume"
                Lifecycle.Event.ON_PAUSE -> "pause"
                Lifecycle.Event.ON_STOP -> "stop"
                else -> null
            } ?: return@LifecycleEventObserver
            scope.launch {
                try {
                    session.onLifecycle(name)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Faults and timeouts are surfaced through session callbacks / circuit breaker.
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            screenUxLeases?.releaseSession(session.pluginId, session.sessionId)
            session.destroyAsync()
        }
    }

    val handleBack = {
        if (!backPopped && !backInFlight) {
            if (effectiveFault != null) {
                backPopped = true
                currentOnBack()
            } else {
                backInFlight = true
                scope.launch {
                    val consumed = try {
                        dispatchJsBack(session, strings.pluginJsErrorGeneric) { localFault = it }
                    } finally {
                        backInFlight = false
                    }
                    if (!consumed && !backPopped) {
                        backPopped = true
                        currentOnBack()
                    }
                }
            }
        }
    }

    BackHandler(enabled = true) { handleBack() }

    PageScaffold(
        title = title,
        onBack = handleBack,
        actions = onReload?.let { reload ->
            {
                GlassToolbarActionButton(onClick = reload) {
                    Icon(Glyphs.Refresh, contentDescription = strings.pluginJsReloadDesc)
                }
            }
        },
        scrollBehavior = scrollBehavior,
    ) { page ->
        when {
            effectiveFault != null -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(page.toPaddingValues()),
                    contentAlignment = Alignment.Center,
                ) {
                    ErrorState(
                        title = strings.pluginJsErrorTitle,
                        message = effectiveFault,
                        onRetry = onReload,
                    )
                }
            }

            decodedNode == null -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(page.toPaddingValues()),
                    contentAlignment = Alignment.Center,
                ) {
                    LoadingState(message = strings.pluginJsLoading)
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .reportScrollToTopBar(scrollState, scrollBehavior)
                        .verticalScroll(scrollState)
                        .padding(page.toPaddingValues())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    PluginUiTree(
                        node = decodedNode,
                        onAction = { actionId, value ->
                            scope.launch {
                                dispatchJsAction(
                                    session = session,
                                    actionId = actionId,
                                    value = value,
                                    userGesture = true,
                                    genericError = strings.pluginJsErrorGeneric,
                                    timeoutMessage = strings.pluginJsActionTimeout,
                                    onFault = { localFault = it },
                                )
                            }
                        },
                        onAutoAction = { actionId, value ->
                            scope.launch {
                                dispatchJsAction(
                                    session = session,
                                    actionId = actionId,
                                    value = value,
                                    userGesture = false,
                                    genericError = strings.pluginJsErrorGeneric,
                                    timeoutMessage = strings.pluginJsActionTimeout,
                                    onFault = { localFault = it },
                                )
                            }
                        },
                    )
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

private suspend fun startJsSession(
    session: PluginJsPageSession,
    genericError: String,
): String? = try {
    session.start()
    null
} catch (e: CancellationException) {
    throw e
} catch (e: PluginJsFaultException) {
    e.reason.ifBlank { genericError }
} catch (e: PluginJsTimeoutException) {
    e.message?.takeIf { it.isNotBlank() } ?: genericError
} catch (e: Exception) {
    e.message?.takeIf { it.isNotBlank() } ?: genericError
}

private suspend fun dispatchJsBack(
    session: PluginJsPageSession,
    genericError: String,
    onFault: (String) -> Unit,
): Boolean = try {
    session.dispatchBack()
} catch (e: CancellationException) {
    throw e
} catch (e: PluginJsFaultException) {
    onFault(e.reason.ifBlank { genericError })
    false
} catch (_: PluginJsTimeoutException) {
    false
} catch (_: Exception) {
    false
}

private suspend fun dispatchJsAction(
    session: PluginJsPageSession,
    actionId: String,
    value: String?,
    userGesture: Boolean,
    genericError: String,
    timeoutMessage: String,
    onFault: (String) -> Unit,
) {
    try {
        session.dispatchAction(actionId, value, userGesture = userGesture)
    } catch (e: CancellationException) {
        throw e
    } catch (e: PluginJsFaultException) {
        onFault(e.reason.ifBlank { genericError })
    } catch (_: PluginJsTimeoutException) {
        showFailure(timeoutMessage)
    } catch (e: Exception) {
        onFault(e.message?.takeIf { it.isNotBlank() } ?: genericError)
    }
}

/**
 * Convenience overload that opens and manages a [PluginJsPageSession] directly from [runtime],
 * wiring `onTreeJson` and `onFault` callbacks into Compose state with built-in reload support.
 */
@Composable
fun PluginJsPageScreen(
    title: String,
    runtime: PluginJsRuntime,
    pluginId: String,
    pageId: String,
    screenUxLeases: PluginScreenUxLeases? = null,
    onBack: () -> Unit,
    onReload: (() -> Unit)? = null,
) {
    val strings = CoreStrings.current
    val scope = rememberCoroutineScope()
    var reloadTick by remember(runtime, pluginId, pageId) { mutableIntStateOf(0) }
    var activeSession by remember(runtime, pluginId, pageId, reloadTick) { mutableStateOf<PluginJsPageSession?>(null) }
    var treeJson by remember(runtime, pluginId, pageId, reloadTick) { mutableStateOf<String?>(null) }
    var faultReason by remember(runtime, pluginId, pageId, reloadTick) { mutableStateOf<String?>(null) }

    val triggerReload: () -> Unit = {
        if (onReload != null) onReload()
        reloadTick++
    }

    LaunchedEffect(runtime, pluginId, pageId, reloadTick) {
        treeJson = null
        faultReason = null
        try {
            val opened = runtime.openPageSession(
                pluginId = pluginId,
                pageId = pageId,
                onTreeJson = { json -> scope.launch { treeJson = json } },
                onFault = { reason -> scope.launch { faultReason = reason } },
            )
            activeSession = opened
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            activeSession = null
            faultReason = e.message?.takeIf { it.isNotBlank() } ?: strings.pluginJsErrorGeneric
        }
    }

    val session = activeSession
    if (session != null) {
        PluginJsPageScreen(
            title = title,
            session = session,
            screenUxLeases = screenUxLeases,
            onBack = onBack,
            onReload = triggerReload,
            treeJson = treeJson,
            faultReason = faultReason,
        )
    } else {
        val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
        PageScaffold(
            title = title,
            onBack = onBack,
            actions = {
                GlassToolbarActionButton(onClick = triggerReload) {
                    Icon(Glyphs.Refresh, contentDescription = strings.pluginJsReloadDesc)
                }
            },
            scrollBehavior = scrollBehavior,
        ) { page ->
            Box(
                modifier = Modifier.fillMaxSize().padding(page.toPaddingValues()),
                contentAlignment = Alignment.Center,
            ) {
                val error = faultReason
                if (error != null) {
                    ErrorState(
                        title = strings.pluginJsErrorTitle,
                        message = error,
                        onRetry = triggerReload,
                    )
                } else {
                    LoadingState(message = strings.pluginJsLoading)
                }
            }
        }
    }
}
