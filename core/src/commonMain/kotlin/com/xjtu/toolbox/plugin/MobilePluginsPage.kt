package com.xjtu.toolbox.plugin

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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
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
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.formatByteSize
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
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.rememberReportedScrollState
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
import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.MenuMorph
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.page.AppTabPager
import io.github.dzhz.ui.page.DockedPageTabs
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.SemanticColors
import io.github.xjtudzhz.pinyin.matchesSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val WebTypeColor = Color(0xFF3B82F6)
private val DexTypeColor = Color(0xFFF97316)
private val WebUiTypeColor = Color(0xFF15803D)
private val JsTypeColor = Color(0xFF7C3AED)
private val DeclarativeTypeColor = Color(0xFF0F766E)

private val AllMarketTypes: Set<String> = setOf("dex", "js", "js-v1", "web", "web-ui", "declarative")

private fun pluginTypeColor(type: String): Color = when (type.lowercase()) {
    "web" -> WebTypeColor
    "web-ui" -> WebUiTypeColor
    "js", "js-v1" -> JsTypeColor
    "declarative" -> DeclarativeTypeColor
    else -> DexTypeColor
}

@Composable
private fun pluginTypeLabel(type: String): String {
    val strings = CoreStrings.current
    return when (type.lowercase()) {
        "web" -> strings.pluginTagWeb
        "web-ui" -> strings.pluginTagWebui
        "js", "js-v1" -> strings.pluginTagJs
        "declarative" -> strings.pluginTagDeclarative
        else -> strings.pluginTagNative
    }
}

private fun urlHostOf(url: String): String {
    val trimmed = url.trim()
    val schemeEnd = trimmed.indexOf("://")
    val withoutScheme = if (schemeEnd >= 0) trimmed.substring(schemeEnd + 3) else trimmed
    return withoutScheme
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .substringAfter('@')
        .ifBlank { trimmed }
}

private fun updateSourceWireValue(source: PluginUpdateSource?, previous: String): String = when (source) {
    PluginUpdateSource.Market -> "market"
    is PluginUpdateSource.RepoSubscription -> "repo:${source.canonicalUrl}"
    null -> previous.ifBlank { "local" }
}

private fun MobilePluginHost.effectiveSupportedCapabilities(runtime: String): Set<String> =
    hostEnvironment?.supportedCapabilitiesFor(runtime) ?: supportedCapabilityIds()

private val PluginManifest.capabilityRuntime: String
    get() = if (isJs) jsRuntime else type

private enum class MobileMarketSort { Hot, New, Name }

@Composable
private fun MobileMarketSort.label(): String {
    val strings = CoreStrings.current
    return when (this) {
        MobileMarketSort.Hot -> strings.pluginSortHot
        MobileMarketSort.New -> strings.pluginSortNew
        MobileMarketSort.Name -> strings.pluginSortName
    }
}

private enum class MobileMarketStatus { NotInstalled, Installed, Updatable }

private fun marketStatusOf(entry: MarketEntry, installed: Map<String, Int>): MobileMarketStatus {
    val have = installed[entry.id] ?: return MobileMarketStatus.NotInstalled
    return if (entry.versionCode > have) MobileMarketStatus.Updatable else MobileMarketStatus.Installed
}

/** Shared entry point dispatching plugin management routes for iOS and Desktop hosts. */
@Composable
fun MobilePluginManagement(
    route: AppRoute,
    host: MobilePluginHost,
    onBack: () -> Unit,
    navigate: (AppRoute.PluginDetail) -> Unit,
) {
    when (route) {
        AppRoute.Plugins -> MobilePluginsPage(
            host = host,
            onBack = onBack,
            onOpenDetail = { id -> navigate(AppRoute.PluginDetail(id)) },
        )

        is AppRoute.PluginDetail -> MobilePluginDetailScreen(
            host = host,
            pluginId = route.pluginId,
            onBack = onBack,
        )

        is AppRoute.PluginTools -> MobilePluginToolsScreen(
            host = host,
            pluginId = route.pluginId,
            onBack = onBack,
        )

        else -> Unit
    }
}

