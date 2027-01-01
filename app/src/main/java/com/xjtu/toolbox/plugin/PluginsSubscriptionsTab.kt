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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.l10n.CommonStrings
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
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.theme.DzhzTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「我的订阅」tab inside [PluginsPage].
 *
 * Allows users to paste HTTPS repository URLs from GitHub, Gitee, GitCode, or GitLab (including
 * nested subgroups), preview compatibility and artifact selection, manage beta channel toggles,
 * refresh single or all subscriptions, review release notes before installing updates, and
 * unsubscribe without removing installed plugins or local data.
 */
@Composable
internal fun PluginsSubscriptionsTab(
    demo: Boolean,
    installedVersionCodes: Map<String, Int>,
    installedVersionNames: Map<String, String>,
    onInstallEntry: (entry: MarketEntry, installedVersion: String?, source: PluginUpdateSource?) -> Unit,
    modifier: Modifier = Modifier,
    glassTop: Dp,
    scrollBehavior: GlassTopBarScrollBehavior?,
    installedRecords: List<PluginRecord> = emptyList(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hostEnv = remember { PluginMarket.androidHostEnvironment() }
    val store = remember(demo, context) {
        if (demo) null else PluginV3AndroidBridge.subscriptionStore(context)
    }
    val refreshQueue = remember(store, scope) { SubscriptionRefreshQueue(scope) }

    var subscriptions by remember(demo) { mutableStateOf<List<PluginRepoSubscription>>(emptyList()) }
    var bindings by remember(demo) { mutableStateOf<Map<String, PluginUpdateSource>>(emptyMap()) }
    var refreshingAll by remember { mutableStateOf(false) }
    var refreshingId by remember { mutableStateOf<String?>(null) }

    var showAddDialog by remember { mutableStateOf(false) }
    var notesTarget by remember { mutableStateOf<PluginRepoSubscription?>(null) }
    var unsubscribeTarget by remember { mutableStateOf<PluginRepoSubscription?>(null) }

    fun reloadLocal() {
        val activeStore = store ?: return
        subscriptions = activeStore.subscriptions()
        bindings = activeStore.sourceBindings()
    }

    LaunchedEffect(store) {
        if (store != null) {
            withContext(Dispatchers.IO) {
                val subs = store.subscriptions()
                val binds = store.sourceBindings()
                withContext(Dispatchers.Main) {
                    subscriptions = subs
                    bindings = binds
                }
            }
        }
    }

    fun refreshAll() {
        refreshQueue.launchRefreshSubscriptions(
            demo = demo,
            store = store,
            hostEnv = hostEnv,
            onRefreshingChange = { refreshingAll = it },
            onUpdated = { updated, updatedBindings ->
                subscriptions = updated
                bindings = updatedBindings
            },
        )
    }

    fun refreshOne(subId: String, afterBetaChange: Boolean = false) {
        refreshQueue.launchRefreshOneSubscription(
            demo = demo,
            store = store,
            hostEnv = hostEnv,
            subId = subId,
            afterBetaChange = afterBetaChange,
            onRefreshingIdChange = { refreshingId = it },
            onReload = { reloadLocal() },
        )
    }

    val busy = refreshingAll || refreshingId != null
    val listState = rememberLazyListState()
    ReportScrollPosition(listState, scrollBehavior)

    DropRefresh(
        refreshing = refreshingAll,
        onRefresh = { refreshAll() },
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
                    hasSubscriptions = subscriptions.isNotEmpty(),
                    refreshEnabled = !busy,
                    onAddClick = { showAddDialog = true },
                    onRefreshAllClick = { refreshAll() },
                )
            }

            if (subscriptions.isEmpty()) {
                item(key = "empty") {
                    SubscriptionEmptyState(
                        modifier = Modifier.animateItem(),
                        onAddClick = { showAddDialog = true },
                    )
                }
            } else {
                items(subscriptions, key = { it.id }) { sub ->
                    val cachedEntry = sub.cachedEntry
                    val match = resolveSubscriptionInstallMatch(
                        subscription = sub,
                        installed = installedVersionCodes,
                        bindings = bindings,
                        installedRecords = installedRecords,
                    )
                    val targetPluginId = match?.pluginId ?: cachedEntry?.id
                    val pinned = match?.isPinnedHere == true
                    SubscriptionCard(
                        subscription = sub,
                        pinned = pinned,
                        installedVersionCode = match?.versionCode,
                        refreshing = busy,
                        onToggleBeta = { enabled ->
                            scope.launchSubscriptionMutation(
                                store = store,
                                action = { it.setBetaChannel(sub.id, enabled) },
                                onReload = { reloadLocal() },
                                onComplete = { refreshOne(sub.id, afterBetaChange = true) },
                            )
                        },
                        onRefresh = { refreshOne(sub.id) },
                        onRebind = {
                            if (targetPluginId != null) {
                                scope.launchSubscriptionMutation(
                                    store = store,
                                    action = {
                                        it.bindPluginSource(
                                            targetPluginId,
                                            PluginUpdateSource.RepoSubscription(sub.id, sub.target.canonicalUrl),
                                        )
                                        PluginPendingRebinds.clear(sub.id)
                                    },
                                    onReload = { reloadLocal() },
                                    onComplete = {
                                        showBriefMessage(AppStrings.current.pluginsSubReboundToast)
                                    },
                                )
                            }
                        },
                        onOpenReleaseNotes = { notesTarget = sub },
                        onUnsubscribe = { unsubscribeTarget = sub },
                    )
                }
            }
        }
    }

    if (showAddDialog) {
        AddSubscriptionDialog(
            demo = demo,
            hostEnv = hostEnv,
            store = store,
            onSubscribed = { preview ->
                showAddDialog = false
                scope.launchSubscriptionMutation(
                    store = store,
                    action = { it.subscribe(preview) },
                    onReload = { reloadLocal() },
                    onComplete = {
                        showBriefMessage(AppStrings.current.pluginsSubSubscribedToast(name = preview.entry.name))
                    },
                )
            },
            onDismiss = { showAddDialog = false },
        )
    }

    notesTarget?.let { target ->
        SubscriptionReleaseNotesDialog(
            target = target,
            onInstall = { entry ->
                notesTarget = null
                val installEntry = materializeSelectedArtifact(entry, hostEnv)
                if (installEntry == null) {
                    showBriefMessage(AppStrings.current.pluginsSubIncompatibleLabel(reason = "unsupported_artifact"))
                } else {
                    val source = PluginUpdateSource.RepoSubscription(target.id, target.target.canonicalUrl)
                    onInstallEntry(installEntry, installedVersionNames[installEntry.id], source)
                }
            },
            onDismiss = { notesTarget = null },
        )
    }

    unsubscribeTarget?.let { target ->
        UnsubscribeConfirmDialog(
            target = target,
            onConfirm = {
                unsubscribeTarget = null
                scope.launchSubscriptionMutation(
                    store = store,
                    action = {
                        it.unsubscribe(target.id)
                        PluginPendingRebinds.clear(target.id)
                    },
                    onReload = { reloadLocal() },
                    onComplete = {
                        showBriefMessage(AppStrings.current.pluginsSubUnsubscribedToast)
                    },
                )
            },
            onDismiss = { unsubscribeTarget = null },
        )
    }
}

