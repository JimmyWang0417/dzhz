package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.util.formatByteSize
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.lists.SmallTitle
import androidx.compose.ui.unit.DpSize
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.page.AppTabPager
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.PreferenceSpec
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.lists.SettingsIcon
import io.github.dzhz.ui.page.DockedPageTabs
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.glassSource
import io.github.dzhz.ui.glass.glassTop
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.reportScrollToTopBar
import io.github.dzhz.ui.glass.tabContentPadding
import io.github.dzhz.ui.glass.withoutTop
import androidx.compose.ui.platform.LocalUriHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import kotlinx.serialization.json.JsonObject
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import io.github.dzhz.ui.fields.TextField
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import io.github.dzhz.ui.glass.toPaddingValues
import com.xjtu.toolbox.nav.AppRoute

@Composable
fun MobilePluginManagement(
    route: AppRoute,
    manager: MobilePluginHost,
    onBack: () -> Unit,
    navigate: (AppRoute.PluginDetail) -> Unit,
    demo: Boolean = false,
) {
    when (route) {
        AppRoute.Plugins -> MobilePluginsPage(manager, onBack, { navigate(AppRoute.PluginDetail(it)) }, demo)
        is AppRoute.PluginDetail -> androidx.compose.runtime.key(route.pluginId) {
            MobilePluginDetailScreen(manager, route.pluginId, onBack, demo)
        }
        else -> error("Expected a plugin management route")
    }
}

/**
 * 设置 → 插件：上面一条窄 navbar 分「已安装 / 在线市场」，右上角是插件设置。
 *
 * 列表页只回答「装了什么、是什么类型、能不能用」；开关和卸载都收进详情页，
 * 免得装几个插件就是一整面开关墙。[demo] 为 true 时用假数据，方便看版式。
 */
