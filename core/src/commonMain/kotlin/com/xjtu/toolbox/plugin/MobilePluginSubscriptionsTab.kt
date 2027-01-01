package com.xjtu.toolbox.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.formatByteSize
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.controls.Glyphs
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.surface.AppInsetColor
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.SemanticColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private fun forgeBadgeColor(forge: RepoForge): Color = when (forge) {
    RepoForge.GITHUB -> Color(0xFF4B5563)
    RepoForge.GITEE -> Color(0xFFC71D23)
    RepoForge.GITCODE -> Color(0xFF2563EB)
    RepoForge.GITLAB -> Color(0xFFE24329)
    RepoForge.CODEBERG -> Color(0xFF2185D0)
    RepoForge.FORGEJO_GITEA -> Color(0xFF609926)
    RepoForge.CUSTOM_FORGE -> Color(0xFF0F766E)
    RepoForge.DIRECT_MANIFEST -> Color(0xFF6D28D9)
}

/**
 * Shared "My Subscriptions" tab for direct GitHub / Gitee / GitCode / GitLab repository tracking.
 *
 * Uses [GlassTopBarScrollBehavior] from `io.github.dzhz.ui.glass`, matching [PageScaffold] and
 * [DropRefresh] (rather than the internal COUI wrapper class).
 */