private fun materializeSelectedArtifact(entry: MarketEntry, hostEnv: PluginHostEnvironment): MarketEntry? {
    val selected = MarketArtifactSelector.select(entry, hostEnv) as? ArtifactSelectionResult.Selected ?: return null
    val artifact = selected.artifact
    val normalizedType = if (artifact.runtime == SUPPORTED_JS_RUNTIME) "js" else artifact.runtime
    return entry.copy(
        download = artifact.download,
        mirrors = artifact.mirrors,
        sha256 = artifact.sha256,
        size = artifact.size,
        isWeb = artifact.runtime == "web",
        isWebUi = artifact.runtime == "web-ui",
        minAppVersionCode = artifact.minHostVersionCode,
        requiredCapabilities = artifact.requiredCapabilities,
        optionalCapabilities = artifact.optionalCapabilities,
        rawType = normalizedType,
    )
}

private fun SubscriptionRefreshQueue.launchRefreshSubscriptions(
    demo: Boolean,
    store: PluginSubscriptionStore?,
    hostEnv: PluginHostEnvironment,
    onRefreshingChange: (Boolean) -> Unit,
    onUpdated: (List<PluginRepoSubscription>, Map<String, PluginUpdateSource>) -> Unit,
) {
    if (demo || store == null) {
        onRefreshingChange(false)
        showBriefMessage(AppStrings.current.pluginsSubDemoNoNetwork)
        return
    }
    submit {
        onRefreshingChange(true)
        try {
            val updated = withContext(Dispatchers.IO) { store.refreshAll(hostEnv) }
            onUpdated(updated, store.sourceBindings())
            showBriefMessage(AppStrings.current.pluginsSubRefreshedToast)
        } catch (e: CancellationException) {
            throw e
        } finally {
            onRefreshingChange(false)
        }
    }
}

