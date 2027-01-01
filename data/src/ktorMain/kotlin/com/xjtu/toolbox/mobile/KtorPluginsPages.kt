package com.xjtu.toolbox.mobile

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.plugin.MarketEntry
import com.xjtu.toolbox.plugin.MarketIndex
import com.xjtu.toolbox.plugin.MobilePluginHost
import com.xjtu.toolbox.plugin.PluginCatalogSettings
import com.xjtu.toolbox.plugin.PluginInstallReview
import com.xjtu.toolbox.plugin.PluginManifest
import com.xjtu.toolbox.plugin.PluginPageManifest
import com.xjtu.toolbox.plugin.PluginRecord
import com.xjtu.toolbox.plugin.PluginToolManifest
import com.xjtu.toolbox.plugin.WEB_UI_SPORTS_RUN
import com.xjtu.toolbox.plugin.enabledToolCount
import com.xjtu.toolbox.plugin.webVpnEnabled
import com.xjtu.toolbox.plugin.webVpnLocked
import com.xjtu.toolbox.util.formatByteSize
import kotlinx.serialization.json.JsonObject
import io.github.dzhz.ui.controls.AppFilterChip
import io.github.dzhz.ui.controls.Avatar
import io.github.dzhz.ui.controls.Glyphs
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.reportScrollToTopBar
import io.github.dzhz.ui.glass.toPaddingValues
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.lists.PreferenceSpec
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SettingsIcon
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.nav.ExpandOrigins
import io.github.dzhz.ui.nav.rememberZoomOrigin
import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.MenuMorph
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.page.AppTabPager
import io.github.dzhz.ui.page.DockedPageTabs
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.xjtudzhz.pinyin.matchesSearch
import io.ktor.http.parseUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 通知首页与搜索重新读取插件清单与站点状态。 */
internal object KtorPluginsSignal {
    private val revision = MutableStateFlow(0)
    val state: StateFlow<Int> = revision.asStateFlow()
    fun changed() = revision.update { it + 1 }
}

/** 创建并绑定当前账号会话的插件宿主；停用、安装或卸载插件时会撤销其缓存站点并通知首页刷新。 */
@Composable
internal fun rememberKtorPlugins(context: KtorPageContext): KtorPluginsHandle {
    val workspace = context.workspace
    val open by rememberUpdatedState(context.open)
    return remember(workspace) {
        workspace.platform.createPlugins(
            navigate = { open(it) },
            onSitesInvalidated = { pluginId ->
                workspace.accounts.unregisterPluginSites(pluginId)
                KtorPluginsSignal.changed()
            },
        )
    }
}

private val KtorWebBadgeColor = Color(0xFF3B82F6)
private val KtorDexBadgeColor = Color(0xFFF97316)

private fun ktorPluginTypeColor(isWeb: Boolean, isWebUi: Boolean): Color =
    if (isWebUi) Color(0xFF15803D) else if (isWeb) KtorWebBadgeColor else KtorDexBadgeColor

private enum class KtorMarketSort {
    Hot, New, Name;

    fun label(): String = when (this) {
        Hot -> DataStrings.current.ktorPluginsSortHot
        New -> DataStrings.current.ktorPluginsSortNew
        Name -> DataStrings.current.ktorPluginsSortName
    }
}

private enum class KtorMarketStatus { NotInstalled, Installed, Updatable }

private fun ktorMarketStatus(entry: MarketEntry, installed: Map<String, Int>): KtorMarketStatus {
    val have = installed[entry.id] ?: return KtorMarketStatus.NotInstalled
    return if (entry.versionCode > have) KtorMarketStatus.Updatable else KtorMarketStatus.Installed
}

private fun ktorWebHostOf(url: String): String =
    runCatching { parseUrl(url)?.host }.getOrNull()?.takeIf { it.isNotBlank() } ?: url

private class KtorInstallFlow(val entry: MarketEntry?, val installedVersion: String?) {
    var ready by mutableStateOf<PluginInstallReview?>(null)
    var error by mutableStateOf<String?>(null)
    var committing by mutableStateOf(false)
    var job: Job? = null

    fun prepare(scope: CoroutineScope, fallback: String, load: suspend () -> PluginInstallReview) {
        job = scope.launch {
            try {
                ready = load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: fallback
            }
        }
    }
}

/**
 * HarmonyOS / Ktor 插件列表与在线市场页（`AppRoute.Plugins`）。
 * 复用 `MobilePluginHost` 与 `PluginArchiveStore`；DEX 运行环境保持停用（`supportedApi = 0` 不变）。
 */