@Composable
fun MobilePluginSubscriptionsTab(
    host: MobilePluginHost,
    installed: Map<String, Int>,
    onOpenDetail: (String) -> Unit,
    onInstallEntry: (MarketEntry, PluginUpdateSource) -> Unit,
    modifier: Modifier = Modifier,
    glassTop: Dp = 0.dp,
    scrollBehavior: GlassTopBarScrollBehavior? = null,
    installedRecords: List<PluginRecord> = host.records,
) {
    val strings = CoreStrings.current
    val scope = rememberCoroutineScope()
    val store = host.subscriptionStore
    val env = host.hostEnvironment

    val listState = rememberLazyListState()
    ReportScrollPosition(listState, scrollBehavior)

    if (store == null || env == null) {
        PageList(
            modifier = modifier,
            state = listState,
            contentPadding = PaddingValues(top = glassTop, bottom = 24.dp),
        ) {
            item(key = "unavailable") {
                EmptyState(
                    title = strings.pluginSubUnavailableTitle,
                    subtitle = strings.pluginSubUnavailableSub,
                )
            }
        }
        return
    }

    var subscriptions by remember(store) { mutableStateOf(store.subscriptions()) }
    var refreshingAll by remember(store) { mutableStateOf(false) }
    var refreshingId by remember(store) { mutableStateOf<String?>(null) }
    val refreshQueue = remember(store, scope) { SubscriptionRefreshQueue(scope) }
    val busy = refreshingAll || refreshingId != null
    var showAddDialog by remember { mutableStateOf(false) }
    var pendingUnsub by remember { mutableStateOf<PluginRepoSubscription?>(null) }
    var pendingUpdateNotes by remember { mutableStateOf<PluginRepoSubscription?>(null) }

    LaunchedEffect(store) {
        subscriptions = store.subscriptions()
    }

    fun refreshSingle(subscriptionId: String, afterBetaChange: Boolean = false) {
        refreshQueue.refreshSingleSubscription(
            store = store,
            env = env,
            subscriptionId = subscriptionId,
            afterBetaChange = afterBetaChange,
            onRefreshingIdChange = { refreshingId = it },
            fallbackError = strings.pluginSubPreviewFailed,
            onResult = { subscriptions = it },
        )
    }

    fun refreshAll() {
        refreshQueue.refreshAllSubscriptions(
            store = store,
            env = env,
            fallbackError = strings.pluginSubPreviewFailed,
            onBusyChange = { refreshingAll = it },
            onResult = { subscriptions = it },
        )
    }

    DropRefresh(
        refreshing = refreshingAll,
        onRefresh = { if (subscriptions.isNotEmpty()) refreshAll() },
        scrollBehavior = scrollBehavior,
        topPadding = glassTop,
        modifier = modifier,
    ) {
        PageList(
            state = listState,
            contentPadding = PaddingValues(top = glassTop, bottom = 24.dp),
        ) {
            item(key = "actions") {
                SubscriptionActionsRow(
                    refreshEnabled = subscriptions.isNotEmpty() && !busy,
                    refreshingAll = refreshingAll,
                    onAdd = { showAddDialog = true },
                    onRefreshAll = ::refreshAll,
                )
            }

            if (subscriptions.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        title = strings.pluginSubEmptyTitle,
                        subtitle = strings.pluginSubEmptySub,
                        action = {
                            PillButton(
                                text = strings.pluginSubAdd,
                                onClick = { showAddDialog = true },
                                small = true,
                                primary = true,
                                icon = Glyphs.Add,
                            )
                        },
                    )
                }
            } else {
                items(subscriptions, key = { it.id }) { sub ->
                    val cached = sub.cachedEntry
                    val match = resolveSubscriptionInstallMatch(
                        subscription = sub,
                        installed = installed,
                        bindings = store.sourceBindings(),
                        installedRecords = installedRecords,
                    )
                    val targetPluginId = match?.pluginId ?: cached?.id
                    val isPinnedHere = match?.isPinnedHere == true
                    val installedCode = match?.versionCode
                    val needsRebind = match != null && !isPinnedHere
                    SubscriptionCard(
                        subscription = sub,
                        installedVersionCode = installedCode,
                        isPinnedHere = isPinnedHere,
                        needsRebind = needsRebind,
                        isRefreshing = refreshingAll || refreshingId == sub.id,
                        formatDate = host::formatDate,
                        onOpenDetail = { targetPluginId?.let(onOpenDetail) },
                        onRefresh = if (busy) null else ({ refreshSingle(sub.id) }),
                        onToggleBeta = { enabled ->
                            try {
                                store.setBetaChannel(sub.id, enabled)
                                subscriptions = store.subscriptions()
                                refreshSingle(sub.id, afterBetaChange = true)
                            } catch (e: Exception) {
                                showFailure(e.message ?: strings.pluginToggleSaveFailed)
                            }
                        },
                        onInstall = {
                            if (cached != null) {
                                val source = PluginUpdateSource.RepoSubscription(sub.id, sub.target.canonicalUrl)
                                onInstallEntry(cached, source)
                            }
                        },
                        onRebind = {
                            if (targetPluginId != null) {
                                try {
                                    store.bindPluginSource(
                                        targetPluginId,
                                        PluginUpdateSource.RepoSubscription(sub.id, sub.target.canonicalUrl),
                                    )
                                    PluginPendingRebinds.clear(sub.id)
                                    subscriptions = store.subscriptions()
                                    showBriefMessage(strings.pluginSubReboundToast)
                                } catch (e: Exception) {
                                    showFailure(e.message ?: strings.pluginSourceBindFailed)
                                }
                            }
                        },
                        onRequestUpdate = { pendingUpdateNotes = sub },
                        onRequestUnsubscribe = { pendingUnsub = sub },
                        modifier = Modifier
                            .animateItem()
                            .padding(horizontal = 16.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }

    if (showAddDialog) {
        AddSubscriptionDialog(
            store = store,
            env = env,
            onSubscribed = { sub ->
                subscriptions = store.subscriptions()
                showAddDialog = false
                val label = sub.cachedEntry?.name ?: sub.target.projectPath
                showBriefMessage(strings.pluginSubSubscribedToast(label))
            },
            onDismiss = { showAddDialog = false },
        )
    }

    SubscriptionUpdateNotesDialog(
        subscription = pendingUpdateNotes,
        installed = installed,
        onConfirmInstall = { entry, source ->
            pendingUpdateNotes = null
            onInstallEntry(entry, source)
        },
        onDismiss = { pendingUpdateNotes = null },
    )

    UnsubscribeConfirmDialog(
        subscription = pendingUnsub,
        onConfirm = { sub ->
            val label = sub.cachedEntry?.name ?: sub.target.projectPath
            store.unsubscribe(sub.id)
            PluginPendingRebinds.clear(sub.id)
            subscriptions = store.subscriptions()
            pendingUnsub = null
            showBriefMessage(strings.pluginSubUnsubToast(label))
        },
        onDismiss = { pendingUnsub = null },
    )
}

private fun SubscriptionRefreshQueue.refreshSingleSubscription(
    store: PluginSubscriptionStore,
    env: PluginHostEnvironment,
    subscriptionId: String,
    afterBetaChange: Boolean,
    onRefreshingIdChange: (String?) -> Unit,
    fallbackError: String,
    onResult: (List<PluginRepoSubscription>) -> Unit,
) {
    submit(afterBetaChange = afterBetaChange) {
        onRefreshingIdChange(subscriptionId)
        try {
            store.refreshOne(subscriptionId, env)
            onResult(store.subscriptions())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onResult(store.subscriptions())
            showFailure(e.message ?: fallbackError)
        } finally {
            onRefreshingIdChange(null)
        }
    }
}

private fun SubscriptionRefreshQueue.refreshAllSubscriptions(
    store: PluginSubscriptionStore,
    env: PluginHostEnvironment,
    fallbackError: String,
    onBusyChange: (Boolean) -> Unit,
    onResult: (List<PluginRepoSubscription>) -> Unit,
) {
    submit {
        onBusyChange(true)
        try {
            onResult(store.refreshAll(env))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onResult(store.subscriptions())
            showFailure(e.message ?: fallbackError)
        } finally {
            onBusyChange(false)
        }
    }
}

@Composable
private fun SubscriptionActionsRow(
    refreshEnabled: Boolean,
    refreshingAll: Boolean,
    onAdd: () -> Unit,
    onRefreshAll: () -> Unit,
) {
    val strings = CoreStrings.current
    val common = CommonStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PillButton(
            text = strings.pluginSubAdd,
            onClick = onAdd,
            modifier = Modifier.weight(1f),
            primary = true,
            small = true,
            icon = Glyphs.Add,
        )
        PillButton(
            text = strings.pluginSubRefreshAll,
            onClick = onRefreshAll,
            enabled = refreshEnabled,
            small = true,
            phase = if (refreshingAll) ButtonPhase.Busy else ButtonPhase.Idle,
            busyText = common.refresh,
            icon = Glyphs.Refresh,
        )
    }
}

@Composable
private fun SubscriptionUpdateNotesDialog(
    subscription: PluginRepoSubscription?,
    installed: Map<String, Int>,
    onConfirmInstall: (MarketEntry, PluginUpdateSource) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = CoreStrings.current
    val common = CommonStrings.current
    val uriHandler = LocalUriHandler.current
    RoundDialog(
        item = subscription,
        onDismissRequest = onDismiss,
        title = { sub ->
            val entry = sub.cachedEntry
            if (entry != null) {
                strings.pluginSubUpdateDialogTitle(entry.name, entry.version.ifBlank { entry.versionCode.toString() })
            } else {
                strings.pluginActionUpdate
            }
        },
        summary = { sub ->
            val entry = sub.cachedEntry
            val installedCode = entry?.let { installed[it.id] }
            val parts = buildList {
                if (entry != null && installedCode != null) add("$installedCode → ${entry.versionCode}")
                if (sub.releaseTag.isNotBlank()) add(sub.releaseTag)
                if (sub.trackBeta) add(strings.pluginSubChannelBeta)
            }
            parts.joinToString(" · ").takeIf { it.isNotBlank() }
        },
    ) { sub ->
        val entry = sub.cachedEntry
        val notes = sub.availableReleaseNotes.ifBlank { entry?.notes.orEmpty() }.trim()
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = notes.ifBlank { strings.pluginSubUpdateNotesEmpty },
                    style = DzhzTheme.type.small,
                    color = if (notes.isNotBlank()) DzhzTheme.colors.ink else DzhzTheme.colors.muted,
                )
                val releaseUrl = checkedPluginLink(sub.releaseUrl.ifBlank { entry?.notesUrl.orEmpty() })
                if (releaseUrl != null) {
                    TextLink(
                        text = strings.pluginSubViewRelease,
                        onClick = { runCatching { uriHandler.openUri(releaseUrl) } },
                        chevron = true,
                    )
                }
            }
            DialogButtons(
                confirm = strings.pluginActionUpdate,
                onConfirm = {
                    if (entry != null) {
                        onConfirmInstall(entry, PluginUpdateSource.RepoSubscription(sub.id, sub.target.canonicalUrl))
                    } else {
                        onDismiss()
                    }
                },
                cancel = common.cancel,
                onCancel = onDismiss,
            )
        }
    }
}