private fun SubscriptionRefreshQueue.launchRefreshOneSubscription(
    demo: Boolean,
    store: PluginSubscriptionStore?,
    hostEnv: PluginHostEnvironment,
    subId: String,
    afterBetaChange: Boolean,
    onRefreshingIdChange: (String?) -> Unit,
    onReload: () -> Unit,
) {
    if (demo || store == null) {
        showBriefMessage(AppStrings.current.pluginsSubDemoNoNetwork)
        return
    }
    submit(afterBetaChange = afterBetaChange) {
        onRefreshingIdChange(subId)
        try {
            withContext(Dispatchers.IO) { store.refreshOne(subId, hostEnv) }
            onReload()
        } catch (e: CancellationException) {
            throw e
        } catch (_: IllegalArgumentException) {
            // Subscription was removed while refresh was in flight.
            onReload()
        } finally {
            onRefreshingIdChange(null)
        }
    }
}

private fun CoroutineScope.launchSubscriptionMutation(
    store: PluginSubscriptionStore?,
    action: (PluginSubscriptionStore) -> Unit,
    onReload: () -> Unit,
    onComplete: () -> Unit = {},
) {
    if (store == null) return
    launch {
        withContext(Dispatchers.IO) { action(store) }
        onReload()
        onComplete()
    }
}

@Composable
private fun SubscriptionActionsRow(
    hasSubscriptions: Boolean,
    refreshEnabled: Boolean,
    onAddClick: () -> Unit,
    onRefreshAllClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PillButton(
            text = AppStrings.current.pluginsSubAddBtn,
            onClick = onAddClick,
            small = true,
            primary = true,
        )
        if (hasSubscriptions) {
            PillButton(
                text = AppStrings.current.pluginsSubRefreshAll,
                onClick = onRefreshAllClick,
                small = true,
                enabled = refreshEnabled,
            )
        }
    }
}

@Composable
private fun SubscriptionEmptyState(
    modifier: Modifier = Modifier,
    onAddClick: () -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        EmptyState(
            title = AppStrings.current.pluginsSubEmptyTitle,
            subtitle = AppStrings.current.pluginsSubEmptySub,
            action = {
                PillButton(
                    text = AppStrings.current.pluginsSubAddBtn,
                    onClick = onAddClick,
                    small = true,
                    primary = true,
                )
            },
        )
    }
}

