package com.xjtu.toolbox.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import java.io.File
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryFile
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPlan
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.ArchivePlanOutcome
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.ImportResult
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.archive.remote.RemoteBackupHost
import com.xjtu.toolbox.archive.remote.WebDavBackupPreference
import com.xjtu.toolbox.archive.remote.WebDavBackupScreen
import com.xjtu.toolbox.archive.remote.WebDavSyncStore
import com.xjtu.toolbox.archive.sync.SyncBaseline
import com.xjtu.toolbox.archive.sync.SyncBaselineStorage
import com.xjtu.toolbox.archive.sync.SyncRollbackStorage
import com.xjtu.toolbox.archive.sync.SyncSnapshotProvider
import com.xjtu.toolbox.archive.sync.SyncTransport
import com.xjtu.toolbox.archive.sync.SyncZipCodec
import com.xjtu.toolbox.archive.sync.UnifiedSyncEngine
import com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.core.net.webdav.WebDavNotFoundException
import com.xjtu.toolbox.core.net.webdav.WebDavObjectResult
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.dataRootOverride
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.wipeSecureStore
import com.xjtu.toolbox.settings.ChangelogEntry
import com.xjtu.toolbox.settings.ScheduleSourceOption
import com.xjtu.toolbox.settings.SettingsHost
import com.xjtu.toolbox.settings.SettingsRow
import com.xjtu.toolbox.settings.SettingsScreen
import com.xjtu.toolbox.settings.SettingsStore
import io.github.dzhz.ui.adaptive.LocalIsWideLayout
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import io.ktor.http.ContentType
import java.nio.file.Files
import javax.swing.SwingUtilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 验证 WebDAV 云端备份独立全屏二级页的导航与状态切换（#1288）。 */
@OptIn(ExperimentalComposeUiApi::class)
class WebDavBackupPageJvmTest {

    private fun withTempStore(block: (SettingsStore) -> Unit) {
        val root = Files.createTempDirectory("xjtu-webdav-page-test").toFile()
        dataRootOverride = root
        wipeSecureStore(SettingsStore.APP_SETTINGS_FILE)
        try {
            block(SettingsStore(secureKeyValueStore(SettingsStore.APP_SETTINGS_FILE)))
        } finally {
            wipeSecureStore(SettingsStore.APP_SETTINGS_FILE)
            dataRootOverride = null
            root.deleteRecursively()
        }
    }

    private fun settingsHost(remoteHost: RemoteBackupHost): SettingsHost = object : SettingsHost {
        override val versionText = "v0.0.0-test"
        override val honoredRows = setOf(SettingsRow.DARK_MODE, SettingsRow.NAV_STYLE)
        override val changelog = emptyList<ChangelogEntry>()
        override val scheduleSourceOptions = emptyList<ScheduleSourceOption>()
        override val noticeSection: (@Composable () -> Unit)? = null
        override val dataPrivacySection: (@Composable () -> Unit) = {
            val scope = rememberCoroutineScope()
            WebDavBackupPreference(remoteHost, scope)
        }
        override val updateSection: (@Composable () -> Unit)? = null
        override val onNetworkModeChanged: (() -> Unit)? = null
        override val onOpenUrl: (String) -> Unit = {}
    }

    private fun flatten(node: SemanticsNode): List<SemanticsNode> =
        listOf(node) + node.children.flatMap(::flatten)

    private fun nodes(scene: ImageComposeScene): List<SemanticsNode> =
        scene.semanticsOwners.flatMap {
            flatten(it.rootSemanticsNode) + flatten(it.unmergedRootSemanticsNode)
        }

    private fun SemanticsNode.texts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun SemanticsNode.descriptions(): List<String> =
        config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

    private fun hasText(scene: ImageComposeScene, text: String): Boolean =
        nodes(scene).any { n -> n.texts().any { text in it } }

    private fun hasDesc(scene: ImageComposeScene, desc: String): Boolean =
        nodes(scene).any { n -> desc in n.descriptions() }

    private fun click(scene: ImageComposeScene, label: String): Boolean {
        val target = scene.semanticsOwners.flatMap { flatten(it.rootSemanticsNode) }.lastOrNull {
            it.config.getOrNull(SemanticsActions.OnClick) != null &&
                (it.texts().any { t -> t == label } || label in it.descriptions())
        } ?: return false
        return target.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() ?: false
    }