@Composable
private fun UnsubscribeConfirmDialog(
    subscription: PluginRepoSubscription?,
    onConfirm: (PluginRepoSubscription) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = CoreStrings.current
    val common = CommonStrings.current
    RoundDialog(
        item = subscription,
        onDismissRequest = onDismiss,
        title = { sub -> strings.pluginSubUnsubTitle(sub.cachedEntry?.name ?: sub.target.projectPath) },
        summary = { strings.pluginSubUnsubBody },
    ) { sub ->
        DialogButtons(
            confirm = strings.pluginSubUnsubConfirm,
            onConfirm = { onConfirm(sub) },
            cancel = common.cancel,
            onCancel = onDismiss,
            danger = true,
        )
    }
}

@Composable
private fun SubscriptionCard(
    subscription: PluginRepoSubscription,
    installedVersionCode: Int?,
    isPinnedHere: Boolean,
    needsRebind: Boolean,
    isRefreshing: Boolean,
    formatDate: (Long) -> String,
    onOpenDetail: () -> Unit,
    onRefresh: (() -> Unit)?,
    onToggleBeta: (Boolean) -> Unit,
    onInstall: () -> Unit,
    onRebind: () -> Unit,
    onRequestUpdate: () -> Unit,
    onRequestUnsubscribe: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = CoreStrings.current
    val cs = DzhzTheme.colors
    val cached = subscription.cachedEntry
    val hasUpdate = cached != null && installedVersionCode != null && cached.versionCode > installedVersionCode
    val title = cached?.name ?: subscription.target.projectPath.substringAfterLast('/')

    SolidCard(
        modifier = modifier.fillMaxWidth(),
        color = AppCardColor,
        padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        SubscriptionCardHeader(
            subscription = subscription,
            cached = cached,
            title = title,
            isPinnedHere = isPinnedHere,
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            onRequestUnsubscribe = onRequestUnsubscribe,
        )

        if (cached != null) {
            SubscriptionCardEntryDetails(
                subscription = subscription,
                cached = cached,
                installedVersionCode = installedVersionCode,
                hasUpdate = hasUpdate,
            )
        }

        if (subscription.lastCheckedAtMs > 0L) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = strings.pluginSubLastChecked(formatDate(subscription.lastCheckedAtMs)),
                style = DzhzTheme.type.note,
                color = cs.muted,
            )
        }

        val lastError = subscription.lastError
        if (lastError != null) {
            Spacer(Modifier.height(8.dp))
            NoticeBar(
                text = strings.pluginSubRefreshError(lastError),
                tone = NoticeTone.Danger,
            )
        }

        Spacer(Modifier.height(4.dp))
        SwitchPreference(
            title = strings.pluginSubTrackBeta,
            summary = strings.pluginSubTrackBetaSub,
            checked = subscription.trackBeta,
            onCheckedChange = onToggleBeta,
        )

        if (cached != null) {
            SubscriptionCardFooter(
                cached = cached,
                installedVersionCode = installedVersionCode,
                hasUpdate = hasUpdate,
                isPinnedHere = isPinnedHere,
                needsRebind = needsRebind,
                onInstall = onInstall,
                onRebind = onRebind,
                onRequestUpdate = onRequestUpdate,
                onOpenDetail = onOpenDetail,
            )
        }
    }
}