@Composable
private fun SubscriptionReleaseNotesDialog(
    target: PluginRepoSubscription,
    onInstall: (MarketEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val entry = target.cachedEntry
    val rejection = entry?.let(PluginMarket::incompatibility)
    val versionLabel = entry?.version?.takeIf { it.isNotBlank() } ?: target.releaseTag.ifBlank { "-" }
    val notes = target.availableReleaseNotes.ifBlank { entry?.notes.orEmpty() }
    val releaseUrl = target.releaseUrl.ifBlank { entry?.notesUrl.orEmpty() }
    RoundDialog(
        show = true,
        title = AppStrings.current.pluginsSubNotesTitle(version = versionLabel),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = notes.ifBlank { AppStrings.current.pluginsSubNotesEmpty },
                    style = DzhzTheme.type.small,
                    color = if (notes.isBlank()) DzhzTheme.colors.muted else DzhzTheme.colors.ink,
                )
                if (rejection != null) {
                    Text(text = rejection.message, style = DzhzTheme.type.small, color = DzhzTheme.colors.danger)
                }
                if (releaseUrl.startsWith("https://", ignoreCase = true)) {
                    TextLink(
                        text = AppStrings.current.pluginsSubViewRelease,
                        onClick = { runCatching { uriHandler.openUri(releaseUrl) } },
                        chevron = true,
                    )
                }
            }
            DialogButtons(
                confirm = AppStrings.current.pluginsSubInstallFromSub,
                onConfirm = {
                    if (entry != null) {
                        onInstall(entry)
                    } else {
                        onDismiss()
                    }
                },
                cancel = CommonStrings.current.close,
                onCancel = onDismiss,
                enabled = entry != null && rejection == null,
            )
        }
    }
}

@Composable
private fun UnsubscribeConfirmDialog(
    target: PluginRepoSubscription,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val displayName = target.cachedEntry?.name?.ifBlank { null } ?: target.target.projectPath
    RoundDialog(
        show = true,
        title = AppStrings.current.pluginsSubUnsubscribeTitle(name = displayName),
        summary = AppStrings.current.pluginsSubUnsubscribeBody,
        onDismissRequest = onDismiss,
    ) {
        DialogButtons(
            confirm = AppStrings.current.pluginsSubUnsubscribeBtn,
            onConfirm = onConfirm,
            cancel = CommonStrings.current.cancel,
            onCancel = onDismiss,
            danger = true,
        )
    }
}

@Composable
private fun SubscriptionCard(
    subscription: PluginRepoSubscription,
    pinned: Boolean,
    installedVersionCode: Int?,
    refreshing: Boolean,
    onToggleBeta: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onRebind: () -> Unit,
    onOpenReleaseNotes: () -> Unit,
    onUnsubscribe: () -> Unit,
) {
    val cs = DzhzTheme.colors
    val entry = subscription.cachedEntry
    val title = entry?.name?.takeIf { it.isNotBlank() } ?: subscription.target.projectPath
    val hasUpdate = entry != null && installedVersionCode != null && entry.versionCode > installedVersionCode

    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SubscriptionCardHeader(
                title = title,
                badge = subscription.target.displayBadge,
                pinned = pinned,
            )
            Text(
                text = subscription.target.canonicalUrl,
                style = DzhzTheme.type.note,
                color = cs.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry != null) {
                SubscriptionCardEntryRow(entry = entry)
            }
            Text(
                text = formatSubscriptionLastChecked(subscription.lastCheckedAtMs),
                style = DzhzTheme.type.note,
                color = cs.muted,
            )
            SubscriptionCardErrorBanner(subscription.lastError)
            SubscriptionCardActions(
                entry = entry,
                installedVersionCode = installedVersionCode,
                hasUpdate = hasUpdate,
                pinned = pinned,
                refreshing = refreshing,
                onRebind = onRebind,
                onOpenReleaseNotes = onOpenReleaseNotes,
                onRefresh = onRefresh,
                onUnsubscribe = onUnsubscribe,
            )
        }
        SwitchPreference(
            title = AppStrings.current.pluginsSubBetaChannel,
            checked = subscription.trackBeta,
            onCheckedChange = onToggleBeta,
        )
    }
}

@Composable
private fun formatSubscriptionLastChecked(lastCheckedAtMs: Long): String {
    if (lastCheckedAtMs <= 0L) return AppStrings.current.pluginsSubNeverChecked
    val formatted = remember(lastCheckedAtMs) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(lastCheckedAtMs))
    }
    return AppStrings.current.pluginsSubLastChecked(time = formatted)
}

