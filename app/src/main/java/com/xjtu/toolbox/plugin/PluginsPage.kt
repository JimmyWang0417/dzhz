package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.util.formatByteSize
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import java.io.File
import java.text.NumberFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.SmallTitle
import androidx.compose.ui.unit.DpSize
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.components.AppTabPager
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiPreferenceSpec
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.CouiPreferenceItem
import com.xjtu.toolbox.ui.components.CouiSettingsIcon
import com.xjtu.toolbox.ui.components.DockedPageTabs
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.components.SwitchPreference
import com.xjtu.toolbox.ui.components.TextLink
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.glass.ReportScrollPosition
import com.xjtu.toolbox.ui.glass.glassSource
import com.xjtu.toolbox.ui.glass.glassTop
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.glass.reportScrollToTopBar
import com.xjtu.toolbox.ui.glass.tabContentPadding
import com.xjtu.toolbox.ui.glass.withoutTop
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
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import com.xjtu.toolbox.ui.glass.toPaddingValues
import com.xjtu.toolbox.nav.AppRoute

/**
 * 设置 → 插件：上面一条窄 navbar 分「已安装 / 在线市场」，右上角是插件设置。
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
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var install by remember { mutableStateOf<InstallFlow?>(null) }
    // 市场页打开过才组合，之后一直留着，来回切不重建
    var marketOpened by rememberSaveable { mutableStateOf(false) }
    if (tab == 1) marketOpened = true
    var showSettings by remember { mutableStateOf(false) }
    var settingsRevision by remember { mutableIntStateOf(0) }

    val records = if (demo) demoRecords() else manager.records
    val broken = if (demo) DemoBrokenIds else manager.brokenIds

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        install = InstallFlow(entry = null, installedVersion = null).also { flow ->
            flow.prepare(scope, "读取插件失败") { withContext(Dispatchers.IO) { manager.inspect(uri) } }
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
        title = "插件",
        onBack = onBack,
        actions = {
            CouiToolbarActionButton(onClick = { showSettings = true }) {
                Icon(Icons.Default.Tune, contentDescription = "插件设置")
            }
        },
        bottomContent = {
            DockedPageTabs(
                tabs = listOf("已安装", "在线市场"),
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
                                title = "还没有装插件",
                                subtitle = "由同学开发的功能扩展，可按需安装",
                            )
                            Row {
                                TextLink(text = "去在线市场", onClick = { tab = 1 })
                                TextLink(
                                    text = "从文件安装",
                                    onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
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
                                .enterOnce(index)
                                .padding(horizontal = 16.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        } else if (marketOpened) {
            MarketTab(
                cached = PluginMarket::cached,
                loadCatalog = { PluginMarket.load(context, it) },
                formatCount = { NumberFormat.getIntegerInstance().format(it) },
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
): InstallFlow = InstallFlow(entry, installedVersion).also { flow ->
    flow.prepare(scope, "下载失败") { manager.inspectFile(PluginMarket.download(context, entry)) }
}

/** 安装 / 更新弹窗与确认后的落盘：列表页、市场和详情页共用。[onClose] 在装完或取消后调用。 */
@Composable
private fun InstallHost(flow: InstallFlow?, manager: PluginManager, onClose: () -> Unit) {
    flow ?: return
    InstallDialog(
        flow = flow,
        onConfirm = { ready ->
            flow.committing = true
            // 挂在 PluginWork 上：装到一半离开这一页也要装完
            PluginWork.launch {
                val result = runCatching { withContext(Dispatchers.IO) { manager.commit(ready) } }
                manager.refresh()
                withContext(Dispatchers.Main) {
                    flow.committing = false
                    result
                        .onSuccess {
                            onClose()
                            showBriefMessage("已${if (ready.isUpdate) "更新" else "安装"}：${ready.manifest.name}" +
                                if (ready.manifest.isWebUi && !ready.isUpdate) "，可在插件详情中启用" else "")
                        }
                        .onFailure {
                            flow.ready = null
                            flow.error = it.message ?: "安装失败"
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
    val cs = MiuixTheme.colorScheme
    val entry = flow.entry
    val ready = flow.ready
    val manifest = ready?.manifest
    val old = ready?.oldVersionName ?: flow.installedVersion
    val verb = if (old != null) "更新" else "安装"
    val name = manifest?.name ?: entry?.name
    val version = manifest?.version ?: entry?.version
    val isWeb = manifest?.isWeb ?: entry?.isWeb ?: false
    val isWebUi = manifest?.isWebUi ?: entry?.isWebUi ?: false
    OverlayDialog(show = true, title = "${verb}插件", onDismissRequest = onDismiss) {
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
                    InfiniteProgressIndicator()
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = when {
                            flow.committing -> "正在$verb…"
                            entry != null -> "正在下载并校验" + if (entry.size > 0) "（${formatByteSize(entry.size)}）…" else "…"
                            else -> "正在读取并校验…"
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
                        Text(text = "访问范围（已校验）", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, color = cs.onSurface)
                        accessLines(manifest, ready.previousRecord?.manifest).forEach { line ->
                            Column {
                                Text(
                                    text = if (line.added) "新增 · ${line.title}" else line.title,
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
                    val context = LocalContext.current
                    val catalog = remember { PluginCatalogSettings.url }
                    if (entry != null && !manifest.isWeb && catalog != PluginCatalogSettings.DEFAULT_INDEX_URL) {
                        Callout(
                            text = "这个插件来自第三方目录（${catalog.substringAfter("://").substringBefore('/')}），岱宗盒子没有审核过。" +
                                "安装后它可以读取你的账号数据和登录会话。",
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
                    Text(text = if (old != null) "更新内容" else "说明", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, color = cs.onSurface)
                    notes?.let { Text(text = it, style = MiuixTheme.textStyles.footnote1, color = cs.onSurfaceVariantSummary) }
                    notesUrl?.let { url ->
                        val uriHandler = LocalUriHandler.current
                        TextLink(text = "查看原文", onClick = { runCatching { uriHandler.openUri(url) } }, chevron = true)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                TextButton(
                    text = if (flow.error != null) "关闭" else "取消",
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

internal fun webUiInstallNotice(startsEnabled: Boolean): String = if (startsEnabled) {
    "此扩展会在学校实时乐跑页运行脚本，可读取和修改网页内容与登录数据。" +
        "这是已启用扩展的脚本更新：确认后，新脚本会在下次进入实时乐跑时继续以当前权限运行。" +
        "请只更新信任来源。"
} else {
    "此扩展会在学校实时乐跑页运行脚本，可读取和修改网页内容与登录数据。" +
        "安装或本次更新后默认停用，请只启用信任来源的扩展。"
}

internal fun pluginInstallSecurityNotice(isWeb: Boolean): String = if (isWeb) {
    "web 插件在内置浏览器中运行，与 App 私有数据隔离；你主动提交到网页的内容仍会发送给对应网站。"
} else {
    "警告：dex 插件与本 App 同权限运行，可能读取账号资料、登录会话和 App 私有数据；" +
        "公开 API 与设置开关无法构成安全隔离。请只安装来源可信的插件。"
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
            horizontal = CouiPreferenceSpec.rowPaddingHorizontal,
            vertical = CouiPreferenceSpec.rowPaddingVertical + 4.dp,
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(isWeb = true)
            Spacer(Modifier.width(8.dp))
            Text(
                text = "功能有限，更安全",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(isWeb = false)
            Spacer(Modifier.width(8.dp))
            Text(
                text = "功能丰富，权限等同 App，",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = "务必确认来源",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(isWeb = false, isWebUi = true)
            Spacer(Modifier.width(8.dp))
            Text(
                text = "修改指定网页，启用前确认来源",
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
        broken -> "插件包丢失，卸载后重装"
        !record.enabled -> "已停用"
        record.toolsEnabled -> "已启用 · 允许小岱调用"
        else -> "已启用"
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
                        text = "· 经 WebVPN",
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
                    text = "工具 ${record.enabledToolCount()}/${record.manifest.tools.size}",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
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

    OverlayBottomSheet(
        show = true,
        title = "插件设置",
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
            SmallTitle("在线市场")
            CouiSettingsCard {
                Column(
                    Modifier.padding(
                        horizontal = CouiPreferenceSpec.rowPaddingHorizontal,
                        vertical = CouiPreferenceSpec.rowPaddingVertical + 2.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TextField(
                        value = indexUrl,
                        onValueChange = ::setIndexUrl,
                        label = "索引地址",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "在线市场从这个地址读插件列表；留空就用默认市场。",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                ArrowPreference(
                    title = "恢复默认市场",
                    onClick = { setIndexUrl(PluginCatalogSettings.DEFAULT_INDEX_URL) },
                    enabled = indexUrl != PluginCatalogSettings.DEFAULT_INDEX_URL,
                )
            }
            SmallTitle("安装与清理")
            CouiSettingsCard {
                ArrowPreference(
                    title = "从文件安装插件",
                    summary = "选一个 .zip 插件包",
                    onClick = onInstallFromFile,
                )
                ArrowPreference(
                    title = "清空插件缓存",
                    summary = "只删临时文件，不动已装的插件和它们的数据",
                    onClick = {
                        val removed = context.cacheDir.listFiles { f -> f.name.startsWith("plugin_import_") }
                            ?.count { runCatching { it.delete() }.getOrDefault(false) } ?: 0
                        showBriefMessage(if (removed > 0) "已清理 $removed 个临时文件" else "没有可清理的缓存")
                    },
                )
            }
            SmallTitle("插件类型")
            CouiSettingsCard { TypeLegend() }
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
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()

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
            else PluginMarket.cached(PluginCatalogSettings.url)?.entries?.firstOrNull { it.id == pluginId },
        )
    }
    var marketLoaded by remember { mutableStateOf(demo || market != null) }
    if (!demo) LaunchedEffect(pluginId) {
        runCatching { PluginMarket.load(context, force = false) }.getOrNull()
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
        PageScaffold(title = "插件", onBack = onBack, scrollBehavior = scrollBehavior) { page ->
            Box(Modifier.fillMaxSize().padding(page.toPaddingValues()), contentAlignment = Alignment.Center) {
                if (loaded && marketLoaded) {
                    EmptyState(title = "找不到这个插件", subtitle = "可能已经卸载，或已从在线市场下架")
                } else {
                    InfiniteProgressIndicator()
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
                    .onFailure { showBriefMessage(it.message ?: "WebVPN 开关保存失败，请重试") }
            }
        },
        onOpenTools = { record?.let { PluginLauncher.openTools?.invoke(it.id) } },
        onInstall = { entry ->
            when {
                demo -> showBriefMessage("演示数据，不会真的下载")
                entry.minAppVersionCode > com.xjtu.toolbox.BuildConfig.VERSION_CODE ->
                    showBriefMessage("需要更新 App 才能安装「${entry.name}」")
                install == null -> install = marketInstall(context, scope, manager, entry, record?.versionName?.ifBlank { "${record.versionCode}" })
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
                                showBriefMessage("已卸载：${r.manifest.name}")
                                if (onScreen[0]) onBack()
                            }
                            .onFailure {
                                uninstalling = false
                                showBriefMessage(it.message ?: "卸载失败，请重试")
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
private val DetailTextInset = CouiPreferenceSpec.cardHorizontalMargin + CouiPreferenceSpec.rowPaddingHorizontal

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
    WEB_UI_SPORTS_RUN -> "实时乐跑"
    else -> "对应页面"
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
            "在「${webUiTargetTitle(m.webUiTarget)}」页运行脚本",
            "可读取登录数据、站点存储与网页请求，并以当前账号执行学校网页操作",
            added = previous != null && !previous.isWebUi,
        ))
        m.isWeb -> add(AccessLine(
            "在内置浏览器里打开网页",
            "网页读不到岱宗盒子自己的数据；你在网页里提交的内容会发给对应网站" +
                when (m.webVpn) {
                    "required" -> "；固定经 WebVPN 访问"
                    "off" -> ""
                    else -> "；可选经 WebVPN 访问"
                },
        ))
        else -> add(AccessLine("运行自带代码", "原生插件，在岱宗盒子里以与应用相同的权限执行插件自己的代码", added = previous != null && previous.isWeb))
    }
    if (m.pages.isNotEmpty()) {
        val before = previous?.pages?.mapTo(HashSet()) { it.id }
        val fresh = m.pages.filter { before != null && it.id !in before }
        add(AccessLine(
            "${m.pages.size} 个页面",
            m.pages.joinToString("、") { it.title.ifBlank { it.id } } + fresh.takeIf { it.isNotEmpty() }
                ?.joinToString("、", prefix = "（新增：", postfix = "）") { it.title.ifBlank { it.id } }.orEmpty(),
            added = fresh.isNotEmpty(),
        ))
    }
    if (m.tools.isNotEmpty()) {
        val before = previous?.tools?.mapTo(HashSet()) { it.name }
        val fresh = m.tools.filter { before != null && it.name !in before }
        add(AccessLine(
            "${m.tools.size} 个小岱工具",
            m.tools.joinToString("、") { it.name } + fresh.takeIf { it.isNotEmpty() }
                ?.joinToString("、", prefix = "（新增：", postfix = "）") { it.name }.orEmpty(),
            added = fresh.isNotEmpty(),
        ))
    }
    // 站点照清单原样写协议：http 与 https 不能显示成一样
    val origins = m.webOrigins.map { it.removePrefix("https://").trimEnd('/') }
    if (origins.isNotEmpty()) {
        val before = previous?.webOrigins?.mapTo(HashSet()) { it.removePrefix("https://").trimEnd('/') }
        add(AccessLine(
            "可访问的站点",
            origins.joinToString("、") + if (m.webAllowSubdomains) "（含子域名）" else "",
            added = before != null && (origins.any { it !in before } || (m.webAllowSubdomains && previous?.webAllowSubdomains == false)),
        ))
    }
    // 统一认证站点按入口主机对上新旧两版：新站点、或同一站点多出来的可请求域名都算新增
    val casBefore = previous?.casSites?.associate { webHostOf(it.entryUrl) to it.domains.toSet() }
    m.casSites.forEach { site ->
        val host = webHostOf(site.entryUrl)
        val oldDomains = casBefore?.get(host)
        add(AccessLine(
            "以你的身份登录 $host",
            "统一认证站点" + site.domains.takeIf { it.isNotEmpty() }?.joinToString("、", prefix = "，可请求 ").orEmpty() +
                if (site.mustUseWebVpn) "，经 WebVPN" else "",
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
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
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
                enabledError = error.message ?: "插件开关保存失败，请重试。"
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
            CouiSettingsCard {
                Column(Modifier.padding(CouiPreferenceSpec.rowPaddingHorizontal)) {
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
                                    text = "版本 " + (record?.versionName?.ifBlank { "${record.versionCode}" } ?: market?.version.orEmpty()),
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.onSurface,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = when {
                                    record == null -> listOfNotNull("未安装", market?.size?.takeIf { it > 0 }?.let(::formatByteSize)).joinToString(" · ")
                                    broken -> "插件包已损坏，需卸载后重装"
                                    offer != null -> "有新版本 ${offer.version}"
                                    !record.enabled -> "已停用"
                                    else -> "已启用"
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
                    market?.downloadCountLabel { NumberFormat.getIntegerInstance().format(it) }?.let { label ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "$label · 仅统计 GitHub Release 附件",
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
                CouiSettingsCard {
                    ArrowPreference(
                        title = if (record == null) "安装" else "更新到 ${offer.version}",
                        summary = when {
                            offer.minAppVersionCode > com.xjtu.toolbox.BuildConfig.VERSION_CODE -> "需要先更新岱宗盒子"
                            else -> "先下载并校验签名，确认后才装" + if (offer.size > 0) "（${formatByteSize(offer.size)}）" else ""
                        },
                        onClick = { onInstall(offer) },
                        enabled = !uninstalling,
                    )
                }
            }

            // ③ 版本说明（市场写的；装了且已是最新时就是当前版本的说明）
            val notes = market?.notes?.takeIf { it.isNotBlank() }
            val notesUrl = market?.notesUrl?.takeIf { it.isNotBlank() }
            if (notes != null || notesUrl != null) {
                SmallTitle(if (record != null && offer != null) "新版本说明" else "版本说明")
                CouiSettingsCard {
                    if (notes != null) {
                        Text(
                            text = notes,
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(CouiPreferenceSpec.rowPaddingHorizontal),
                        )
                    }
                    if (notesUrl != null) {
                        ArrowPreference(title = "查看原文", summary = webHostOf(notesUrl), onClick = { runCatching { uriHandler.openUri(notesUrl) } })
                    }
                }
            }

            if (record != null && manifest != null) {
                // ④ 开关
                SmallTitle("开关")
                CouiSettingsCard {
                    SwitchPreference(
                        title = "启用",
                        summary = when {
                            broken -> "插件包丢失，请卸载后重装"
                            isWebUi -> "切换后需重启应用；同一页面只能启用一个扩展"
                            else -> "关闭后页面和小岱工具都不可用"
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
                            title = "走 WebVPN",
                            summary = when (manifest.webVpn) {
                                "required" -> "插件要求必须开启，校外也能访问"
                                "off" -> "插件要求直连，不能开启"
                                else -> "校外要访问校内站点时打开"
                            },
                            checked = record.webVpnEnabled(),
                            enabled = !record.webVpnLocked() && usable,
                            onCheckedChange = onToggleVpn,
                        )
                    }
                    if (manifest.tools.isNotEmpty()) {
                        ArrowPreference(
                            title = "允许小岱调用",
                            summary = "已开 ${record.enabledToolCount()}/${manifest.tools.size} 个工具",
                            enabled = usable,
                            onClick = onOpenTools,
                        )
                    }
                }

                // ⑤ 页面
                SmallTitle(if (isWebUi) "作用页面" else "页面")
                CouiSettingsCard {
                    when {
                        isWebUi -> CouiPreferenceItem(title = target, summary = "在「$target」页面里运行，重启应用后生效")
                        isWeb -> ArrowPreference(
                            title = "打开网页",
                            summary = buildString {
                                append(webHostOf(manifest.webStartUrl))
                                if (record.webVpnEnabled()) append(" · 经 WebVPN")
                            },
                            enabled = usable,
                            onClick = { onOpenPage("") },
                        )
                        manifest.pages.isEmpty() -> CouiPreferenceItem(title = "没有页面", summary = "这个插件只给小岱加工具")
                        else -> manifest.pages.forEach { p ->
                            val icon = remember(p.icon) { p.icon.takeIf { it.isNotBlank() }?.let(com.xjtu.toolbox.home.HomeIcons::semantic) }
                            CouiPreferenceItem(
                                title = p.title.ifBlank { p.id },
                                summary = listOfNotNull(p.group.ifBlank { null }, if (p.shortcut) null else "不放到首页")
                                    .joinToString(" · ").ifBlank { null },
                                icon = icon?.let { { CouiSettingsIcon(it, typeColor(isWeb, isWebUi)) } },
                                showChevron = true,
                                enabled = usable,
                                onClick = { onOpenPage(p.id) },
                            )
                        }
                    }
                }
                if (!isWebUi && (isWeb || manifest.pages.any { it.shortcut })) {
                    DetailNote("启用后这些页面会出现在首页「插件」分组，可在首页编辑态移除或调整。")
                }
            }

            // ⑥ 访问范围：没装时市场目录里没有，下载校验后在安装确认里列出
            SmallTitle("访问范围")
            CouiSettingsCard {
                if (manifest != null) {
                    accessLines(manifest).forEach { CouiPreferenceItem(title = it.title, summary = it.detail) }
                } else {
                    CouiPreferenceItem(
                        title = "安装时校验后显示",
                        summary = "下载并校验签名后，在确认安装前列出它的页面、小岱工具、可访问的站点和要登录的统一认证站点",
                    )
                }
            }

            // ⑦ 关于
            SmallTitle("关于")
            CouiSettingsCard {
                val author = manifest?.author?.ifBlank { null } ?: market?.author?.ifBlank { null }
                val authorUrl = manifest?.authorUrl?.ifBlank { null } ?: market?.authorUrl?.ifBlank { null }
                if (author != null) {
                    val avatar: (@Composable () -> Unit)? = record?.let { r ->
                        {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AuthorAvatar(r)
                                Spacer(Modifier.width(12.dp))
                            }
                        }
                    }
                    // 没留主页就只是一行信息，不画成灰掉的按钮
                    if (authorUrl != null) {
                        ArrowPreference(title = "作者", summary = author, startAction = avatar, onClick = { uriHandler.openUri(authorUrl) })
                    } else {
                        CouiPreferenceItem(title = "作者", summary = author, icon = avatar)
                    }
                }
                val projectUrl = manifest?.projectUrl?.ifBlank { null } ?: market?.projectUrl?.ifBlank { null }
                if (projectUrl != null) {
                    ArrowPreference(title = "项目地址", summary = webHostOf(projectUrl), onClick = { uriHandler.openUri(projectUrl) })
                }
                CouiPreferenceItem(title = "包名", value = record?.id ?: market?.id)
                if (record != null && record.installedAt > 0) {
                    CouiPreferenceItem(
                        title = "安装于",
                        value = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(record.installedAt)),
                    )
                }
                installedSize?.let { CouiPreferenceItem(title = "占用空间", value = formatByteSize(it)) }
                if (record != null && record.signerSha256.isNotBlank()) {
                    CouiPreferenceItem(title = "签名指纹", summary = record.signerSha256.take(32).chunked(4).joinToString(" "))
                }
            }

            // ⑧ 卸载：单独一张、居中红字，与「我的」页的退出登录同一套
            if (record != null) {
                Spacer(Modifier.height(14.dp))
                CouiSettingsCard {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = CouiPreferenceSpec.rowMinHeight)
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
                            modifier = Modifier.size(CouiPreferenceSpec.iconSize),
                            tint = MiuixTheme.colorScheme.error,
                        )
                        Spacer(Modifier.width(CouiPreferenceSpec.iconSpacing))
                        Text(
                            text = if (uninstalling) "正在卸载…" else "卸载插件",
                            fontSize = CouiPreferenceSpec.titleSize,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.error,
                        )
                    }
                }
                DetailNote("卸载后将清除插件及本地数据（网页登录态会保留）。")
            }

            // 确认弹窗必须挂在本页这个 Scaffold 的内容里：miuix 的 Overlay 系列靠 Scaffold
            // 提供的 MiuixPopupHost 渲染，写在 Scaffold 外面会 fallback 到最外层 Scaffold，
            // 被当前页面盖住——表现就是「点了卸载没反应」。
            if (confirm) {
                com.xjtu.toolbox.community.ConfirmDialog(
                    title = "卸载「$name」？",
                    summary = "卸载后将清除插件及本地数据，相关页面和小岱工具立即停用且无法恢复（网页登录态会保留）。",
                    confirm = "卸载",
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
                    title = "启用「$name」？",
                    summary = "扩展可读取登录数据、站点存储与网页请求，并以当前账号执行学校网页操作。\n\n请仅启用可信来源，启用后需重启应用生效。",
                    confirm = "信任并启用",
                    onConfirm = { confirmWebUi = false; saveEnabled(true) },
                    onDismiss = { confirmWebUi = false },
                )
            }
            if (restartRequired) {
                com.xjtu.toolbox.community.ConfirmDialog(
                    title = "需要重启应用",
                    summary = "插件开关已经保存。请完全关闭并重新打开岱宗盒子，重启后再进入「$target」。",
                    confirm = "知道了",
                    onConfirm = { restartRequired = false },
                    onDismiss = { restartRequired = false },
                )
            }
            enabledError?.let { message ->
                com.xjtu.toolbox.community.ConfirmDialog(
                    title = "保存失败",
                    summary = message,
                    confirm = "知道了",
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
        pages = (1..pages).map { PluginPageManifest("page$it", "页面 $it") },
        tools = (1..tools).map { PluginToolManifest("tool$it", JsonObject(emptyMap())) },
    ),
)

internal fun demoRecords(): List<PluginRecord> = listOf(
    demoRecord(
        id = "top.dzhz.plugin.sample",
        name = "示例插件",
        summary = "把课程、考试、成绩、图书馆座位和空教室整理到一页，顺手给小岱加两个只读工具，不碰登录会话也不上传数据",
        isWeb = false,
        version = "1.1.1",
        versionCode = 4,
        tools = 2,
    ),
    demoRecord(
        id = "com.example.library.web",
        name = "图书馆座位预约",
        summary = "直接在盒子里打开图书馆的预约页，登录状态跟浏览器分开，不和 App 共享任何东西。",
        isWeb = true,
        version = "2.0.3",
        versionCode = 11,
    ),
    demoRecord(
        id = "com.example.ics.export",
        name = "课表导出 ICS",
        summary = "把本学期课表和考试安排导出成标准 ICS，可以导进系统日历、Outlook 或者任何支持订阅的日历应用。",
        isWeb = false,
        version = "1.0.0-beta.12",
        versionCode = 7,
        enabled = false,
        pages = 2,
        tools = 1,
    ),
    demoRecord(
        id = "com.example.card.watch",
        name = "校园卡余额提醒",
        summary = "每天早上八点查一次余额，低于 30 块就用通知栏提醒你去充。",
        isWeb = true,
        version = "0.9.1",
        versionCode = 3,
    ),
    demoRecord(
        id = "com.example.pickcourse.radar",
        name = "选课捡漏雷达",
        summary = "盯住你指定的几门课，有人退课就立刻在通知栏喊你，还能设置只在白天盯、只在某几周盯。",
        isWeb = false,
        version = "3.2.0",
        versionCode = 21,
        tools = 4,
        pages = 3,
    ),
)

/** 从网址里取主机名，取不到就原样返回（详情页摘要用）。 */
private fun webHostOf(url: String): String =
    runCatching { java.net.URI(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: url