@Composable
private fun SubscriptionCardHeader(
    subscription: PluginRepoSubscription,
    cached: MarketEntry?,
    title: String,
    isPinnedHere: Boolean,
    isRefreshing: Boolean,
    onRefresh: (() -> Unit)?,
    onRequestUnsubscribe: () -> Unit,
) {
    val strings = CoreStrings.current
    val cs = DzhzTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Tag(
                    text = subscription.target.displayBadge,
                    color = forgeBadgeColor(subscription.target.forge),
                )
                if (subscription.trackBeta || cached?.channel == "beta") {
                    Tag(
                        text = strings.pluginSubChannelBeta,
                        color = SemanticColors.current.warning.foreground,
                    )
                }
                if (isPinnedHere) {
                    Tag(
                        text = strings.pluginSourcePinned,
                        color = cs.accent,
                    )
                }
            }
            Text(
                text = title,
                style = DzhzTheme.type.body,
                fontWeight = FontWeight.SemiBold,
                color = cs.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subscription.target.projectPath,
                style = DzhzTheme.type.note,
                color = cs.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        AppIconButton(onClick = { onRefresh?.invoke() }, enabled = onRefresh != null) {
            if (isRefreshing) {
                LoadingArc(size = 18.dp, color = cs.accent)
            } else {
                Icon(
                    imageVector = Glyphs.Refresh,
                    contentDescription = strings.pluginSubRefreshDesc,
                    modifier = Modifier.size(20.dp),
                    tint = cs.ink,
                )
            }
        }
        AppIconButton(onClick = onRequestUnsubscribe, danger = true) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = strings.pluginSubUnsubDesc,
                modifier = Modifier.size(20.dp),
                tint = cs.danger,
            )
        }
    }
}