@Composable
private fun SubscriptionCardHeader(
    title: String,
    badge: String,
    pinned: Boolean,
) {
    val cs = DzhzTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            style = DzhzTheme.type.body,
            fontWeight = FontWeight.SemiBold,
            color = cs.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Tag(badge)
        if (pinned) {
            Tag(AppStrings.current.pluginsSubPinnedSource, color = cs.accent)
        }
    }
}

@Composable
private fun SubscriptionCardEntryRow(entry: MarketEntry) {
    val cs = DzhzTheme.colors
    val isBeta = entry.channel == "beta"
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = AppStrings.current.pluginsSubVersionCodeLabel(
                version = entry.version,
                code = entry.versionCode,
            ),
            style = DzhzTheme.type.small,
            color = cs.ink,
        )
        Tag(
            text = if (isBeta) {
                AppStrings.current.pluginsSubChannelBeta
            } else {
                AppStrings.current.pluginsSubChannelStable
            },
            color = if (isBeta) cs.accent else cs.muted,
        )
        if (entry.author.isNotBlank()) {
            Text(
                text = entry.author,
                style = DzhzTheme.type.note,
                color = cs.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SubscriptionCardErrorBanner(lastError: String?) {
    val error = lastError?.takeIf { it.isNotBlank() } ?: return
    NoticeBar(
        text = AppStrings.current.pluginsSubCachedErrorBanner(error = error),
        tone = NoticeTone.Danger,
    )
}

@Composable
private fun SubscriptionCardActions(
    entry: MarketEntry?,
    installedVersionCode: Int?,
    hasUpdate: Boolean,
    pinned: Boolean,
    refreshing: Boolean,
    onRebind: () -> Unit,
    onOpenReleaseNotes: () -> Unit,
    onRefresh: () -> Unit,
    onUnsubscribe: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (entry != null) {
            SubscriptionCardPrimaryAction(
                entry = entry,
                installedVersionCode = installedVersionCode,
                hasUpdate = hasUpdate,
                pinned = pinned,
                onRebind = onRebind,
                onOpenReleaseNotes = onOpenReleaseNotes,
            )
        }
        PillButton(
            text = AppStrings.current.pluginsSubRefreshOne,
            onClick = onRefresh,
            small = true,
            enabled = !refreshing,
        )
        Spacer(Modifier.weight(1f))
        TextLink(
            text = AppStrings.current.pluginsSubUnsubscribeBtn,
            onClick = onUnsubscribe,
        )
    }
}

@Composable
private fun SubscriptionCardPrimaryAction(
    entry: MarketEntry,
    installedVersionCode: Int?,
    hasUpdate: Boolean,
    pinned: Boolean,
    onRebind: () -> Unit,
    onOpenReleaseNotes: () -> Unit,
) {
    if (installedVersionCode != null && !hasUpdate && !pinned) {
        PillButton(
            text = AppStrings.current.pluginsSubRetryBinding,
            onClick = onRebind,
            small = true,
        )
        return
    }
    val label = if (hasUpdate) {
        AppStrings.current.pluginsSubUpdateAvailable(version = entry.version)
    } else {
        AppStrings.current.pluginsSubInstallFromSub
    }
    PillButton(
        text = label,
        onClick = onOpenReleaseNotes,
        small = true,
        primary = hasUpdate,
    )
}

@Composable
private fun AddSubscriptionDialog(
    demo: Boolean,
    hostEnv: PluginHostEnvironment,
    store: PluginSubscriptionStore?,
    onSubscribed: (SubscriptionPreview) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var rawUrl by remember { mutableStateOf("") }
    var trackBeta by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<SubscriptionPreview?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var previewRequestSeq by remember { mutableStateOf(0) }

    fun invalidatePreview() {
        previewRequestSeq++
        preview = null
        error = null
        loading = false
    }

    fun loadPreview() {
        if (demo || store == null) {
            preview = null
            error = AppStrings.current.pluginsSubDemoNoNetwork
            return
        }
        if (loading) return
        val reqId = ++previewRequestSeq
        val targetUrl = rawUrl
        val targetBeta = trackBeta
        loading = true
        error = null
        preview = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    store.previewRepository(targetUrl, targetBeta, hostEnv)
                }
                if (reqId == previewRequestSeq && rawUrl == targetUrl && trackBeta == targetBeta) {
                    preview = result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (reqId == previewRequestSeq && rawUrl == targetUrl && trackBeta == targetBeta) {
                    error = e.message ?: e::class.simpleName.orEmpty()
                }
            } finally {
                if (reqId == previewRequestSeq) {
                    loading = false
                }
            }
        }
    }

    RoundDialog(
        show = true,
        title = AppStrings.current.pluginsSubAddDialogTitle,
        summary = AppStrings.current.pluginsSubAddDialogSummary,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextField(
                value = rawUrl,
                onValueChange = {
                    rawUrl = it
                    invalidatePreview()
                },
                label = AppStrings.current.pluginsSubUrlLabel,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            SwitchPreference(
                title = AppStrings.current.pluginsSubBetaChannel,
                checked = trackBeta,
                onCheckedChange = {
                    trackBeta = it
                    invalidatePreview()
                },
            )
            PillButton(
                text = AppStrings.current.pluginsSubPreviewBtn,
                onClick = { loadPreview() },
                enabled = rawUrl.isNotBlank() && !loading,
                small = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (loading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LoadingArc(size = 18.dp)
                    Text(
                        text = AppStrings.current.pluginsSubPreviewing,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                }
            }
            error?.takeIf { it.isNotBlank() }?.let { msg ->
                NoticeBar(text = msg, tone = NoticeTone.Danger)
            }
            preview?.let { p ->
                PreviewCard(p)
            }
            DialogButtons(
                confirm = AppStrings.current.pluginsSubConfirmBtn,
                onConfirm = { preview?.let(onSubscribed) },
                cancel = CommonStrings.current.cancel,
                onCancel = onDismiss,
                enabled = preview != null && !loading,
            )
        }
    }
}