    private val screenshotDir: File? = run {
        val raw = System.getProperty("renderWebDavScreenshotsDir") ?: System.getenv("RENDER_WEBDAV_SHOTS_DIR")
        raw?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }
    }

    private fun saveScreenshot(scene: ImageComposeScene, name: String, frame: Int) {
        val dir = screenshotDir ?: return
        val data = requireNotNull(scene.render((frame + 1) * 150_000_000L).encodeToData()) {
            "Failed to encode screenshot $name"
        }
        File(dir, name).writeBytes(data.bytes)
    }

    private fun setFirstTextField(scene: ImageComposeScene, text: String): Boolean {
        val target = scene.semanticsOwners.flatMap { flatten(it.rootSemanticsNode) }.firstOrNull {
            it.config.getOrNull(SemanticsActions.SetText) != null
        } ?: return false
        return target.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString(text)) ?: false
    }

    private fun runScene(
        frames: Int = 12,
        width: Int = 520,
        height: Int = 960,
        density: Float = 1f,
        wide: Boolean = false,
        onFrame: ((Int, ImageComposeScene) -> Unit)? = null,
        content: @Composable () -> Unit,
    ) {
        val owner = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val scene = onEdt {
            ImageComposeScene(width = width, height = height, density = Density(density)) {
                CompositionLocalProvider(
                    LocalViewModelStoreOwner provides owner,
                    LocalIsWideLayout provides wide,
                ) {
                    XJTUToolBoxTheme(darkModeOverride = "light") { content() }
                }
            }
        }
        try {
            onEdt { scene.render(0L) }
            repeat(frames) { i ->
                Thread.sleep(60)
                onEdt {
                    onFrame?.invoke(i, scene)
                    scene.render((i + 1) * 150_000_000L)
                }
            }
        } finally {
            onEdt { scene.close() }
        }
    }

    @Test
    fun `窄屏和宽屏均可从设置页进入 WebDAV 二级页并返回`() = withTempStore { store ->
        listOf(false, true).forEach { wide ->
            val syncStore = WebDavSyncStore(TestKvStore(), TestKvStore())
            val remote = FakePageBackupHost(syncStore)
            val host = settingsHost(remote)
            var openedGroup = false
            var openedWebDav = false
            var sawWebDavPage = false
            var clickedBack = false
            var returnedToSettings = false
            runScene(
                frames = 30,
                width = if (wide) 960 else 520,
                wide = wide,
                onFrame = { frame, scene ->
                    when {
                        !openedGroup && frame >= 2 -> openedGroup = click(scene, "数据与隐私")
                        openedGroup && !openedWebDav && frame >= 6 -> openedWebDav = click(scene, "WebDAV 云端备份")
                        openedWebDav && !sawWebDavPage && frame >= 12 -> {
                            sawWebDavPage = hasText(scene, "保存并测试连接") &&
                                hasText(scene, "默认不包含校园账号密码、Cookie、会话令牌与 AI API Key")
                        }
                        sawWebDavPage && !clickedBack -> clickedBack = click(scene, "返回")
                        clickedBack && frame >= 24 -> {
                            returnedToSettings = !hasText(scene, "保存并测试连接") &&
                                hasText(scene, "数据与隐私") &&
                                hasText(scene, "WebDAV 云端备份")
                        }
                    }
                },
            ) {
                SettingsScreen(store = store, host = host, onBack = {})
            }
            assertTrue(openedWebDav, "wide=$wide 未点到 WebDAV 云端备份入口")
            assertTrue(sawWebDavPage, "wide=$wide 未打开 WebDAV 全屏二级页")
            assertTrue(clickedBack, "wide=$wide 未点到返回按钮")
            assertTrue(returnedToSettings, "wide=$wide 返回后应回到设置页")
        }
    }

    @Test
    fun `未配置状态仅展示表单与保存测试按钮并去掉重复蓝底提示`() {
        val syncStore = WebDavSyncStore(TestKvStore(), TestKvStore())
        val remote = FakePageBackupHost(syncStore)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var hasSaveAndTest = false
            var hasBottomCaption = false
            var hasRemovedNotice = false
            var hasTransferOrClear = false
            var setHttp = false
            var sawHttpWarning = false
            var setHttps = false
            var clearedHttpWarning = false
            val capture = screenshotDir != null
            runScene(
                frames = 14,
                width = if (capture) 824 else 520,
                height = if (capture) 1680 else 960,
                density = if (capture) 2f else 1f,
                onFrame = { frame, scene ->
                    when (frame) {
                        4 -> {
                            hasSaveAndTest = hasText(scene, "保存并测试连接")
                            hasBottomCaption = hasText(scene, "默认不包含校园账号密码、Cookie、会话令牌与 AI API Key")
                            hasRemovedNotice = hasText(scene, "直接填网盘 WebDAV 主目录地址即可")
                            hasTransferOrClear = hasText(scene, "上传备份") ||
                                hasText(scene, "立即同步") ||
                                hasText(scene, "拉取恢复") ||
                                hasText(scene, "清除配置")
                            saveScreenshot(scene, "webdav-unconfigured.png", frame)
                        }
                        5 -> setHttp = setFirstTextField(scene, "http://dav.example.com/dav")
                        8 -> {
                            sawHttpWarning = hasText(scene, "非局域网地址必须使用 HTTPS")
                            saveScreenshot(scene, "webdav-http-warning.png", frame)
                        }
                        9 -> setHttps = setFirstTextField(scene, "https://dav.example.com/dav")
                        12 -> clearedHttpWarning = !hasText(scene, "非局域网地址必须使用 HTTPS")
                    }
                },
            ) {
                WebDavBackupScreen(host = remote, scope = scope, onConfigChanged = {}, onBack = {})
            }
            assertTrue(hasSaveAndTest, "未配置态应展示「保存并测试连接」")
            assertTrue(hasBottomCaption, "底部应展示不含敏感信息说明")
            assertFalse(hasRemovedNotice, "应删除重复的第 1 条提示")
            assertFalse(hasTransferOrClear, "未配置态应隐藏上传、同步、恢复与清除配置按钮")
            assertTrue(setHttp && sawHttpWarning, "输入 http:// 地址时应实时显示 HTTPS 红字警告")
            assertTrue(setHttps && clearedHttpWarning, "改为 https:// 地址后红字警告应消失")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `已配置状态收起表单支持编辑与取消且直连与同步引擎均展示核心操作`() {
        listOf(false, true).forEach { withEngine ->
            val syncStore = WebDavSyncStore(TestKvStore(), TestKvStore()).apply {
                saveConfig("https://dav.example.com/dav", "dzhz-backup", "alice", "secret")
            }
            val engine = if (withEngine) testEngine(syncStore) else null
            val remote = FakePageBackupHost(syncStore, syncEngine = engine)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                var summaryShown = false
                var formHidden = false
                var coreActionsShown = false
                var clearHidden = false
                var clickedEdit = false
                var editFormShown = false
                var clickedCancel = false
                var collapsedAgain = false
                val capture = withEngine && screenshotDir != null
                runScene(
                    frames = 22,
                    width = if (capture) 824 else 520,
                    height = if (capture) 1680 else 960,
                    density = if (capture) 2f else 1f,
                    onFrame = { frame, scene ->
                        when {
                            frame == 4 -> {
                                summaryShown = hasText(scene, "https://dav.example.com/dav") &&
                                    hasText(scene, "dzhz-backup") &&
                                    hasDesc(scene, "编辑配置")
                                formHidden = !hasText(scene, "保存并测试连接")
                                coreActionsShown = if (withEngine) {
                                    hasText(scene, "立即同步") && hasText(scene, "拉取恢复")
                                } else {
                                    hasText(scene, "上传备份") && hasText(scene, "拉取恢复")
                                }
                                clearHidden = !hasText(scene, "清除配置")
                                if (capture) saveScreenshot(scene, "webdav-configured.png", frame)
                            }
                            frame >= 6 && !clickedEdit -> clickedEdit = click(scene, "编辑配置")
                            clickedEdit && !editFormShown && frame >= 10 -> {
                                editFormShown = hasText(scene, "保存并测试连接") && hasText(scene, "取消编辑")
                                if (capture) saveScreenshot(scene, "webdav-editing.png", frame)
                            }
                            editFormShown && !clickedCancel -> clickedCancel = click(scene, "取消编辑")
                            clickedCancel && frame >= 18 -> {
                                collapsedAgain = !hasText(scene, "保存并测试连接") &&
                                    hasText(scene, "https://dav.example.com/dav")
                            }
                        }
                    },
                ) {
                    WebDavBackupScreen(host = remote, scope = scope, onConfigChanged = {}, onBack = {})
                }
                assertTrue(summaryShown, "withEngine=$withEngine 应展示配置摘要卡片和编辑图标")
                assertTrue(formHidden, "withEngine=$withEngine 已配置态应默认收起表单")
                assertTrue(coreActionsShown, "withEngine=$withEngine 应突出核心操作按钮")
                assertTrue(clearHidden, "withEngine=$withEngine 主区域不应直接铺开「清除配置」")
                assertTrue(clickedEdit && editFormShown, "withEngine=$withEngine 点击编辑应展开表单与取消编辑")
                assertTrue(clickedCancel && collapsedAgain, "withEngine=$withEngine 取消编辑应重新收起表单")
            } finally {
                scope.cancel()
            }
        }
    }
}