/** Shared 3-tab plugin management page: Installed / Subscriptions / Online Market. */
@Composable
fun MobilePluginsPage(
    host: MobilePluginHost,
    onBack: () -> Unit,
    settingsAvailable: Boolean = true,
    onOpenDetail: (String) -> Unit,
) {
    val strings = CoreStrings.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var subscriptionsOpened by rememberSaveable { mutableStateOf(false) }
    var marketOpened by rememberSaveable { mutableStateOf(false) }
    if (tab == 1) subscriptionsOpened = true
    if (tab == 2) marketOpened = true

    var showSettings by remember { mutableStateOf(false) }
    var settingsRevision by remember { mutableIntStateOf(0) }
    var installFlow by remember { mutableStateOf<MobileInstallFlow?>(null) }

    val picker = host.rememberPicker { loader ->
        if (installFlow == null) {
            installFlow = MobileInstallFlow(entry = null, source = null, installedVersion = null).also { flow ->
                flow.prepare(scope, strings.pluginReadFailed, loader)
            }
        }
    }

    LaunchedEffect(host) { host.refresh() }

    val currentInstall by rememberUpdatedState(installFlow)
    DisposableEffect(host) {
        onDispose {
            currentInstall?.let { flow ->
                if (!flow.committing) {
                    flow.job?.cancel()
                    flow.ready?.let(host::cancel)
                }
            }
        }
    }

    fun startMarketInstall(entry: MarketEntry, source: PluginUpdateSource) {
        if (installFlow != null) return
        val reason = host.installRestriction(entry, strings.pluginInstallHostTooOld)
        if (reason != null) {
            showBriefMessage(reason)
            return
        }
        val installedVersion = host.records.firstOrNull { it.id == entry.id }
            ?.let { it.versionName.ifBlank { it.versionCode.toString() } }
        val usesPlaceholder = isPlaceholderSubscriptionSource(host, source)
        installFlow = MobileInstallFlow(entry = entry, source = source, installedVersion = installedVersion).also { flow ->
            flow.prepare(scope, strings.pluginInstallFailed) { host.inspectMarketForEnv(entry, usesPlaceholder) }
        }
    }

    PageScaffold(
        title = strings.routeTitlePlugins,
        onBack = onBack,
        actions = {
            if (settingsAvailable) {
                GlassToolbarActionButton(onClick = { showSettings = true }) {
                    Icon(Icons.Default.Tune, contentDescription = strings.pluginSettingsDesc)
                }
            }
        },
        bottomContent = {
            DockedPageTabs(
                tabs = listOf(
                    strings.pluginTabInstalled,
                    strings.pluginTabSubscriptions,
                    strings.pluginTabMarket,
                ),
                selectedTabIndex = tab,
                onTabSelected = { tab = it },
            )
        },
        scrollBehavior = scrollBehavior,
    ) { page ->
        AppTabPager(
            pageCount = 3,
            selectedTabIndex = tab,
            onTabSelected = { tab = it },
            modifier = Modifier.fillMaxSize(),
            swipeEnabled = false,
            keepNeighbors = true,
        ) { current ->
            when (current) {
                0 -> {
                    val listState = rememberLazyListState()
                    ReportScrollPosition(listState, scrollBehavior)
                    PageList(
                        state = listState,
                        contentPadding = PaddingValues(top = page.top, bottom = 24.dp),
                    ) {
                        if (host.records.isEmpty()) {
                            item(key = "empty") {
                                EmptyState(
                                    title = strings.pluginEmptyInstalledTitle,
                                    subtitle = strings.pluginEmptyInstalledSub,
                                    action = {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            PillButton(
                                                text = strings.pluginInstallFromFile,
                                                onClick = picker,
                                                small = true,
                                            )
                                            PillButton(
                                                text = strings.pluginGoMarket,
                                                onClick = { tab = 2 },
                                                small = true,
                                                primary = true,
                                            )
                                        }
                                    },
                                )
                            }
                        } else {
                            itemsIndexed(host.records, key = { _, it -> it.id }) { _, record ->
                                MobileInstalledPluginRow(
                                    record = record,
                                    broken = record.id in host.brokenIds,
                                    pinnedToRepo = host.sourceBinding(record.id) is PluginUpdateSource.RepoSubscription,
                                    onClick = { onOpenDetail(record.id) },
                                    modifier = Modifier
                                        .animateItem()
                                        .padding(horizontal = 16.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }

                1 -> if (subscriptionsOpened) {
                    MobilePluginSubscriptionsTab(
                        host = host,
                        installed = host.records.associate { it.id to it.versionCode },
                        onOpenDetail = onOpenDetail,
                        onInstallEntry = { entry, source -> startMarketInstall(entry, source) },
                        modifier = Modifier.fillMaxSize(),
                        glassTop = page.top,
                        scrollBehavior = scrollBehavior,
                    )
                }

                2 -> if (marketOpened) {
                    MobileMarketTab(
                        host = host,
                        installed = host.records.associate { it.id to it.versionCode },
                        settingsRevision = settingsRevision,
                        onOpenSettings = { if (settingsAvailable) showSettings = true },
                        onOpenEntry = { entry -> onOpenDetail(entry.id) },
                        modifier = Modifier.fillMaxSize(),
                        glassTop = page.top,
                        scrollBehavior = scrollBehavior,
                    )
                }
            }
        }

        if (settingsAvailable && showSettings) {
            MobilePluginSettingsSheet(
                host = host,
                onDismiss = {
                    showSettings = false
                    settingsRevision++
                },
                onInstallFromFile = {
                    showSettings = false
                    picker()
                },
            )
        }

        MobileInstallDialogHost(
            flow = installFlow,
            host = host,
            onClose = { installFlow = null },
        )
    }
}

@Composable
private fun MobileInstalledPluginRow(
    record: PluginRecord,
    broken: Boolean,
    pinnedToRepo: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = CoreStrings.current
    val cs = DzhzTheme.colors
    val status = when {
        broken -> strings.pluginStatusBroken
        !record.enabled -> strings.pluginStatusDisabled
        record.toolsEnabled -> strings.pluginStatusEnabledTools
        else -> strings.pluginStatusEnabled
    }
    val dimmed = !record.enabled
    SolidCard(
        modifier = modifier.fillMaxWidth(),
        color = AppCardColor,
        padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = record.manifest.name,
                style = DzhzTheme.type.body,
                fontWeight = FontWeight.Medium,
                color = if (dimmed) cs.muted else cs.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = record.versionName.ifBlank { "v${record.versionCode}" },
                style = DzhzTheme.type.note,
                color = cs.muted,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PluginTypeBadge(record.manifest.type)
            if (pinnedToRepo) {
                Tag(text = strings.pluginSourcePinned, color = cs.accent)
            }
            Text(
                text = status,
                style = DzhzTheme.type.note,
                color = if (broken) cs.danger else cs.muted,
            )
            if (record.manifest.isWeb && record.enabled && !broken && record.webVpnEnabled()) {
                Text(
                    text = strings.pluginViaWebvpnDot,
                    style = DzhzTheme.type.note,
                    color = cs.accent,
                    maxLines = 1,
                )
            }
            if (record.manifest.author.isNotBlank()) {
                Text(
                    text = record.manifest.author,
                    style = DzhzTheme.type.note,
                    color = cs.muted,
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
                color = cs.muted,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (record.manifest.tools.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = strings.pluginToolsCount(record.enabledToolCount(), record.manifest.tools.size),
                style = DzhzTheme.type.note,
                color = cs.muted,
            )
        }
    }
}

@Composable
private fun MobileMarketTab(
    host: MobilePluginHost,
    installed: Map<String, Int>,
    settingsRevision: Int,
    onOpenSettings: () -> Unit,
    onOpenEntry: (MarketEntry) -> Unit,
    modifier: Modifier,
    glassTop: Dp,
    scrollBehavior: GlassTopBarScrollBehavior?,
) {
    val strings = CoreStrings.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var sort by remember { mutableStateOf(MobileMarketSort.Hot) }
    var types by remember { mutableStateOf(AllMarketTypes) }
    var tags by remember { mutableStateOf(emptySet<String>()) }
    var openMenu by remember { mutableStateOf<String?>(null) }

    var index by remember { mutableStateOf(host.cached(PluginCatalogSettings.url)) }
    var staleReason by remember { mutableStateOf<String?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }

    fun loadCatalog(force: Boolean) {
        loadMarketCatalog(
            host = host,
            scope = scope,
            force = force,
            fallbackError = strings.pluginMarketLoadFailed,
            onStart = { loading = true },
            onLoaded = { loadedIndex, stale ->
                index = loadedIndex
                staleReason = stale
                loadError = null
            },
            onError = { loadError = it },
            onFinished = {
                loading = false
                refreshing = false
            },
        )
    }

    LaunchedEffect(host, settingsRevision) {
        loadCatalog(force = settingsRevision > 0)
    }

    val entries = index?.entries.orEmpty()
    val allTags = index?.tags.orEmpty()
    val shown = filterAndSortMarketEntries(entries, types, tags, query, sort)
    val featured = entries.filter { it.featured }
    val browsing = marketIsBrowsing(query, tags, types)

    val listState = rememberLazyListState()
    ReportScrollPosition(listState, scrollBehavior)

    DropRefresh(
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            loadCatalog(force = true)
        },
        scrollBehavior = scrollBehavior,
        topPadding = glassTop,
        modifier = modifier,
    ) {
        PageList(
            state = listState,
            contentPadding = PaddingValues(top = glassTop, bottom = 24.dp),
        ) {
            item(key = "filters") {
                MarketFilterBar(
                    query = query,
                    onQueryChange = { query = it },
                    sort = sort,
                    onSortChange = { sort = it },
                    types = types,
                    onTypesChange = { types = it },
                    tags = tags,
                    onTagsChange = { tags = it },
                    allTags = allTags,
                    openMenu = openMenu,
                    onOpenMenuChange = { openMenu = it },
                )
            }

            val stale = staleReason
            if (stale != null && entries.isNotEmpty()) {
                item(key = "stale") {
                    NoticeBar(
                        text = loadError ?: stale,
                        modifier = Modifier.animateItem().padding(start = 16.dp, end = 16.dp, top = 10.dp),
                    )
                }
            }

            if (browsing && featured.isNotEmpty()) {
                item(key = "featured") {
                    Column(Modifier.animateItem().padding(top = 18.dp)) {
                        MarketSectionTitle(strings.pluginFeatured)
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                        ) {
                            items(featured, key = { it.id }) { entry ->
                                MobileFeaturedCard(
                                    entry = entry,
                                    status = marketStatusOf(entry, installed),
                                    formatCount = host::formatCount,
                                    onClick = { onOpenEntry(entry) },
                                )
                            }
                        }
                    }
                }
            }

            if (shouldShowMarketLoading(index != null, loading, loadError)) {
                item(key = "loading") {
                    LoadingState(message = strings.pluginCatalogLoading, modifier = Modifier.animateItem())
                }
            } else if (shown.isEmpty()) {
                item(key = "empty") {
                    MarketEmptyOrErrorItem(
                        loadError = loadError,
                        hasEntries = entries.isNotEmpty(),
                        onRetry = { loadCatalog(force = true) },
                        onOpenSettings = onOpenSettings,
                    )
                }
            } else {
                item(key = "allHeader") {
                    MarketSectionTitle(
                        title = if (browsing) strings.pluginAllPlugins else strings.pluginSearchResults,
                        trailing = strings.pluginCountLabel(shown.size),
                        modifier = Modifier.animateItem().padding(top = 18.dp),
                    )
                }
                itemsIndexed(shown, key = { _, it -> it.id }) { _, entry ->
                    MobileMarketRow(
                        entry = entry,
                        status = marketStatusOf(entry, installed),
                        formatCount = host::formatCount,
                        onClick = { onOpenEntry(entry) },
                        modifier = Modifier
                            .animateItem()
                            .padding(horizontal = 16.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

private fun loadMarketCatalog(
    host: MobilePluginHost,
    scope: CoroutineScope,
    force: Boolean,
    fallbackError: String,
    onStart: () -> Unit,
    onLoaded: (MarketIndex, String?) -> Unit,
    onError: (String) -> Unit,
    onFinished: () -> Unit,
) {
    scope.launch {
        onStart()
        try {
            val loaded = host.load(force)
            onLoaded(loaded.index, loaded.staleReason)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e.message?.takeIf { it.isNotBlank() } ?: fallbackError)
        } finally {
            onFinished()
        }
    }
}

private fun filterAndSortMarketEntries(
    entries: List<MarketEntry>,
    types: Set<String>,
    tags: Set<String>,
    query: String,
    sort: MobileMarketSort,
): List<MarketEntry> = entries
    .filter { entry -> entry.type in types }
    .filter { entry -> tags.isEmpty() || entry.tags.any { it in tags } }
    .filter { entry ->
        query.isBlank() ||
            entry.name.matchesSearch(query) ||
            entry.summary.contains(query, ignoreCase = true)
    }
    .let { list ->
        when (sort) {
            MobileMarketSort.Hot -> list
            MobileMarketSort.New -> list.reversed()
            MobileMarketSort.Name -> list.sortedBy { it.name }
        }
    }

private fun marketIsBrowsing(query: String, tags: Set<String>, types: Set<String>): Boolean =
    query.isBlank() && tags.isEmpty() && types.size == AllMarketTypes.size

private fun shouldShowMarketLoading(hasIndex: Boolean, loading: Boolean, loadError: String?): Boolean =
    !hasIndex && (loading || loadError == null)

@Composable
private fun MarketFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    sort: MobileMarketSort,
    onSortChange: (MobileMarketSort) -> Unit,
    types: Set<String>,
    onTypesChange: (Set<String>) -> Unit,
    tags: Set<String>,
    onTagsChange: (Set<String>) -> Unit,
    allTags: List<String>,
    openMenu: String?,
    onOpenMenuChange: (String?) -> Unit,
) {
    val strings = CoreStrings.current
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        SearchField(
            query = query,
            onQueryChange = onQueryChange,
            label = strings.pluginSearchLabel,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box {
                AppFilterChip(
                    selected = sort != MobileMarketSort.Hot,
                    onClick = { onOpenMenuChange("sort") },
                    label = strings.pluginSortLabel(sort.label()),
                    opensMenu = true,
                )
                val sortLabels = MobileMarketSort.entries.associateWith { it.label() }
                AppDropdownMenu(
                    expanded = openMenu == "sort",
                    onDismissRequest = { onOpenMenuChange(null) },
                    morph = MenuMorph.FromTab,
                ) {
                    MobileMarketSort.entries.forEach { order ->
                        option(sortLabels.getValue(order), selected = order == sort) { onSortChange(order) }
                    }
                }
            }
            Box {
                AppFilterChip(
                    selected = types.size != AllMarketTypes.size,
                    onClick = { onOpenMenuChange("type") },
                    label = strings.pluginTypeLabel,
                    opensMenu = true,
                )
                AppDropdownMenu(
                    expanded = openMenu == "type",
                    onDismissRequest = { onOpenMenuChange(null) },
                    morph = MenuMorph.FromTab,
                ) {
                    val groups = listOf(
                        setOf("dex") to strings.pluginTypeDexName,
                        setOf("js", "js-v1") to strings.pluginTypeJsName,
                        setOf("web") to strings.pluginTypeWebName,
                        setOf("web-ui") to strings.pluginTypeWebuiName,
                        setOf("declarative") to strings.pluginTypeDeclarativeName,
                    )
                    groups.forEach { (groupKeys, label) ->
                        val selected = groupKeys.any { it in types }
                        check(label, selected) {
                            onTypesChange(if (selected) types - groupKeys else types + groupKeys)
                        }
                    }
                }
            }
            Box {
                AppFilterChip(
                    selected = tags.isNotEmpty(),
                    onClick = { if (allTags.isNotEmpty()) onOpenMenuChange("tag") },
                    label = if (tags.isEmpty()) strings.pluginTagLabel else strings.pluginTagCountLabel(tags.size),
                    opensMenu = true,
                )
                AppDropdownMenu(
                    expanded = openMenu == "tag",
                    onDismissRequest = { onOpenMenuChange(null) },
                    morph = MenuMorph.FromTab,
                ) {
                    allTags.forEach { tag ->
                        check(tag, tag in tags) {
                            onTagsChange(if (tag in tags) tags - tag else tags + tag)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MarketEmptyOrErrorItem(
    loadError: String?,
    hasEntries: Boolean,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val strings = CoreStrings.current
    val error = loadError.takeIf { !hasEntries }
    val settingsLink: @Composable () -> Unit = {
        TextLink(text = strings.pluginSettingsDesc, onClick = onOpenSettings, chevron = true)
    }
    when {
        error != null -> ErrorState(
            title = strings.pluginCatalogLoadErrorTitle,
            message = error,
            onRetry = onRetry,
            secondaryAction = settingsLink,
        )

        !hasEntries -> EmptyState(
            title = strings.pluginMarketEmptyTitle,
            subtitle = strings.pluginMarketEmptySub,
            action = settingsLink,
        )

        else -> EmptyState(
            title = strings.pluginFilterEmptyTitle,
            subtitle = strings.pluginFilterEmptySub,
        )
    }
}

@Composable
private fun MarketSectionTitle(title: String, trailing: String? = null, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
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
private fun MobileFeaturedCard(
    entry: MarketEntry,
    status: MobileMarketStatus,
    formatCount: (Long) -> String,
    onClick: () -> Unit,
) {
    val strings = CoreStrings.current
    val cs = DzhzTheme.colors
    SolidCard(
        modifier = Modifier.width(240.dp).height(156.dp),
        color = AppCardColor,
        padding = PaddingValues(14.dp),
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PluginIconTile(entry.name, entry.iconName, entry.type, 40.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = DzhzTheme.type.body,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val downloads = entry.downloadCount?.let { strings.pluginDownloadCount(formatCount(it)) }
                Text(
                    text = listOfNotNull(downloads, entry.author.takeIf { it.isNotBlank() }).joinToString(" · "),
                    style = DzhzTheme.type.note,
                    color = cs.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = entry.summary,
            style = DzhzTheme.type.note,
            color = cs.muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PluginTypeBadge(entry.type)
            Spacer(Modifier.weight(1f))
            MobileMarketAction(status)
        }
    }
}

@Composable
private fun MobileMarketRow(
    entry: MarketEntry,
    status: MobileMarketStatus,
    formatCount: (Long) -> String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = CoreStrings.current
    val cs = DzhzTheme.colors
    SolidCard(
        modifier = modifier.fillMaxWidth(),
        color = AppCardColor,
        padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PluginIconTile(entry.name, entry.iconName, entry.type, 46.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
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
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    PluginTypeBadge(entry.type)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = entry.summary,
                    style = DzhzTheme.type.note,
                    color = cs.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                val downloads = entry.downloadCount?.let { strings.pluginDownloadCount(formatCount(it)) }
                Text(
                    text = listOfNotNull(downloads, entry.author, entry.version)
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                    style = DzhzTheme.type.note,
                    color = cs.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            MobileMarketAction(status)
        }
    }
}

@Composable
private fun MobileMarketAction(status: MobileMarketStatus) {
    val strings = CoreStrings.current
    val cs = DzhzTheme.colors
    when (status) {
        MobileMarketStatus.NotInstalled -> Icon(
            Glyphs.ArrowRight,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = cs.muted,
        )

        MobileMarketStatus.Updatable -> Tag(text = strings.pluginStatusUpdatable, color = cs.accent)
        MobileMarketStatus.Installed -> Text(
            text = strings.pluginStatusInstalled,
            style = DzhzTheme.type.note,
            color = cs.muted,
        )
    }
}

@Composable
private fun PluginTypeBadge(type: String) {
    Tag(text = pluginTypeLabel(type), color = pluginTypeColor(type))
}

@Composable
private fun PluginIconTile(name: String, iconName: String, type: String, size: Dp) {
    val color = pluginTypeColor(type)
    val icon = remember(iconName) { iconName.takeIf { it.isNotBlank() }?.let(HomeIcons::semantic) }
    if (icon != null) {
        IconTile(icon, color, size = size)
    } else {
        IconTile(color, size = size) {
            Text(
                text = name.trim().take(1).ifEmpty { "?" },
                fontSize = (size.value * 0.42f).sp,
                fontWeight = FontWeight.SemiBold,
                color = color,
            )
        }
    }
}

internal fun checkedPluginLink(url: String): String? = try {
    PluginRepoUrlParser.requireSafePublicHttpsUrl(url)
} catch (invalid: IllegalArgumentException) {
    invalid.message?.let { showFailure(it) }
    null
}

@Composable
private fun MobilePluginSettingsSheet(
    host: MobilePluginHost,
    onDismiss: () -> Unit,
    onInstallFromFile: () -> Unit,
) {
    val strings = CoreStrings.current
    val initialUrl = remember { PluginCatalogSettings.url }
    var indexUrl by remember { mutableStateOf(initialUrl) }
    fun saveCatalog() {
        val url = indexUrl.trim().ifBlank { PluginCatalogSettings.DEFAULT_INDEX_URL }
        if (url == initialUrl) return
        checkedPluginLink(url)?.let { PluginCatalogSettings.url = it }
    }

    RoundSheet(
        show = true,
        onDismissRequest = { saveCatalog(); onDismiss() },
        title = strings.pluginSettingsDesc,
        halfFirst = false,
        sideMargin = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            SmallTitle(strings.pluginSettingsMarketGroup)
            SettingsCard {
                Column(
                    modifier = Modifier.padding(
                        horizontal = PreferenceSpec.rowPaddingHorizontal,
                        vertical = PreferenceSpec.rowPaddingVertical + 2.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TextField(
                        value = indexUrl,
                        onValueChange = { indexUrl = it },
                        label = strings.pluginSettingsIndexUrl,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = strings.pluginSettingsIndexHint,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                }
                PreferenceItem(
                    title = strings.pluginSettingsResetMarket,
                    trailing = {
                        PillButton(
                            text = strings.pluginSettingsResetBtn,
                            onClick = { indexUrl = PluginCatalogSettings.DEFAULT_INDEX_URL },
                            small = true,
                            enabled = indexUrl != PluginCatalogSettings.DEFAULT_INDEX_URL,
                        )
                    },
                )
            }

            SmallTitle(strings.pluginSettingsInstallGroup)
            SettingsCard {
                ArrowPreference(
                    title = strings.pluginSettingsInstallFileTitle,
                    summary = strings.pluginSettingsInstallFileSub,
                    onClick = { saveCatalog(); onInstallFromFile() },
                )
                PreferenceItem(
                    title = strings.pluginSettingsClearCacheTitle,
                    summary = strings.pluginSettingsClearCacheSub,
                    trailing = {
                        PillButton(
                            text = CommonStrings.current.delete,
                            onClick = {
                                val removed = host.clearTemporaryPackages()
                                showBriefMessage(
                                    if (removed > 0) strings.pluginSettingsCacheRemoved(removed)
                                    else strings.pluginSettingsCacheEmpty,
                                )
                            },
                            small = true,
                        )
                    },
                )
            }

            SmallTitle(strings.pluginSettingsTypesGroup)
            SettingsCard {
                Column(
                    modifier = Modifier.padding(
                        horizontal = PreferenceSpec.rowPaddingHorizontal,
                        vertical = PreferenceSpec.rowPaddingVertical + 4.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TypeLegendRow("web", strings.pluginTypeWebDesc)
                    TypeLegendRow("js-v1", strings.pluginTypeJsDesc)
                    TypeLegendRow("dex", strings.pluginTypeDexDesc)
                    TypeLegendRow("web-ui", strings.pluginTypeWebuiDesc)
                    TypeLegendRow("declarative", strings.pluginTypeDeclarativeDesc)
                }
            }
        }
    }
}

@Composable
private fun TypeLegendRow(type: String, description: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PluginTypeBadge(type)
        Text(
            text = description,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Shared plugin detail screen supporting installed records, market entries, and repo subscriptions. */
@Composable
fun MobilePluginDetailScreen(
    host: MobilePluginHost,
    pluginId: String,
    onBack: () -> Unit,
) {
    val strings = CoreStrings.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val scrollState = rememberReportedScrollState(scrollBehavior)

    var loaded by remember(host, pluginId) { mutableStateOf(host.records.isNotEmpty()) }
    var market by remember(host, pluginId) {
        mutableStateOf(host.cached(PluginCatalogSettings.url)?.entries?.firstOrNull { it.id == pluginId })
    }
    var marketLoaded by remember(host, pluginId) { mutableStateOf(market != null) }
    var installFlow by remember { mutableStateOf<MobileInstallFlow?>(null) }
    var uninstalling by remember { mutableStateOf(false) }
    var confirmUninstall by remember { mutableStateOf(false) }
    var confirmEnableWebUi by remember(pluginId) { mutableStateOf(false) }
    var savingEnabled by remember(pluginId) { mutableStateOf(false) }
    var enabledError by remember(pluginId) { mutableStateOf<String?>(null) }
    var installedSizeBytes by remember(pluginId) { mutableStateOf<Long?>(null) }

    val onScreen = remember { booleanArrayOf(true) }
    val lastRecord = remember(pluginId) { arrayOfNulls<PluginRecord>(1) }
    val currentInstall by rememberUpdatedState(installFlow)

    DisposableEffect(host, pluginId) {
        onDispose {
            onScreen[0] = false
            cancelInstallFlowIfIdle(currentInstall, host)
        }
    }

    LaunchedEffect(host, pluginId) {
        runCatching { host.refresh() }
        loaded = true
    }
    LaunchedEffect(host, pluginId) {
        runCatching { host.load(force = false) }.getOrNull()?.let { result ->
            market = result.index.entries.firstOrNull { it.id == pluginId }
        }
        marketLoaded = true
    }

    val live = host.records.firstOrNull { it.id == pluginId }
    if (live != null) lastRecord[0] = live
    val record = live ?: lastRecord[0].takeIf { uninstalling }

    LaunchedEffect(record?.id, record?.versionCode) {
        val current = record ?: return@LaunchedEffect
        installedSizeBytes = runCatching { host.installedSize(current) }.getOrNull()?.takeIf { it > 0L }
    }

    val binding = host.sourceBinding(pluginId)
    val subscribedMatch = remember(host.subscriptionStore, binding, pluginId) {
        resolveSubscribedMatch(host.subscriptionStore, binding, pluginId)
    }
    val candidateEntry = resolveCandidateEntry(pluginId, binding, market, subscribedMatch)
    val candidateSource = resolveCandidateSource(pluginId, binding, market, subscribedMatch)

    if (record == null && candidateEntry == null) {
        PluginDetailNotFoundScreen(
            loaded = loaded,
            marketLoaded = marketLoaded,
            onBack = onBack,
            scrollBehavior = scrollBehavior,
        )
        return
    }

    val manifest = record?.manifest
    val broken = record != null && record.id in host.brokenIds
    val usable = record != null && record.enabled && !broken
    val name = manifest?.name ?: candidateEntry?.name.orEmpty()
    val type = manifest?.type ?: candidateEntry?.type ?: "dex"
    val isWeb = manifest?.isWeb ?: candidateEntry?.isWeb ?: false
    val isWebUi = manifest?.isWebUi ?: candidateEntry?.isWebUi ?: false
    val offer = resolvePluginOffer(record, candidateEntry)
    val (notes, notesUrl) = resolveReleaseNotes(binding, subscribedMatch, candidateEntry)

    fun saveEnabled(enabled: Boolean) {
        savePluginEnabled(
            host = host,
            record = record,
            scope = scope,
            savingEnabled = savingEnabled,
            enabled = enabled,
            fallbackError = strings.pluginToggleSaveFailed,
            onSavingChange = { savingEnabled = it },
            onError = { enabledError = it },
        )
    }

    PageScaffold(
        title = name,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .reportScrollToTopBar(scrollState, scrollBehavior)
                .verticalScroll(scrollState)
                .padding(top = page.top + 6.dp, bottom = 24.dp),
        ) {
            // Header card
            PluginDetailHeaderCard(
                name = name,
                type = type,
                record = record,
                manifest = manifest,
                candidateEntry = candidateEntry,
                offer = offer,
                broken = broken,
                formatCount = host::formatCount,
            )

            // Install / Update button
            PluginDetailInstallAction(
                offer = offer,
                record = record,
                host = host,
                uninstalling = uninstalling,
                onStartInstall = { targetOffer ->
                    if (installFlow == null) {
                        installFlow = MobileInstallFlow(
                            entry = targetOffer,
                            source = candidateSource,
                            installedVersion = record?.let { it.versionName.ifBlank { it.versionCode.toString() } },
                        ).also { flow ->
                            val usesPlaceholder = isPlaceholderSubscriptionSource(host, candidateSource)
                            flow.prepare(scope, strings.pluginInstallFailed) {
                                host.inspectMarketForEnv(targetOffer, usesPlaceholder)
                            }
                        }
                    }
                },
            )

            // Release notes
            PluginDetailReleaseNotesSection(
                notes = notes,
                notesUrl = notesUrl,
                hasUpdate = record != null && offer != null,
                onOpenUrl = { url -> checkedPluginLink(url)?.let { runCatching { uriHandler.openUri(it) } } },
            )

            // Toggles & Pages (installed only)
            PluginDetailInstalledSections(
                record = record,
                manifest = manifest,
                host = host,
                type = type,
                isWeb = isWeb,
                isWebUi = isWebUi,
                broken = broken,
                usable = usable,
                uninstalling = uninstalling,
                savingEnabled = savingEnabled,
                onRequestEnableWebUi = { confirmEnableWebUi = true },
                onSaveEnabled = ::saveEnabled,
            )

            // Declared capabilities section
            PluginDetailCapabilitiesSection(
                record = record,
                candidateEntry = candidateEntry,
                host = host,
            )

            // Access scope
            PluginDetailAccessSection(manifest = manifest)

            // About
            PluginDetailAboutSection(
                host = host,
                record = record,
                manifest = manifest,
                candidateEntry = candidateEntry,
                binding = binding,
                candidateSource = candidateSource,
                installedSizeBytes = installedSizeBytes,
                onOpenUrl = { url -> checkedPluginLink(url)?.let { runCatching { uriHandler.openUri(it) } } },
            )

            // Uninstall
            PluginDetailUninstallSection(
                record = record,
                uninstalling = uninstalling,
                onRequestUninstall = { confirmUninstall = true },
            )
        }

        PluginDetailDialogs(
            record = record,
            name = name,
            host = host,
            scope = scope,
            onScreen = onScreen,
            onBack = onBack,
            confirmUninstall = confirmUninstall,
            confirmEnableWebUi = confirmEnableWebUi,
            enabledError = enabledError,
            onDismissUninstall = { confirmUninstall = false },
            onStartUninstall = {
                confirmUninstall = false
                uninstalling = true
            },
            onUninstallFailed = { uninstalling = false },
            onDismissEnableWebUi = { confirmEnableWebUi = false },
            onConfirmEnableWebUi = {
                confirmEnableWebUi = false
                saveEnabled(true)
            },
            onDismissEnabledError = { enabledError = null },
        )

        MobileInstallDialogHost(
            flow = installFlow,
            host = host,
            onClose = { installFlow = null },
        )
    }
}

private fun resolveSubscribedMatch(
    store: PluginSubscriptionStore?,
    binding: PluginUpdateSource?,
    pluginId: String,
): PluginRepoSubscription? {
    val subs = store?.subscriptions().orEmpty()
    return if (binding is PluginUpdateSource.RepoSubscription) {
        subs.firstOrNull { it.id == binding.subscriptionId }
    } else {
        subs.firstOrNull { it.cachedEntry?.id == pluginId }
    }
}

private fun resolveCandidateEntry(
    pluginId: String,
    binding: PluginUpdateSource?,
    market: MarketEntry?,
    subscribedMatch: PluginRepoSubscription?,
): MarketEntry? = when (binding) {
    is PluginUpdateSource.RepoSubscription -> subscribedMatch?.cachedEntry?.takeIf { it.id == pluginId }
    PluginUpdateSource.Market -> market
    null -> market ?: subscribedMatch?.cachedEntry?.takeIf { it.id == pluginId }
}

private fun resolveCandidateSource(
    pluginId: String,
    binding: PluginUpdateSource?,
    market: MarketEntry?,
    subscribedMatch: PluginRepoSubscription?,
): PluginUpdateSource = when {
    binding is PluginUpdateSource.RepoSubscription -> binding
    binding is PluginUpdateSource.Market -> PluginUpdateSource.Market
    market != null -> PluginUpdateSource.Market
    subscribedMatch?.cachedEntry?.id == pluginId -> PluginUpdateSource.RepoSubscription(
        subscribedMatch.id,
        subscribedMatch.target.canonicalUrl,
    )
    else -> PluginUpdateSource.Market
}

private fun resolvePluginOffer(record: PluginRecord?, candidateEntry: MarketEntry?): MarketEntry? =
    candidateEntry?.takeIf { record == null || it.versionCode > record.versionCode }

private fun resolveReleaseNotes(
    binding: PluginUpdateSource?,
    subscribedMatch: PluginRepoSubscription?,
    candidateEntry: MarketEntry?,
): Pair<String?, String?> {
    val isRepoSub = binding is PluginUpdateSource.RepoSubscription
    val notes = (if (isRepoSub) subscribedMatch?.availableReleaseNotes else null)
        ?.ifBlank { null }
        ?: candidateEntry?.notes?.ifBlank { null }
    val notesUrl = (if (isRepoSub) subscribedMatch?.releaseUrl else null)
        ?.ifBlank { null }
        ?: candidateEntry?.notesUrl?.ifBlank { null }
    return notes to notesUrl
}

private fun cancelInstallFlowIfIdle(flow: MobileInstallFlow?, host: MobilePluginHost) {
    if (flow != null && !flow.committing) {
        flow.job?.cancel()
        flow.ready?.let(host::cancel)
    }
}

private fun savePluginEnabled(
    host: MobilePluginHost,
    record: PluginRecord?,
    scope: CoroutineScope,
    savingEnabled: Boolean,
    enabled: Boolean,
    fallbackError: String,
    onSavingChange: (Boolean) -> Unit,
    onError: (String?) -> Unit,
) {
    val current = record ?: return
    if (savingEnabled) return
    onSavingChange(true)
    onError(null)
    scope.launch {
        try {
            host.setEnabled(current.id, enabled)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e.message ?: fallbackError)
        } finally {
            onSavingChange(false)
        }
    }
}

@Composable
private fun PluginDetailNotFoundScreen(
    loaded: Boolean,
    marketLoaded: Boolean,
    onBack: () -> Unit,
    scrollBehavior: GlassTopBarScrollBehavior,
) {
    val strings = CoreStrings.current
    PageScaffold(
        title = strings.routeTitlePluginDetail,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        Box(
            modifier = Modifier.fillMaxSize().padding(page.toPaddingValues()),
            contentAlignment = Alignment.Center,
        ) {
            if (loaded && marketLoaded) {
                EmptyState(title = strings.pluginNotFoundTitle, subtitle = strings.pluginNotFoundSub)
            } else {
                LoadingState(message = null)
            }
        }
    }
}

@Composable
private fun PluginDetailHeaderCard(
    name: String,
    type: String,
    record: PluginRecord?,
    manifest: PluginManifest?,
    candidateEntry: MarketEntry?,
    offer: MarketEntry?,
    broken: Boolean,
    formatCount: (Long) -> String,
) {
    val strings = CoreStrings.current
    SettingsCard {
        Column(Modifier.padding(PreferenceSpec.rowPaddingHorizontal)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PluginIconTile(
                    name = name,
                    iconName = candidateEntry?.iconName ?: manifest?.pages?.firstOrNull()?.icon.orEmpty(),
                    type = type,
                    size = 52.dp,
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PluginTypeBadge(type)
                        val displayVersion = if (record != null) {
                            record.versionName.ifBlank { record.versionCode.toString() }
                        } else {
                            candidateEntry?.version.orEmpty()
                        }
                        Text(
                            text = strings.pluginVersionPrefix(displayVersion),
                            style = DzhzTheme.type.small,
                            color = DzhzTheme.colors.ink,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    PluginDetailStatusText(
                        record = record,
                        broken = broken,
                        candidateEntry = candidateEntry,
                        offer = offer,
                    )
                }
            }
            candidateEntry?.downloadCount?.let { count ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = strings.pluginDownloadsNote(strings.pluginDownloadCount(formatCount(count))),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
            val summary = manifest?.summary?.ifBlank { null } ?: candidateEntry?.summary.orEmpty()
            if (summary.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(text = summary, style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
            }
            candidateEntry?.tags?.takeIf { it.isNotEmpty() }?.let { entryTags ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = entryTags.joinToString("  ") { "#$it" },
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
        }
    }
}

@Composable
private fun PluginDetailStatusText(
    record: PluginRecord?,
    broken: Boolean,
    candidateEntry: MarketEntry?,
    offer: MarketEntry?,
) {
    val strings = CoreStrings.current
    Text(
        text = when {
            record == null -> listOfNotNull(
                strings.pluginStatusNotInstalled,
                candidateEntry?.size?.takeIf { it > 0L }?.let(::formatByteSize),
            ).joinToString(" · ")

            broken -> strings.pluginBrokenDetail
            offer != null -> strings.pluginNewVersionOffer(
                offer.version.ifBlank { offer.versionCode.toString() },
            )

            !record.enabled -> strings.pluginStatusDisabled
            else -> strings.pluginStatusEnabled
        },
        style = DzhzTheme.type.note,
        color = when {
            broken -> DzhzTheme.colors.danger
            record != null && offer != null -> DzhzTheme.colors.accent
            else -> DzhzTheme.colors.muted
        },
    )
}

@Composable
private fun PluginDetailInstallAction(
    offer: MarketEntry?,
    record: PluginRecord?,
    host: MobilePluginHost,
    uninstalling: Boolean,
    onStartInstall: (MarketEntry) -> Unit,
) {
    offer ?: return
    val strings = CoreStrings.current
    val unsupportedReason = host.installRestriction(offer, strings.pluginInstallHostTooOld)
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PillButton(
            text = if (record == null) {
                strings.pluginActionInstall
            } else {
                strings.pluginUpdateTo(offer.version.ifBlank { offer.versionCode.toString() })
            },
            onClick = { onStartInstall(offer) },
            modifier = Modifier.fillMaxWidth(),
            primary = true,
            enabled = !uninstalling && unsupportedReason == null,
        )
        Text(
            text = unsupportedReason ?: (strings.pluginInstallVerifyHint +
                if (offer.size > 0L) " · ${formatByteSize(offer.size)}" else ""),
            modifier = Modifier.padding(top = 6.dp),
            color = if (unsupportedReason != null) DzhzTheme.colors.danger else DzhzTheme.colors.muted,
            style = DzhzTheme.type.note,
            textAlign = TextAlign.Center,
        )
    }
}

private fun MobilePluginHost.installRestriction(entry: MarketEntry, tooOld: String): String? =
    unsupportedReason(entry) ?: tooOld.takeIf { hostEnvironment == null && entry.minAppVersionCode > hostVersion }

@Composable
private fun PluginDetailReleaseNotesSection(
    notes: String?,
    notesUrl: String?,
    hasUpdate: Boolean,
    onOpenUrl: (String) -> Unit,
) {
    if (notes == null && notesUrl == null) return
    val strings = CoreStrings.current
    SmallTitle(if (hasUpdate) strings.pluginNotesNewTitle else strings.pluginNotesTitle)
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
                title = strings.pluginViewSource,
                summary = urlHostOf(notesUrl),
                onClick = { onOpenUrl(notesUrl) },
            )
        }
    }
}

@Composable
private fun PluginDetailInstalledSections(
    record: PluginRecord?,
    manifest: PluginManifest?,
    host: MobilePluginHost,
    type: String,
    isWeb: Boolean,
    isWebUi: Boolean,
    broken: Boolean,
    usable: Boolean,
    uninstalling: Boolean,
    savingEnabled: Boolean,
    onRequestEnableWebUi: () -> Unit,
    onSaveEnabled: (Boolean) -> Unit,
) {
    if (record == null || manifest == null) return
    PluginDetailTogglesSection(
        record = record,
        manifest = manifest,
        host = host,
        isWeb = isWeb,
        isWebUi = isWebUi,
        broken = broken,
        usable = usable,
        uninstalling = uninstalling,
        savingEnabled = savingEnabled,
        onRequestEnableWebUi = onRequestEnableWebUi,
        onSaveEnabled = onSaveEnabled,
    )
    PluginDetailPagesSection(
        record = record,
        manifest = manifest,
        type = type,
        isWeb = isWeb,
        isWebUi = isWebUi,
        usable = usable,
        host = host,
    )
}

@Composable
private fun PluginDetailTogglesSection(
    record: PluginRecord,
    manifest: PluginManifest,
    host: MobilePluginHost,
    isWeb: Boolean,
    isWebUi: Boolean,
    broken: Boolean,
    usable: Boolean,
    uninstalling: Boolean,
    savingEnabled: Boolean,
    onRequestEnableWebUi: () -> Unit,
    onSaveEnabled: (Boolean) -> Unit,
) {
    val strings = CoreStrings.current
    SmallTitle(strings.pluginGroupToggles)
    SettingsCard {
        SwitchPreference(
            title = strings.pluginEnableTitle,
            summary = when {
                broken -> strings.pluginEnableBroken
                isWebUi -> strings.pluginEnableWebui
                else -> strings.pluginEnableDefault
            },
            checked = usable,
            enabled = !broken && !uninstalling,
            loading = savingEnabled,
            onCheckedChange = { on ->
                if (on && isWebUi && !record.enabled) onRequestEnableWebUi() else onSaveEnabled(on)
            },
        )
        if (isWeb) {
            PluginDetailWebVpnSwitch(
                record = record,
                manifest = manifest,
                host = host,
                usable = usable,
            )
        }
        if (manifest.tools.isNotEmpty()) {
            ArrowPreference(
                title = strings.pluginAllowAgentTitle,
                summary = strings.pluginToolsSummary(record.enabledToolCount(), manifest.tools.size),
                enabled = usable,
                onClick = { host.open(AppRoute.PluginTools(record.id)) },
            )
        }
    }
}

@Composable
private fun PluginDetailWebVpnSwitch(
    record: PluginRecord,
    manifest: PluginManifest,
    host: MobilePluginHost,
    usable: Boolean,
) {
    val strings = CoreStrings.current
    val scope = rememberCoroutineScope()
    SwitchPreference(
        title = strings.pluginWebvpnTitle,
        summary = when (manifest.webVpn) {
            "required" -> strings.pluginWebvpnRequired
            "off" -> strings.pluginWebvpnOff
            else -> strings.pluginWebvpnOpt
        },
        checked = record.webVpnEnabled(),
        enabled = !record.webVpnLocked() && usable,
        onCheckedChange = { on ->
            scope.launch {
                runCatching { host.setVpnEnabled(record.id, on) }
                    .onFailure { showFailure(it.message ?: strings.pluginWebvpnSaveFailed) }
            }
        },
    )
}

@Composable
private fun PluginDetailPagesSection(
    record: PluginRecord,
    manifest: PluginManifest,
    type: String,
    isWeb: Boolean,
    isWebUi: Boolean,
    usable: Boolean,
    host: MobilePluginHost,
) {
    val strings = CoreStrings.current
    SmallTitle(if (isWebUi) strings.pluginGroupTargetPage else strings.pluginGroupPages)
    SettingsCard {
        when {
            isWebUi -> PreferenceItem(
                title = manifest.webUiTarget.ifBlank { strings.pluginTagWebui },
                summary = strings.pluginRunsOnPage,
            )

            isWeb -> ArrowPreference(
                title = strings.pluginOpenWeb,
                summary = urlHostOf(manifest.webStartUrl) +
                    if (record.webVpnEnabled()) strings.pluginViaWebvpnDot else "",
                enabled = usable,
                onClick = { host.open(AppRoute.PluginWeb(record.id)) },
            )

            manifest.pages.isEmpty() -> PreferenceItem(
                title = strings.pluginNoPagesTitle,
                summary = strings.pluginNoPagesSub,
            )

            else -> manifest.pages.forEach { p ->
                val icon = remember(p.icon) {
                    p.icon.takeIf { it.isNotBlank() }?.let(HomeIcons::semantic)
                }
                PreferenceItem(
                    title = p.title.ifBlank { p.id },
                    summary = listOfNotNull(
                        p.group.ifBlank { null },
                        if (p.shortcut) null else strings.pluginNotOnHome,
                    ).joinToString(" · ").ifBlank { null },
                    icon = icon?.let { { SettingsIcon(it, pluginTypeColor(type)) } },
                    showChevron = true,
                    enabled = usable,
                    onClick = { host.openPluginPage(record.id, p.id) },
                )
            }
        }
    }
}

@Composable
private fun PluginDetailCapabilitiesSection(
    record: PluginRecord?,
    candidateEntry: MarketEntry?,
    host: MobilePluginHost,
) {
    val strings = CoreStrings.current
    val manifest = record?.manifest
    val env = host.hostEnvironment
    val artifact = remember(manifest, candidateEntry, env) {
        if (manifest == null && candidateEntry != null && env != null) {
            (MarketArtifactSelector.select(candidateEntry, env) as? ArtifactSelectionResult.Selected)?.artifact
        } else null
    }
    val runtime = manifest?.capabilityRuntime ?: artifact?.runtime ?: candidateEntry?.type.orEmpty()
    val supportedCaps = host.effectiveSupportedCapabilities(runtime)
    val requiredCaps = (manifest?.requiredCapabilities ?: artifact?.requiredCapabilities
        ?: candidateEntry?.requiredCapabilities.orEmpty()).map(PluginCapabilityMatrix::canonicalId).distinct()
    val optionalCaps = (manifest?.optionalCapabilities ?: artifact?.optionalCapabilities
        ?: candidateEntry?.optionalCapabilities.orEmpty()).map(PluginCapabilityMatrix::canonicalId).distinct()
    SmallTitle(strings.pluginGroupCapabilities)
    SettingsCard {
        if (requiredCaps.isEmpty() && optionalCaps.isEmpty()) {
            PreferenceItem(title = strings.pluginCapNone)
        } else {
            val grantedSet = record?.grantedCapabilities.orEmpty().map(PluginCapabilityMatrix::canonicalId).toSet()
            val deniedSet = record?.deniedCapabilities.orEmpty().map(PluginCapabilityMatrix::canonicalId).toSet()
            requiredCaps.forEach { capId ->
                CapabilityStatusRow(
                    capId = capId,
                    required = true,
                    supportedCaps = supportedCaps,
                    isGranted = capId in grantedSet,
                    isDenied = capId in deniedSet,
                )
            }
            optionalCaps.forEach { capId ->
                CapabilityStatusRow(
                    capId = capId,
                    required = false,
                    supportedCaps = supportedCaps,
                    isGranted = capId in grantedSet,
                    isDenied = capId in deniedSet,
                )
            }
        }
    }
}

private fun PluginManifest.hasNoAccessScope(): Boolean =
    pages.isEmpty() && tools.isEmpty() && webOrigins.isEmpty() && httpDomains.isEmpty() && casSites.isEmpty()

@Composable
private fun PluginDetailAccessSection(manifest: PluginManifest?) {
    val strings = CoreStrings.current
    val common = CommonStrings.current
    SmallTitle(strings.pluginGroupAccess)
    SettingsCard {
        if (manifest != null) {
            val sep = common.listSeparator
            if (manifest.pages.isNotEmpty()) {
                PreferenceItem(
                    title = strings.pluginAccessPagesCount(manifest.pages.size),
                    summary = manifest.pages.joinToString(sep) { it.title.ifBlank { it.id } },
                )
            }
            if (manifest.tools.isNotEmpty()) {
                PreferenceItem(
                    title = strings.pluginAccessToolsCount(manifest.tools.size),
                    summary = manifest.tools.joinToString(sep) { it.name },
                )
            }
            if (manifest.webOrigins.isNotEmpty()) {
                PreferenceItem(
                    title = strings.pluginAccessOrigins,
                    summary = manifest.webOrigins.joinToString(sep) +
                        if (manifest.webAllowSubdomains) strings.pluginAccessSubdomains else "",
                )
            }
            if (manifest.httpDomains.isNotEmpty()) {
                PreferenceItem(
                    title = strings.pluginAccessHttpDomains,
                    summary = manifest.httpDomains.joinToString(sep),
                )
            }
            manifest.casSites.forEach { site ->
                val hostName = urlHostOf(site.entryUrl)
                PreferenceItem(
                    title = strings.pluginAccessSsoSite(hostName),
                    summary = listOfNotNull(
                        site.domains.takeIf { it.isNotEmpty() }?.joinToString(sep),
                        if (site.mustUseWebVpn) strings.pluginAccessSsoVpn else null,
                    ).joinToString(" · ").ifBlank { null },
                )
            }
            if (manifest.hasNoAccessScope()) {
                PreferenceItem(title = strings.pluginCapNone)
            }
        } else {
            PreferenceItem(
                title = strings.pluginAccessOnInstallTitle,
                summary = strings.pluginAccessOnInstallSub,
            )
        }
    }
}

@Composable
private fun resolvePluginSourceLabel(
    binding: PluginUpdateSource?,
    recordedSource: String,
    candidateSource: PluginUpdateSource,
): String {
    val strings = CoreStrings.current
    return when (binding) {
        is PluginUpdateSource.RepoSubscription -> strings.pluginSourceRepo(binding.canonicalUrl)
        PluginUpdateSource.Market -> strings.pluginSourceMarket
        null -> when {
            recordedSource == "market" -> strings.pluginSourceMarket
            recordedSource.startsWith("repo:") ->
                strings.pluginSourceRepo(recordedSource.removePrefix("repo:"))
            recordedSource == "local" -> strings.pluginSourceLocal
            candidateSource is PluginUpdateSource.RepoSubscription ->
                strings.pluginSourceRepo(candidateSource.canonicalUrl)
            else -> strings.pluginSourceMarket
        }
    }
}

@Composable
private fun PluginDetailAboutSection(
    host: MobilePluginHost,
    record: PluginRecord?,
    manifest: PluginManifest?,
    candidateEntry: MarketEntry?,
    binding: PluginUpdateSource?,
    candidateSource: PluginUpdateSource,
    installedSizeBytes: Long?,
    onOpenUrl: (String) -> Unit,
) {
    val strings = CoreStrings.current
    SmallTitle(strings.pluginGroupAbout)
    SettingsCard {
        val sourceLabel = resolvePluginSourceLabel(binding, record?.updateSource.orEmpty(), candidateSource)
        PreferenceItem(
            title = strings.pluginSourceTitle,
            summary = sourceLabel,
            trailing = if (binding != null) {
                { Tag(text = strings.pluginSourcePinned, color = DzhzTheme.colors.accent) }
            } else {
                null
            },
        )

        val author = manifest?.author?.ifBlank { null } ?: candidateEntry?.author?.ifBlank { null }
        val authorUrl = manifest?.authorUrl?.ifBlank { null } ?: candidateEntry?.authorUrl?.ifBlank { null }
        if (author != null) {
            PluginDetailAuthorRow(
                author = author,
                authorUrl = authorUrl,
                record = record,
                manifest = manifest,
                host = host,
                onOpenUrl = onOpenUrl,
            )
        }

        val projectUrl = manifest?.projectUrl?.ifBlank { null } ?: candidateEntry?.projectUrl?.ifBlank { null }
        if (projectUrl != null) {
            ArrowPreference(
                title = strings.pluginAboutProject,
                summary = urlHostOf(projectUrl),
                onClick = { onOpenUrl(projectUrl) },
            )
        }

        PreferenceItem(title = strings.pluginAboutPackage, value = record?.id ?: candidateEntry?.id)

        if (record != null && record.installedAt > 0L) {
            PreferenceItem(
                title = strings.pluginAboutInstalledAt,
                value = host.formatDate(record.installedAt),
            )
        }
        installedSizeBytes?.let { size ->
            PreferenceItem(title = strings.pluginAboutSize, value = formatByteSize(size))
        }
        if (record != null && record.signerSha256.isNotBlank()) {
            PreferenceItem(
                title = strings.pluginAboutSig,
                summary = record.signerSha256.take(32).chunked(4).joinToString(" "),
            )
        }
    }
}

@Composable
private fun PluginDetailAuthorRow(
    author: String,
    authorUrl: String?,
    record: PluginRecord?,
    manifest: PluginManifest?,
    host: MobilePluginHost,
    onOpenUrl: (String) -> Unit,
) {
    val strings = CoreStrings.current
    val avatarBitmap = remember(record?.id, record?.versionCode, manifest?.authorAvatar) {
        if (record != null && manifest != null && manifest.authorAvatar.isNotBlank()) {
            host.avatar(record, manifest.authorAvatar)
        } else {
            null
        }
    }
    val avatarSlot: (@Composable () -> Unit)? = record?.let {
        {
            Avatar(
                name = author.trim().take(1).ifBlank { "?" },
                size = 30.dp,
                image = avatarBitmap?.let { bmp ->
                    {
                        Image(
                            bitmap = bmp,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                },
            )
        }
    }
    if (authorUrl != null) {
        ArrowPreference(
            title = strings.pluginAboutAuthor,
            summary = author,
            startAction = avatarSlot,
            onClick = { onOpenUrl(authorUrl) },
        )
    } else {
        PreferenceItem(title = strings.pluginAboutAuthor, summary = author, icon = avatarSlot)
    }
}

@Composable
private fun PluginDetailUninstallSection(
    record: PluginRecord?,
    uninstalling: Boolean,
    onRequestUninstall: () -> Unit,
) {
    record ?: return
    val strings = CoreStrings.current
    Spacer(Modifier.height(14.dp))
    SettingsCard {
        PreferenceItem(
            title = if (uninstalling) strings.pluginUninstalling else strings.pluginUninstallBtn,
            icon = { SettingsIcon(Icons.Default.Delete, DzhzTheme.colors.danger) },
            danger = true,
            enabled = !uninstalling,
            onClick = onRequestUninstall,
        )
    }
    Text(
        text = strings.pluginUninstallNote,
        style = DzhzTheme.type.note,
        color = DzhzTheme.colors.muted,
        modifier = Modifier.padding(
            horizontal = PreferenceSpec.cardHorizontalMargin + PreferenceSpec.rowPaddingHorizontal,
            vertical = 6.dp,
        ),
    )
}

@Composable
private fun PluginDetailDialogs(
    record: PluginRecord?,
    name: String,
    host: MobilePluginHost,
    scope: CoroutineScope,
    onScreen: BooleanArray,
    onBack: () -> Unit,
    confirmUninstall: Boolean,
    confirmEnableWebUi: Boolean,
    enabledError: String?,
    onDismissUninstall: () -> Unit,
    onStartUninstall: () -> Unit,
    onUninstallFailed: () -> Unit,
    onDismissEnableWebUi: () -> Unit,
    onConfirmEnableWebUi: () -> Unit,
    onDismissEnabledError: () -> Unit,
) {
    val strings = CoreStrings.current
    val common = CommonStrings.current
    if (confirmUninstall && record != null) {
        RoundDialog(
            show = true,
            onDismissRequest = onDismissUninstall,
            title = strings.pluginUninstallDialogTitle(name),
            summary = strings.pluginUninstallDialogBody,
        ) {
            DialogButtons(
                confirm = strings.pluginUninstallConfirm,
                onConfirm = {
                    onStartUninstall()
                    scope.launch {
                        try {
                            host.uninstall(record.id)
                            showBriefMessage(strings.pluginUninstalledToast(name))
                            if (onScreen[0]) onBack()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            onUninstallFailed()
                            showFailure(e.message ?: strings.pluginUninstallFailed)
                        }
                    }
                },
                cancel = common.cancel,
                onCancel = onDismissUninstall,
                danger = true,
            )
        }
    }

    if (confirmEnableWebUi) {
        RoundDialog(
            show = true,
            onDismissRequest = onDismissEnableWebUi,
            title = strings.pluginEnableWebuiTitle(name),
            summary = strings.pluginEnableWebuiBody,
        ) {
            DialogButtons(
                confirm = strings.pluginEnableConfirm,
                onConfirm = onConfirmEnableWebUi,
                cancel = common.cancel,
                onCancel = onDismissEnableWebUi,
            )
        }
    }

    RoundDialog(
        item = enabledError,
        onDismissRequest = onDismissEnabledError,
        title = { strings.pluginToggleSaveFailed },
        summary = { it },
    ) {
        DialogButtons(
            confirm = common.ok,
            onConfirm = onDismissEnabledError,
        )
    }
}

@Composable
private fun CapabilityStatusRow(
    capId: String,
    required: Boolean,
    supportedCaps: Set<String>,
    isGranted: Boolean,
    isDenied: Boolean,
) {
    val strings = CoreStrings.current
    val canonical = PluginCapabilityMatrix.canonicalId(capId)
    val spec = PluginCapabilityMatrix.specOf(canonical)
    val isSensitive = canonical in PluginCapabilityMatrix.SENSITIVE_CAPABILITY_IDS
    val isSupported = canonical in supportedCaps

    val statusTag = when {
        !isSupported && required -> strings.pluginCapUnsupported to DzhzTheme.colors.danger
        !isSupported -> strings.pluginCapDegraded to SemanticColors.current.warning.foreground
        else -> strings.pluginCapSupported to SemanticColors.current.success.foreground
    }

    PreferenceItem(
        title = capId,
        summary = buildString {
            append(if (required) strings.pluginInstallCapRequiredTag else strings.pluginInstallCapOptionalTag)
            if (isSensitive) {
                append(" · ")
                append(strings.pluginCapSensitive)
            }
            if (isGranted && isSupported) {
                append(" · ")
                append(strings.pluginCapGranted)
            } else if (isDenied && isSupported) {
                append(" · ")
                append(strings.pluginCapDenied)
            }
            spec?.notes?.takeIf { it.isNotBlank() }?.let {
                append(" — ")
                append(it)
            }
        },
        trailing = {
            Tag(text = statusTag.first, color = statusTag.second)
        },
    )
}

/** Plugin agent tools screen; supports interactive toggles when [MobilePluginHost.supportsToolToggles] is true. */
@Composable
fun MobilePluginToolsScreen(
    host: MobilePluginHost,
    pluginId: String,
    onBack: () -> Unit,
) {
    val strings = CoreStrings.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val scrollState = rememberReportedScrollState(scrollBehavior)
    var loaded by remember(host, pluginId) { mutableStateOf(host.records.isNotEmpty()) }
    var saving by remember(host, pluginId) { mutableStateOf(false) }

    LaunchedEffect(host, pluginId) {
        runCatching { host.refresh() }
        loaded = true
    }

    fun mutateToolSetting(block: suspend () -> Unit) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showFailure(e.message ?: strings.pluginToggleSaveFailed)
            } finally {
                saving = false
            }
        }
    }

    val record = host.records.firstOrNull { it.id == pluginId }
    val title = record?.manifest?.name?.ifBlank { strings.routeTitlePluginTools } ?: strings.routeTitlePluginTools

    PageScaffold(
        title = title,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        if (record == null) {
            Box(
                modifier = Modifier.fillMaxSize().padding(page.toPaddingValues()),
                contentAlignment = Alignment.Center,
            ) {
                if (loaded) {
                    EmptyState(title = strings.pluginNotFoundTitle, subtitle = strings.pluginNotFoundSub)
                } else {
                    LoadingState(message = null)
                }
            }
        } else {
            MobilePluginToolsBody(
                record = record,
                editable = host.supportsToolToggles,
                saving = saving,
                scrollState = scrollState,
                scrollBehavior = scrollBehavior,
                topPadding = page.top,
                onToggleAll = { enabled ->
                    mutateToolSetting { host.setToolsEnabled(record.id, enabled) }
                },
                onToggleTool = { toolName, enabled ->
                    mutateToolSetting { host.setToolEnabled(record.id, toolName, enabled) }
                },
            )
        }
    }
}

@Composable
private fun MobilePluginToolsBody(
    record: PluginRecord,
    editable: Boolean,
    saving: Boolean,
    scrollState: androidx.compose.foundation.ScrollState,
    scrollBehavior: GlassTopBarScrollBehavior,
    topPadding: Dp,
    onToggleAll: (Boolean) -> Unit,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val strings = CoreStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .reportScrollToTopBar(scrollState, scrollBehavior)
            .verticalScroll(scrollState)
            .padding(top = topPadding + 6.dp, bottom = 24.dp),
    ) {
        SmallTitle(strings.pluginToolsStatusTitle)
        SettingsCard {
            if (editable) {
                SwitchPreference(
                    title = strings.pluginAllowAgentTitle,
                    summary = strings.pluginToolsSummary(record.enabledToolCount(), record.manifest.tools.size),
                    checked = record.toolsEnabled,
                    enabled = !saving,
                    loading = saving,
                    onCheckedChange = onToggleAll,
                )
            } else {
                PreferenceItem(
                    title = strings.pluginAllowAgentTitle,
                    summary = strings.pluginToolsSummary(record.enabledToolCount(), record.manifest.tools.size),
                    trailing = {
                        ToolEnabledTag(record.toolsEnabled)
                    },
                )
            }
        }

        SmallTitle(strings.pluginToolsListTitle)
        SettingsCard {
            if (record.manifest.tools.isEmpty()) {
                PreferenceItem(title = strings.pluginToolsEmpty)
            } else {
                record.manifest.tools.forEach { tool ->
                    MobilePluginToolRow(
                        record = record,
                        tool = tool,
                        editable = editable,
                        saving = saving,
                        onToggleTool = onToggleTool,
                    )
                }
            }
        }
        if (!editable) {
            Text(
                text = strings.pluginToolsReadonlyNote,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
                modifier = Modifier.padding(
                    horizontal = PreferenceSpec.cardHorizontalMargin + PreferenceSpec.rowPaddingHorizontal,
                    vertical = 6.dp,
                ),
            )
        }
    }
}

@Composable
private fun MobilePluginToolRow(
    record: PluginRecord,
    tool: PluginToolManifest,
    editable: Boolean,
    saving: Boolean,
    onToggleTool: (String, Boolean) -> Unit,
) {
    val itemEnabled = tool.name !in record.disabledTools
    val effectiveEnabled = record.toolsEnabled && itemEnabled
    val description = (tool.definition["description"] as? JsonPrimitive)
        ?.contentOrNull
        ?.takeIf { it.isNotBlank() }
    if (editable) {
        SwitchPreference(
            title = tool.name,
            summary = description,
            checked = itemEnabled,
            enabled = record.toolsEnabled && !saving,
            onCheckedChange = { checked -> onToggleTool(tool.name, checked) },
        )
    } else {
        PreferenceItem(
            title = tool.name,
            summary = description,
            trailing = { ToolEnabledTag(effectiveEnabled) },
        )
    }
}

@Composable
private fun ToolEnabledTag(enabled: Boolean) {
    val strings = CoreStrings.current
    Tag(
        text = if (enabled) strings.pluginToolsItemEnabled else strings.pluginToolsItemDisabled,
        color = if (enabled) SemanticColors.current.success.foreground else DzhzTheme.colors.muted,
    )
}

private class MobileInstallFlow(
    val entry: MarketEntry?,
    val source: PluginUpdateSource?,
    val installedVersion: String?,
) {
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
                error = e.message?.takeIf { it.isNotBlank() } ?: fallback
            }
        }
    }
}

@Composable
private fun MobileInstallDialogHost(
    flow: MobileInstallFlow?,
    host: MobilePluginHost,
    onClose: () -> Unit,
) {
    flow ?: return
    val strings = CoreStrings.current
    val common = CommonStrings.current
    val uriHandler = LocalUriHandler.current
    val entry = flow.entry
    val ready = flow.ready
    val manifest = ready?.manifest
    val oldVersion = ready?.oldVersionName ?: flow.installedVersion
    val isUpdate = ready?.isUpdate ?: (oldVersion != null)
    val verb = if (isUpdate) strings.pluginActionUpdate else strings.pluginActionInstall
    val name = manifest?.name ?: entry?.name
    val version = manifest?.version ?: entry?.version
    val type = manifest?.type ?: entry?.type ?: "dex"

    val supportedCaps = host.effectiveSupportedCapabilities(manifest?.capabilityRuntime ?: type)
    val capState = remember(ready, supportedCaps) {
        computeInstallCapabilityState(ready, supportedCaps)
    }
    val consentDecisions = remember(ready, capState.consentTargets) {
        mutableStateMapOf<String, Boolean>().apply {
            capState.consentTargets.forEach { put(it, false) }
        }
    }

    fun dismissIfIdle() {
        if (!flow.committing) {
            cancelInstallFlowIfIdle(flow, host)
            onClose()
        }
    }

    RoundDialog(
        show = true,
        onDismissRequest = ::dismissIfIdle,
        title = strings.pluginInstallDialogTitle(verb),
        allowDismiss = !flow.committing,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (name != null) {
                InstallDialogHeader(
                    name = name,
                    iconName = entry?.iconName.orEmpty(),
                    type = type,
                    author = manifest?.author ?: entry?.author,
                    version = version,
                    oldVersion = oldVersion,
                )
            }

            when {
                flow.error != null -> NoticeBar(text = flow.error.orEmpty(), tone = NoticeTone.Danger)

                flow.committing || ready == null || manifest == null -> InstallDialogProgressRow(
                    committing = flow.committing,
                    hasEntry = entry != null,
                    verb = verb,
                )

                else -> InstallDialogReviewBody(
                    flow = flow,
                    ready = ready,
                    manifest = manifest,
                    entry = entry,
                    isUpdate = isUpdate,
                    capState = capState,
                    consentDecisions = consentDecisions,
                    onOpenUrl = { url -> checkedPluginLink(url)?.let { runCatching { uriHandler.openUri(it) } } },
                )
            }

            if (flow.error != null) {
                DialogButtons(
                    confirm = common.close,
                    onConfirm = ::dismissIfIdle,
                    enabled = !flow.committing,
                )
            } else {
                DialogButtons(
                    confirm = verb,
                    onConfirm = {
                        val pending = ready ?: return@DialogButtons
                        if (flow.ready !== pending || flow.committing || !capState.canInstall(consentDecisions)) {
                            return@DialogButtons
                        }
                        val (granted, denied) = computeInstallCapabilityDecisions(
                            capState = capState,
                            consentDecisions = consentDecisions,
                        )
                        commitInstallFlow(
                            flow = flow,
                            pending = pending,
                            granted = granted,
                            denied = denied,
                            host = host,
                            webUiHint = strings.pluginWebuiEnableHint,
                            fallbackError = strings.pluginInstallFailed,
                            formatInstalledToast = { pluginName -> strings.pluginInstalledToast(verb, pluginName) },
                            onClose = onClose,
                        )
                    },
                    cancel = common.cancel,
                    onCancel = ::dismissIfIdle,
                    enabled = ready != null && !flow.committing && capState.canInstall(consentDecisions),
                )
            }
        }
    }
}

internal data class InstallCapabilityState(
    val missingRequired: List<String> = emptyList(),
    val degradedOptional: List<String> = emptyList(),
    val granted: Set<String> = emptySet(),
    val denied: Set<String> = emptySet(),
    val consentTargets: List<String> = emptyList(),
    val requiredConsent: Set<String> = emptySet(),
) {
    fun canInstall(decisions: Map<String, Boolean>): Boolean =
        missingRequired.isEmpty() && requiredConsent.all { decisions[it] == true }
}

internal fun computeInstallCapabilityState(
    ready: PluginInstallReview?,
    supportedCaps: Set<String>,
): InstallCapabilityState {
    if (ready == null) return InstallCapabilityState()
    // An empty set is authoritative for runtimes without a capability bridge.
    val declared = ready.manifest.requiredCapabilities + ready.manifest.optionalCapabilities
    val available = declared.map(PluginCapabilityMatrix::canonicalId).intersect(supportedCaps)
    val optional = ready.manifest.optionalCapabilities.map(PluginCapabilityMatrix::canonicalId).toSet()
    val needsDecision = available.filterTo(mutableSetOf()) { id ->
        id in PluginCapabilityMatrix.CONSENT_CAPABILITY_IDS ||
            (id in optional && PluginCapabilityMatrix.specOf(id)?.auth != CapabilityAuthPolicy.IMPLICIT_CORE)
    }
    val previous = ready.previousRecord?.takeIf {
        it.manifest.type == ready.manifest.type && it.manifest.jsRuntime == ready.manifest.jsRuntime
    }
    val denied = previous?.deniedCapabilities.orEmpty().map(PluginCapabilityMatrix::canonicalId).intersect(available)
    val kept = previous?.grantedCapabilities.orEmpty().map(PluginCapabilityMatrix::canonicalId).intersect(available)
    val granted = (available - needsDecision + kept) - denied
    // An optional permission might now be mandatory. A previous declaration is not a grant.
    val requiredConsent = ready.manifest.missingRequiredConsent(granted, denied).intersect(available)
    return InstallCapabilityState(
        missingRequired = ready.missingRequiredCapabilities(supportedCaps),
        degradedOptional = ready.degradedOptionalCapabilities(supportedCaps),
        granted = granted,
        denied = denied - requiredConsent,
        requiredConsent = requiredConsent,
        consentTargets = (requiredConsent + (needsDecision - granted - denied)).toList(),
    )
}

@Composable
private fun InstallDialogHeader(
    name: String,
    iconName: String,
    type: String,
    author: String?,
    version: String?,
    oldVersion: String?,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        PluginIconTile(name, iconName, type, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = name,
                    style = DzhzTheme.type.body,
                    fontWeight = FontWeight.SemiBold,
                    color = DzhzTheme.colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                PluginTypeBadge(type)
            }
            Text(
                text = listOfNotNull(
                    author?.takeIf { it.isNotBlank() },
                    version?.takeIf { it.isNotBlank() }?.let {
                        if (oldVersion != null) "v$oldVersion -> v$it" else "v$it"
                    },
                ).joinToString(" · "),
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun InstallDialogProgressRow(
    committing: Boolean,
    hasEntry: Boolean,
    verb: String,
) {
    val strings = CoreStrings.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LoadingArc(size = 20.dp, color = DzhzTheme.colors.accent)
        Text(
            text = when {
                committing -> strings.pluginInstallCommitting(verb)
                hasEntry -> strings.pluginInstallVerifying
                else -> strings.pluginInstallReading
            },
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
    }
}

@Composable
private fun InstallDialogReviewBody(
    flow: MobileInstallFlow,
    ready: PluginInstallReview,
    manifest: PluginManifest,
    entry: MarketEntry?,
    isUpdate: Boolean,
    capState: InstallCapabilityState,
    consentDecisions: MutableMap<String, Boolean>,
    onOpenUrl: (String) -> Unit,
) {
    val strings = CoreStrings.current
    val common = CommonStrings.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        manifest.summary.takeIf { it.isNotBlank() }?.let {
            Text(text = it, style = DzhzTheme.type.small, color = DzhzTheme.colors.ink)
        }

        val sourceLabel = when (val src = flow.source) {
            PluginUpdateSource.Market -> strings.pluginSourceMarket
            is PluginUpdateSource.RepoSubscription -> strings.pluginSourceRepo(src.canonicalUrl)
            null -> strings.pluginSourceLocal
        }
        Text(
            text = strings.pluginInstallSourceLabel(sourceLabel),
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )

        if (capState.missingRequired.isNotEmpty()) {
            NoticeBar(
                text = strings.pluginInstallMissingRequired(capState.missingRequired.joinToString(common.listSeparator)),
                tone = NoticeTone.Danger,
            )
        }
        if (capState.degradedOptional.isNotEmpty()) {
            NoticeBar(
                text = strings.pluginInstallDegradedOptional(capState.degradedOptional.joinToString(common.listSeparator)),
                tone = NoticeTone.Warning,
            )
        }

        if (ready.isUpdate && capState.consentTargets.any { it in PluginCapabilityMatrix.SENSITIVE_CAPABILITY_IDS }) {
            NoticeBar(
                text = strings.pluginInstallNewSensitiveTitle,
                tone = NoticeTone.Warning,
            )
        }

        InstallDialogConsentSection(
            manifest = manifest,
            consentTargets = capState.consentTargets,
            consentDecisions = consentDecisions,
        )

        val catalogUrl = PluginCatalogSettings.url
        if (flow.source == PluginUpdateSource.Market && !manifest.isWeb &&
            catalogUrl != PluginCatalogSettings.DEFAULT_INDEX_URL
        ) {
            NoticeBar(
                text = strings.pluginInstallThirdPartyWarn(urlHostOf(catalogUrl)),
                tone = NoticeTone.Danger,
            )
        }

        InstallDialogNotesSection(
            notes = entry?.notes?.takeIf { it.isNotBlank() },
            notesUrl = entry?.notesUrl?.takeIf { it.isNotBlank() },
            isUpdate = isUpdate,
            onOpenUrl = onOpenUrl,
        )
    }
}

@Composable
private fun InstallDialogConsentSection(
    manifest: PluginManifest,
    consentTargets: List<String>,
    consentDecisions: MutableMap<String, Boolean>,
) {
    if (consentTargets.isEmpty()) return
    val strings = CoreStrings.current
    Text(
        text = strings.pluginInstallSensitiveGroup,
        style = DzhzTheme.type.small,
        fontWeight = FontWeight.Medium,
        color = DzhzTheme.colors.ink,
    )
    val requiredSet = manifest.requiredCapabilities.map(PluginCapabilityMatrix::canonicalId).toSet()
    consentTargets.forEach { capId ->
        val isReq = capId in requiredSet
        val spec = PluginCapabilityMatrix.specOf(capId)
        val labelSuffix = if (isReq) strings.pluginInstallCapRequiredTag else strings.pluginInstallCapOptionalTag
        SwitchPreference(
            title = "$capId ($labelSuffix)",
            summary = spec?.notes?.takeIf { it.isNotBlank() } ?: strings.pluginInstallSensitiveSummary,
            checked = consentDecisions[capId] == true,
            onCheckedChange = { checked -> consentDecisions[capId] = checked },
        )
    }
}

@Composable
private fun InstallDialogNotesSection(
    notes: String?,
    notesUrl: String?,
    isUpdate: Boolean,
    onOpenUrl: (String) -> Unit,
) {
    if (notes == null && notesUrl == null) return
    val strings = CoreStrings.current
    Text(
        text = if (isUpdate) strings.pluginInstallNotesNew else strings.pluginInstallNotesDesc,
        style = DzhzTheme.type.small,
        fontWeight = FontWeight.Medium,
        color = DzhzTheme.colors.ink,
    )
    notes?.let { Text(text = it, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted) }
    notesUrl?.let { url ->
        TextLink(
            text = strings.pluginViewSource,
            onClick = { onOpenUrl(url) },
            chevron = true,
        )
    }
}

internal fun computeInstallCapabilityDecisions(
    capState: InstallCapabilityState,
    consentDecisions: Map<String, Boolean>,
): Pair<List<String>, List<String>> {
    val (accepted, rejected) = capState.consentTargets.partition { consentDecisions[it] == true }
    return (capState.granted + accepted).toList() to (capState.denied + rejected).toList()
}

private fun isPlaceholderSubscriptionSource(
    host: MobilePluginHost,
    source: PluginUpdateSource?,
): Boolean {
    val repoSource = source as? PluginUpdateSource.RepoSubscription ?: return false
    return host.subscriptionStore?.subscriptions()
        ?.firstOrNull { it.id == repoSource.subscriptionId }
        ?.usesPlaceholderId == true
}

private fun commitInstallFlow(
    flow: MobileInstallFlow,
    pending: PluginInstallReview,
    granted: List<String>,
    denied: List<String>,
    host: MobilePluginHost,
    webUiHint: String,
    fallbackError: String,
    formatInstalledToast: (String) -> String,
    onClose: () -> Unit,
) {
    val committedSource = flow.source
    val sourceWire = updateSourceWireValue(
        committedSource,
        pending.previousRecord?.updateSource.orEmpty(),
    )
    flow.committing = true
    host.work.launch {
        val result = try {
            val outcome = commitPluginInstallAndBindSource(
                commit = { host.commitWithCapabilities(pending, granted, denied, sourceWire) },
                bindSource = committedSource?.let { src ->
                    host.subscriptionStore?.let { store ->
                        { store.bindPluginSource(pending.manifest.id, src) }
                    }
                },
            )
            if (committedSource is PluginUpdateSource.RepoSubscription) {
                if (outcome.sourceBindWarning == null) {
                    PluginPendingRebinds.clear(committedSource.subscriptionId)
                } else {
                    PluginPendingRebinds.record(committedSource.subscriptionId, pending.manifest.id)
                }
            }
            runCatching { host.refresh() }
            Result.success(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        withContext(Dispatchers.Main.immediate) {
            flow.committing = false
            result
                .onSuccess { outcome ->
                    onClose()
                    val hint = if (pending.manifest.isWebUi && !pending.isUpdate) webUiHint else ""
                    val bindWarn = if (outcome.sourceBindWarning != null) CoreStrings.current.pluginSourceBindFailed else ""
                    showBriefMessage(formatInstalledToast(pending.manifest.name) + hint + bindWarn)
                }
                .onFailure { err ->
                    flow.ready = null
                    flow.error = err.message?.takeIf { it.isNotBlank() } ?: fallbackError
                }
        }
    }
}