@Composable
private fun SubscriptionCardEntryDetails(
    subscription: PluginRepoSubscription,
    cached: MarketEntry,
    installedVersionCode: Int?,
    hasUpdate: Boolean,
) {
    val strings = CoreStrings.current
    val cs = DzhzTheme.colors
    Spacer(Modifier.height(6.dp))
    val meta = buildList {
        if (cached.author.isNotBlank()) add(cached.author)
        val ver = cached.version.ifBlank { cached.versionCode.toString() }
        add("v$ver")
        if (subscription.releaseTag.isNotBlank() && subscription.releaseTag != "v$ver") {
            add(subscription.releaseTag)
        }
        if (installedVersionCode != null) {
            add(if (hasUpdate) strings.pluginStatusUpdatable else strings.pluginStatusInstalled)
        }
    }.joinToString(" · ")
    Text(
        text = meta,
        style = DzhzTheme.type.note,
        color = if (hasUpdate) cs.accent else cs.muted,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    if (cached.summary.isNotBlank()) {
        Spacer(Modifier.height(4.dp))
        Text(
            text = cached.summary,
            style = DzhzTheme.type.note,
            color = cs.muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SubscriptionCardFooter(
    cached: MarketEntry,
    installedVersionCode: Int?,
    hasUpdate: Boolean,
    isPinnedHere: Boolean,
    needsRebind: Boolean,
    onInstall: () -> Unit,
    onRebind: () -> Unit,
    onRequestUpdate: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    val strings = CoreStrings.current
    Spacer(Modifier.height(6.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            installedVersionCode == null -> PillButton(
                text = strings.pluginActionInstall,
                onClick = onInstall,
                small = true,
                primary = true,
            )

            hasUpdate && !needsRebind -> PillButton(
                text = strings.pluginUpdateTo(cached.version.ifBlank { cached.versionCode.toString() }),
                onClick = onRequestUpdate,
                small = true,
                primary = true,
            )

            !isPinnedHere || needsRebind -> {
                Tag(
                    text = strings.pluginSubUpToDate,
                    color = SemanticColors.current.success.foreground,
                )
                PillButton(
                    text = strings.pluginSubRetryBinding,
                    onClick = onRebind,
                    small = true,
                )
            }

            else -> Tag(
                text = strings.pluginSubUpToDate,
                color = SemanticColors.current.success.foreground,
            )
        }
        Spacer(Modifier.weight(1f))
        TextLink(
            text = strings.routeTitlePluginDetail,
            onClick = onOpenDetail,
            chevron = true,
        )
    }
}

private suspend fun fetchSubscriptionPreviewOutcome(
    store: PluginSubscriptionStore,
    targetUrl: String,
    trackBeta: Boolean,
    env: PluginHostEnvironment,
    fallbackError: String,
): Pair<SubscriptionPreview?, String?> = try {
    store.previewRepository(targetUrl, trackBeta, env) to null
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null to (e.message?.takeIf { it.isNotBlank() } ?: fallbackError)
}

@Composable
private fun AddSubscriptionDialog(
    store: PluginSubscriptionStore,
    env: PluginHostEnvironment,
    onSubscribed: (PluginRepoSubscription) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = CoreStrings.current
    val common = CommonStrings.current
    val scope = rememberCoroutineScope()

    var url by remember { mutableStateOf("") }
    var trackBeta by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<SubscriptionPreview?>(null) }
    var previewRequestSeq by remember { mutableStateOf(0) }

    fun invalidatePreview() {
        previewRequestSeq++
        preview = null
        previewError = null
        previewing = false
    }

    fun applyPreviewResult(reqId: Int, targetUrl: String, beta: Boolean, result: Pair<SubscriptionPreview?, String?>) {
        val isCurrent = reqId == previewRequestSeq && url == targetUrl && trackBeta == beta
        if (isCurrent) {
            preview = result.first
            previewError = result.second
        }
    }

    fun runPreview() {
        if (previewing) return
        val reqId = ++previewRequestSeq
        previewing = true
        previewError = null
        preview = null
        val targetUrl = url
        val beta = trackBeta
        scope.launch {
            try {
                val result = fetchSubscriptionPreviewOutcome(
                    store = store,
                    targetUrl = targetUrl,
                    trackBeta = beta,
                    env = env,
                    fallbackError = strings.pluginSubPreviewFailed,
                )
                applyPreviewResult(reqId, targetUrl, beta, result)
            } finally {
                if (reqId == previewRequestSeq) previewing = false
            }
        }
    }

    RoundDialog(
        show = true,
        onDismissRequest = { if (!previewing) onDismiss() },
        title = strings.pluginSubDialogTitle,
        allowDismiss = !previewing,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AddSubscriptionDialogBody(
                url = url,
                onUrlChange = {
                    url = it
                    invalidatePreview()
                },
                trackBeta = trackBeta,
                onTrackBetaChange = {
                    trackBeta = it
                    invalidatePreview()
                },
                previewing = previewing,
                previewError = previewError,
                preview = preview,
                onPreviewClick = { runPreview() },
            )
            DialogButtons(
                confirm = strings.pluginSubSubscribeBtn,
                onConfirm = {
                    val ready = preview ?: return@DialogButtons
                    onSubscribed(store.subscribe(ready))
                },
                cancel = common.cancel,
                onCancel = { if (!previewing) onDismiss() },
                enabled = preview != null && !previewing,
            )
        }
    }
}

@Composable
private fun AddSubscriptionDialogBody(
    url: String,
    onUrlChange: (String) -> Unit,
    trackBeta: Boolean,
    onTrackBetaChange: (Boolean) -> Unit,
    previewing: Boolean,
    previewError: String?,
    preview: SubscriptionPreview?,
    onPreviewClick: () -> Unit,
) {
    val strings = CoreStrings.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 360.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TextField(
            value = url,
            onValueChange = onUrlChange,
            label = strings.pluginSubUrlLabel,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = strings.pluginSubUrlHint,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
        SwitchPreference(
            title = strings.pluginSubTrackBeta,
            summary = strings.pluginSubTrackBetaSub,
            checked = trackBeta,
            onCheckedChange = onTrackBetaChange,
        )
        PillButton(
            text = strings.pluginSubPreviewBtn,
            onClick = onPreviewClick,
            enabled = url.isNotBlank() && !previewing,
            modifier = Modifier.fillMaxWidth(),
            tonal = true,
            primary = true,
            small = true,
            phase = if (previewing) ButtonPhase.Busy else ButtonPhase.Idle,
            busyText = strings.pluginSubPreviewing,
        )
        AddSubscriptionPreviewStatus(previewError = previewError, preview = preview)
    }
}

@Composable
private fun AddSubscriptionPreviewStatus(
    previewError: String?,
    preview: SubscriptionPreview?,
) {
    if (previewError != null) {
        NoticeBar(text = previewError, tone = NoticeTone.Danger)
    }
    if (preview != null) {
        SubscriptionPreviewCard(preview)
    }
}

@Composable
private fun SubscriptionPreviewCard(preview: SubscriptionPreview) {
    val strings = CoreStrings.current
    val cs = DzhzTheme.colors
    val entry = preview.entry
    SolidCard(
        modifier = Modifier.fillMaxWidth(),
        color = AppInsetColor,
        padding = PaddingValues(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Tag(
                    text = preview.target.displayBadge,
                    color = forgeBadgeColor(preview.target.forge),
                )
                Tag(
                    text = if (entry.channel == "beta") strings.pluginSubChannelBeta else strings.pluginSubChannelStable,
                    color = if (entry.channel == "beta") SemanticColors.current.warning.foreground else cs.accent,
                )
            }
            Text(
                text = entry.name,
                style = DzhzTheme.type.body,
                fontWeight = FontWeight.SemiBold,
                color = cs.ink,
            )
            val meta = buildList {
                if (entry.author.isNotBlank()) add(entry.author)
                add("v${entry.version.ifBlank { entry.versionCode.toString() }}")
                if (preview.releaseTag.isNotBlank()) add(preview.releaseTag)
            }.joinToString(" · ")
            Text(
                text = meta,
                style = DzhzTheme.type.note,
                color = cs.muted,
            )
            when (val selection = preview.selection) {
                is ArtifactSelectionResult.Selected -> {
                    val sizeText = selection.artifact.size.takeIf { it > 0L }?.let { " · ${formatByteSize(it)}" }.orEmpty()
                    Text(
                        text = strings.pluginSubArtifactRuntime(selection.artifact.runtime) + sizeText,
                        style = DzhzTheme.type.note,
                        color = cs.ink,
                    )
                    if (selection.degradedOptionalCapabilities.isNotEmpty()) {
                        NoticeBar(
                            text = strings.pluginSubDegradedCaps(
                                selection.degradedOptionalCapabilities.joinToString(CommonStrings.current.listSeparator),
                            ),
                            tone = NoticeTone.Warning,
                        )
                    }
                }

                is ArtifactSelectionResult.Incompatible -> {
                    NoticeBar(
                        text = selection.message,
                        tone = NoticeTone.Warning,
                    )
                }
            }
        }
    }
}