private fun testEngine(store: WebDavSyncStore): UnifiedSyncEngine = UnifiedSyncEngine(
    formFactor = DeviceFormFactor.DESKTOP_WEB,
    deviceId = "test-device",
    transport = object : SyncTransport {
        override suspend fun getObject(config: WebDavConfig, relativePath: String, maxBytes: Long): Result<WebDavObjectResult> =
            Result.failure(WebDavNotFoundException("404"))
        override suspend fun headObject(config: WebDavConfig, relativePath: String): Result<RemoteBackupMeta> =
            Result.success(RemoteBackupMeta(exists = false, fileName = relativePath))
        override suspend fun putObject(
            config: WebDavConfig,
            relativePath: String,
            bytes: ByteArray,
            contentType: ContentType,
            ifMatch: String?,
            ifNoneMatch: String?,
            maxBytes: Long,
        ): Result<RemoteBackupMeta> = Result.success(RemoteBackupMeta(exists = true, fileName = relativePath))
        override suspend fun deleteObject(config: WebDavConfig, relativePath: String): Result<Boolean> = Result.success(true)
    },
    loadConfig = { store.toWebDavConfig() },
    loadOptions = { store.loadAutoSyncState().options },
    provider = object : SyncSnapshotProvider {
        override val createdBy: String = "test"
        override val appVersion: String = "0.0.0"
        override fun accounts(): List<ArchiveAccount> = emptyList()
        override fun readStores(): List<StoreSnapshot> = emptyList()
        override fun readFiles(): List<ArchiveFile> = emptyList()
        override fun readBinaryFiles(): List<ArchiveBinaryFile> = emptyList()
        override fun importTarget(): ArchiveImportTarget = object : ArchiveImportTarget {
            override fun readStore(rawName: String): StoreSnapshot? = null
            override fun putKey(rawName: String, key: String, value: StoreValue, at: Long?) {}
            override fun readFile(suffix: String, relPath: String): String? = null
            override fun putFile(suffix: String, relPath: String, content: String) {}
            override fun applyRowFile(suffix: String, relPath: String, content: String): Boolean = true
            override fun deleteRowFile(suffix: String, relPath: String): Boolean = true
        }
    },
    zipCodec = object : SyncZipCodec {
        override fun encode(entries: Map<String, ByteArray>): ByteArray = byteArrayOf(1)
        override suspend fun decode(bytes: ByteArray): Map<String, ByteArray> = emptyMap()
    },
    baselineStorage = object : SyncBaselineStorage {
        override fun load(destinationKey: String): SyncBaseline? = null
        override fun save(destinationKey: String, baseline: SyncBaseline) {}
        override fun clear(destinationKey: String) {}
    },
    rollbackStorage = object : SyncRollbackStorage {
        override fun loadAll(): String? = null
        override fun saveAll(json: String) {}
    },
)