@Composable
fun MobilePluginsPage(
    manager: MobilePluginHost,
    onBack: () -> Unit,
    onOpenDetail: (String) -> Unit,
    demo: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var install by remember { mutableStateOf<InstallFlow?>(null) }
    // 市场页打开过才组合，之后一直留着，来回切不重建
    var marketOpened by rememberSaveable { mutableStateOf(false) }
    if (tab == 1) marketOpened = true
    var showSettings by remember { mutableStateOf(false) }
    var settingsRevision by remember { mutableIntStateOf(0) }

    val records = if (demo) demoRecords() else manager.records
    val broken = if (demo) DemoBrokenIds else manager.brokenIds

    val picker = manager.rememberPicker { inspect ->
        install = InstallFlow(entry = null, installedVersion = null).also { flow ->
            flow.prepare(scope, CoreStrings.current.pluginReadFailed, inspect)
        }
    }

    if (!demo) LaunchedEffect(Unit) { manager.refresh() }
    // 校验好了却没确认就离开：暂存的包删掉（正在落盘的不动）
    val currentInstall by rememberUpdatedState(install)
    DisposableEffect(Unit) {
        onDispose { currentInstall?.let { f -> if (!f.committing) { f.job?.cancel(); f.ready?.let(manager::cancel) } } }
    }

    // ── 列表页 ────────────────────────────────────────────────────────────
    PageScaffold(
        title = CoreStrings.current.routeTitlePlugins,
        onBack = onBack,
        actions = {
            GlassToolbarActionButton(onClick = { showSettings = true }) {
                Icon(Icons.Default.Tune, contentDescription = CoreStrings.current.pluginSettingsLink)
            }
        },
        bottomContent = {
            DockedPageTabs(
                tabs = listOf(CoreStrings.current.pluginsTabInstalled, CoreStrings.current.pluginsTabMarket),
                selectedTabIndex = tab,
                onTabSelected = { tab = it },
            )
        },
        scrollBehavior = scrollBehavior,
    ) { page ->

        // 用翻页器而不是 AnimatedContent：两页各自保留滚动状态，切换时顶栏
        // 和右上角按钮不会跟着内容重建（消息界面也是这套）。左右滑关掉——市场里有横滑的精选行。
        // 采样源只能挂一个节点，所以挂在翻页器上：两页各挂一次会互相覆盖画面（#714）
        AppTabPager(
            pageCount = 2,
            selectedTabIndex = tab,
            onTabSelected = { tab = it },
            modifier = Modifier
                .fillMaxSize()

                ,
            swipeEnabled = false,
            keepNeighbors = true,
        ) { current ->
        if (current == 0) {
            val listState = rememberLazyListState()
            ReportScrollPosition(listState, scrollBehavior)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = tabContentPadding(PaddingValues(top = page.top, bottom = 24.dp)),
            ) {
                if (records.isEmpty()) {
                    item(key = "empty") {
                        Column(Modifier.animateItem().fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            EmptyState(
                                title = CoreStrings.current.mobilePluginsPageNoPluginsInstalled,
                                subtitle = CoreStrings.current.pluginsEmptyInstalledSub,
                            )
                            Row {
                                TextLink(text = CoreStrings.current.pluginsGoMarket, onClick = { tab = 1 })
                                TextLink(
                                    text = CoreStrings.current.pluginsInstallFromFile,
                                    onClick = { picker() },
                                )
                            }
                        }
                    }
                } else {
                    itemsIndexed(records, key = { _, it -> it.id }) { index, record ->
                        PluginRow(
                            record = record,
                            broken = record.id in broken,
                            onClick = { onOpenDetail(record.id) },
                            modifier = Modifier
                                .animateItem()
                                .enterOnce()
                                .padding(horizontal = 16.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        } else if (marketOpened) {
            MarketTab(
                cached = manager::cached,
                loadCatalog = { manager.load(it) },
                formatCount = manager::formatCount,
                demo = demo,
                installed = records.associate { it.id to it.versionCode },
                settingsRevision = settingsRevision,
                onOpenSettings = { showSettings = true },
                // 点条目一律进详情页：先看介绍和说明，再在那里安装 / 更新
                onOpenEntry = { entry -> onOpenDetail(entry.id) },
                modifier = Modifier.fillMaxSize(),
                glassTop = page.top,
                scrollBehavior = scrollBehavior,
            )
        }
        }

        if (showSettings) {
            SettingsSheet(
                manager = manager,
                demo = demo,
                onDismiss = {
                    showSettings = false
                    // 索引地址、Wi-Fi 开关可能改了，市场重拉一次
                    settingsRevision++
                },
                onInstallFromFile = {
                    showSettings = false
                    picker()
                },
            )
        }

        InstallHost(install, manager) { install = null }
    }
}

/** 从市场装或更新 [entry]：点下去就弹窗，边下载校验边看版本和更新说明；验过签才能确认。 */
private fun marketInstall(
    scope: CoroutineScope,
    manager: MobilePluginHost,
    entry: MarketEntry,
    installedVersion: String?,
): InstallFlow = InstallFlow(entry, installedVersion).also { flow ->
    flow.prepare(scope, CoreStrings.current.pluginsDownloadFailed) { manager.inspectMarket(entry) }
}

/** 安装 / 更新弹窗与确认后的落盘：列表页、市场和详情页共用。[onClose] 在装完或取消后调用。 */
@Composable
private fun InstallHost(flow: InstallFlow?, manager: MobilePluginHost, onClose: () -> Unit) {
    flow ?: return
    InstallDialog(
        flow = flow,
        onConfirm = { ready ->
            flow.committing = true
            // 挂在 PluginWork 上：装到一半离开这一页也要装完
            manager.work.launch {
                val result = runCatching { manager.commit(ready) }
                manager.refresh()
                withContext(Dispatchers.Main) {
                    flow.committing = false
                    result
                        .onSuccess {
                            onClose()
                            showBriefMessage(CoreStrings.current.pluginsInstalledToast(if (ready.isUpdate) CoreStrings.current.pluginsActionUpdate else CoreStrings.current.pluginsActionInstall, ready.manifest.name) +
                                if (ready.manifest.isWebUi && !ready.isUpdate) CoreStrings.current.pluginsWebuiEnableHint else "")
                        }
                        .onFailure {
                            flow.ready = null
                            flow.error = it.message ?: CoreStrings.current.pluginsInstallFailed
                        }
                }
            }
        },
        onDismiss = {
            if (!flow.committing) {
                flow.job?.cancel()
                flow.ready?.let(manager::cancel)
                onClose()
            }
        },
    )
}

/** 一次安装 / 更新：先取包校验（[ready] 为空时在进行），用户确认后落盘。[entry] 为空表示从文件安装。 */
/** [installedVersion]：从市场更新时已装的版本，下载校验期间弹窗就按「更新」显示；从文件装时校验后才知道。 */
private class InstallFlow(val entry: MarketEntry?, val installedVersion: String?) {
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

@Composable
private fun InstallDialog(flow: InstallFlow, onConfirm: (PluginInstallReview) -> Unit, onDismiss: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    val entry = flow.entry
    val ready = flow.ready
    val manifest = ready?.manifest
    val old = ready?.oldVersionName ?: flow.installedVersion
    val verb = if (old != null) CoreStrings.current.pluginsActionUpdate else CoreStrings.current.pluginsActionInstall
    val name = manifest?.name ?: entry?.name
    val version = manifest?.version ?: entry?.version
    val isWeb = manifest?.isWeb ?: entry?.isWeb ?: false
    val isWebUi = manifest?.isWebUi ?: entry?.isWebUi ?: false
    OverlayDialog(show = true, title = CoreStrings.current.pluginsSheetTitle(verb), onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // 装的是谁：图标、名字与类型、作者与版本（更新时写从哪版到哪版）
            if (name != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PluginTile(name, entry?.iconName.orEmpty(), isWeb, isWebUi, 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = name,
                                style = MiuixTheme.textStyles.body1,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(6.dp))
                            TypeBadge(isWeb = isWeb, isWebUi = isWebUi)
                        }
                        Text(
                            text = listOfNotNull(
                                (manifest?.author ?: entry?.author)?.takeIf { it.isNotBlank() },
                                version?.let { if (old != null) "v$old → v$it" else "v$it" },
                            ).joinToString(" · "),
                            style = MiuixTheme.textStyles.footnote1,
                            color = cs.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            when {
                flow.error != null -> Callout(flow.error.orEmpty(), cs.error)
                flow.committing || manifest == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    io.github.dzhz.ui.feedback.ThemedLoader(Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = when {
                            flow.committing -> CoreStrings.current.pluginsCommitting(verb)
                            entry != null -> CoreStrings.current.pluginsDownloadingVerifying + if (entry.size > 0) "（${formatByteSize(entry.size)}）…" else "…"
                            else -> CoreStrings.current.pluginsReadingVerifying
                        },
                        style = MiuixTheme.textStyles.footnote1,
                        color = cs.onSurfaceVariantSummary,
                    )
                }
                else -> {
                    // 校验过的包里实际写着什么：简介、能碰什么（更新时标出这次新增的）
                    manifest.summary.takeIf { it.isNotBlank() }?.let {
                        Text(text = it, style = MiuixTheme.textStyles.body2, color = cs.onSurface)
                    }
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(text = CoreStrings.current.pluginsAccessVerified, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, color = cs.onSurface)
                        accessLines(manifest, ready.previousRecord?.manifest).forEach { line ->
                            Column {
                                Text(
                                    text = if (line.added) CoreStrings.current.pluginsAccessAdded(line.title) else line.title,
                                    style = MiuixTheme.textStyles.footnote1,
                                    fontWeight = FontWeight.Medium,
                                    color = if (line.added) cs.primary else cs.onSurface,
                                )
                                Text(text = line.detail, style = MiuixTheme.textStyles.footnote2, color = cs.onSurfaceVariantSummary)
                            }
                        }
                    }
                    // 风险说明放进提示框：dex 与 App 同权限，红色；web 与网页扩展灰色
                    Callout(
                        text = if (manifest.isWebUi) webUiInstallNotice(ready.startsEnabled) else pluginInstallSecurityNotice(manifest.isWeb),
                        color = if (manifest.isWeb) cs.onSurfaceVariantSummary else cs.error,
                    )
                    // 市场地址用户可改：不是官方目录时，dex 插件的信任就落在那个第三方目录上，明说
                    val catalog = remember { PluginCatalogSettings.url }
                    if (entry != null && !manifest.isWeb && catalog != PluginCatalogSettings.DEFAULT_INDEX_URL) {
                        Callout(
                            text = CoreStrings.current.mobilePluginsPagePluginComesThirdPartyCatalog(catalog.substringAfter("://").substringBefore('/')) +
                                CoreStrings.current.mobilePluginsPageOnceInstalledCanAccessAccount,
                            color = cs.error,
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
                    Text(text = if (old != null) CoreStrings.current.pluginsWhatsNew else CoreStrings.current.pluginsDescription, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, color = cs.onSurface)
                    notes?.let { Text(text = it, style = MiuixTheme.textStyles.footnote1, color = cs.onSurfaceVariantSummary) }
                    notesUrl?.let { url ->
                        val uriHandler = LocalUriHandler.current
                        TextLink(text = CoreStrings.current.pluginsViewSource, onClick = { runCatching { uriHandler.openUri(url) } }, chevron = true)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                TextButton(
                    text = if (flow.error != null) CoreStrings.current.close else CoreStrings.current.cancel,
                    onClick = onDismiss,
                    enabled = !flow.committing,
                    modifier = Modifier.weight(1f),
                )
                if (flow.error == null) {
                    Spacer(Modifier.width(20.dp))
                    TextButton(
                        text = verb,
                        onClick = { ready?.let(onConfirm) },
                        enabled = ready != null && !flow.committing,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        }
    }
}

/** 弹窗里一段带底色的提示：颜色既是字色，也按它淡淡铺底。 */
@Composable
private fun Callout(text: String, color: Color) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1,
        color = color,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = 0.08f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

fun webUiInstallNotice(startsEnabled: Boolean): String = if (startsEnabled) {
    CoreStrings.current.mobilePluginsPageExtensionRunsScriptsCampusRunning +
        CoreStrings.current.mobilePluginsPageUpdateChangesEnabledExtensionScript +
        CoreStrings.current.mobilePluginsPageOnlyUpdateTrustedSources
} else {
    CoreStrings.current.mobilePluginsPageExtensionRunsScriptsCampusRunning +
        CoreStrings.current.mobilePluginsPageDisabledDefaultAfterInstallationUpdate
}

fun pluginInstallSecurityNotice(isWeb: Boolean): String = if (isWeb) {
    CoreStrings.current.pluginsWebWarning
} else {
    CoreStrings.current.mobilePluginsPageWarningDexPluginsRunApp +
        CoreStrings.current.mobilePluginsPagePublicApisSettingsDoNot
}

/** 作者头像：清单里有 `authorAvatar` 就画包内那张图，没有就用名字首字画个圆。 */
@Composable
private fun AuthorAvatar(record: PluginRecord, host: MobilePluginHost?) {
    val name = record.manifest.author
    val initial = name.trim().take(1).ifBlank { "?" }
    val bitmap = remember(record.id, record.versionCode) {
        val path = record.manifest.authorAvatar
        if (path.isBlank()) {
            null
        } else {
            runCatching { host?.avatar(record, path) }.getOrNull()
        }
    }
    Box(
        Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Text(
                text = initial,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.primary,
            )
        }
    }
}

/** 插件类型图例：放在插件设置里，每个徽章一行说明。 */
@Composable
private fun TypeLegend() {
    Column(
        Modifier.padding(
            horizontal = PreferenceSpec.rowPaddingHorizontal,
            vertical = PreferenceSpec.rowPaddingVertical + 4.dp,
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(isWeb = true)
            Spacer(Modifier.width(8.dp))
            Text(
                text = CoreStrings.current.pluginsTypeWebBadge,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(isWeb = false)
            Spacer(Modifier.width(8.dp))
            Text(
                text = CoreStrings.current.pluginsTypeDexBadge,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = CoreStrings.current.pluginsTypeDexWarn,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(isWeb = false, isWebUi = true)
            Spacer(Modifier.width(8.dp))
            Text(
                text = CoreStrings.current.pluginsTypeWebuiBadge,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

/** 列表里的一项：名字 + 版本 / 徽章 + 状态 / 三行简介。 */
@Composable
private fun PluginRow(
    record: PluginRecord,
    broken: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = when {
        broken -> CoreStrings.current.pluginsStatusBroken
        !record.enabled -> CoreStrings.current.pluginsStatusDisabled
        record.toolsEnabled -> CoreStrings.current.pluginsStatusEnabledTools
        else -> CoreStrings.current.pluginsStatusEnabled
    }
    // 停用的插件标题置灰加删除线，扫一眼就知道它现在不工作
    val dimmed = !record.enabled
    PressCard(onClick = onClick, modifier = modifier.fillMaxWidth(), zoomTo = AppRoute.PluginDetail(record.id).id) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = record.manifest.name,
                    style = MiuixTheme.textStyles.title3,
                    color = if (dimmed) {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                    } else {
                        MiuixTheme.colorScheme.onSurface
                    },
                    textDecoration = if (dimmed) TextDecoration.LineThrough else null,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = record.versionName.ifBlank { "v${record.versionCode}" },
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TypeBadge(isWeb = record.manifest.isWeb, isWebUi = record.manifest.isWebUi)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = status,
                    style = MiuixTheme.textStyles.footnote2,
                    color = if (broken) {
                        MiuixTheme.colorScheme.error
                    } else {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                    },
                )
                // web 插件开着 VPN 时提醒一句（插件整体停用就不加）
                if (record.manifest.isWeb && record.enabled && !broken && record.webVpnEnabled()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = CoreStrings.current.pluginsViaWebvpnDot,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                }
                if (record.manifest.author.isNotBlank()) {
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = record.manifest.author,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        // 占满剩余宽度 + 文本右对齐，作者才靠到卡片右边
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (record.manifest.summary.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = record.manifest.summary,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (record.manifest.tools.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = CoreStrings.current.pluginsToolsCount(record.enabledToolCount(), record.manifest.tools.size),
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

// ── 设置 ────────────────────────────────────────────────────────────────────

@Composable
private fun SettingsSheet(manager: MobilePluginHost, demo: Boolean, onDismiss: () -> Unit, onInstallFromFile: () -> Unit) {
    var indexUrl by remember { mutableStateOf(PluginCatalogSettings.url) }
    fun setIndexUrl(url: String) {
        indexUrl = url
        if (!demo) PluginCatalogSettings.url = url
    }

    OverlayBottomSheet(
        show = true,
        title = CoreStrings.current.pluginSettingsLink,
        // 默认左右 24dp 再叠卡片的 16dp 会和各行自己的边距错开；去掉这一层，全按设置卡片的边距排（同首页设置抽屉）
        insideMargin = DpSize(0.dp, 0.dp),
        backgroundColor = MiuixTheme.colorScheme.surface,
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
            SmallTitle(CoreStrings.current.pluginsTabMarket)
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
                        label = CoreStrings.current.pluginsSettingsIndexUrl,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = CoreStrings.current.mobilePluginsPageMarketplaceLoadsItsPluginList,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                ArrowPreference(
                    title = CoreStrings.current.pluginsSettingsResetMarket,
                    onClick = { setIndexUrl(PluginCatalogSettings.DEFAULT_INDEX_URL) },
                    enabled = indexUrl != PluginCatalogSettings.DEFAULT_INDEX_URL,
                )
            }
            SmallTitle(CoreStrings.current.pluginsSettingsInstallGroup)
            SettingsCard {
                ArrowPreference(
                    title = CoreStrings.current.pluginsSettingsInstallFileTitle,
                    summary = CoreStrings.current.pluginsSettingsInstallFileSub,
                    onClick = onInstallFromFile,
                )
                ArrowPreference(
                    title = CoreStrings.current.pluginsSettingsClearCacheTitle,
                    summary = CoreStrings.current.mobilePluginsPageDeleteTemporaryFilesOnlyKeep,
                    onClick = {
                        val removed = manager.clearTemporaryPackages()
                        showBriefMessage(if (removed > 0) CoreStrings.current.pluginsSettingsCacheRemoved(removed) else CoreStrings.current.pluginsSettingsCacheEmpty)
                    },
                )
            }
            SmallTitle(CoreStrings.current.pluginsSettingsTypesGroup)
            SettingsCard { TypeLegend() }
        }
    }
}

/**
 * 插件详情单独一页（路由 `AppRoute.PluginDetail`）：装了的和市场里还没装的都走这一页。
 *
 * 列表和详情必须是两个路由类型：miuix-nav 按类型复用 entry，
 * 用同一个类的参数区分列表/详情的话，第二条路由会显示成第一条的内容。
 */
@Composable
fun MobilePluginDetailScreen(
    manager: MobilePluginHost,
    pluginId: String,
    onBack: () -> Unit,
    demo: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()

    val records = if (demo) demoRecords() else manager.records
    val broken = if (demo) DemoBrokenIds else manager.brokenIds
    // 冷启动深链进来时列表还没读完：读完之前是「加载中」，不能说插件不在
    var loaded by remember { mutableStateOf(demo || records.isNotEmpty()) }
    if (!demo) LaunchedEffect(Unit) {
        manager.refresh()
        loaded = true
    }
    // 市场里的这一条：没装时整页靠它，装了时提供新版本、版本说明与图标
    var market by remember {
        mutableStateOf(
            if (demo) demoMarket().firstOrNull { it.id == pluginId }
            else manager.cached(PluginCatalogSettings.url)?.entries?.firstOrNull { it.id == pluginId },
        )
    }
    var marketLoaded by remember { mutableStateOf(demo || market != null) }
    if (!demo) LaunchedEffect(pluginId) {
        runCatching { manager.load(force = false) }.getOrNull()
            ?.let { result -> market = result.index.entries.firstOrNull { it.id == pluginId } }
        marketLoaded = true
    }
    var install by remember { mutableStateOf<InstallFlow?>(null) }
    // 卸载期间记录会先从列表里消失：留着最后一份，直到返回
    var uninstalling by remember { mutableStateOf(false) }
    val lastRecord = remember { arrayOfNulls<PluginRecord>(1) }
    val live = records.firstOrNull { it.id == pluginId }
    if (live != null) lastRecord[0] = live
    val record = live ?: lastRecord[0].takeIf { uninstalling }
    // 卸载结束时用户可能已经先返回了：那时再 onBack 会把上一页也弹掉
    val onScreen = remember { booleanArrayOf(true) }
    val currentInstall by rememberUpdatedState(install)
    DisposableEffect(Unit) {
        onDispose {
            onScreen[0] = false
            // 校验好了却没确认就离开：暂存的包删掉（正在落盘的不动）
            currentInstall?.let { f -> if (!f.committing) { f.job?.cancel(); f.ready?.let(manager::cancel) } }
        }
    }

    if (record == null && market == null) {
        PageScaffold(title = CoreStrings.current.routeTitlePlugins, onBack = onBack, scrollBehavior = scrollBehavior) { page ->
            Box(Modifier.fillMaxSize().padding(page.toPaddingValues()), contentAlignment = Alignment.Center) {
                if (loaded && marketLoaded) {
                    EmptyState(title = CoreStrings.current.pluginsNotFoundTitle, subtitle = CoreStrings.current.pluginsNotFoundSub)
                } else {
                    io.github.dzhz.ui.feedback.LoadingState()
                }
            }
        }
        return
    }

    DetailPage(
        host = manager,
        record = record,
        market = market,
        broken = record != null && record.id in broken,
        installedSize = record?.let { rememberInstalledSize(manager, it, demo) },
        uninstalling = uninstalling,
        onBack = onBack,
        onOpenPage = { pageId ->
            val r = record ?: return@DetailPage
            manager.open(if (r.manifest.isWeb) AppRoute.PluginWeb(r.id) else AppRoute.Plugin(r.id, pageId))
        },
        onToggleEnabled = { on -> if (!demo && record != null) manager.setEnabled(record.id, on) },
        onToggleVpn = { on ->
            if (!demo && record != null) scope.launch {
                runCatching { manager.setVpnEnabled(record.id, on) }
                    .onFailure { showBriefMessage(it.message ?: CoreStrings.current.pluginsWebvpnSaveFailed) }
            }
        },
        onOpenTools = { record?.let { manager.open(AppRoute.PluginTools(it.id)) } },
        onInstall = { entry ->
            when {
                demo -> showBriefMessage(CoreStrings.current.pluginsDemoNoDownload)
                manager.unsupportedReason(entry) != null -> showBriefMessage(manager.unsupportedReason(entry).orEmpty())
                entry.minAppVersionCode > manager.hostVersion ->
                    showBriefMessage(CoreStrings.current.pluginsNeedAppUpdate(entry.name))
                install == null -> install = marketInstall(scope, manager, entry, record?.versionName?.ifBlank { "${record.versionCode}" })
            }
        },
        onUninstall = {
            val r = record ?: return@DetailPage
            if (demo) {
                onBack()
            } else {
                uninstalling = true
                // 挂在 PluginWork 上：卸载途中离开这一页也要卸完；结果出来再返回，失败要让人看见
                manager.work.launch {
                    // uninstall 自己就更新了列表，不再跟一次 refresh：那一步抛错会被误报成卸载失败
                    val result = runCatching { manager.uninstall(r.id) }
                    withContext(Dispatchers.Main) {
                        result
                            .onSuccess {
                                showBriefMessage(CoreStrings.current.pluginsUninstalledToast(r.manifest.name))
                                if (onScreen[0]) onBack()
                            }
                            .onFailure {
                                uninstalling = false
                                showBriefMessage(it.message ?: CoreStrings.current.pluginsUninstallFailed)
                            }
                    }
                }
            }
        },
        // 弹窗挂进详情页自己的 Scaffold 内容里（见 DetailPage 末尾那段说明）
        dialogs = { InstallHost(install, manager) { install = null } },
    )
}

/** 包目录占用的空间（字节）；读不到为 null。 */
@Composable
private fun rememberInstalledSize(manager: MobilePluginHost, record: PluginRecord, demo: Boolean): Long? {
    var size by remember(record.id, record.versionCode) { mutableStateOf<Long?>(null) }
    if (!demo) LaunchedEffect(record.id, record.versionCode) {
        size = manager.installedSize(record)
    }
    return size
}

/** 分组标题、说明文字对齐卡片里的文字（卡片外边距 + 行内边距 = 32dp），不贴着屏幕边。 */
private val DetailTextInset = PreferenceSpec.cardHorizontalMargin + PreferenceSpec.rowPaddingHorizontal

@Composable
private fun DetailNote(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(horizontal = DetailTextInset, vertical = 6.dp),
    )
}

/** 扩展作用在哪个页面上（清单里的 `webUiTarget`）。 */
private fun webUiTargetTitle(target: String): String = when (target) {
    WEB_UI_SPORTS_RUN -> CoreStrings.current.pluginsWebuiTargetRun
    else -> CoreStrings.current.pluginsWebuiTargetOther
}

/** 访问范围里的一项；[added] = 这次更新新增的（只在更新确认里标）。 */
private data class AccessLine(val title: String, val detail: String, val added: Boolean = false)

/**
 * 清单声明的访问范围：信任判断要看的东西都在这里，详情页和安装确认共用一份。
 * 给了 [previous]（更新前已装的清单）就标出这次新增的页面、工具、站点和统一认证站点。
 */
private fun accessLines(m: PluginManifest, previous: PluginManifest? = null): List<AccessLine> = buildList {
    when {
        m.isWebUi -> add(AccessLine(
            CoreStrings.current.pluginsAccessWebuiTitle(webUiTargetTitle(m.webUiTarget)),
            CoreStrings.current.pluginsAccessWebuiDesc,
            added = previous != null && !previous.isWebUi,
        ))
        m.isWeb -> add(AccessLine(
            CoreStrings.current.pluginsAccessWebTitle,
            CoreStrings.current.pluginsAccessWebDesc +
                when (m.webVpn) {
                    "required" -> CoreStrings.current.pluginsAccessWebVpnReq
                    "off" -> ""
                    else -> CoreStrings.current.pluginsAccessWebVpnOpt
                },
        ))
        else -> add(AccessLine(CoreStrings.current.pluginsAccessNativeTitle, CoreStrings.current.pluginsAccessNativeDesc, added = previous != null && previous.isWeb))
    }
    if (m.pages.isNotEmpty()) {
        val before = previous?.pages?.mapTo(HashSet()) { it.id }
        val fresh = m.pages.filter { before != null && it.id !in before }
        add(AccessLine(
            CoreStrings.current.pluginsAccessPagesCount(m.pages.size),
            m.pages.joinToString("、") { it.title.ifBlank { it.id } } + fresh.takeIf { it.isNotEmpty() }
                ?.joinToString("、", prefix = CoreStrings.current.pluginsAccessAddedPrefix, postfix = "）") { it.title.ifBlank { it.id } }.orEmpty(),
            added = fresh.isNotEmpty(),
        ))
    }
    if (m.tools.isNotEmpty()) {
        val before = previous?.tools?.mapTo(HashSet()) { it.name }
        val fresh = m.tools.filter { before != null && it.name !in before }
        add(AccessLine(
            CoreStrings.current.pluginsAccessToolsCount(m.tools.size),
            m.tools.joinToString("、") { it.name } + fresh.takeIf { it.isNotEmpty() }
                ?.joinToString("、", prefix = CoreStrings.current.pluginsAccessAddedPrefix, postfix = "）") { it.name }.orEmpty(),
            added = fresh.isNotEmpty(),
        ))
    }
    // 站点照清单原样写协议：http 与 https 不能显示成一样
    val origins = m.webOrigins.map { it.removePrefix("https://").trimEnd('/') }
    if (origins.isNotEmpty()) {
        val before = previous?.webOrigins?.mapTo(HashSet()) { it.removePrefix("https://").trimEnd('/') }
        add(AccessLine(
            CoreStrings.current.pluginsAccessOrigins,
            origins.joinToString("、") + if (m.webAllowSubdomains) CoreStrings.current.pluginsAccessSubdomains else "",
            added = before != null && (origins.any { it !in before } || (m.webAllowSubdomains && previous?.webAllowSubdomains == false)),
        ))
    }
    // 统一认证站点按入口主机对上新旧两版：新站点、或同一站点多出来的可请求域名都算新增
    val casBefore = previous?.casSites?.associate { webHostOf(it.entryUrl) to it.domains.toSet() }
    m.casSites.forEach { site ->
        val host = webHostOf(site.entryUrl)
        val oldDomains = casBefore?.get(host)
        add(AccessLine(
            CoreStrings.current.pluginsAccessSsoTitle(host),
            CoreStrings.current.pluginsAccessSsoDesc + site.domains.takeIf { it.isNotEmpty() }?.joinToString("、", prefix = CoreStrings.current.pluginsAccessSsoDomains).orEmpty() +
                if (site.mustUseWebVpn) CoreStrings.current.pluginsAccessSsoVpn else "",
            added = casBefore != null && (oldDomains == null || site.domains.any { it !in oldDomains }),
        ))
    }
}

/**
 * 详情页，从上到下：插件卡（图标、类型、版本、简介）、安装 / 更新、版本说明、开关、页面、访问范围、关于、卸载。
 *
 * [record] 为空 = 市场里还没装的插件：只有插件卡、安装、版本说明、访问范围（安装时校验后显示）与关于。
 * 开关和页面分开放两个卡：一个是「这个插件有没有被允许运行」，一个是「它能从哪里进去」，
 * 混在一起时用户点开关会以为在控制页面。所有文字都在卡片里或对齐卡片内文字，页面上不放裸文字。
 */
@Composable
fun DetailPage(
    host: MobilePluginHost? = null,
    record: PluginRecord?,
    market: MarketEntry?,
    broken: Boolean,
    installedSize: Long?,
    uninstalling: Boolean,
    onBack: () -> Unit,
    onOpenPage: (String) -> Unit,
    onToggleEnabled: suspend (Boolean) -> Unit,
    onToggleVpn: (Boolean) -> Unit,
    onOpenTools: () -> Unit,
    onInstall: (MarketEntry) -> Unit,
    onUninstall: () -> Unit,
    dialogs: @Composable () -> Unit = {},
) {
    val manifest = record?.manifest
    val name = manifest?.name ?: market?.name.orEmpty()
    val isWeb = manifest?.isWeb ?: market?.isWeb ?: false
    val isWebUi = manifest?.isWebUi ?: market?.isWebUi ?: false
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val uriHandler = LocalUriHandler.current
    val scrollState = rememberScrollState()
    var confirm by remember { mutableStateOf(false) }
    var confirmWebUi by remember(record?.id) { mutableStateOf(false) }
    var restartRequired by remember(record?.id) { mutableStateOf(false) }
    var savingEnabled by remember(record?.id) { mutableStateOf(false) }
    var enabledError by remember(record?.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val usable = record != null && record.enabled && !broken
    val target = webUiTargetTitle(manifest?.webUiTarget.orEmpty())
    // 没装：市场这条就是要装的；装了：市场版本更高才算有更新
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
                enabledError = error.message ?: CoreStrings.current.pluginsToggleSaveFailed
            } finally {
                savingEnabled = false
            }
        }
    }

    PageScaffold(
        title = name,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        Column(
            Modifier
                .fillMaxSize()
                // 只在内容真的能滚时才把滚动量报给顶栏：内容不够一屏时上拉只是回弹，不该折叠
                .reportScrollToTopBar(scrollState, scrollBehavior)
                .verticalScroll(scrollState)
                // 卡片自带 16dp 外边距，这一层不再加水平内边距
                .padding(top = page.top + 6.dp, bottom = 24.dp),
        ) {
            // ① 插件卡：图标、类型、版本、状态、简介
            SettingsCard {
                Column(Modifier.padding(PreferenceSpec.rowPaddingHorizontal)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PluginTile(
                            name,
                            market?.iconName ?: manifest?.pages?.firstOrNull()?.icon.orEmpty(),
                            isWeb,
                            isWebUi,
                            52.dp,
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TypeBadge(isWeb = isWeb, isWebUi = isWebUi)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = CoreStrings.current.mobilePluginsPageVersion + (record?.versionName?.ifBlank { "${record.versionCode}" } ?: market?.version.orEmpty()),
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.onSurface,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = when {
                                    record == null -> listOfNotNull(CoreStrings.current.pluginsNotInstalled, market?.size?.takeIf { it > 0 }?.let(::formatByteSize)).joinToString(" · ")
                                    broken -> CoreStrings.current.pluginsBrokenDetail
                                    offer != null -> CoreStrings.current.pluginsNewVersionOffer(offer.version)
                                    !record.enabled -> CoreStrings.current.pluginsStatusDisabled
                                    else -> CoreStrings.current.pluginsStatusEnabled
                                },
                                style = MiuixTheme.textStyles.footnote1,
                                color = when {
                                    broken -> MiuixTheme.colorScheme.error
                                    record != null && offer != null -> MiuixTheme.colorScheme.primary
                                    else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                                },
                            )
                        }
                    }
                    market?.downloadCountLabel { host?.formatCount(it) ?: it.toString() }?.let { label ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = CoreStrings.current.pluginsDownloadsGithubNote(label),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    val summary = manifest?.summary?.ifBlank { null } ?: market?.summary.orEmpty()
                    if (summary.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text(text = summary, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                    market?.tags?.takeIf { it.isNotEmpty() }?.let { tags ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = tags.joinToString("  ") { "#$it" },
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.primary,
                        )
                    }
                }
            }

            // ② 安装 / 更新：就在详情页里装，不用回市场找
            if (offer != null) {
                SettingsCard {
                    ArrowPreference(
                        title = if (record == null) CoreStrings.current.pluginsActionInstall else CoreStrings.current.pluginsUpdateTo(offer.version),
                        summary = when {
                            host?.unsupportedReason(offer) != null -> host.unsupportedReason(offer).orEmpty()
                            offer.minAppVersionCode > (host?.hostVersion ?: 0) -> CoreStrings.current.pluginsUpdateAppFirst
                            else -> CoreStrings.current.mobilePluginsPageDownloadVerifySignatureBeforeConfirm + if (offer.size > 0) "（${formatByteSize(offer.size)}）" else ""
                        },
                        onClick = { onInstall(offer) },
                        enabled = !uninstalling && host?.unsupportedReason(offer) == null,
                    )
                }
            }

            // ③ 版本说明（市场写的；装了且已是最新时就是当前版本的说明）
            val notes = market?.notes?.takeIf { it.isNotBlank() }
            val notesUrl = market?.notesUrl?.takeIf { it.isNotBlank() }
            if (notes != null || notesUrl != null) {
                SmallTitle(if (record != null && offer != null) CoreStrings.current.pluginsNotesNewTitle else CoreStrings.current.pluginsNotesTitle)
                SettingsCard {
                    if (notes != null) {
                        Text(
                            text = notes,
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(PreferenceSpec.rowPaddingHorizontal),
                        )
                    }
                    if (notesUrl != null) {
                        ArrowPreference(title = CoreStrings.current.pluginsViewSource, summary = webHostOf(notesUrl), onClick = { runCatching { uriHandler.openUri(notesUrl) } })
                    }
                }
            }

            if (record != null && manifest != null) {
                // ④ 开关
                SmallTitle(CoreStrings.current.pluginsGroupToggles)
                SettingsCard {
                    SwitchPreference(
                        title = CoreStrings.current.pluginsEnableTitle,
                        summary = when {
                            broken -> CoreStrings.current.pluginsEnableBroken
                            isWebUi -> CoreStrings.current.pluginsEnableWebui
                            else -> CoreStrings.current.pluginsEnableDefault
                        },
                        checked = usable,
                        enabled = !broken && !savingEnabled && !uninstalling,
                        onCheckedChange = { on ->
                            if (on && isWebUi && !record.enabled) confirmWebUi = true else saveEnabled(on)
                        },
                    )
                    // web 插件：VPN 策略为 required / off 时灰掉，但状态照实显示
                    if (isWeb) {
                        SwitchPreference(
                            title = CoreStrings.current.pluginsWebvpnTitle,
                            summary = when (manifest.webVpn) {
                                "required" -> CoreStrings.current.pluginsWebvpnRequired
                                "off" -> CoreStrings.current.pluginsWebvpnOff
                                else -> CoreStrings.current.pluginsWebvpnOpt
                            },
                            checked = record.webVpnEnabled(),
                            enabled = !record.webVpnLocked() && usable,
                            onCheckedChange = onToggleVpn,
                        )
                    }
                    if (manifest.tools.isNotEmpty()) {
                        ArrowPreference(
                            title = CoreStrings.current.pluginAllowAgentTitle,
                            summary = CoreStrings.current.pluginsToolsSummary(record.enabledToolCount(), manifest.tools.size),
                            enabled = usable,
                            onClick = onOpenTools,
                        )
                    }
                }

                // ⑤ 页面
                SmallTitle(if (isWebUi) CoreStrings.current.pluginsGroupTargetPage else CoreStrings.current.pluginsGroupPages)
                SettingsCard {
                    when {
                        isWebUi -> PreferenceItem(title = target, summary = CoreStrings.current.pluginsRunsOnPage(target))
                        isWeb -> ArrowPreference(
                            title = CoreStrings.current.pluginsOpenWeb,
                            summary = buildString {
                                append(webHostOf(manifest.webStartUrl))
                                if (record.webVpnEnabled()) append(CoreStrings.current.mobilePluginsPageViaWebvpn)
                            },
                            enabled = usable,
                            onClick = { onOpenPage("") },
                        )
                        manifest.pages.isEmpty() -> PreferenceItem(title = CoreStrings.current.pluginsNoPagesTitle, summary = CoreStrings.current.pluginsNoPagesSub)
                        else -> manifest.pages.forEach { p ->
                            val icon = remember(p.icon) { p.icon.takeIf { it.isNotBlank() }?.let(com.xjtu.toolbox.home.HomeIcons::semantic) }
                            PreferenceItem(
                                title = p.title.ifBlank { p.id },
                                summary = listOfNotNull(p.group.ifBlank { null }, if (p.shortcut) null else CoreStrings.current.pluginsNotOnHome)
                                    .joinToString(" · ").ifBlank { null },
                                icon = icon?.let { { SettingsIcon(it, typeColor(isWeb, isWebUi)) } },
                                showChevron = true,
                                enabled = usable,
                                onClick = { onOpenPage(p.id) },
                            )
                        }
                    }
                }
                if (!isWebUi && (isWeb || manifest.pages.any { it.shortcut })) {
                    DetailNote(CoreStrings.current.pluginsHomeGroupNote)
                }
            }

            // ⑥ 访问范围：没装时市场目录里没有，下载校验后在安装确认里列出
            SmallTitle(CoreStrings.current.pluginsGroupAccess)
            SettingsCard {
                if (manifest != null) {
                    accessLines(manifest).forEach { PreferenceItem(title = it.title, summary = it.detail) }
                } else {
                    PreferenceItem(
                        title = CoreStrings.current.pluginsAccessOnInstallTitle,
                        summary = CoreStrings.current.pluginsAccessOnInstallSub,
                    )
                }
            }

            // ⑦ 关于
            SmallTitle(CoreStrings.current.pluginsGroupAbout)
            SettingsCard {
                val author = manifest?.author?.ifBlank { null } ?: market?.author?.ifBlank { null }
                val authorUrl = manifest?.authorUrl?.ifBlank { null } ?: market?.authorUrl?.ifBlank { null }
                if (author != null) {
                    val avatar: (@Composable () -> Unit)? = record?.let { r ->
                        {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AuthorAvatar(r, host)
                                Spacer(Modifier.width(12.dp))
                            }
                        }
                    }
                    // 没留主页就只是一行信息，不画成灰掉的按钮
                    if (authorUrl != null) {
                        ArrowPreference(title = CoreStrings.current.pluginsAboutAuthor, summary = author, startAction = avatar, onClick = { uriHandler.openUri(authorUrl) })
                    } else {
                        PreferenceItem(title = CoreStrings.current.pluginsAboutAuthor, summary = author, icon = avatar)
                    }
                }
                val projectUrl = manifest?.projectUrl?.ifBlank { null } ?: market?.projectUrl?.ifBlank { null }
                if (projectUrl != null) {
                    ArrowPreference(title = CoreStrings.current.pluginProjectUrl, summary = webHostOf(projectUrl), onClick = { uriHandler.openUri(projectUrl) })
                }
                PreferenceItem(title = CoreStrings.current.pluginsAboutPackage, value = record?.id ?: market?.id)
                if (record != null && record.installedAt > 0) {
                    PreferenceItem(
                        title = CoreStrings.current.pluginsAboutInstalledAt,
                        value = host?.formatDate(record.installedAt).orEmpty(),
                    )
                }
                installedSize?.let { PreferenceItem(title = CoreStrings.current.pluginsAboutSize, value = formatByteSize(it)) }
                if (record != null && record.signerSha256.isNotBlank()) {
                    PreferenceItem(title = CoreStrings.current.pluginsAboutSig, summary = record.signerSha256.take(32).chunked(4).joinToString(" "))
                }
            }

            // ⑧ 卸载：单独一张、居中红字，与「我的」页的退出登录同一套
            if (record != null) {
                Spacer(Modifier.height(14.dp))
                SettingsCard {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = PreferenceSpec.rowMinHeight)
                            .clickable(
                                enabled = !uninstalling,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = SinkFeedback(),
                                onClick = { confirm = true },
                            ),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(PreferenceSpec.iconSize),
                            tint = MiuixTheme.colorScheme.error,
                        )
                        Spacer(Modifier.width(PreferenceSpec.iconSpacing))
                        Text(
                            text = if (uninstalling) CoreStrings.current.pluginsUninstalling else CoreStrings.current.pluginsUninstallBtn,
                            fontSize = PreferenceSpec.titleSize,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.error,
                        )
                    }
                }
                DetailNote(CoreStrings.current.pluginsUninstallNote)
            }

            // 确认弹窗必须挂在本页这个 Scaffold 的内容里：miuix 的 Overlay 系列靠 Scaffold
            // 提供的 MiuixPopupHost 渲染，写在 Scaffold 外面会 fallback 到最外层 Scaffold，
            // 被当前页面盖住——表现就是「点了卸载没反应」。
            if (confirm) {
                com.xjtu.toolbox.community.ConfirmDialog(
                    title = CoreStrings.current.pluginsUninstallDialogTitle(name),
                    summary = CoreStrings.current.pluginsUninstallDialogBody,
                    confirm = CoreStrings.current.pluginsUninstallConfirm,
                    onConfirm = {
                        confirm = false
                        onUninstall()
                    },
                    onDismiss = { confirm = false },
                    danger = true,
                )
            }
            if (confirmWebUi) {
                com.xjtu.toolbox.community.ConfirmDialog(
                    title = CoreStrings.current.pluginsEnableDialogTitle(name),
                    summary = CoreStrings.current.pluginsEnableDialogBody,
                    confirm = CoreStrings.current.pluginsEnableConfirm,
                    onConfirm = { confirmWebUi = false; saveEnabled(true) },
                    onDismiss = { confirmWebUi = false },
                )
            }
            if (restartRequired) {
                com.xjtu.toolbox.community.ConfirmDialog(
                    title = CoreStrings.current.pluginsRestartTitle,
                    summary = CoreStrings.current.pluginsRestartBody(target),
                    confirm = CoreStrings.current.updateGotIt,
                    onConfirm = { restartRequired = false },
                    onDismiss = { restartRequired = false },
                )
            }
            enabledError?.let { message ->
                com.xjtu.toolbox.community.ConfirmDialog(
                    title = CoreStrings.current.pluginsSaveFailedTitle,
                    summary = message,
                    confirm = CoreStrings.current.updateGotIt,
                    onConfirm = { enabledError = null },
                    onDismiss = { enabledError = null },
                )
            }
            dialogs()
        }
    }
}

// ── 假数据：只为看版式 ──────────────────────────────────────────────────────

private val DemoBrokenIds: Set<String> = setOf("com.example.card.watch")

/** 索引根下的 `tags` 数组，市场筛选用。 */
private fun demoRecord(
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
        pages = (1..pages).map { PluginPageManifest("page$it", CoreStrings.current.mobilePluginsPagePage(it)) },
        tools = (1..tools).map { PluginToolManifest("tool$it", JsonObject(emptyMap())) },
    ),
)

fun demoRecords(): List<PluginRecord> = listOf(
    demoRecord(
        id = "top.dzhz.plugin.sample",
        name = CoreStrings.current.mobilePluginsPageSamplePlugin,
        summary = CoreStrings.current.mobilePluginsPageSeeCoursesExamsGradesLibrary,
        isWeb = false,
        version = "1.1.1",
        versionCode = 4,
        tools = 2,
    ),
    demoRecord(
        id = "com.example.library.web",
        name = CoreStrings.current.mobilePluginsPageReserveLibrarySeats,
        summary = CoreStrings.current.mobilePluginsPageOpenLibraryBookingPageDzhz,
        isWeb = true,
        version = "2.0.3",
        versionCode = 11,
    ),
    demoRecord(
        id = "com.example.ics.export",
        name = CoreStrings.current.mobilePluginsPageExportTimetableIcs,
        summary = CoreStrings.current.mobilePluginsPageExportSemesterClassesExamsIcs,
        isWeb = false,
        version = "1.0.0-beta.12",
        versionCode = 7,
        enabled = false,
        pages = 2,
        tools = 1,
    ),
    demoRecord(
        id = "com.example.card.watch",
        name = CoreStrings.current.mobilePluginsPageCampusCardBalanceAlert,
        summary = CoreStrings.current.mobilePluginsPageCheckBalanceDailyAmSend,
        isWeb = true,
        version = "0.9.1",
        versionCode = 3,
    ),
    demoRecord(
        id = "com.example.pickcourse.radar",
        name = CoreStrings.current.mobilePluginsPageCourseOpeningAlerts,
        summary = CoreStrings.current.mobilePluginsPageGetNotifiedSeatsOpenSelected,
        isWeb = false,
        version = "3.2.0",
        versionCode = 21,
        tools = 4,
        pages = 3,
    ),
)

/** 从网址里取主机名，取不到就原样返回（详情页摘要用）。 */
private fun webHostOf(url: String): String =
    runCatching { io.ktor.http.Url(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: url
