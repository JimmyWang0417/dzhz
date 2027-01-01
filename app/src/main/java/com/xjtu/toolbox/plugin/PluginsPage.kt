package com.xjtu.toolbox.plugin

import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.controls.Glyphs
import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.controls.Avatar
import io.github.dzhz.ui.controls.IconTile
import androidx.compose.ui.unit.sp
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.xjtudzhz.pinyin.matchesSearch
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.util.formatByteSize
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import java.io.File
import java.text.NumberFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.lists.SmallTitle
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.controls.AppFilterChip
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.page.AppTabPager
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.PreferenceSpec
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.lists.SettingsIcon
import io.github.dzhz.ui.page.DockedPageTabs
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.overlay.MenuMorph
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.glassTop
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.reportScrollToTopBar
import androidx.compose.ui.platform.LocalUriHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.glass.toPaddingValues
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.nav.ExpandOrigins
import io.github.dzhz.ui.nav.rememberZoomOrigin
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings

/** web 插件徽章色。 */
private val WebBadgeColor = Color(0xFF3B82F6)

/** dex 插件徽章色（要压过橙色的对比度，深色下也看得清）。 */
private val DexBadgeColor = Color(0xFFF97316)

/** 类型徽章、市场图标块共用的颜色：web 蓝、dex 橙、网页界面扩展绿。 */
private fun typeColor(isWeb: Boolean, isWebUi: Boolean): Color =
    if (isWebUi) Color(0xFF15803D) else if (isWeb) WebBadgeColor else DexBadgeColor

/** 在线市场的排序方式。 */
private enum class MarketSort(val label: String) {
    Hot(AppStrings.current.pluginsSortHot),
    New(AppStrings.current.pluginsSortNew),
    Name(AppStrings.current.pluginsSortName),
}

/**
 * 设置 → 插件：上面一条窄 navbar 分「已安装 / 我的订阅 / 在线市场」，右上角是插件设置。
 *
 * 列表页只回答「装了什么、是什么类型、能不能用」；开关和卸载都收进详情页，
 * 免得装几个插件就是一整面开关墙。[demo] 为 true 时用假数据，方便看版式。
 */