@Composable
internal fun KtorPluginsPage(context: KtorPageContext) {
    val strings = DataStrings.current
    val isDemo = context.workspace.isDemo
    val plugins = rememberKtorPlugins(context)
    val host = plugins.host
    val scope = rememberCoroutineScope()
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var install by remember { mutableStateOf<KtorInstallFlow?>(null) }
    var marketOpened by rememberSaveable { mutableStateOf(false) }
    if (tab == 1) marketOpened = true
    var showSettings by remember { mutableStateOf(false) }
    var settingsRevision by remember { mutableIntStateOf(0) }

    val records = if (isDemo) ktorDemoRecords() else host.records
    val broken = if (isDemo) emptySet() else host.brokenIds

    val openPicker = host.rememberPicker { load ->
        install = KtorInstallFlow(entry = null, installedVersion = null).also { flow ->
            flow.prepare(scope, strings.ktorPluginsInstallFailed, load)
        }
    }
    val onPickFile: () -> Unit = {
        if (isDemo) showBriefMessage(strings.ktorDemoUnsupportedAction) else openPicker()
    }

    LaunchedEffect(host, isDemo) { if (!isDemo) host.refresh() }
    val currentInstall by rememberUpdatedState(install)
    DisposableEffect(host) {
        onDispose {
            currentInstall?.let { f ->
                if (!f.committing) {
                    f.job?.cancel()
                    f.ready?.let(host::cancel)
                }
            }
        }
    }

    PageScaffold(
        title = strings.ktorPluginsTitle,
        onBack = context.back,
        actions = {
            GlassToolbarActionButton(onClick = { showSettings = true }) {
                Icon(Icons.Default.Tune, contentDescription = strings.ktorPluginsSettingsDesc)
            }
        },
        bottomContent = {
            DockedPageTabs(
                tabs = listOf(strings.ktorPluginsTabInstalled, strings.ktorPluginsTabMarket),
                selectedTabIndex = tab,
                onTabSelected = { tab = it },
            )
        },
        scrollBehavior = scrollBehavior,
    ) { page ->
        AppTabPager(
            pageCount = 2,
            selectedTabIndex = tab,
            onTabSelected = { tab = it },
            modifier = Modifier.fillMaxSize(),
            swipeEnabled = false,
            keepNeighbors = true,
        ) { current ->
            if (current == 0) {
                val listState = rememberLazyListState()
                ReportScrollPosition(listState, scrollBehavior)
                PageList(state = listState, contentPadding = PaddingValues(top = page.top, bottom = 24.dp)) {
                    if (records.isEmpty()) {
                        item(key = "empty") {
                            Column(
                                Modifier.animateItem().fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                EmptyState(
                                    strings.ktorPluginsEmptyInstalledTitle,
                                    strings.ktorPluginsEmptyInstalledSub,
                                    action = {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            PillButton(strings.ktorPluginsInstallFromFile, onPickFile, small = true)
                                            PillButton(strings.ktorPluginsGoMarket, { tab = 1 }, small = true, primary = true)
                                        }
                                    },
                                )
                            }
                        }
                    } else {
                        itemsIndexed(records, key = { _, it -> it.id }) { _, record ->
                            KtorPluginRow(
                                record = record,
                                broken = record.id in broken,
                                onClick = { context.open(AppRoute.PluginDetail(record.id)) },
                                modifier = Modifier
                                    .animateItem()
                                    .enterOnce()
                                    .padding(horizontal = 16.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            } else if (marketOpened) {
                KtorMarketTab(
                    host = host,
                    isDemo = isDemo,
                    installed = records.associate { it.id to it.versionCode },
                    settingsRevision = settingsRevision,
                    onOpenSettings = { showSettings = true },
                    onOpenEntry = { entry -> context.open(AppRoute.PluginDetail(entry.id)) },
                    modifier = Modifier.fillMaxSize(),
                    glassTop = page.top,
                    scrollBehavior = scrollBehavior,
                )
            }
        }

        if (showSettings) {
            KtorPluginSettingsSheet(
                host = host,
                onDismiss = {
                    showSettings = false
                    settingsRevision++
                },
                onInstallFromFile = {
                    showSettings = false
                    onPickFile()
                },
            )
        }

        KtorInstallHost(install, host) { install = null }
    }
}

/**
 * HarmonyOS / Ktor 插件详情页（`AppRoute.PluginDetail`）。
 */
@Composable
internal fun KtorPluginDetailPage(context: KtorPageContext, route: AppRoute.PluginDetail) {
    val strings = DataStrings.current
    val isDemo = context.workspace.isDemo
    val plugins = rememberKtorPlugins(context)
    val host = plugins.host
    val scope = rememberCoroutineScope()
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()

    val pluginId = route.pluginId
    val records = if (isDemo) ktorDemoRecords() else host.records
    val broken = if (isDemo) emptySet() else host.brokenIds
    var loaded by remember { mutableStateOf(isDemo || records.isNotEmpty()) }
    LaunchedEffect(host, isDemo) {
        if (!isDemo) {
            host.refresh()
            loaded = true
        }
    }

    var market by remember(pluginId, isDemo) {
        mutableStateOf(
            if (isDemo) ktorDemoMarket().firstOrNull { it.id == pluginId }
            else host.cached(PluginCatalogSettings.url)?.entries?.firstOrNull { it.id == pluginId },
        )
    }
    var marketLoaded by remember(pluginId, isDemo) { mutableStateOf(isDemo || market != null) }
    LaunchedEffect(host, pluginId, isDemo) {
        if (!isDemo) {
            runCatching { host.load(force = false) }.getOrNull()
                ?.let { result -> market = result.index.entries.firstOrNull { it.id == pluginId } }
            marketLoaded = true
        }
    }

    var install by remember { mutableStateOf<KtorInstallFlow?>(null) }
    var uninstalling by remember { mutableStateOf(false) }
    val lastRecord = remember { arrayOfNulls<PluginRecord>(1) }
    val live = records.firstOrNull { it.id == pluginId }
    if (live != null) lastRecord[0] = live
    val record = live ?: lastRecord[0].takeIf { uninstalling }
    val onScreen = remember { booleanArrayOf(true) }
    val currentInstall by rememberUpdatedState(install)
    DisposableEffect(host) {
        onDispose {
            onScreen[0] = false
            currentInstall?.let { f ->
                if (!f.committing) {
                    f.job?.cancel()
                    f.ready?.let(host::cancel)
                }
            }
        }
    }

    if (record == null && market == null) {
        PageScaffold(title = strings.ktorPluginsTitle, onBack = context.back, scrollBehavior = scrollBehavior) { page ->
            Box(Modifier.fillMaxSize().padding(page.toPaddingValues()), contentAlignment = Alignment.Center) {
                if (loaded && marketLoaded) {
                    EmptyState(title = strings.ktorPluginsNotFoundTitle, subtitle = strings.ktorPluginsNotFoundSub)
                } else {
                    LoadingState(message = null)
                }
            }
        }
        return
    }

    val installedSize by produceState<Long?>(null, host, isDemo, record?.id, record?.versionCode) {
        value = if (isDemo) null else record?.let { host.installedSize(it) }?.takeIf { it > 0 }
    }

    KtorPluginDetailContent(
        host = host,
        record = record,
        market = market,
        broken = record != null && record.id in broken,
        installedSize = installedSize,
        uninstalling = uninstalling,
        onBack = context.back,
        onOpenWeb = { id ->
            if (isDemo) showBriefMessage(strings.ktorDemoUnsupportedAction)
            else context.open(AppRoute.PluginWeb(id))
        },
        onToggleEnabled = { on ->
            if (!isDemo && record != null) {
                host.setEnabled(record.id, on)
                KtorPluginsSignal.changed()
            }
        },
        onToggleVpn = { on ->
            if (!isDemo && record != null) {
                scope.launch {
                    runCatching {
                        host.setVpnEnabled(record.id, on)
                        KtorPluginsSignal.changed()
                    }.onFailure { showFailure(it.message ?: strings.ktorPluginsWebvpnSaveFailed) }
                }
            }
        },
        onInstall = { entry ->
            val unsupported = host.unsupportedReason(entry)
            when {
                isDemo -> showBriefMessage(strings.ktorDemoUnsupportedAction)
                unsupported != null -> showBriefMessage(unsupported)
                entry.minAppVersionCode > host.hostVersion -> showBriefMessage(strings.ktorPluginsNeedAppUpdate(entry.name))
                install == null -> {
                    install = KtorInstallFlow(
                        entry = entry,
                        installedVersion = record?.versionName?.ifBlank { "${record.versionCode}" },
                    ).also { flow ->
                        flow.prepare(scope, strings.ktorPluginsDownloadFailed) { host.inspectMarket(entry) }
                    }
                }
            }
        },
        onUninstall = {
            val r = record ?: return@KtorPluginDetailContent
            if (isDemo) {
                context.back()
            } else {
                uninstalling = true
                host.work.launch {
                    val result = runCatching { host.uninstall(r.id) }
                    if (result.isSuccess) {
                        KtorPluginsSignal.changed()
                        showBriefMessage(strings.ktorPluginsUninstalledToast(r.manifest.name))
                        if (onScreen[0]) context.back()
                    } else {
                        uninstalling = false
                        showFailure(result.exceptionOrNull()?.message ?: strings.ktorPluginsUninstallFailed)
                    }
                }
            }
        },
        dialogs = { KtorInstallHost(install, host) { install = null } },
    )
}

@Composable
private fun KtorInstallHost(flow: KtorInstallFlow?, host: MobilePluginHost, onClose: () -> Unit) {
    flow ?: return
    val strings = DataStrings.current
    KtorInstallDialog(
        flow = flow,
        onConfirm = { ready ->
            if (!flow.committing) host.work.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                flow.committing = true
                try {
                    try {
                        host.commit(ready)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        flow.ready = null
                        flow.error = error.message ?: strings.ktorPluginsInstallFailed
                        return@launch
                    }
                    KtorPluginsSignal.changed()
                    onClose()
                    val verb = if (ready.isUpdate) strings.ktorPluginsActionUpdate else strings.ktorPluginsActionInstall
                    showBriefMessage(
                        strings.ktorPluginsInstalledToast(verb, ready.manifest.name) +
                            if (ready.manifest.isWebUi && !ready.isUpdate) strings.ktorPluginsWebuiEnableHint else "",
                    )
                    try {
                        host.refresh()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        showFailure(strings.ktorPluginsRefreshFailed)
                    }
                } finally {
                    flow.committing = false
                }
            }
        },
        onDismiss = {
            if (!flow.committing) {
                flow.job?.cancel()
                flow.ready?.let(host::cancel)
                onClose()
            }
        },
    )
}

@Composable
private fun KtorInstallDialog(
    flow: KtorInstallFlow,
    onConfirm: (PluginInstallReview) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = DataStrings.current
    val cs = DzhzTheme.colors
    val entry = flow.entry
    val ready = flow.ready
    val manifest = ready?.manifest
    val old = ready?.oldVersionName ?: flow.installedVersion
    val verb = if (old != null) strings.ktorPluginsActionUpdate else strings.ktorPluginsActionInstall
    val name = manifest?.name ?: entry?.name
    val version = manifest?.version ?: entry?.version
    val isWeb = manifest?.isWeb ?: entry?.isWeb ?: false
    val isWebUi = manifest?.isWebUi ?: entry?.isWebUi ?: false
    RoundSheet(
        show = true,
        title = strings.ktorPluginsSheetTitle(verb),
        onDismissRequest = onDismiss,
        halfFirst = false,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (name != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KtorPluginTile(name, entry?.iconName.orEmpty(), isWeb, isWebUi, 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = name,
                                style = DzhzTheme.type.body,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(6.dp))
                            KtorTypeBadge(isWeb = isWeb, isWebUi = isWebUi)
                        }
                        Text(
                            text = listOfNotNull(
                                (manifest?.author ?: entry?.author)?.takeIf { it.isNotBlank() },
                                version?.let { if (old != null) "v$old → v$it" else "v$it" },
                            ).joinToString(" · "),
                            style = DzhzTheme.type.note,
                            color = cs.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            when {
                flow.error != null -> NoticeBar(flow.error.orEmpty(), tone = NoticeTone.Danger)
                flow.committing || manifest == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    LoadingArc(size = 24.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = when {
                            flow.committing -> strings.ktorPluginsCommitting(verb)
                            entry != null -> strings.ktorPluginsDownloadingVerifying +
                                if (entry.size > 0) " (${formatByteSize(entry.size)})…" else "…"
                            else -> strings.ktorPluginsReadingVerifying
                        },
                        style = DzhzTheme.type.note,
                        color = cs.muted,
                    )
                }
                else -> {
                    manifest.summary.takeIf { it.isNotBlank() }?.let {
                        Text(text = it, style = DzhzTheme.type.small, color = cs.ink)
                    }
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = strings.ktorPluginsAccessVerified,
                            style = DzhzTheme.type.small,
                            fontWeight = FontWeight.Medium,
                            color = cs.ink,
                        )
                        ktorAccessLines(manifest, ready.previousRecord?.manifest).forEach { line ->
                            Column {
                                Text(
                                    text = if (line.added) strings.ktorPluginsAccessAdded(line.title) else line.title,
                                    style = DzhzTheme.type.note,
                                    fontWeight = FontWeight.Medium,
                                    color = if (line.added) cs.accent else cs.ink,
                                )
                                Text(text = line.detail, style = DzhzTheme.type.note, color = cs.muted)
                            }
                        }
                    }
                    val notice = when {
                        manifest.isWebUi -> if (ready.startsEnabled) {
                            strings.ktorPluginsWebuiUpdateWarning
                        } else {
                            strings.ktorPluginsWebuiInstallWarning
                        }
                        manifest.isWeb -> strings.ktorPluginsWebWarning
                        else -> strings.ktorPluginsDexWarning
                    }
                    NoticeBar(notice, tone = if (manifest.isWeb) NoticeTone.Info else NoticeTone.Danger)
                    val catalog = remember { PluginCatalogSettings.url }
                    if (entry != null && !manifest.isWeb && catalog != PluginCatalogSettings.DEFAULT_INDEX_URL) {
                        NoticeBar(
                            strings.ktorPluginsThirdPartyWarning(catalog.substringAfter("://").substringBefore('/')),
                            tone = NoticeTone.Danger,
                        )
                    }
                }
            }
            val notes = entry?.notes?.takeIf { it.isNotBlank() }
            val notesUrl = entry?.notesUrl?.takeIf { it.isNotBlank() }
            if (flow.error == null && (notes != null || notesUrl != null)) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (old != null) strings.ktorPluginsWhatsNew else strings.ktorPluginsDescription,
                        style = DzhzTheme.type.small,
                        fontWeight = FontWeight.Medium,
                        color = cs.ink,
                    )
                    notes?.let { Text(text = it, style = DzhzTheme.type.note, color = cs.muted) }
                    notesUrl?.let { url ->
                        val uriHandler = LocalUriHandler.current
                        TextLink(
                            text = strings.ktorPluginsViewSource,
                            onClick = { runCatching { uriHandler.openUri(url) } },
                            chevron = true,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                PillButton(
                    text = if (flow.error != null) strings.ktorPluginsClose else strings.ktorCancel,
                    onClick = onDismiss,
                    enabled = !flow.committing,
                    modifier = Modifier.weight(1f),
                )
                if (flow.error == null) {
                    Spacer(Modifier.width(20.dp))
                    PillButton(
                        text = verb,
                        onClick = { ready?.let(onConfirm) },
                        enabled = ready != null && !flow.committing,
                        modifier = Modifier.weight(1f),
                        primary = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun KtorTypeBadge(isWeb: Boolean, isWebUi: Boolean = false) {
    val strings = DataStrings.current
    Tag(
        when {
            isWebUi -> strings.ktorPluginsTagWebui
            isWeb -> strings.ktorPluginsTagWeb
            else -> strings.ktorPluginsTagNative
        },
    )
}

@Composable
private fun KtorPluginTile(name: String, iconName: String, isWeb: Boolean, isWebUi: Boolean, size: Dp) {
    val color = ktorPluginTypeColor(isWeb, isWebUi)
    val icon = remember(iconName) { iconName.takeIf { it.isNotBlank() }?.let(HomeIcons::semantic) }
    if (icon != null) IconTile(icon, color, size = size)
    else IconTile(color, size = size) {
        Text(
            name.trim().take(1).ifEmpty { "?" },
            fontSize = (size.value * 0.42f).sp,
            fontWeight = FontWeight.SemiBold,
            color = color,
        )
    }
}

@Composable
private fun KtorPressCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    insideMargin: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    zoomTo: String? = null,
    content: @Composable () -> Unit,
) {
    val origin = rememberZoomOrigin(Corners.Card)
    SolidCard(
        modifier = if (zoomTo != null) modifier.then(origin.modifier) else modifier,
        padding = insideMargin,
        color = AppCardColor,
        onClick = {
            if (zoomTo != null && !ExpandOrigins.busy) origin.open(zoomTo) { onClick() } else onClick()
        },
    ) { content() }
}

@Composable
private fun KtorPluginRow(
    record: PluginRecord,
    broken: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = DataStrings.current
    val status = when {
        broken -> strings.ktorPluginsStatusBroken
        !record.enabled -> strings.ktorPluginsStatusDisabled
        record.toolsEnabled -> strings.ktorPluginsStatusEnabledTools
        else -> strings.ktorPluginsStatusEnabled
    }
    val dimmed = !record.enabled
    KtorPressCard(onClick = onClick, modifier = modifier.fillMaxWidth(), zoomTo = AppRoute.PluginDetail(record.id).id) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = record.manifest.name,
                    style = DzhzTheme.type.body,
                    fontWeight = FontWeight.Medium,
                    color = if (dimmed) DzhzTheme.colors.muted else DzhzTheme.colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = record.versionName.ifBlank { "v${record.versionCode}" },
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                KtorTypeBadge(isWeb = record.manifest.isWeb, isWebUi = record.manifest.isWebUi)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = status,
                    style = DzhzTheme.type.note,
                    color = if (broken) DzhzTheme.colors.danger else DzhzTheme.colors.muted,
                )
                if (record.manifest.isWeb && record.enabled && !broken && record.webVpnEnabled()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = strings.ktorPluginsViaWebvpnDot,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.accent,
                        maxLines = 1,
                    )
                }
                if (record.manifest.author.isNotBlank()) {
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = record.manifest.author,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (record.manifest.summary.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = record.manifest.summary,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (record.manifest.tools.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = strings.ktorPluginsToolsCount(record.enabledToolCount(), record.manifest.tools.size),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
        }
    }
}

@Composable
private fun KtorMarketTab(
    host: MobilePluginHost,
    isDemo: Boolean,
    installed: Map<String, Int>,
    settingsRevision: Int,
    onOpenSettings: () -> Unit,
    onOpenEntry: (MarketEntry) -> Unit,
    modifier: Modifier,
    glassTop: Dp,
    scrollBehavior: GlassTopBarScrollBehavior?,
) {
    val strings = DataStrings.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var sort by remember { mutableStateOf(KtorMarketSort.Hot) }
    var types by remember { mutableStateOf(setOf("dex", "web", "web-ui")) }
    var tags by remember { mutableStateOf(emptySet<String>()) }
    var openMenu by remember { mutableStateOf<String?>(null) }

    var index by remember { mutableStateOf<MarketIndex?>(if (isDemo) null else host.cached(PluginCatalogSettings.url)) }
    var staleReason by remember { mutableStateOf<String?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }

    fun load(force: Boolean) {
        if (isDemo) {
            refreshing = false
            return
        }
        scope.launch {
            loading = true
            runCatching { host.load(force) }
                .onSuccess {
                    index = it.index
                    staleReason = it.staleReason
                    loadError = null
                }
                .onFailure { loadError = it.message ?: strings.ktorPluginsMarketLoadFailed }
            loading = false
            refreshing = false
        }
    }
    LaunchedEffect(host, settingsRevision, isDemo) { if (!isDemo) load(force = settingsRevision > 0) }

    val entries = if (isDemo) ktorDemoMarket() else index?.entries.orEmpty()
    val allTags = if (isDemo) KtorDemoTags else index?.tags.orEmpty()
    val shown = entries
        .filter { entry -> entry.type in types }
        .filter { entry -> tags.isEmpty() || entry.tags.any { it in tags } }
        .filter { entry ->
            query.isBlank() ||
                entry.name.matchesSearch(query) ||
                entry.summary.contains(query, ignoreCase = true)
        }
        .let { list ->
            when (sort) {
                KtorMarketSort.Hot -> list
                KtorMarketSort.New -> list.reversed()
                KtorMarketSort.Name -> list.sortedBy { it.name }
            }
        }
    val featured = entries.filter { it.featured }
    val listState = rememberLazyListState()
    ReportScrollPosition(listState, scrollBehavior)

    DropRefresh(
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            load(force = true)
        },
        scrollBehavior = scrollBehavior,
        topPadding = glassTop,
        modifier = modifier,
    ) {
        PageList(state = listState, contentPadding = PaddingValues(top = glassTop, bottom = 24.dp)) {
            item(key = "filters") {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                    SearchField(
                        query = query,
                        onQueryChange = { query = it },
                        label = strings.ktorPluginsSearchLabel,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box {
                            AppFilterChip(
                                selected = sort != KtorMarketSort.Hot,
                                onClick = { openMenu = "sort" },
                                label = strings.ktorPluginsSortLabel(sort.label()),
                                opensMenu = true,
                            )
                            AppDropdownMenu(
                                expanded = openMenu == "sort",
                                onDismissRequest = { openMenu = null },
                                morph = MenuMorph.FromTab,
                            ) {
                                KtorMarketSort.entries.forEach { order ->
                                    option(order.label(), selected = order == sort) { sort = order }
                                }
                            }
                        }
                        Box {
                            AppFilterChip(
                                selected = types.size != 3,
                                onClick = { openMenu = "type" },
                                label = strings.ktorPluginsTypeLabel,
                                opensMenu = true,
                            )
                            AppDropdownMenu(
                                expanded = openMenu == "type",
                                onDismissRequest = { openMenu = null },
                                morph = MenuMorph.FromTab,
                            ) {
                                listOf(
                                    "web" to strings.ktorPluginsTypeWebName,
                                    "web-ui" to strings.ktorPluginsTypeWebuiName,
                                    "dex" to strings.ktorPluginsTypeDexName,
                                ).forEach { (value, label) ->
                                    check(label, value in types) {
                                        types = if (value in types) types - value else types + value
                                    }
                                }
                            }
                        }
                        Box {
                            AppFilterChip(
                                selected = tags.isNotEmpty(),
                                onClick = { if (allTags.isNotEmpty()) openMenu = "tag" },
                                label = if (tags.isEmpty()) strings.ktorPluginsTagLabel else strings.ktorPluginsTagCountLabel(tags.size),
                                opensMenu = true,
                            )
                            AppDropdownMenu(
                                expanded = openMenu == "tag",
                                onDismissRequest = { openMenu = null },
                                morph = MenuMorph.FromTab,
                            ) {
                                allTags.forEach { tag ->
                                    check(tag, tag in tags) {
                                        tags = if (tag in tags) tags - tag else tags + tag
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val stale = loadError ?: staleReason
            if (stale != null && entries.isNotEmpty()) {
                item(key = "stale") {
                    NoticeBar(
                        stale,
                        Modifier.animateItem().padding(start = 16.dp, end = 16.dp, top = 10.dp),
                    )
                }
            }

            val browsing = query.isBlank() && tags.isEmpty() && types.size == 3
            if (browsing && featured.isNotEmpty()) {
                item(key = "featured") {
                    Column(Modifier.animateItem().padding(top = 18.dp)) {
                        KtorMarketSectionHeader(strings.ktorPluginsFeatured)
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                        ) {
                            items(featured, key = { it.id }) { entry ->
                                KtorFeaturedCard(
                                    host = host,
                                    entry = entry,
                                    status = ktorMarketStatus(entry, installed),
                                    onClick = { onOpenEntry(entry) },
                                    modifier = Modifier.animateItem(),
                                )
                            }
                        }
                    }
                }
            }

            if (!isDemo && index == null && (loading || loadError == null)) {
                item(key = "loading") {
                    LoadingState(message = strings.ktorPluginsCatalogLoading, modifier = Modifier.animateItem())
                }
            } else if (shown.isEmpty()) {
                item(key = "empty") {
                    Column(Modifier.animateItem().fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        val error = loadError.takeIf { entries.isEmpty() }
                        val settings: @Composable () -> Unit = {
                            TextLink(text = strings.ktorPluginsSettingsDesc, onClick = onOpenSettings, chevron = true)
                        }
                        when {
                            error != null -> ErrorState(
                                title = strings.ktorPluginsCatalogLoadErrorTitle,
                                message = error,
                                onRetry = { load(force = true) },
                                secondaryAction = settings,
                            )
                            entries.isEmpty() -> EmptyState(
                                strings.ktorPluginsMarketEmptyTitle,
                                strings.ktorPluginsMarketEmptySub,
                                action = settings,
                            )
                            else -> EmptyState(strings.ktorPluginsFilterEmptyTitle, strings.ktorPluginsFilterEmptySub)
                        }
                    }
                }
            } else {
                item(key = "allHeader") {
                    KtorMarketSectionHeader(
                        title = if (browsing) strings.ktorPluginsAllPlugins else strings.ktorPluginsSearchResults,
                        trailing = strings.ktorPluginsCountLabel(shown.size),
                        modifier = Modifier.animateItem().padding(top = 18.dp),
                    )
                }
                itemsIndexed(shown, key = { _, it -> it.id }) { _, entry ->
                    KtorMarketRow(
                        host = host,
                        entry = entry,
                        status = ktorMarketStatus(entry, installed),
                        onClick = { onOpenEntry(entry) },
                        modifier = Modifier
                            .animateItem()
                            .enterOnce()
                            .padding(horizontal = 16.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun KtorMarketSectionHeader(title: String, trailing: String? = null, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            text = title,
            style = DzhzTheme.type.title,
            fontWeight = FontWeight.SemiBold,
            color = DzhzTheme.colors.ink,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Text(text = trailing, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
        }
    }
}

@Composable
private fun KtorMarketAction(status: KtorMarketStatus) = when (status) {
    KtorMarketStatus.NotInstalled -> Icon(Glyphs.ArrowRight, null, Modifier.size(18.dp), tint = DzhzTheme.colors.muted)
    KtorMarketStatus.Updatable -> Tag(DataStrings.current.ktorPluginsStatusUpdatable, color = DzhzTheme.colors.accent)
    KtorMarketStatus.Installed -> Text(
        DataStrings.current.ktorPluginsStatusInstalled,
        style = DzhzTheme.type.note,
        color = DzhzTheme.colors.muted,
    )
}

@Composable
private fun KtorFeaturedCard(
    host: MobilePluginHost,
    entry: MarketEntry,
    status: KtorMarketStatus,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = DataStrings.current
    val countLabel = entry.downloadCount?.let { strings.ktorPluginsDownloadCount(host.formatCount(it)) }
    KtorPressCard(
        onClick = onClick,
        modifier = modifier.width(240.dp).height(156.dp),
        insideMargin = PaddingValues(14.dp),
        zoomTo = AppRoute.PluginDetail(entry.id).id,
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KtorPluginTile(entry.name, entry.iconName, entry.isWeb, entry.isWebUi, 40.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = entry.name,
                        style = DzhzTheme.type.body,
                        fontWeight = FontWeight.SemiBold,
                        color = DzhzTheme.colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOfNotNull(countLabel, entry.author.takeIf { it.isNotBlank() }).joinToString(" · "),
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = entry.summary,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                KtorTypeBadge(isWeb = entry.isWeb, isWebUi = entry.isWebUi)
                Spacer(Modifier.weight(1f))
                KtorMarketAction(status)
            }
        }
    }
}

@Composable
private fun KtorMarketRow(
    host: MobilePluginHost,
    entry: MarketEntry,
    status: KtorMarketStatus,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = DataStrings.current
    val countLabel = entry.downloadCount?.let { strings.ktorPluginsDownloadCount(host.formatCount(it)) }
    KtorPressCard(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        zoomTo = AppRoute.PluginDetail(entry.id).id,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KtorPluginTile(entry.name, entry.iconName, entry.isWeb, entry.isWebUi, 46.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = entry.name,
                        style = DzhzTheme.type.body,
                        fontWeight = FontWeight.SemiBold,
                        color = DzhzTheme.colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(6.dp))
                    KtorTypeBadge(isWeb = entry.isWeb, isWebUi = entry.isWebUi)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = entry.summary,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = listOfNotNull(countLabel, entry.author, entry.version)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            KtorMarketAction(status)
        }
    }
}

@Composable
private fun KtorPluginSettingsSheet(
    host: MobilePluginHost,
    onDismiss: () -> Unit,
    onInstallFromFile: () -> Unit,
) {
    val strings = DataStrings.current
    var indexUrl by remember { mutableStateOf(PluginCatalogSettings.url) }
    fun setIndexUrl(url: String) {
        indexUrl = url
        PluginCatalogSettings.url = url
    }

    RoundSheet(
        halfFirst = false,
        show = true,
        title = strings.ktorPluginsSettingsDesc,
        sideMargin = 0.dp,
        onDismissRequest = onDismiss,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            SmallTitle(strings.ktorPluginsSettingsMarketGroup)
            SettingsCard {
                Column(
                    Modifier.padding(
                        horizontal = PreferenceSpec.rowPaddingHorizontal,
                        vertical = PreferenceSpec.rowPaddingVertical + 2.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TextField(
                        value = indexUrl,
                        onValueChange = ::setIndexUrl,
                        label = strings.ktorPluginsSettingsIndexUrl,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = strings.ktorPluginsSettingsIndexHint,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                }
                PreferenceItem(
                    strings.ktorPluginsSettingsResetMarket,
                    trailing = {
                        PillButton(
                            strings.ktorPluginsSettingsResetBtn,
                            { setIndexUrl(PluginCatalogSettings.DEFAULT_INDEX_URL) },
                            small = true,
                            enabled = indexUrl != PluginCatalogSettings.DEFAULT_INDEX_URL,
                        )
                    },
                )
            }
            SmallTitle(strings.ktorPluginsSettingsInstallGroup)
            SettingsCard {
                ArrowPreference(
                    title = strings.ktorPluginsSettingsInstallFileTitle,
                    summary = strings.ktorPluginsSettingsInstallFileSub,
                    onClick = onInstallFromFile,
                )
                PreferenceItem(
                    strings.ktorPluginsSettingsClearCacheTitle,
                    summary = strings.ktorPluginsSettingsClearCacheSub,
                    trailing = {
                        PillButton(
                            strings.ktorPluginsSettingsClearBtn,
                            {
                                val removed = host.clearTemporaryPackages()
                                showBriefMessage(
                                    if (removed > 0) strings.ktorPluginsSettingsCacheRemoved(removed)
                                    else strings.ktorPluginsSettingsCacheEmpty,
                                )
                            },
                            small = true,
                        )
                    },
                )
            }
            SmallTitle(strings.ktorPluginsSettingsTypesGroup)
            SettingsCard {
                Column(
                    Modifier.padding(
                        horizontal = PreferenceSpec.rowPaddingHorizontal,
                        vertical = PreferenceSpec.rowPaddingVertical + 4.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KtorTypeBadge(isWeb = true)
                        Spacer(Modifier.width(8.dp))
                        Text(strings.ktorPluginsTypeWebBadge, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KtorTypeBadge(isWeb = false, isWebUi = true)
                        Spacer(Modifier.width(8.dp))
                        Text(strings.ktorPluginsTypeWebuiBadge, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KtorTypeBadge(isWeb = false)
                        Spacer(Modifier.width(8.dp))
                        Text(strings.ktorPluginsTypeDexBadge, style = DzhzTheme.type.note, color = DzhzTheme.colors.danger)
                    }
                }
            }
        }
    }
}

private val KtorDetailTextInset = PreferenceSpec.cardHorizontalMargin + PreferenceSpec.rowPaddingHorizontal

@Composable
private fun KtorDetailNote(text: String) {
    Text(
        text = text,
        style = DzhzTheme.type.note,
        color = DzhzTheme.colors.muted,
        modifier = Modifier.padding(horizontal = KtorDetailTextInset, vertical = 6.dp),
    )
}

private fun ktorWebUiTargetTitle(target: String): String = when (target) {
    WEB_UI_SPORTS_RUN -> DataStrings.current.ktorPluginsWebuiTargetRun
    else -> DataStrings.current.ktorPluginsWebuiTargetOther
}

private data class KtorAccessLine(val title: String, val detail: String, val added: Boolean = false)

private fun ktorAccessLines(m: PluginManifest, previous: PluginManifest? = null): List<KtorAccessLine> {
    val strings = DataStrings.current
    return buildList {
        when {
            m.isWebUi -> add(
                KtorAccessLine(
                    strings.ktorPluginsAccessWebuiTitle(ktorWebUiTargetTitle(m.webUiTarget)),
                    strings.ktorPluginsAccessWebuiDesc,
                    added = previous != null && !previous.isWebUi,
                ),
            )
            m.isWeb -> add(
                KtorAccessLine(
                    strings.ktorPluginsAccessWebTitle,
                    strings.ktorPluginsAccessWebDesc + when (m.webVpn) {
                        "required" -> strings.ktorPluginsAccessWebVpnReq
                        "off" -> ""
                        else -> strings.ktorPluginsAccessWebVpnOpt
                    },
                ),
            )
            else -> add(
                KtorAccessLine(
                    strings.ktorPluginsAccessNativeTitle,
                    strings.ktorPluginsAccessNativeDesc,
                    added = previous != null && previous.isWeb,
                ),
            )
        }
        if (m.pages.isNotEmpty()) {
            val before = previous?.pages?.mapTo(HashSet()) { it.id }
            val fresh = m.pages.filter { before != null && it.id !in before }
            add(
                KtorAccessLine(
                    strings.ktorPluginsAccessPagesCount(m.pages.size),
                    m.pages.joinToString(" · ") { it.title.ifBlank { it.id } } +
                        fresh.takeIf { it.isNotEmpty() }?.joinToString(
                            " · ",
                            prefix = strings.ktorPluginsAccessAddedPrefix,
                            postfix = strings.ktorPluginsAccessAddedSuffix,
                        ) { it.title.ifBlank { it.id } }.orEmpty(),
                    added = fresh.isNotEmpty(),
                ),
            )
        }
        if (m.tools.isNotEmpty()) {
            val before = previous?.tools?.mapTo(HashSet()) { it.name }
            val fresh = m.tools.filter { before != null && it.name !in before }
            add(
                KtorAccessLine(
                    strings.ktorPluginsAccessToolsCount(m.tools.size),
                    m.tools.joinToString(" · ") { it.name } +
                        fresh.takeIf { it.isNotEmpty() }?.joinToString(
                            " · ",
                            prefix = strings.ktorPluginsAccessAddedPrefix,
                            postfix = strings.ktorPluginsAccessAddedSuffix,
                        ) { it.name }.orEmpty(),
                    added = fresh.isNotEmpty(),
                ),
            )
        }
        val origins = m.webOrigins.map { it.removePrefix("https://").trimEnd('/') }
        if (origins.isNotEmpty()) {
            val before = previous?.webOrigins?.mapTo(HashSet()) { it.removePrefix("https://").trimEnd('/') }
            add(
                KtorAccessLine(
                    strings.ktorPluginsAccessOrigins,
                    origins.joinToString(" · ") + if (m.webAllowSubdomains) strings.ktorPluginsAccessSubdomains else "",
                    added = before != null && (
                        origins.any { it !in before } ||
                            (m.webAllowSubdomains && previous.webAllowSubdomains == false)
                        ),
                ),
            )
        }
        val casBefore = previous?.casSites?.associate { ktorWebHostOf(it.entryUrl) to it.domains.toSet() }
        m.casSites.forEach { site ->
            val host = ktorWebHostOf(site.entryUrl)
            val oldDomains = casBefore?.get(host)
            add(
                KtorAccessLine(
                    strings.ktorPluginsAccessSsoTitle(host),
                    strings.ktorPluginsAccessSsoDesc +
                        site.domains.takeIf { it.isNotEmpty() }
                            ?.joinToString(" · ", prefix = strings.ktorPluginsAccessSsoDomains).orEmpty() +
                        if (site.mustUseWebVpn) strings.ktorPluginsAccessSsoVpn else "",
                    added = casBefore != null && (oldDomains == null || site.domains.any { it !in oldDomains }),
                ),
            )
        }
    }
}

@Composable
private fun KtorPluginDetailContent(
    host: MobilePluginHost,
    record: PluginRecord?,
    market: MarketEntry?,
    broken: Boolean,
    installedSize: Long?,
    uninstalling: Boolean,
    onBack: () -> Unit,
    onOpenWeb: (String) -> Unit,
    onToggleEnabled: suspend (Boolean) -> Unit,
    onToggleVpn: (Boolean) -> Unit,
    onInstall: (MarketEntry) -> Unit,
    onUninstall: () -> Unit,
    dialogs: @Composable () -> Unit,
) {
    val strings = DataStrings.current
    val manifest = record?.manifest
    val name = manifest?.name ?: market?.name.orEmpty()
    val isWeb = manifest?.isWeb ?: market?.isWeb ?: false
    val isWebUi = manifest?.isWebUi ?: market?.isWebUi ?: false
    val isDex = !isWeb && !isWebUi
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val uriHandler = LocalUriHandler.current
    val scrollState = rememberScrollState()
    var confirmUninstall by remember { mutableStateOf(false) }
    var confirmWebUi by remember(record?.id) { mutableStateOf(false) }
    var restartRequired by remember(record?.id) { mutableStateOf(false) }
    var savingEnabled by remember(record?.id) { mutableStateOf(false) }
    var enabledError by remember(record?.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val usable = record != null && record.enabled && !broken
    val target = ktorWebUiTargetTitle(manifest?.webUiTarget.orEmpty())
    val offer = market?.takeIf { record == null || it.versionCode > record.versionCode }

    fun saveEnabled(on: Boolean) {
        if (savingEnabled) return
        savingEnabled = true
        enabledError = null
        restartRequired = false
        scope.launch {
            try {
                onToggleEnabled(on)
                restartRequired = isWebUi
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                enabledError = error.message ?: strings.ktorPluginsToggleSaveFailed
            } finally {
                savingEnabled = false
            }
        }
    }

    PageScaffold(title = name, onBack = onBack, scrollBehavior = scrollBehavior) { page ->
        Column(
            Modifier
                .fillMaxSize()
                .reportScrollToTopBar(scrollState, scrollBehavior)
                .verticalScroll(scrollState)
                .padding(top = page.top + 6.dp, bottom = 24.dp),
        ) {
            SettingsCard {
                Column(Modifier.padding(PreferenceSpec.rowPaddingHorizontal)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KtorPluginTile(
                            name,
                            market?.iconName ?: manifest?.pages?.firstOrNull()?.icon.orEmpty(),
                            isWeb,
                            isWebUi,
                            52.dp,
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                KtorTypeBadge(isWeb = isWeb, isWebUi = isWebUi)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = strings.ktorPluginsVersionPrefix(
                                        record?.versionName?.ifBlank { "${record.versionCode}" } ?: market?.version.orEmpty(),
                                    ),
                                    style = DzhzTheme.type.small,
                                    color = DzhzTheme.colors.ink,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = when {
                                    record == null -> listOfNotNull(
                                        strings.ktorPluginsNotInstalled,
                                        market?.size?.takeIf { it > 0 }?.let(::formatByteSize),
                                    ).joinToString(" · ")
                                    broken -> strings.ktorPluginsBrokenDetail
                                    offer != null -> strings.ktorPluginsNewVersionOffer(offer.version)
                                    !record.enabled -> strings.ktorPluginsStatusDisabled
                                    else -> strings.ktorPluginsStatusEnabled
                                },
                                style = DzhzTheme.type.note,
                                color = when {
                                    broken -> DzhzTheme.colors.danger
                                    record != null && offer != null -> DzhzTheme.colors.accent
                                    else -> DzhzTheme.colors.muted
                                },
                            )
                        }
                    }
                    market?.downloadCount?.let { count ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = strings.ktorPluginsDownloadsGithubNote(strings.ktorPluginsDownloadCount(host.formatCount(count))),
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted,
                        )
                    }
                    val summary = manifest?.summary?.ifBlank { null } ?: market?.summary.orEmpty()
                    if (summary.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text(text = summary, style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
                    }
                    market?.tags?.takeIf { it.isNotEmpty() }?.let { tags ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = tags.joinToString("  ") { "#$it" },
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted,
                        )
                    }
                }
            }

            if (isDex) {
                NoticeBar(
                    strings.ktorPluginsDexRuntimeUnsupported,
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    tone = NoticeTone.Danger,
                )
            }

            if (offer != null) {
                val unsupported = host.unsupportedReason(offer)
                val tooOld = offer.minAppVersionCode > host.hostVersion
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PillButton(
                        if (record == null) strings.ktorPluginsActionInstall else strings.ktorPluginsUpdateTo(offer.version),
                        { onInstall(offer) },
                        Modifier.fillMaxWidth(),
                        primary = true,
                        enabled = !uninstalling && !tooOld && unsupported == null,
                    )
                    Text(
                        when {
                            unsupported != null -> unsupported
                            tooOld -> strings.ktorPluginsUpdateAppFirst
                            else -> strings.ktorPluginsVerifyBeforeInstall +
                                if (offer.size > 0) " (${formatByteSize(offer.size)})" else ""
                        },
                        Modifier.padding(top = 6.dp),
                        DzhzTheme.colors.muted,
                        style = DzhzTheme.type.note,
                    )
                }
            }

            val notes = market?.notes?.takeIf { it.isNotBlank() }
            val notesUrl = market?.notesUrl?.takeIf { it.isNotBlank() }
            if (notes != null || notesUrl != null) {
                SmallTitle(if (record != null && offer != null) strings.ktorPluginsNotesNewTitle else strings.ktorPluginsNotesTitle)
                SettingsCard {
                    if (notes != null) {
                        Text(
                            text = notes,
                            style = DzhzTheme.type.small,
                            color = DzhzTheme.colors.ink,
                            modifier = Modifier.padding(PreferenceSpec.rowPaddingHorizontal),
                        )
                    }
                    if (notesUrl != null) {
                        ArrowPreference(
                            title = strings.ktorPluginsViewSource,
                            summary = ktorWebHostOf(notesUrl),
                            onClick = { runCatching { uriHandler.openUri(notesUrl) } },
                        )
                    }
                }
            }

            if (record != null && manifest != null) {
                SmallTitle(strings.ktorPluginsGroupToggles)
                SettingsCard {
                    SwitchPreference(
                        title = strings.ktorPluginsEnableTitle,
                        summary = when {
                            broken -> strings.ktorPluginsEnableBroken
                            isDex -> strings.ktorPluginsDexRuntimeUnsupported
                            isWebUi -> strings.ktorPluginsEnableWebui
                            else -> strings.ktorPluginsEnableDefault
                        },
                        checked = usable,
                        enabled = !broken && !uninstalling && !isDex,
                        loading = savingEnabled,
                        onCheckedChange = { on ->
                            if (on && isWebUi && !record.enabled) confirmWebUi = true else saveEnabled(on)
                        },
                    )
                    if (isWeb) {
                        SwitchPreference(
                            title = strings.ktorPluginsWebvpnTitle,
                            summary = when (manifest.webVpn) {
                                "required" -> strings.ktorPluginsWebvpnRequired
                                "off" -> strings.ktorPluginsWebvpnOff
                                else -> strings.ktorPluginsWebvpnOpt
                            },
                            checked = record.webVpnEnabled(),
                            enabled = !record.webVpnLocked() && usable,
                            onCheckedChange = onToggleVpn,
                        )
                    }
                }

                SmallTitle(if (isWebUi) strings.ktorPluginsGroupTargetPage else strings.ktorPluginsGroupPages)
                SettingsCard {
                    when {
                        isWebUi -> PreferenceItem(title = target, summary = strings.ktorPluginsRunsOnPage(target))
                        isWeb -> ArrowPreference(
                            title = strings.ktorPluginsOpenWeb,
                            summary = buildString {
                                append(ktorWebHostOf(manifest.webStartUrl))
                                if (record.webVpnEnabled()) append(" ${strings.ktorPluginsViaWebvpnDot}")
                            },
                            enabled = usable,
                            onClick = { onOpenWeb(record.id) },
                        )
                        else -> PreferenceItem(
                            title = strings.ktorPluginsNoPagesTitle,
                            summary = strings.ktorPluginsDexRuntimeUnsupported,
                        )
                    }
                }
                if (isWeb) {
                    KtorDetailNote(strings.ktorPluginsHomeGroupNote)
                }
            }

            SmallTitle(strings.ktorPluginsGroupAccess)
            SettingsCard {
                if (manifest != null) {
                    ktorAccessLines(manifest).forEach { PreferenceItem(title = it.title, summary = it.detail) }
                } else {
                    PreferenceItem(
                        title = strings.ktorPluginsAccessOnInstallTitle,
                        summary = strings.ktorPluginsAccessOnInstallSub,
                    )
                }
            }

            SmallTitle(strings.ktorPluginsGroupAbout)
            SettingsCard {
                val author = manifest?.author?.ifBlank { null } ?: market?.author?.ifBlank { null }
                val authorUrl = manifest?.authorUrl?.ifBlank { null } ?: market?.authorUrl?.ifBlank { null }
                if (author != null) {
                    val avatar: (@Composable () -> Unit)? = record?.let { r ->
                        val bitmap = host.avatar(r, r.manifest.authorAvatar)
                        val slot: @Composable () -> Unit = {
                            Avatar(
                                author.trim().take(1).ifBlank { "?" },
                                size = 30.dp,
                                image = bitmap?.let { b ->
                                    {
                                        Image(
                                            bitmap = b,
                                            contentDescription = null,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop,
                                        )
                                    }
                                },
                            )
                        }
                        slot
                    }
                    if (authorUrl != null) {
                        ArrowPreference(
                            title = strings.ktorPluginsAboutAuthor,
                            summary = author,
                            startAction = avatar,
                            onClick = { runCatching { uriHandler.openUri(authorUrl) } },
                        )
                    } else {
                        PreferenceItem(title = strings.ktorPluginsAboutAuthor, summary = author, icon = avatar)
                    }
                }
                val projectUrl = manifest?.projectUrl?.ifBlank { null } ?: market?.projectUrl?.ifBlank { null }
                if (projectUrl != null) {
                    ArrowPreference(
                        title = strings.ktorPluginsProjectUrl,
                        summary = ktorWebHostOf(projectUrl),
                        onClick = { runCatching { uriHandler.openUri(projectUrl) } },
                    )
                }
                PreferenceItem(title = strings.ktorPluginsAboutPackage, value = record?.id ?: market?.id)
                if (record != null && record.installedAt > 0) {
                    PreferenceItem(
                        title = strings.ktorPluginsAboutInstalledAt,
                        value = host.formatDate(record.installedAt),
                    )
                }
                installedSize?.let { PreferenceItem(title = strings.ktorPluginsAboutSize, value = formatByteSize(it)) }
                if (record != null && record.signerSha256.isNotBlank()) {
                    PreferenceItem(
                        title = strings.ktorPluginsAboutSig,
                        summary = record.signerSha256.take(32).chunked(4).joinToString(" "),
                    )
                }
            }

            if (record != null) {
                Spacer(Modifier.height(14.dp))
                SettingsCard {
                    PreferenceItem(
                        if (uninstalling) strings.ktorPluginsUninstalling else strings.ktorPluginsUninstallBtn,
                        icon = { SettingsIcon(Icons.Default.Delete, DzhzTheme.colors.danger) },
                        danger = true,
                        enabled = !uninstalling,
                        onClick = { confirmUninstall = true },
                    )
                }
                KtorDetailNote(strings.ktorPluginsUninstallNote)
            }

            if (confirmUninstall) {
                RoundDialog(
                    show = true,
                    onDismissRequest = { confirmUninstall = false },
                    title = strings.ktorPluginsUninstallDialogTitle(name),
                    summary = strings.ktorPluginsUninstallDialogBody,
                ) {
                    DialogButtons(
                        confirm = strings.ktorPluginsUninstallConfirm,
                        danger = true,
                        onConfirm = {
                            confirmUninstall = false
                            onUninstall()
                        },
                        cancel = strings.ktorCancel,
                        onCancel = { confirmUninstall = false },
                    )
                }
            }
            if (confirmWebUi) {
                RoundDialog(
                    show = true,
                    onDismissRequest = { confirmWebUi = false },
                    title = strings.ktorPluginsEnableDialogTitle(name),
                    summary = strings.ktorPluginsEnableDialogBody,
                ) {
                    DialogButtons(
                        confirm = strings.ktorPluginsEnableConfirm,
                        onConfirm = {
                            confirmWebUi = false
                            saveEnabled(true)
                        },
                        cancel = strings.ktorCancel,
                        onCancel = { confirmWebUi = false },
                    )
                }
            }
            if (restartRequired) {
                RoundDialog(
                    show = true,
                    onDismissRequest = { restartRequired = false },
                    title = strings.ktorPluginsRestartTitle,
                    summary = strings.ktorPluginsRestartBody(target),
                ) {
                    DialogButtons(
                        confirm = strings.ktorPluginsGotIt,
                        onConfirm = { restartRequired = false },
                    )
                }
            }
            enabledError?.let { message ->
                RoundDialog(
                    show = true,
                    onDismissRequest = { enabledError = null },
                    title = strings.ktorPluginsSaveFailedTitle,
                    summary = message,
                ) {
                    DialogButtons(
                        confirm = strings.ktorPluginsGotIt,
                        onConfirm = { enabledError = null },
                    )
                }
            }
            dialogs()
        }
    }
}

private val KtorDemoTags: List<String> = listOf("课表", "通知", "学习", "生活", "工具") // l10n-ignore

private fun ktorDemoRecord(
    id: String,
    name: String,
    summary: String,
    isWeb: Boolean,
    version: String = "1.0.0",
    versionCode: Int = 1,
    enabled: Boolean = true,
    tools: Int = 0,
    pages: Int = 1,
): PluginRecord = PluginRecord(
    id = id,
    versionCode = versionCode,
    versionName = version,
    apk = "$id/$versionCode.apk",
    root = "$id/1",
    signerSha256 = "0000000000000000000000000000000000000000000000000000000000000000",
    enabled = enabled,
    toolsEnabled = tools > 0,
    installedAt = 0L,
    manifest = PluginManifest(
        apiVersion = 2,
        id = id,
        name = name,
        author = "Hz6826",
        authorUrl = "https://github.com/Hz6826",
        projectUrl = "https://github.com/xjtu-dzhz/dzhz",
        summary = summary,
        type = if (isWeb) "web" else "dex",
        version = version,
        versionCode = versionCode,
        minAppVersionCode = 101,
        entryClass = "$id.Plugin",
        pages = (1..pages).map { PluginPageManifest("page$it", "页面 $it") }, // l10n-ignore
        tools = (1..tools).map { PluginToolManifest("tool$it", JsonObject(emptyMap())) },
    ),
)

private fun ktorDemoRecords(): List<PluginRecord> = listOf(
    ktorDemoRecord(
        id = "top.dzhz.plugin.sample",
        name = "示例插件", // l10n-ignore
        summary = "把课程、考试、成绩、图书馆座位和空教室整理到一页，顺手给小岱加两个只读工具，不碰登录会话也不上传数据", // l10n-ignore
        isWeb = false,
        version = "1.1.1",
        versionCode = 4,
        tools = 2,
    ),
    ktorDemoRecord(
        id = "com.example.library.web",
        name = "图书馆座位预约", // l10n-ignore
        summary = "直接在盒子里打开图书馆的预约页，登录状态跟浏览器分开，不和 App 共享任何东西。", // l10n-ignore
        isWeb = true,
        version = "2.0.3",
        versionCode = 11,
    ),
    ktorDemoRecord(
        id = "com.example.ics.export",
        name = "课表导出 ICS", // l10n-ignore
        summary = "把本学期课表和考试安排导出成标准 ICS，可以导进系统日历、Outlook 或者任何支持订阅的日历应用。", // l10n-ignore
        isWeb = false,
        version = "1.0.0-beta.12",
        versionCode = 7,
        enabled = false,
        pages = 2,
        tools = 1,
    ),
    ktorDemoRecord(
        id = "com.example.card.watch",
        name = "校园卡余额提醒", // l10n-ignore
        summary = "每天早上八点查一次余额，低于 30 块就用通知栏提醒你去充。", // l10n-ignore
        isWeb = true,
        version = "0.9.1",
        versionCode = 3,
    ),
    ktorDemoRecord(
        id = "com.example.pickcourse.radar",
        name = "选课捡漏雷达", // l10n-ignore
        summary = "盯住你指定的几门课，有人退课就立刻在通知栏喊你，还能设置只在白天盯、只在某几周盯。", // l10n-ignore
        isWeb = false,
        version = "3.2.0",
        versionCode = 21,
        tools = 4,
        pages = 3,
    ),
)

private fun ktorDemoMarket(): List<MarketEntry> = listOf(
    MarketEntry(
        id = "com.example.notice.digest",
        name = "通知摘要", // l10n-ignore
        summary = "把一周的校园通知压成五条，睡前推一次。", // l10n-ignore
        isWeb = false,
        version = "1.4.0",
        author = "Hz6826",
        tags = listOf("学习", "通知"), // l10n-ignore
        featured = true,
    ),
    MarketEntry(
        id = "com.example.emptyroom.map",
        name = "空教室地图", // l10n-ignore
        summary = "按楼栋画一张热力图，一眼看出哪层还有空教室。", // l10n-ignore
        isWeb = true,
        version = "0.8.2",
        author = "Xu Guochao",
        tags = listOf("学习", "课表"), // l10n-ignore
        featured = true,
    ),
    MarketEntry(
        id = "com.example.canteen.menu",
        name = "食堂今日菜单", // l10n-ignore
        summary = "四个食堂的菜单和排队提示。", // l10n-ignore
        isWeb = true,
        version = "2.1.0",
        author = "Triangle-GitHub",
        tags = listOf("生活"), // l10n-ignore
        featured = true,
    ),
    MarketEntry(
        id = "com.example.lms.reminder",
        name = "作业截止提醒", // l10n-ignore
        summary = "思源学堂作业截止前一天提醒，已经交过的不吵。", // l10n-ignore
        isWeb = false,
        version = "1.0.3",
        author = "Xu Guochao",
        tags = listOf("学习", "通知"), // l10n-ignore
    ),
    MarketEntry(
        id = "com.example.bus.live",
        name = "校车实时位置", // l10n-ignore
        summary = "校车开到哪了，还有几分钟到站。", // l10n-ignore
        isWeb = true,
        version = "1.2.1",
        author = "Triangle-GitHub",
        tags = listOf("生活"), // l10n-ignore
    ),
)