@Composable
private fun PreviewCard(preview: SubscriptionPreview) {
    val cs = DzhzTheme.colors
    val entry = preview.entry
    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = entry.name,
                    style = DzhzTheme.type.body,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Tag(preview.target.displayBadge)
                Tag(
                    text = if (entry.channel == "beta") {
                        AppStrings.current.pluginsSubChannelBeta
                    } else {
                        AppStrings.current.pluginsSubChannelStable
                    },
                    color = if (entry.channel == "beta") cs.accent else cs.muted,
                )
            }
            Text(
                text = listOfNotNull(
                    entry.author.takeIf { it.isNotBlank() }
                        ?.let { AppStrings.current.pluginsSubPluginAuthorFmt(author = it) },
                    AppStrings.current.pluginsSubVersionCodeLabel(
                        version = entry.version,
                        code = entry.versionCode,
                    ),
                ).joinToString(" · "),
                style = DzhzTheme.type.note,
                color = cs.muted,
            )
            when (val selection = preview.selection) {
                is ArtifactSelectionResult.Selected -> {
                    Text(
                        text = AppStrings.current.pluginsSubRuntimeLabel(runtime = selection.artifact.runtime),
                        style = DzhzTheme.type.note,
                        color = cs.accent,
                    )
                    if (selection.degradedOptionalCapabilities.isNotEmpty()) {
                        Text(
                            text = AppStrings.current.pluginsSubDegradedOptional(
                                count = selection.degradedOptionalCapabilities.size,
                            ),
                            style = DzhzTheme.type.note,
                            color = cs.muted,
                        )
                    }
                    Text(
                        text = AppStrings.current.pluginsSubCapabilitiesSummary(
                            required = selection.artifact.requiredCapabilities.size,
                            optional = selection.artifact.optionalCapabilities.size,
                        ),
                        style = DzhzTheme.type.note,
                        color = cs.muted,
                    )
                }
                is ArtifactSelectionResult.Incompatible -> {
                    NoticeBar(
                        text = AppStrings.current.pluginsSubIncompatibleLabel(reason = selection.message),
                        tone = NoticeTone.Danger,
                    )
                }
            }
        }
    }
}