@Composable
internal fun PluginsPage(
    onBack: () -> Unit,
    onOpenDetail: (String) -> Unit,
    demo: Boolean = PluginOverlay.listDemo,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember { PluginManager.get(context) }
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var install by remember { mutableStateOf<InstallFlow?>(null) }
    // 市场页打开过才组合，之后一直留着，来回切不重建
    var marketOpened by rememberSaveable { mutableStateOf(false) }
    if (tab == 2) marketOpened = true
    var showSettings by remember { mutableStateOf(false) }
    var settingsRevision by remember { mutableIntStateOf(0) }

    val records = if (demo) demoRecords() else manager.records
    val broken = if (demo) DemoBrokenIds else manager.brokenIds

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        install = InstallFlow(entry = null, installedVersion = null).also { flow ->
            flow.prepare(scope, AppStrings.current.pluginsReadFailed) { withContext(Dispatchers.IO) { manager.inspect(uri) } }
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
        title = AppStrings.current.pluginDefaultTitle,
        onBack = onBack,
        actions = {
            GlassToolbarActionButton(onClick = { showSettings = true }) {
                Icon(Icons.Default.Tune, contentDescription = AppStrings.current.pluginsSettingsDesc)
            }
        },
        bottomContent = {
            DockedPageTabs(
                tabs = listOf(
                    AppStrings.current.pluginsTabInstalled,
                    AppStrings.current.pluginsTabSubscriptions,
                    AppStrings.current.pluginsTabMarket,
                ),
                selectedTabIndex = tab,
                onTabSelected = { tab = it },
            )
        },
        scrollBehavior = scrollBehavior,
    ) { page ->

        // 用翻页器而不是 AnimatedContent：三页各自保留滚动状态，切换时顶栏
        // 和右上角按钮不会跟着内容重建（消息界面也是这套）。左右滑关掉——市场里有横滑的精选行。
        // 采样源只能挂一个节点，所以挂在翻页器上：各页各挂一次会互相覆盖画面（#714）
        AppTabPager(
            pageCount = 3,
            selectedTabIndex = tab,
            onTabSelected = { tab = it },
            modifier = Modifier
                .fillMaxSize(),
            swipeEnabled = false,
            keepNeighbors = true,
        ) { current ->
        when (current) {
            0 -> {
                val listState = rememberLazyListState()
                ReportScrollPosition(listState, scrollBehavior)
                PageList(state = listState, contentPadding = PaddingValues(top = page.top, bottom = 24.dp)) {
                    if (records.isEmpty()) {
                        item(key = "empty") {
                            Column(Modifier.animateItem().fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                EmptyState(AppStrings.current.pluginsEmptyInstalledTitle, AppStrings.current.pluginsEmptyInstalledSub, action = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        PillButton(AppStrings.current.pluginsInstallFromFile, { picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }, small = true)
                                        PillButton(AppStrings.current.pluginsGoMarket, { tab = 2 }, small = true, primary = true)
                                    }
                                })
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
            }
            1 -> PluginsSubscriptionsTab(
                demo = demo,
                installedVersionCodes = records.associate { it.id to it.versionCode },
                installedVersionNames = records.associate { it.id to it.versionName.ifBlank { "${it.versionCode}" } },
                installedRecords = records,
                onInstallEntry = { entry, installedVersion, source ->
                    val rejection = PluginMarket.incompatibility(entry)
                    when {
                        demo -> showBriefMessage(AppStrings.current.pluginsSubDemoNoNetwork)
                        rejection != null -> showBriefMessage(rejection.message)
                        install == null -> install = marketInstall(context, scope, manager, entry, installedVersion, source)
                    }
                },
                modifier = Modifier.fillMaxSize(),
                glassTop = page.top,
                scrollBehavior = scrollBehavior,
            )
            else -> if (marketOpened) {
                MarketTab(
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
        }

        if (showSettings) {
            SettingsSheet(
                demo = demo,
                onDismiss = {
                    showSettings = false
                    // 索引地址、Wi-Fi 开关可能改了，市场重拉一次
                    settingsRevision++
                },
                onInstallFromFile = {
                    showSettings = false
                    picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                },
            )
        }

        InstallHost(install, manager) { install = null }
    }
}

/** 从市场装或更新 [entry]：点下去就弹窗，边下载校验边看版本和更新说明；验过签才能确认。 */
private fun marketInstall(
    context: android.content.Context,
    scope: CoroutineScope,
    manager: PluginManager,
    entry: MarketEntry,
    installedVersion: String?,
    source: PluginUpdateSource? = null,
): InstallFlow = InstallFlow(entry, installedVersion, source).also { flow ->
    flow.prepare(scope, AppStrings.current.pluginsDownloadFailed) { manager.inspectFile(PluginMarket.download(context, entry)) }
}

/** 安装 / 更新弹窗与确认后的落盘：列表页、市场和详情页共用。[onClose] 在装完或取消后调用。 */
@Composable
private fun InstallHost(flow: InstallFlow?, manager: PluginManager, onClose: () -> Unit) {
    flow ?: return
    val context = LocalContext.current
    InstallDialog(
        flow = flow,
        onConfirm = { ready ->
            flow.committing = true
            // 挂在 PluginWork 上：装到一半离开这一页也要装完
            PluginWork.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val outcome = commitPluginInstallAndBindSource(
                            commit = { manager.commit(ready) },
                            bindSource = flow.source?.let { source ->
                                { PluginV3AndroidBridge.subscriptionStore(context).bindPluginSource(ready.manifest.id, source) }
                            },
                        )
                        val repoSrc = flow.source as? PluginUpdateSource.RepoSubscription
                        if (repoSrc != null) {
                            if (outcome.sourceBindWarning == null) {
                                PluginPendingRebinds.clear(repoSrc.subscriptionId)
                            } else {
                                PluginPendingRebinds.record(repoSrc.subscriptionId, ready.manifest.id)
                            }
                        }
                        outcome
                    }
                }
                manager.refresh()
                withContext(Dispatchers.Main) {
                    flow.committing = false
                    result
                        .onSuccess { outcome ->
                            onClose()
                            val hint = if (ready.manifest.isWebUi && !ready.isUpdate) AppStrings.current.pluginsWebuiEnableHint else ""
                            val bindWarn = if (outcome.sourceBindWarning != null) CoreStrings.current.pluginSourceBindFailed else ""
                            showBriefMessage(
                                AppStrings.current.pluginsInstalledToast(
                                    if (ready.isUpdate) AppStrings.current.pluginsActionUpdate else AppStrings.current.pluginsActionInstall,
                                    ready.manifest.name,
                                ) + hint + bindWarn,
                            )
                        }
                        .onFailure {
                            flow.ready = null
                            flow.error = it.message ?: AppStrings.current.pluginsInstallFailed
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
private class InstallFlow(
    val entry: MarketEntry?,
    val installedVersion: String?,
    val source: PluginUpdateSource? = null,
) {
    var ready by mutableStateOf<PendingPluginInstall?>(null)
    var error by mutableStateOf<String?>(null)
    var committing by mutableStateOf(false)
    var job: Job? = null

    fun prepare(scope: CoroutineScope, fallback: String, load: suspend () -> PendingPluginInstall) {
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
private fun InstallDialog(flow: InstallFlow, onConfirm: (PendingPluginInstall) -> Unit, onDismiss: () -> Unit) {
    val cs = DzhzTheme.colors
    val entry = flow.entry
    val ready = flow.ready
    val manifest = ready?.manifest
    val old = ready?.oldVersionName ?: flow.installedVersion
    val verb = if (old != null) AppStrings.current.pluginsActionUpdate else AppStrings.current.pluginsActionInstall
    val name = manifest?.name ?: entry?.name
    val version = manifest?.version ?: entry?.version
    val isWeb = manifest?.isWeb ?: entry?.isWeb ?: false
    val isWebUi = manifest?.isWebUi ?: entry?.isWebUi ?: false
    RoundSheet(show = true, title = AppStrings.current.pluginsSheetTitle(verb), onDismissRequest = onDismiss, halfFirst = false) {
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
                                style = DzhzTheme.type.body,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.ink,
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
                            style = DzhzTheme.type.note,
                            color = cs.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            when {
                flow.error != null -> Callout(flow.error.orEmpty(), cs.danger)
                flow.committing || manifest == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    LoadingArc(size = 24.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = when {
                            flow.committing -> AppStrings.current.pluginsCommitting(verb)
                            entry != null -> AppStrings.current.pluginsDownloadingVerifying + if (entry.size > 0) "（${formatByteSize(entry.size)}）…" else "…"
                            else -> AppStrings.current.pluginsReadingVerifying
                        },
                        style = DzhzTheme.type.note,
                        color = cs.muted,
                    )
                }
                else -> {
                    // 校验过的包里实际写着什么：简介、能碰什么（更新时标出这次新增的）
                    manifest.summary.takeIf { it.isNotBlank() }?.let {
                        Text(text = it, style = DzhzTheme.type.small, color = cs.ink)
                    }
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(text = AppStrings.current.pluginsAccessVerified, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium, color = cs.ink)
                        accessLines(manifest, ready.previousRecord?.manifest).forEach { line ->
                            Column {
                                Text(
                                    text = if (line.added) AppStrings.current.pluginsAccessAdded(line.title) else line.title,
                                    style = DzhzTheme.type.note,
                                    fontWeight = FontWeight.Medium,
                                    color = if (line.added) cs.accent else cs.ink,
                                )
                                Text(text = line.detail, style = DzhzTheme.type.note, color = cs.muted)
                            }
                        }
                    }
                    val newSensitive = ready.asReview().newSensitiveCapabilities(PluginCapabilityMatrix.SENSITIVE_CAPABILITY_IDS)
                    if (newSensitive.isNotEmpty()) {
                        Callout(
                            text = AppStrings.current.pluginsAccessSensitiveUpgradeWarn(
                                count = newSensitive.size,
                                caps = newSensitive.joinToString(", "),
                            ),
                            color = cs.danger,
                        )
                    }
                    // 风险说明放进提示框：dex 与 App 同权限，红色；web 与网页扩展灰色
                    Callout(
                        text = if (manifest.isWebUi) webUiInstallNotice(ready.startsEnabled) else pluginInstallSecurityNotice(manifest.isWeb),
                        color = if (manifest.isWeb) cs.muted else cs.danger,
                    )
                    // 市场地址用户可改：不是官方目录时，dex 插件的信任就落在那个第三方目录上，明说
                    val catalog = remember { PluginCatalogSettings.url }
                    if (entry != null && !manifest.isWeb && catalog != PluginCatalogSettings.DEFAULT_INDEX_URL) {
                        Callout(
                            text = AppStrings.current.pluginsThirdPartyWarning(catalog.substringAfter("://").substringBefore('/')),
                            color = cs.danger,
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
                    Text(text = if (old != null) AppStrings.current.pluginsWhatsNew else AppStrings.current.pluginsDescription, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium, color = cs.ink)
                    notes?.let { Text(text = it, style = DzhzTheme.type.note, color = cs.muted) }
                    notesUrl?.let { url ->
                        val uriHandler = LocalUriHandler.current
                        TextLink(text = AppStrings.current.pluginsViewSource, onClick = { runCatching { uriHandler.openUri(url) } }, chevron = true)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                PillButton(
                    text = if (flow.error != null) CommonStrings.current.close else CommonStrings.current.cancel,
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

/** 弹窗里一段带底色的提示：颜色既是字色，也按它淡淡铺底。 */
@Composable
private fun Callout(text: String, color: Color) = NoticeBar(text, tone = if (color == DzhzTheme.colors.danger) NoticeTone.Danger else NoticeTone.Info)

internal fun webUiInstallNotice(startsEnabled: Boolean): String = if (startsEnabled) {
    AppStrings.current.pluginsWebuiUpdateWarning
} else {
    AppStrings.current.pluginsWebuiInstallWarning
}

internal fun pluginInstallSecurityNotice(isWeb: Boolean): String = if (isWeb) {
    AppStrings.current.pluginsWebWarning
} else {
    AppStrings.current.pluginsDexWarning
}

/** 作者头像：清单里有 `authorAvatar` 就画包内那张图，没有就用名字首字画个圆。 */
@Composable
private fun AuthorAvatar(record: PluginRecord) {
    val context = LocalContext.current
    val name = record.manifest.author
    val initial = name.trim().take(1).ifBlank { "?" }
    val bitmap = remember(record.id, record.versionCode) {
        val path = record.manifest.authorAvatar
        if (path.isBlank()) {
            null
        } else {
            runCatching {
                val file = File(PluginRegistry.packageDir(context, record), path)
                if (file.isFile) BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() else null
            }.getOrNull()
        }
    }
    Avatar(initial, size = 30.dp, image = bitmap?.let { b -> { Image(bitmap = b, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } })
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
                text = AppStrings.current.pluginsTypeWebBadge,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(isWeb = false)
            Spacer(Modifier.width(8.dp))
            Text(
                text = AppStrings.current.pluginsTypeDexBadge,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
            Text(
                text = AppStrings.current.pluginsTypeDexWarn,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.danger,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(isWeb = false, isWebUi = true)
            Spacer(Modifier.width(8.dp))
            Text(
                text = AppStrings.current.pluginsTypeWebuiBadge,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
        }
    }
}

/** 类型徽章：web 蓝、dex 橙，宽度固定，两个徽章左右都对齐。 */
@Composable
private fun TypeBadge(isWeb: Boolean, isWebUi: Boolean = false) {
    Tag(if (isWebUi) AppStrings.current.pluginsTagWebui else if (isWeb) AppStrings.current.pluginsTagWeb else AppStrings.current.pluginsTagNative)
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
        broken -> AppStrings.current.pluginsStatusBroken
        !record.enabled -> AppStrings.current.pluginsStatusDisabled
        record.toolsEnabled -> AppStrings.current.pluginsStatusEnabledTools
        else -> AppStrings.current.pluginsStatusEnabled
    }
    // 停用的变灰，状态写在下面
    val dimmed = !record.enabled
    PressCard(onClick = onClick, modifier = modifier.fillMaxWidth(), zoomTo = AppRoute.PluginDetail(record.id).id) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = record.manifest.name,
                    style = DzhzTheme.type.body,
                    fontWeight = FontWeight.Medium,
                    color = if (dimmed) {
                        DzhzTheme.colors.muted
                    } else {
                        DzhzTheme.colors.ink
                    },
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
                TypeBadge(isWeb = record.manifest.isWeb, isWebUi = record.manifest.isWebUi)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = status,
                    style = DzhzTheme.type.note,
                    color = if (broken) {
                        DzhzTheme.colors.danger
                    } else {
                        DzhzTheme.colors.muted
                    },
                )
                // web 插件开着 VPN 时提醒一句（插件整体停用就不加）
                if (record.manifest.isWeb && record.enabled && !broken && record.webVpnEnabled()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = AppStrings.current.pluginsViaWebvpnDot,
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
                        // 占满剩余宽度 + 文本右对齐，作者才靠到卡片右边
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
                    text = AppStrings.current.pluginsToolsCount(record.enabledToolCount(), record.manifest.tools.size),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
        }
    }
}

// ── 在线市场 ────────────────────────────────────────────────────────────────

@Composable
private fun MarketTab(
    demo: Boolean,
    /** 已装插件 id → versionCode，用来标「已安装 / 可更新」。 */
    installed: Map<String, Int>,
    /** 插件设置面板关一次加一：地址或 Wi-Fi 开关可能变了，重拉目录。 */
    settingsRevision: Int,
    onOpenSettings: () -> Unit,
    onOpenEntry: (MarketEntry) -> Unit,
    modifier: Modifier,
    glassTop: androidx.compose.ui.unit.Dp,
    scrollBehavior: io.github.dzhz.ui.glass.GlassTopBarScrollBehavior?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var sort by remember { mutableStateOf(MarketSort.Hot) }
    var types by remember { mutableStateOf(setOf("dex", "web", "web-ui")) }
    var tags by remember { mutableStateOf(emptySet<String>()) }
    var openMenu by remember { mutableStateOf<String?>(null) }

    var index by remember { mutableStateOf(if (demo) null else PluginMarket.cached()) }
    var staleReason by remember { mutableStateOf<String?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }

    fun load(force: Boolean) {
        if (demo) return
        scope.launch {
            loading = true
            runCatching { PluginMarket.load(context, force) }
                .onSuccess {
                    index = it.index
                    staleReason = it.staleReason
                    loadError = null
                }
                .onFailure { loadError = it.message ?: AppStrings.current.pluginMarketLoadFailed }
            loading = false
            refreshing = false
        }
    }
    LaunchedEffect(settingsRevision) { load(force = settingsRevision > 0) }

    val entries = if (demo) demoMarket() else index?.entries.orEmpty()
    val allTags = if (demo) DemoTags else index?.tags.orEmpty()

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
                MarketSort.Hot -> list
                MarketSort.New -> list.reversed()
                MarketSort.Name -> list.sortedBy { it.name }
            }
        }
    val featured = entries.filter { it.featured }

    val listState = rememberLazyListState()
    ReportScrollPosition(listState, scrollBehavior)
    // 搜索筛选区固定是第一项，目录到位后提示条、精选都插在它下面，不会把人停着的首项顶出视口（#740）

    DropRefresh(
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            if (demo) refreshing = false else load(force = true)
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
                        label = AppStrings.current.pluginsSearchLabel,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // 排序：单选
                        Box {
                            AppFilterChip(
                                selected = sort != MarketSort.Hot,
                                onClick = { openMenu = "sort" },
                                label = AppStrings.current.pluginsSortLabel(sort.label),
                                opensMenu = true,
                            )
                            AppDropdownMenu(
                                expanded = openMenu == "sort",
                                onDismissRequest = { openMenu = null },
                                morph = MenuMorph.FromTab,
                            ) {
                                MarketSort.entries.forEach { order ->
                                    option(order.label, selected = order == sort) { sort = order }
                                }
                            }
                        }
                        // 插件类型多选
                        Box {
                            AppFilterChip(
                                selected = types.size != 3,
                                onClick = { openMenu = "type" },
                                label = AppStrings.current.pluginsTypeLabel,
                                opensMenu = true,
                            )
                            AppDropdownMenu(
                                expanded = openMenu == "type",
                                onDismissRequest = { openMenu = null },
                                morph = MenuMorph.FromTab,
                            ) {
                                listOf("dex" to AppStrings.current.pluginsTypeDexName, "web" to AppStrings.current.pluginsTypeWebName, "web-ui" to AppStrings.current.pluginsTypeWebuiName).forEach { (value, label) ->
                                    check(label, value in types) {
                                        types = if (value in types) types - value else types + value
                                    }
                                }
                            }
                        }
                        // 标签：索引根下 tags 数组，多选
                        Box {
                            AppFilterChip(
                                selected = tags.isNotEmpty(),
                                onClick = { if (allTags.isNotEmpty()) openMenu = "tag" },
                                label = if (tags.isEmpty()) AppStrings.current.pluginsTagLabel else AppStrings.current.pluginsTagCountLabel(tags.size),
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

            // 这次请求失败，显示的是上一份目录
            val stale = staleReason
            if (stale != null && entries.isNotEmpty()) {
                item(key = "stale") {
                    NoticeBar(loadError ?: stale, Modifier.animateItem().padding(start = 16.dp, end = 16.dp, top = 10.dp))
                }
            }
            // 精选只在随便逛的时候出现：一搜一筛就该直接看结果
            val browsing = query.isBlank() && tags.isEmpty() && types.size == 3
            if (browsing && featured.isNotEmpty()) {
                item(key = "featured") {
                    Column(Modifier.animateItem().padding(top = 18.dp)) {
                        MarketSectionHeader(AppStrings.current.pluginsFeatured)
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                        ) {
                            items(featured, key = { it.id }) { entry ->
                                FeaturedCard(
                                    entry = entry,
                                    status = marketStatus(entry, installed),
                                    onClick = { onOpenEntry(entry) },
                                    modifier = Modifier.animateItem(),
                                )
                            }
                        }
                    }
                }
            }

            // 目录还没拉到过（第一帧、出错后重试）才画加载；拉到了是空的就直说
            if (!demo && index == null && (loading || loadError == null)) {
                item(key = "loading") { LoadingState(message = AppStrings.current.pluginsCatalogLoading, modifier = Modifier.animateItem()) }
            } else if (shown.isEmpty()) {
                item(key = "empty") {
                    Column(Modifier.animateItem().fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        val error = loadError.takeIf { entries.isEmpty() }
                        val settings: @Composable () -> Unit = { TextLink(text = AppStrings.current.pluginsSettingsDesc, onClick = onOpenSettings, chevron = true) }
                        when {
                            error != null -> ErrorState(title = AppStrings.current.pluginsCatalogLoadErrorTitle, message = error, onRetry = { load(force = true) }, secondaryAction = settings)
                            entries.isEmpty() -> EmptyState(AppStrings.current.pluginsMarketEmptyTitle, AppStrings.current.pluginsMarketEmptySub, action = settings)
                            else -> EmptyState(AppStrings.current.pluginsFilterEmptyTitle, AppStrings.current.pluginsFilterEmptySub)
                        }
                    }
                }
            } else {
                item(key = "allHeader") {
                    MarketSectionHeader(
                        title = if (browsing) AppStrings.current.pluginsAllPlugins else AppStrings.current.pluginsSearchResults,
                        trailing = AppStrings.current.pluginsCountLabel(shown.size),
                        modifier = Modifier.animateItem().padding(top = 18.dp),
                    )
                }
                itemsIndexed(shown, key = { _, it -> it.id }) { index, entry ->
                    MarketRow(
                        entry = entry,
                        status = marketStatus(entry, installed),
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

/** 插件列表、市场里可点的卡片：与社区帖子卡同一套圆角、底色和下沉按压。 */
@Composable
private fun PressCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    insideMargin: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    /**
     * 点开去的那一页的 [AppRoute.id]：给了就做「一镜到底」——那一页从这张卡放大出来，返回时缩回这张卡
     * （[ExpandOrigins]，同首页格子、教材书封）。卡片已经脱离布局时什么都不记，退回普通平移。
     */
    zoomTo: String? = null,
    content: @Composable () -> Unit,
) {
    val origin = rememberZoomOrigin(Corners.Card)
    SolidCard(
        // 挂在外边距之后：起点就是卡片本身的矩形
        modifier = if (zoomTo != null) modifier.then(origin.modifier) else modifier,
        padding = insideMargin,
        color = AppCardColor,
        onClick = {
            // 上一张卡还在飞就不登记：两次转场抢同一份状态会互相顶掉，这次退回普通平移
            if (zoomTo != null && !ExpandOrigins.busy) origin.open(zoomTo) { onClick() } else onClick()
        },
    ) { content() }
}

/** 市场里的分区标题：左边名字，右边可选一句补充（数量）。 */
@Composable
private fun MarketSectionHeader(title: String, trailing: String? = null, modifier: Modifier = Modifier) {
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

/** 插件图标块：声明了图标名就用首页那套语义图标，否则写名字首字；底色跟类型徽章同色。 */
@Composable
private fun MarketIcon(entry: MarketEntry, size: Dp) = PluginTile(entry.name, entry.iconName, entry.isWeb, entry.isWebUi, size)

@Composable
private fun PluginTile(name: String, iconName: String, isWeb: Boolean, isWebUi: Boolean, size: Dp) {
    val color = typeColor(isWeb, isWebUi)
    val icon = remember(iconName) { iconName.takeIf { it.isNotBlank() }?.let(com.xjtu.toolbox.home.HomeIcons::semantic) }
    if (icon != null) IconTile(icon, color, size = size)
    else IconTile(color, size = size) {
        Text(name.trim().take(1).ifEmpty { "?" }, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.SemiBold, color = color)
    }
}

/** 右侧的状态：能更新才给颜色，没安装的只画箭头，点整张卡进详情。 */
@Composable
private fun MarketAction(status: MarketStatus) = when (status) {
    MarketStatus.NotInstalled -> Icon(Glyphs.ArrowRight, null, Modifier.size(18.dp), tint = DzhzTheme.colors.muted)
    MarketStatus.Updatable -> Tag(AppStrings.current.pluginsStatusUpdatable, color = DzhzTheme.colors.accent)
    MarketStatus.Installed -> Text(AppStrings.current.pluginsStatusInstalled, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
}

private fun MarketEntry.downloadCountLabel(): String? =
    downloadCount?.let { AppStrings.current.pluginsDownloadCount(NumberFormat.getIntegerInstance().format(it)) }

/** 横滑精选卡：图标 + 名字作者，两行简介，底下类型与操作。 */
@Composable
private fun FeaturedCard(
    entry: MarketEntry,
    status: MarketStatus,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PressCard(
        onClick = onClick,
        modifier = modifier.width(240.dp).height(156.dp),
        insideMargin = PaddingValues(14.dp),
        zoomTo = AppRoute.PluginDetail(entry.id).id,
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MarketIcon(entry, 40.dp)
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
                        text = listOfNotNull(entry.downloadCountLabel(), entry.author.takeIf { it.isNotBlank() }).joinToString(" · "),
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
                TypeBadge(isWeb = entry.isWeb, isWebUi = entry.isWebUi)
                Spacer(Modifier.weight(1f))
                MarketAction(status)
            }
        }
    }
}

/** 列表里的一项：图标，名字与类型、两行简介、作者和版本，右边操作。 */
@Composable
private fun MarketRow(entry: MarketEntry, status: MarketStatus, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PressCard(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        zoomTo = AppRoute.PluginDetail(entry.id).id,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MarketIcon(entry, 46.dp)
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
                    TypeBadge(isWeb = entry.isWeb, isWebUi = entry.isWebUi)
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
                    text = listOfNotNull(entry.downloadCountLabel(), entry.author, entry.version)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            MarketAction(status)
        }
    }
}

/** 市场条目相对本机的状态。 */
private enum class MarketStatus { NotInstalled, Installed, Updatable }

private fun marketStatus(entry: MarketEntry, installed: Map<String, Int>): MarketStatus {
    val have = installed[entry.id] ?: return MarketStatus.NotInstalled
    return if (entry.versionCode > have) MarketStatus.Updatable else MarketStatus.Installed
}


// ── 设置 ────────────────────────────────────────────────────────────────────

@Composable
private fun SettingsSheet(demo: Boolean, onDismiss: () -> Unit, onInstallFromFile: () -> Unit) {
    val context = LocalContext.current
    var indexUrl by remember { mutableStateOf(PluginCatalogSettings.url) }
    fun setIndexUrl(url: String) {
        indexUrl = url
        if (!demo) PluginCatalogSettings.url = url
    }

    RoundSheet(
        halfFirst = false,
        show = true,
        title = AppStrings.current.pluginsSettingsDesc,
        // 默认左右 24dp 再叠卡片的 16dp 会和各行自己的边距错开；去掉这一层，全按设置卡片的边距排（同首页设置抽屉）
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
            SmallTitle(AppStrings.current.pluginsSettingsMarketGroup)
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
                        label = AppStrings.current.pluginsSettingsIndexUrl,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = AppStrings.current.pluginsSettingsIndexHint,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                }
                PreferenceItem(AppStrings.current.pluginsSettingsResetMarket, trailing = {
                    PillButton(AppStrings.current.pluginsSettingsResetBtn, { setIndexUrl(PluginCatalogSettings.DEFAULT_INDEX_URL) }, small = true, enabled = indexUrl != PluginCatalogSettings.DEFAULT_INDEX_URL)
                })
            }
            SmallTitle(AppStrings.current.pluginsSettingsInstallGroup)
            SettingsCard {
                ArrowPreference(
                    title = AppStrings.current.pluginsSettingsInstallFileTitle,
                    summary = AppStrings.current.pluginsSettingsInstallFileSub,
                    onClick = onInstallFromFile,
                )
                PreferenceItem(AppStrings.current.pluginsSettingsClearCacheTitle, summary = AppStrings.current.pluginsSettingsClearCacheSub, trailing = {
                    PillButton(AppStrings.current.settingsClearAll, {
                        val removed = context.cacheDir.listFiles { f -> f.name.startsWith("plugin_import_") }
                            ?.count { runCatching { it.delete() }.getOrDefault(false) } ?: 0
                        showBriefMessage(if (removed > 0) AppStrings.current.pluginsSettingsCacheRemoved(removed) else AppStrings.current.pluginsSettingsCacheEmpty)
                    }, small = true)
                })
            }
            SmallTitle(AppStrings.current.pluginsSettingsTypesGroup)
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
internal fun PluginDetailScreen(
    pluginId: String,
    onBack: () -> Unit,
    demo: Boolean = PluginOverlay.listDemo,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember { PluginManager.get(context) }
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()

    val records = if (demo) demoRecords() else manager.records
    val broken = if (demo) DemoBrokenIds else manager.brokenIds
    // 冷启动深链进来时列表还没读完：读完之前是「加载中」，不能说插件不在
    var loaded by remember { mutableStateOf(demo || records.isNotEmpty()) }
    if (!demo) LaunchedEffect(Unit) {
        manager.refresh()
        loaded = true
    }
    // 市场 / 订阅源候选：已安装插件按绑定的更新源解析，不无条件查询在线市场
    val subscriptionStore = remember(demo, context) {
        if (demo) null else PluginV3AndroidBridge.subscriptionStore(context)
    }
    val hostEnv = remember { PluginMarket.androidHostEnvironment() }
    val live = records.firstOrNull { it.id == pluginId }
    var resolvedUpdateSource by remember(pluginId) { mutableStateOf<PluginUpdateSource?>(null) }
    var market by remember(pluginId) {
        mutableStateOf(
            if (demo) demoMarket().firstOrNull { it.id == pluginId } else null,
        )
    }
    var marketLoaded by remember(pluginId) { mutableStateOf(demo) }
    if (!demo) LaunchedEffect(pluginId, loaded, live?.versionCode, live?.signerSha256) {
        if (!loaded) return@LaunchedEffect
        val boundSource = if (live != null) {
            withContext(Dispatchers.IO) {
                subscriptionStore?.sourceBindings()?.get(live.id) ?: PluginUpdateSource.Market
            }
        } else {
            PluginUpdateSource.Market
        }
        val marketEntries = if (boundSource is PluginUpdateSource.Market) {
            runCatching { PluginMarket.load(context, force = false) }.getOrNull()?.index?.entries.orEmpty()
        } else {
            emptyList()
        }
        if (live != null && subscriptionStore != null) {
            val resolution = withContext(Dispatchers.IO) {
                subscriptionStore.resolveUpdateCandidate(
                    pluginId = live.id,
                    installedVersionCode = live.versionCode,
                    installedSignerSha256 = live.signerSha256,
                    marketEntries = marketEntries,
                    env = hostEnv,
                )
            }
            when (resolution) {
                is UpdateResolution.UpdateAvailable -> {
                    market = resolution.entry
                    resolvedUpdateSource = resolution.source
                }
                UpdateResolution.UpToDate -> {
                    market = if (boundSource is PluginUpdateSource.Market) {
                        marketEntries.firstOrNull { it.id == pluginId }
                    } else {
                        withContext(Dispatchers.IO) {
                            subscriptionStore.subscriptions()
                                .firstOrNull { it.id == (boundSource as PluginUpdateSource.RepoSubscription).subscriptionId }
                                ?.cachedEntry
                                ?.takeIf { it.id == pluginId }
                        }
                    }
                    resolvedUpdateSource = boundSource
                }
                is UpdateResolution.Blocked -> {
                    market = null
                    resolvedUpdateSource = resolution.source
                }
            }
        } else {
            market = marketEntries.firstOrNull { it.id == pluginId }
            resolvedUpdateSource = PluginUpdateSource.Market
        }
        marketLoaded = true
    }
    var install by remember { mutableStateOf<InstallFlow?>(null) }
    // 卸载期间记录会先从列表里消失：留着最后一份，直到返回
    var uninstalling by remember { mutableStateOf(false) }
    val lastRecord = remember { arrayOfNulls<PluginRecord>(1) }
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
        PageScaffold(title = AppStrings.current.pluginDefaultTitle, onBack = onBack, scrollBehavior = scrollBehavior) { page ->
            Box(Modifier.fillMaxSize().padding(page.toPaddingValues()), contentAlignment = Alignment.Center) {
                if (loaded && marketLoaded) {
                    EmptyState(title = AppStrings.current.pluginsNotFoundTitle, subtitle = AppStrings.current.pluginsNotFoundSub)
                } else {
                    LoadingState(message = null)
                }
            }
        }
        return
    }

    DetailPage(
        record = record,
        market = market,
        broken = record != null && record.id in broken,
        installedSize = record?.let { rememberInstalledSize(it, demo) },
        uninstalling = uninstalling,
        installReady = loaded && marketLoaded,
        onBack = onBack,
        onOpenPage = { pageId ->
            val r = record ?: return@DetailPage
            if (r.manifest.isWeb) {
                PluginLauncher.openWeb?.invoke(r.id)
            } else {
                val launch = PluginLauncher.openRoute
                if (launch != null) launch(r.id, pageId) else PluginOverlay.open(r.id, pageId)
            }
        },
        onToggleEnabled = { on -> if (!demo && record != null) manager.setEnabled(record.id, on) },
        onToggleVpn = { on ->
            if (!demo && record != null) scope.launch {
                runCatching { manager.setVpnEnabled(record.id, on) }
                    .onFailure { showFailure(it.message ?: AppStrings.current.pluginsWebvpnSaveFailed) }
            }
        },
        onOpenTools = { record?.let { PluginLauncher.openTools?.invoke(it.id) } },
        onInstall = { entry ->
            if (!loaded || !marketLoaded) return@DetailPage
            val rejection = PluginMarket.incompatibility(entry)
            when {
                demo -> showBriefMessage(AppStrings.current.pluginsDemoNoDownload)
                rejection != null -> showBriefMessage(rejection.message)
                install == null -> install = marketInstall(
                    context = context,
                    scope = scope,
                    manager = manager,
                    entry = entry,
                    installedVersion = record?.versionName?.ifBlank { "${record.versionCode}" },
                    source = resolvedUpdateSource,
                )
            }
        },
        onUninstall = {
            val r = record ?: return@DetailPage
            if (demo) {
                onBack()
            } else {
                uninstalling = true
                // 挂在 PluginWork 上：卸载途中离开这一页也要卸完；结果出来再返回，失败要让人看见
                PluginWork.launch {
                    // uninstall 自己就更新了列表，不再跟一次 refresh：那一步抛错会被误报成卸载失败
                    val result = runCatching { manager.uninstall(r.id) }
                    withContext(Dispatchers.Main) {
                        result
                            .onSuccess {
                                showBriefMessage(AppStrings.current.pluginsUninstalledToast(r.manifest.name))
                                if (onScreen[0]) onBack()
                            }
                            .onFailure {
                                uninstalling = false
                                showFailure(it.message ?: AppStrings.current.pluginsUninstallFailed)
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
private fun rememberInstalledSize(record: PluginRecord, demo: Boolean): Long? {
    val context = LocalContext.current
    var size by remember(record.id, record.versionCode) { mutableStateOf<Long?>(null) }
    if (!demo) LaunchedEffect(record.id, record.versionCode) {
        size = withContext(Dispatchers.IO) {
            runCatching {
                java.io.File(PluginRegistry.root(context), record.root.ifBlank { record.id })
                    .walkBottomUp().filter { it.isFile }.sumOf { it.length() }
            }.getOrNull()?.takeIf { it > 0 }
        }
    }
    return size
}

/** 分组标题、说明文字对齐卡片里的文字（卡片外边距 + 行内边距 = 32dp），不贴着屏幕边。 */
private val DetailTextInset = PreferenceSpec.cardHorizontalMargin + PreferenceSpec.rowPaddingHorizontal

@Composable
private fun DetailNote(text: String) {
    Text(
        text = text,
        style = DzhzTheme.type.note,
        color = DzhzTheme.colors.muted,
        modifier = Modifier.padding(horizontal = DetailTextInset, vertical = 6.dp),
    )
}

/** 扩展作用在哪个页面上（清单里的 `webUiTarget`）。 */
private fun webUiTargetTitle(target: String): String = when (target) {
    WEB_UI_SPORTS_RUN -> AppStrings.current.pluginsWebuiTargetRun
    else -> AppStrings.current.pluginsWebuiTargetOther
}

/** 访问范围里的一项；[added] = 这次更新新增的（只在更新确认里标）。 */
private data class AccessLine(val title: String, val detail: String, val added: Boolean = false)

private fun capabilitySummary(required: List<String>, optional: List<String>, degraded: List<String>): String {
    val counts = AppStrings.current.pluginsAccessCapsDetail(required = required.size, optional = optional.size)
    if (degraded.isEmpty()) return counts
    val missing = CoreStrings.current.pluginInstallDegradedOptional(degraded.joinToString(CommonStrings.current.listSeparator))
    return "$counts\n$missing"
}

/** Adapts [PendingPluginInstall] to [PluginInstallReview] without modifying PluginManager. */
private fun PendingPluginInstall.asReview(): PluginInstallReview = object : PluginInstallReview {
    override val manifest: PluginManifest get() = this@asReview.manifest
    override val previousRecord: PluginRecord? get() = this@asReview.previousRecord
}

/**
 * 清单声明的访问范围：信任判断要看的东西都在这里，详情页和安装确认共用一份。
 * 给了 [previous]（更新前已装的清单）就标出这次新增的页面、工具、站点和统一认证站点。
 */
private fun accessLines(m: PluginManifest, previous: PluginManifest? = null): List<AccessLine> = buildList {
    when {
        m.isWebUi -> add(AccessLine(
            AppStrings.current.pluginsAccessWebuiTitle(webUiTargetTitle(m.webUiTarget)),
            AppStrings.current.pluginsAccessWebuiDesc,
            added = previous != null && !previous.isWebUi,
        ))
        m.isWeb -> add(AccessLine(
            AppStrings.current.pluginsAccessWebTitle,
            AppStrings.current.pluginsAccessWebDesc +
                when (m.webVpn) {
                    "required" -> AppStrings.current.pluginsAccessWebVpnReq
                    "off" -> ""
                    else -> AppStrings.current.pluginsAccessWebVpnOpt
                },
        ))
        else -> add(AccessLine(AppStrings.current.pluginsAccessNativeTitle, AppStrings.current.pluginsAccessNativeDesc, added = previous != null && previous.isWeb))
    }
    if (m.requiredCapabilities.isNotEmpty() || m.optionalCapabilities.isNotEmpty()) {
        val beforeReq = previous?.requiredCapabilities?.toSet().orEmpty()
        val beforeOpt = previous?.optionalCapabilities?.toSet().orEmpty()
        val addedCaps = previous != null && (
            m.requiredCapabilities.any { it !in beforeReq } ||
                m.optionalCapabilities.any { it !in beforeOpt }
            )
        add(
            AccessLine(
                title = AppStrings.current.pluginsAccessCapsTitle,
                detail = capabilitySummary(
                    required = m.requiredCapabilities,
                    optional = m.optionalCapabilities,
                    degraded = PluginMarket.androidHostEnvironment().missingCapabilities(m.type, m.optionalCapabilities),
                ),
                added = addedCaps,
            ),
        )
        val sensitive = (m.requiredCapabilities + m.optionalCapabilities)
            .distinct()
            .filter { it in PluginCapabilityMatrix.SENSITIVE_CAPABILITY_IDS }
        if (sensitive.isNotEmpty()) {
            val prevKnown = beforeReq + beforeOpt
            add(
                AccessLine(
                    title = AppStrings.current.pluginsAccessSensitiveTitle,
                    detail = sensitive.joinToString(", "),
                    added = previous != null && sensitive.any { it !in prevKnown },
                ),
            )
        }
    }
    if (m.pages.isNotEmpty()) {
        val before = previous?.pages?.mapTo(HashSet()) { it.id }
        val fresh = m.pages.filter { before != null && it.id !in before }
        add(AccessLine(
            AppStrings.current.pluginsAccessPagesCount(m.pages.size),
            m.pages.joinToString("、") { it.title.ifBlank { it.id } } + fresh.takeIf { it.isNotEmpty() }
                ?.joinToString("、", prefix = AppStrings.current.pluginsAccessAddedPrefix, postfix = AppStrings.current.pluginsAccessAddedSuffix) { it.title.ifBlank { it.id } }.orEmpty(),
            added = fresh.isNotEmpty(),
        ))
    }
    if (m.tools.isNotEmpty()) {
        val before = previous?.tools?.mapTo(HashSet()) { it.name }
        val fresh = m.tools.filter { before != null && it.name !in before }
        add(AccessLine(
            AppStrings.current.pluginsAccessToolsCount(m.tools.size),
            m.tools.joinToString("、") { it.name } + fresh.takeIf { it.isNotEmpty() }
                ?.joinToString("、", prefix = AppStrings.current.pluginsAccessAddedPrefix, postfix = AppStrings.current.pluginsAccessAddedSuffix) { it.name }.orEmpty(),
            added = fresh.isNotEmpty(),
        ))
    }
    // 站点照清单原样写协议：http 与 https 不能显示成一样
    val origins = m.webOrigins.map { it.removePrefix("https://").trimEnd('/') }
    if (origins.isNotEmpty()) {
        val before = previous?.webOrigins?.mapTo(HashSet()) { it.removePrefix("https://").trimEnd('/') }
        add(AccessLine(
            AppStrings.current.pluginsAccessOrigins,
            origins.joinToString("、") + if (m.webAllowSubdomains) AppStrings.current.pluginsAccessSubdomains else "",
            added = before != null && (origins.any { it !in before } || (m.webAllowSubdomains && previous?.webAllowSubdomains == false)),
        ))
    }
    // 统一认证站点按入口主机对上新旧两版：新站点、或同一站点多出来的可请求域名都算新增
    val casBefore = previous?.casSites?.associate { webHostOf(it.entryUrl) to it.domains.toSet() }
    m.casSites.forEach { site ->
        val host = webHostOf(site.entryUrl)
        val oldDomains = casBefore?.get(host)
        add(AccessLine(
            AppStrings.current.pluginsAccessSsoTitle(host),
            AppStrings.current.pluginsAccessSsoDesc + site.domains.takeIf { it.isNotEmpty() }?.joinToString("、", prefix = AppStrings.current.pluginsAccessSsoDomains).orEmpty() +
                if (site.mustUseWebVpn) AppStrings.current.pluginsAccessSsoVpn else "",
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
internal fun DetailPage(
    record: PluginRecord?,
    market: MarketEntry?,
    broken: Boolean,
    installedSize: Long?,
    uninstalling: Boolean,
    installReady: Boolean = true,
    onBack: () -> Unit,
    onOpenPage: (String) -> Unit,
    onToggleEnabled: suspend (Boolean) -> Unit,
    onToggleVpn: (Boolean) -> Unit,
    onOpenTools: () -> Unit,
    onInstall: (MarketEntry) -> Unit,
    onUninstall: () -> Unit,
    dialogs: @Composable () -> Unit = {},
) {
    val meta = detailMetaOf(record, market, broken)
    val manifest = meta.manifest
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val scrollState = rememberScrollState()
    var confirm by remember { mutableStateOf(false) }
    var confirmWebUi by remember(record?.id) { mutableStateOf(false) }
    var restartRequired by remember(record?.id) { mutableStateOf(false) }
    var savingEnabled by remember(record?.id) { mutableStateOf(false) }
    var enabledError by remember(record?.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun saveEnabled(on: Boolean) {
        if (savingEnabled) return
        scope.launchSaveEnabled(
            isWebUi = meta.isWebUi,
            on = on,
            onToggleEnabled = onToggleEnabled,
            onSavingChange = { savingEnabled = it },
            onRestartRequired = { restartRequired = it },
            onError = { enabledError = it },
        )
    }

    PageScaffold(
        title = meta.name,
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
            DetailHeaderCard(
                name = meta.name,
                record = record,
                market = market,
                manifest = manifest,
                isWeb = meta.isWeb,
                isWebUi = meta.isWebUi,
                broken = broken,
                offer = meta.offer,
            )

            // ② 安装 / 更新：就在详情页里装，不用回市场找
            if (meta.offer != null) {
                DetailInstallSection(
                    record = record,
                    offer = meta.offer,
                    uninstalling = uninstalling,
                    installReady = installReady,
                    onInstall = onInstall,
                )
            }

            // ③ 版本说明（市场写的；装了且已是最新时就是当前版本的说明）
            DetailNotesSection(record = record, market = market, offer = meta.offer)

            if (record != null && manifest != null) {
                // ④ 开关
                DetailTogglesSection(
                    record = record,
                    manifest = manifest,
                    isWeb = meta.isWeb,
                    isWebUi = meta.isWebUi,
                    broken = broken,
                    usable = meta.usable,
                    uninstalling = uninstalling,
                    savingEnabled = savingEnabled,
                    onRequestWebUiConfirm = { confirmWebUi = true },
                    onSaveEnabled = { saveEnabled(it) },
                    onToggleVpn = onToggleVpn,
                    onOpenTools = onOpenTools,
                )

                // ⑤ 页面
                DetailPagesSection(
                    record = record,
                    manifest = manifest,
                    isWeb = meta.isWeb,
                    isWebUi = meta.isWebUi,
                    usable = meta.usable,
                    target = meta.target,
                    onOpenPage = onOpenPage,
                )
            }

            // ⑥ 访问范围：没装时市场目录里没有，下载校验后在安装确认里列出
            DetailAccessSection(manifest = manifest, market = market)

            // ⑦ 关于
            DetailAboutSection(
                record = record,
                market = market,
                manifest = manifest,
                installedSize = installedSize,
            )

            // ⑧ 卸载：单独一张、居中红字，与「我的」页的退出登录同一套
            if (record != null) {
                DetailUninstallSection(
                    uninstalling = uninstalling,
                    onRequestUninstall = { confirm = true },
                )
            }

            DetailDialogs(
                name = meta.name,
                target = meta.target,
                confirm = confirm,
                confirmWebUi = confirmWebUi,
                restartRequired = restartRequired,
                enabledError = enabledError,
                onConfirmUninstall = {
                    confirm = false
                    onUninstall()
                },
                onDismissUninstall = { confirm = false },
                onConfirmWebUi = {
                    confirmWebUi = false
                    saveEnabled(true)
                },
                onDismissWebUi = { confirmWebUi = false },
                onDismissRestart = { restartRequired = false },
                onDismissError = { enabledError = null },
            )
            dialogs()
        }
    }
}

private data class DetailMeta(
    val manifest: PluginManifest?,
    val name: String,
    val isWeb: Boolean,
    val isWebUi: Boolean,
    val usable: Boolean,
    val target: String,
    val offer: MarketEntry?,
)

private fun detailMetaOf(
    record: PluginRecord?,
    market: MarketEntry?,
    broken: Boolean,
): DetailMeta {
    val manifest = record?.manifest
    return DetailMeta(
        manifest = manifest,
        name = manifest?.name ?: market?.name.orEmpty(),
        isWeb = manifest?.isWeb ?: market?.isWeb ?: false,
        isWebUi = manifest?.isWebUi ?: market?.isWebUi ?: false,
        usable = record != null && record.enabled && !broken,
        target = webUiTargetTitle(manifest?.webUiTarget.orEmpty()),
        // 没装：市场这条就是要装的；装了：市场版本更高才算有更新
        offer = market?.takeIf { record == null || it.versionCode > record.versionCode },
    )
}

private fun CoroutineScope.launchSaveEnabled(
    isWebUi: Boolean,
    on: Boolean,
    onToggleEnabled: suspend (Boolean) -> Unit,
    onSavingChange: (Boolean) -> Unit,
    onRestartRequired: (Boolean) -> Unit,
    onError: (String?) -> Unit,
) {
    onSavingChange(true)
    onError(null)
    onRestartRequired(false)
    launch {
        try {
            onToggleEnabled(on)
            onRestartRequired(isWebUi)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            onError(error.message ?: AppStrings.current.pluginsToggleSaveFailed)
        } finally {
            onSavingChange(false)
        }
    }
}

private fun detailStatusText(
    record: PluginRecord?,
    market: MarketEntry?,
    broken: Boolean,
    offer: MarketEntry?,
): String = when {
    record == null -> listOfNotNull(
        AppStrings.current.pluginsNotInstalled,
        market?.size?.takeIf { it > 0 }?.let(::formatByteSize),
    ).joinToString(" · ")
    broken -> AppStrings.current.pluginsBrokenDetail
    offer != null -> AppStrings.current.pluginsNewVersionOffer(offer.version)
    !record.enabled -> AppStrings.current.pluginsStatusDisabled
    else -> AppStrings.current.pluginsStatusEnabled
}

@Composable
private fun DetailHeaderCard(
    name: String,
    record: PluginRecord?,
    market: MarketEntry?,
    manifest: PluginManifest?,
    isWeb: Boolean,
    isWebUi: Boolean,
    broken: Boolean,
    offer: MarketEntry?,
) {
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
                            text = AppStrings.current.pluginsVersionPrefix(record?.versionName?.ifBlank { "${record.versionCode}" } ?: market?.version.orEmpty()),
                            style = DzhzTheme.type.small,
                            color = DzhzTheme.colors.ink,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = detailStatusText(record, market, broken, offer),
                        style = DzhzTheme.type.note,
                        color = when {
                            broken -> DzhzTheme.colors.danger
                            record != null && offer != null -> DzhzTheme.colors.accent
                            else -> DzhzTheme.colors.muted
                        },
                    )
                }
            }
            market?.downloadCountLabel()?.let { label ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = AppStrings.current.pluginsDownloadsGithubNote(label),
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
}

internal data class DetailInstallActionState(
    val enabled: Boolean,
    val resolving: Boolean,
)

internal fun resolveDetailInstallAction(
    installedLoaded: Boolean,
    sourceResolved: Boolean,
    uninstalling: Boolean,
    incompatible: Boolean,
): DetailInstallActionState {
    val resolving = !installedLoaded || !sourceResolved
    return DetailInstallActionState(
        enabled = !resolving && !uninstalling && !incompatible,
        resolving = resolving,
    )
}

@Composable
private fun DetailInstallSection(
    record: PluginRecord?,
    offer: MarketEntry,
    uninstalling: Boolean,
    installReady: Boolean,
    onInstall: (MarketEntry) -> Unit,
) {
    val rejection = PluginMarket.incompatibility(offer)
    val actionState = resolveDetailInstallAction(
        installedLoaded = installReady,
        sourceResolved = installReady,
        uninstalling = uninstalling,
        incompatible = rejection != null,
    )
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        PillButton(
            if (record == null) AppStrings.current.pluginsActionInstall else AppStrings.current.pluginsUpdateTo(offer.version),
            { onInstall(offer) },
            Modifier.fillMaxWidth(),
            primary = true,
            enabled = actionState.enabled,
        )
        Text(
            rejection?.message ?: (AppStrings.current.pluginsVerifyBeforeInstall + if (offer.size > 0) "，${formatByteSize(offer.size)}" else ""),
            Modifier.padding(top = 6.dp),
            DzhzTheme.colors.muted,
            style = DzhzTheme.type.note,
        )
    }
}

@Composable
private fun DetailNotesSection(
    record: PluginRecord?,
    market: MarketEntry?,
    offer: MarketEntry?,
) {
    val notes = market?.notes?.takeIf { it.isNotBlank() }
    val notesUrl = market?.notesUrl?.takeIf { it.isNotBlank() }
    if (notes == null && notesUrl == null) return
    val uriHandler = LocalUriHandler.current
    SmallTitle(if (record != null && offer != null) AppStrings.current.pluginsNotesNewTitle else AppStrings.current.pluginsNotesTitle)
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
            ArrowPreference(title = AppStrings.current.pluginsViewSource, summary = webHostOf(notesUrl), onClick = { runCatching { uriHandler.openUri(notesUrl) } })
        }
    }
}

@Composable
private fun DetailTogglesSection(
    record: PluginRecord,
    manifest: PluginManifest,
    isWeb: Boolean,
    isWebUi: Boolean,
    broken: Boolean,
    usable: Boolean,
    uninstalling: Boolean,
    savingEnabled: Boolean,
    onRequestWebUiConfirm: () -> Unit,
    onSaveEnabled: (Boolean) -> Unit,
    onToggleVpn: (Boolean) -> Unit,
    onOpenTools: () -> Unit,
) {
    SmallTitle(AppStrings.current.pluginsGroupToggles)
    SettingsCard {
        SwitchPreference(
            title = AppStrings.current.pluginsEnableTitle,
            summary = when {
                broken -> AppStrings.current.pluginsEnableBroken
                isWebUi -> AppStrings.current.pluginsEnableWebui
                else -> AppStrings.current.pluginsEnableDefault
            },
            checked = usable,
            enabled = !broken && !uninstalling,
            loading = savingEnabled,
            onCheckedChange = { on ->
                if (on && isWebUi && !record.enabled) onRequestWebUiConfirm() else onSaveEnabled(on)
            },
        )
        // web 插件：VPN 策略为 required / off 时灰掉，但状态照实显示
        if (isWeb) {
            SwitchPreference(
                title = AppStrings.current.pluginsWebvpnTitle,
                summary = when (manifest.webVpn) {
                    "required" -> AppStrings.current.pluginsWebvpnRequired
                    "off" -> AppStrings.current.pluginsWebvpnOff
                    else -> AppStrings.current.pluginsWebvpnOpt
                },
                checked = record.webVpnEnabled(),
                enabled = !record.webVpnLocked() && usable,
                onCheckedChange = onToggleVpn,
            )
        }
        if (manifest.tools.isNotEmpty()) {
            ArrowPreference(
                title = AppStrings.current.pluginAllowAgentTitle,
                summary = AppStrings.current.pluginsToolsSummary(record.enabledToolCount(), manifest.tools.size),
                enabled = usable,
                onClick = onOpenTools,
            )
        }
    }
}

@Composable
private fun DetailPagesSection(
    record: PluginRecord,
    manifest: PluginManifest,
    isWeb: Boolean,
    isWebUi: Boolean,
    usable: Boolean,
    target: String,
    onOpenPage: (String) -> Unit,
) {
    SmallTitle(if (isWebUi) AppStrings.current.pluginsGroupTargetPage else AppStrings.current.pluginsGroupPages)
    SettingsCard {
        when {
            isWebUi -> PreferenceItem(title = target, summary = AppStrings.current.pluginsRunsOnPage(target))
            isWeb -> ArrowPreference(
                title = AppStrings.current.pluginsOpenWeb,
                summary = buildString {
                    append(webHostOf(manifest.webStartUrl))
                    if (record.webVpnEnabled()) append(AppStrings.current.pluginsViaWebvpnDot)
                },
                enabled = usable,
                onClick = { onOpenPage("") },
            )
            manifest.pages.isEmpty() -> PreferenceItem(title = AppStrings.current.pluginsNoPagesTitle, summary = AppStrings.current.pluginsNoPagesSub)
            else -> manifest.pages.forEach { p ->
                val icon = remember(p.icon) { p.icon.takeIf { it.isNotBlank() }?.let(com.xjtu.toolbox.home.HomeIcons::semantic) }
                PreferenceItem(
                    title = p.title.ifBlank { p.id },
                    summary = listOfNotNull(p.group.ifBlank { null }, if (p.shortcut) null else AppStrings.current.pluginsNotOnHome)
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
        DetailNote(AppStrings.current.pluginsHomeGroupNote)
    }
}

@Composable
private fun DetailAccessSection(
    manifest: PluginManifest?,
    market: MarketEntry?,
) {
    SmallTitle(AppStrings.current.pluginsGroupAccess)
    SettingsCard {
        if (manifest != null) {
            accessLines(manifest).forEach { PreferenceItem(title = it.title, summary = it.detail) }
        } else {
            val selected = market?.let {
                MarketArtifactSelector.select(it, PluginMarket.androidHostEnvironment()) as? ArtifactSelectionResult.Selected
            }
            val required = selected?.artifact?.requiredCapabilities ?: market?.requiredCapabilities.orEmpty()
            val optional = selected?.artifact?.optionalCapabilities ?: market?.optionalCapabilities.orEmpty()
            if (required.isNotEmpty() || optional.isNotEmpty()) {
                PreferenceItem(
                    title = AppStrings.current.pluginsAccessCapsTitle,
                    summary = capabilitySummary(required, optional, selected?.degradedOptionalCapabilities.orEmpty()),
                )
            }
            PreferenceItem(
                title = AppStrings.current.pluginsAccessOnInstallTitle,
                summary = AppStrings.current.pluginsAccessOnInstallSub,
            )
        }
    }
}

@Composable
private fun DetailAboutSection(
    record: PluginRecord?,
    market: MarketEntry?,
    manifest: PluginManifest?,
    installedSize: Long?,
) {
    val uriHandler = LocalUriHandler.current
    SmallTitle(AppStrings.current.pluginsGroupAbout)
    SettingsCard {
        val author = manifest?.author?.ifBlank { null } ?: market?.author?.ifBlank { null }
        val authorUrl = manifest?.authorUrl?.ifBlank { null } ?: market?.authorUrl?.ifBlank { null }
        if (author != null) {
            val avatar: (@Composable () -> Unit)? = record?.let { r ->
                {
                    AuthorAvatar(r)
                }
            }
            // 没留主页就只是一行信息，不画成灰掉的按钮
            if (authorUrl != null) {
                ArrowPreference(title = AppStrings.current.pluginsAboutAuthor, summary = author, startAction = avatar, onClick = { uriHandler.openUri(authorUrl) })
            } else {
                PreferenceItem(title = AppStrings.current.pluginsAboutAuthor, summary = author, icon = avatar)
            }
        }
        val projectUrl = manifest?.projectUrl?.ifBlank { null } ?: market?.projectUrl?.ifBlank { null }
        if (projectUrl != null) {
            ArrowPreference(title = AppStrings.current.pluginProjectUrl, summary = webHostOf(projectUrl), onClick = { uriHandler.openUri(projectUrl) })
        }
        PreferenceItem(title = AppStrings.current.pluginsAboutPackage, value = record?.id ?: market?.id)
        if (record != null && record.installedAt > 0) {
            PreferenceItem(
                title = AppStrings.current.pluginsAboutInstalledAt,
                value = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(record.installedAt)),
            )
        }
        installedSize?.let { PreferenceItem(title = AppStrings.current.pluginsAboutSize, value = formatByteSize(it)) }
        if (record != null && record.signerSha256.isNotBlank()) {
            PreferenceItem(title = AppStrings.current.pluginsAboutSig, summary = record.signerSha256.take(32).chunked(4).joinToString(" "))
        }
    }
}

@Composable
private fun DetailUninstallSection(
    uninstalling: Boolean,
    onRequestUninstall: () -> Unit,
) {
    Spacer(Modifier.height(14.dp))
    SettingsCard {
        PreferenceItem(
            if (uninstalling) AppStrings.current.pluginsUninstalling else AppStrings.current.pluginsUninstallBtn,
            icon = { SettingsIcon(Icons.Default.Delete, DzhzTheme.colors.danger) },
            danger = true,
            enabled = !uninstalling,
            onClick = onRequestUninstall,
        )
    }
    DetailNote(AppStrings.current.pluginsUninstallNote)
}

@Composable
private fun DetailDialogs(
    name: String,
    target: String,
    confirm: Boolean,
    confirmWebUi: Boolean,
    restartRequired: Boolean,
    enabledError: String?,
    onConfirmUninstall: () -> Unit,
    onDismissUninstall: () -> Unit,
    onConfirmWebUi: () -> Unit,
    onDismissWebUi: () -> Unit,
    onDismissRestart: () -> Unit,
    onDismissError: () -> Unit,
) {
    if (confirm) {
        com.xjtu.toolbox.community.ConfirmDialog(
            title = AppStrings.current.pluginsUninstallDialogTitle(name),
            summary = AppStrings.current.pluginsUninstallDialogBody,
            confirm = AppStrings.current.pluginsUninstallConfirm,
            onConfirm = onConfirmUninstall,
            onDismiss = onDismissUninstall,
            danger = true,
        )
    }
    if (confirmWebUi) {
        com.xjtu.toolbox.community.ConfirmDialog(
            title = AppStrings.current.pluginsEnableDialogTitle(name),
            summary = AppStrings.current.pluginsEnableDialogBody,
            confirm = AppStrings.current.pluginsEnableConfirm,
            onConfirm = onConfirmWebUi,
            onDismiss = onDismissWebUi,
        )
    }
    if (restartRequired) {
        com.xjtu.toolbox.community.ConfirmDialog(
            title = AppStrings.current.pluginsRestartTitle,
            summary = AppStrings.current.pluginsRestartBody(target),
            confirm = AppStrings.current.updateGotIt,
            onConfirm = onDismissRestart,
            onDismiss = onDismissRestart,
        )
    }
    enabledError?.let { message ->
        com.xjtu.toolbox.community.ConfirmDialog(
            title = AppStrings.current.pluginsSaveFailedTitle,
            summary = message,
            confirm = AppStrings.current.updateGotIt,
            onConfirm = onDismissError,
            onDismiss = onDismissError,
        )
    }
}

// ── 假数据：只为看版式 ──────────────────────────────────────────────────────

private val DemoBrokenIds: Set<String> = setOf("com.example.card.watch")

/** 索引根下的 `tags` 数组，市场筛选用。 */
private val DemoTags: List<String> = listOf("课表", "通知", "学习", "生活", "工具") // l10n-ignore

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
        pages = (1..pages).map { PluginPageManifest("page$it", "页面 $it") }, // l10n-ignore
        tools = (1..tools).map { PluginToolManifest("tool$it", JsonObject(emptyMap())) },
    ),
)

internal fun demoRecords(): List<PluginRecord> = listOf(
    demoRecord(
        id = "top.dzhz.plugin.sample",
        name = "示例插件", // l10n-ignore
        summary = "把课程、考试、成绩、图书馆座位和空教室整理到一页，顺手给小岱加两个只读工具，不碰登录会话也不上传数据", // l10n-ignore
        isWeb = false,
        version = "1.1.1",
        versionCode = 4,
        tools = 2,
    ),
    demoRecord(
        id = "com.example.library.web",
        name = "图书馆座位预约", // l10n-ignore
        summary = "直接在盒子里打开图书馆的预约页，登录状态跟浏览器分开，不和 App 共享任何东西。", // l10n-ignore
        isWeb = true,
        version = "2.0.3",
        versionCode = 11,
    ),
    demoRecord(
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
    demoRecord(
        id = "com.example.card.watch",
        name = "校园卡余额提醒", // l10n-ignore
        summary = "每天早上八点查一次余额，低于 30 块就用通知栏提醒你去充。", // l10n-ignore
        isWeb = true,
        version = "0.9.1",
        versionCode = 3,
    ),
    demoRecord(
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

private fun demoMarket(): List<MarketEntry> = listOf(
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

/** 从网址里取主机名，取不到就原样返回（详情页摘要用）。 */ // l10n-ignore
private fun webHostOf(url: String): String =
    runCatching { java.net.URI(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: url