private class FakePageBackupHost(
    override val store: WebDavSyncStore,
    override val syncEngine: UnifiedSyncEngine? = null,
) : RemoteBackupHost {
    override val platformNotice: String? = null
    override val persistCredentialsSupported: Boolean = true
    override suspend fun exportArchiveZip(): Result<ByteArray> = Result.success(byteArrayOf())
    override suspend fun planRemoteZip(zipBytes: ByteArray, mode: ArchiveImportMode): ArchivePlanOutcome =
        ArchivePlanOutcome.Failed("unused")
    override suspend fun applyRemotePlan(plan: ArchiveImportPlan): ImportResult = ImportResult.Failed("unused")
}

private class TestKvStore : KeyValueStore {
    private val map = linkedMapOf<String, Any>()
    override fun getString(key: String): String? = map[key] as? String
    override fun putString(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }
    override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
    override fun putBoolean(key: String, value: Boolean) { map[key] = value }
    override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
    override fun putInt(key: String, value: Int) { map[key] = value }
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String): Set<String>? = (map[key] as? Set<String>)?.toSet()
    override fun putStringSet(key: String, value: Set<String>) { map[key] = value.toSet() }
    override fun remove(key: String) { map.remove(key) }
    override fun contains(key: String): Boolean = key in map
    override fun keys(): Set<String> = map.keys.toSet()
    override fun clear() { map.clear() }
}

private fun <T> onEdt(block: () -> T): T {
    var result: T? = null
    var failure: Throwable? = null
    SwingUtilities.invokeAndWait {
        try {
            result = block()
        } catch (t: Throwable) {
            failure = t
        }
    }
    failure?.let { throw it }
    @Suppress("UNCHECKED_CAST")
    return result as T
}
