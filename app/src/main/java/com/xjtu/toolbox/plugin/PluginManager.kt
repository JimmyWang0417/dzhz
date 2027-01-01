package com.xjtu.toolbox.plugin

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.auth.PluginCasSiteSession
import com.xjtu.toolbox.auth.SessionBackend
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSnapshots
import com.xjtu.toolbox.auth.ProcessLoginState
import com.xjtu.toolbox.plugin.api.Plugin
import com.xjtu.toolbox.plugin.api.PluginEntry
import com.xjtu.toolbox.plugin.api.PluginPage
import com.xjtu.toolbox.plugin.api.PluginTimerListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import java.io.File
import java.util.zip.ZipFile
import com.xjtu.toolbox.app.l10n.AppStrings

private const val TAG = "PluginManager"

/**
 * 插件相关的后台活。
 *
 * 卸载必须跑在这里：详情页点完「卸载」马上 `onBack()` 把页面拆掉，用
 * `rememberCoroutineScope()` 的话协程会跟着取消——表现就是**卸载按钮点了没反应**。
 */
internal val PluginWork = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
private const val MAX_DEX_FILES = 8
private const val MAX_TOOL_RESULT = 16_000

/** 已验证、等用户确认的一次安装；确认后交给 [PluginManager.commit]，取消调 [PluginManager.cancel]。 */
internal class PendingPluginInstall(
    /** 缓存里的临时 zip，确认后才解压落盘。 */
    val tempPackage: File,
    val inspected: InspectedPackage,
    val sizeBytes: Long,
    val oldVersionName: String?,
    val isUpdate: Boolean,
    val startsEnabled: Boolean,
    val previousRecord: PluginRecord?,
) {
    val manifest: PluginManifest get() = inspected.runtime
}

/** 打开插件页需要的那几样。 */
internal class OpenedPluginPage(
    val page: PluginPage,
    val runtime: PluginRuntime,
    val title: String,
)

/**
 * 插件系统的唯一入口：安装、开关、加载、工具清单、工具执行。
 *
 * 线程：`refresh` / `inspect` / `commit` / `setEnabled` / `uninstall` 是挂起函数，
 * 自己切 IO；`load` / `toolDefinitions` / `executeTool` 是同步的，调用方负责放在 IO 线程
 * （`PluginAgentTools` 已经 `withContext(Dispatchers.IO)`）。
 */
internal class PluginManager private constructor(private val appContext: Context) {

    private val lock = Any()
    private val mutationLock = Mutex()
    private val timers = PluginTimers(appContext)

    /** 插件站点会话的发布与取用互斥（#631）；持有期间不碰 [lock]，插件在 create()（持 [lock]）里调 siteRequest 也不会死锁。 */
    private val siteLock = Any()

    /** 当前线程正在执行小岱工具调用（含首次加载插件、查找工具）：插件在这条线程上的 siteRequest 走静默路径。 */
    private val agentToolThread = ThreadLocal<Boolean>()

    fun inAgentToolCall(): Boolean = agentToolThread.get() == true

    /**
     * 取插件站点会话，没有就按声明注册（#631）。插件仍启用、运行时版本与当前记录一致且仍声明 [site] 才给，否则 null：
     * 旧版本残留的运行时拿不回新版本已删掉或改过的站点。与 [publishRecords] 同锁，记录发布前过时的会话已被注销。
     */
    fun siteSession(mgr: SessionManager, pluginId: String, versionCode: Int, site: PluginCasSite): PluginCasSiteSession? =
        synchronized(siteLock) {
            val record = cachedRecords?.firstOrNull { it.id == pluginId }
            if (record?.enabled != true || record.versionCode != versionCode || site !in record.manifest.casSites) return null
            val key = pluginSiteKey(pluginId, site.id)
            mgr.getSiteOrNull(key) as? PluginCasSiteSession
                ?: mgr.register(PluginCasSiteSession(key, site.id, site.entryUrl, site.mustUseWebVpn))
        }

    private val loaded = HashMap<String, LoadedPlugin>()
    @Volatile private var cachedRecords: List<PluginRecord>? = null

    /** 给设置页观察的已安装列表。 */
    var records by mutableStateOf<List<PluginRecord>>(emptyList())
        private set

    /** APK 丢了/读不了的插件 id；列表里标灰，打开时直接报错。 */
    var brokenIds by mutableStateOf<Set<String>>(emptySet())
        private set

    suspend fun refresh() = mutationLock.withLock {
        val before = cachedRecords.orEmpty()
        val list = withContext(Dispatchers.IO) { PluginRegistry.read(appContext) }
        val broken = withContext(Dispatchers.IO) {
            list.filterNot { record ->
                record.root.isNotBlank() && PluginRegistry.packageDir(appContext, record).isDirectory
            }.map { it.id }.toSet()
        }
        publishRecords(before, list)
        withContext(Dispatchers.Main) {
            records = list
            brokenIds = broken
        }
    }

    // ── 安装 ────────────────────────────────────────────────────────────────

    /**
     * 把用户选的 zip 复制到缓存、验签、核对包内文件，再检查入口类。
     *
     * 这一步不执行插件代码，只把 APK 解到临时目录里反射看一眼入口类。
     */
    suspend fun inspect(uri: Uri): PendingPluginInstall = withContext(Dispatchers.IO) {
        val temp = File(appContext.cacheDir, "plugin_import_${System.currentTimeMillis()}.zip")
        try {
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IllegalArgumentException(AppStrings.current.pluginCannotReadFile)
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
        inspectFile(temp)
    }

    /** 校验已经在缓存里的插件包（文件选择器复制来的，或市场下载的）；失败会删掉 [temp]。 */
    suspend fun inspectFile(temp: File): PendingPluginInstall = withContext(Dispatchers.IO) {
        try {
            require(temp.length() in 1..(MAX_PACKAGE_BYTES + 8L * 1024 * 1024)) {
                AppStrings.current.pluginPkgEmptyOrHuge
            }

            val inspected = PluginPackages.inspect(temp)
            val manifest = inspected.runtime
            require(manifest.minAppVersionCode <= BuildConfig.VERSION_CODE) {
                AppStrings.current.pluginRequiresNewerApp(manifest.minAppVersionCode, BuildConfig.VERSION_CODE)
            }
            // A local file or stale market entry can disagree with the signed manifest.
            manifest.requiredCapabilityError()?.let { throw IllegalArgumentException(it) }

            val existing = currentRecords().firstOrNull { it.id == manifest.id }
            if (existing != null) {
                require(existing.signerSha256.isNotBlank() && existing.signerSha256 == inspected.signerSha256) {
                    AppStrings.current.pluginUpdateSigMismatch
                }
                require(manifest.versionCode > existing.versionCode) {
                    AppStrings.current.pluginUpdateVersionOlder(existing.versionCode)
                }
            }

            // dex 插件才需要检查入口类；web 插件不加载代码
            if (manifest.type == "dex") {
                val apkEntry = inspected.files[manifest.dexApk]
                    ?: throw IllegalArgumentException(AppStrings.current.pluginMissingDex(manifest.dexApk))
                val tempApk = File(appContext.cacheDir, "plugin_inspect_${System.nanoTime()}.apk")
                try {
                    PluginPackages.extractOne(temp, apkEntry, tempApk)
                    validateEntryClass(tempApk, manifest)
                } finally {
                    runCatching { tempApk.delete() }
                }
            }

            PendingPluginInstall(
                tempPackage = temp,
                inspected = inspected,
                sizeBytes = temp.length(),
                oldVersionName = existing?.versionName,
                isUpdate = existing != null,
                startsEnabled = pluginShouldStartEnabled(manifest, existing),
                previousRecord = existing,
            )
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    /**
     * 用户确认后落盘并更新 registry：解压到 `<id>/<versionCode>/`，先写暂存目录再改名，
     * 半路失败不会留下半个包。旧版本目录随后清掉，但旧 classloader 可能还有页面在用。
     */
    suspend fun commit(pending: PendingPluginInstall) = mutate {
        val manifest = pending.manifest
        val existingRecords = currentRecords()
        // The install dialog's consent applies only to the version and permissions it inspected.
        if (existingRecords.firstOrNull { it.id == manifest.id } != pending.previousRecord) {
            cancel(pending)
            error(AppStrings.current.pluginStateChanged)
        }
        val pluginDir = File(PluginRegistry.root(appContext), manifest.id).apply { mkdirs() }
        val target = File(pluginDir, manifest.versionCode.toString())
        val staging = File(pluginDir, ".staging-${manifest.versionCode}")
        staging.deleteRecursively()
        staging.mkdirs()
        try {
            PluginPackages.extract(pending.tempPackage, pending.inspected.files.values, staging)
            target.deleteRecursively()
            check(staging.renameTo(target)) { AppStrings.current.pluginSavePkgFailed }
        } catch (t: Throwable) {
            staging.deleteRecursively()
            throw t
        } finally {
            runCatching { pending.tempPackage.delete() }
        }

        val record = PluginRecord(
            id = manifest.id,
            versionCode = manifest.versionCode,
            versionName = manifest.version,
            root = "${manifest.id}/${manifest.versionCode}",
            apk = manifest.dexApk,
            signerSha256 = pending.inspected.signerSha256,
            enabled = pending.startsEnabled,
            toolsEnabled = false,
            installedAt = System.currentTimeMillis(),
            manifest = manifest,
        )
        val next = existingRecords.filterNot { it.id == record.id } + record
        PluginRegistry.write(appContext, next)
        publishRecords(existingRecords, next, record.id)
        // 新版本落定后再清旧版本目录，失败也不影响新版本
        pluginDir.listFiles { f -> f.isDirectory && f.name != target.name }?.forEach { old ->
            runCatching { old.deleteRecursively() }
        }
        if (PluginOverlay.current?.pluginId == record.id) PluginOverlay.close()
        withContext(Dispatchers.Main) {
            records = next
            brokenIds = brokenIds - record.id
        }
    }

    fun cancel(pending: PendingPluginInstall) {
        runCatching { pending.tempPackage.delete() }
    }

    suspend fun setEnabled(id: String, enabled: Boolean) = mutate {
        val records = currentRecords()
        if (enabled) {
            records.firstOrNull { it.id == id }?.manifest?.requiredCapabilityError()?.let {
                throw IllegalArgumentException(it)
            }
        }
        saveRecords(records.withPluginEnabled(id, enabled), id)
    }

    suspend fun sportsRunUi(): PluginWebUi? = withContext(Dispatchers.IO) {
        readSportsRunUi(currentRecords(), PluginRegistry.root(appContext))
    }

    suspend fun setToolsEnabled(id: String, enabled: Boolean) = updateRecord(id) { it.copy(toolsEnabled = enabled) }

    /** 单个工具开关；总开关关着时这些设置留着，重新打开后照旧生效。 */
    suspend fun setToolEnabled(id: String, tool: String, enabled: Boolean) = updateRecord(id) { record ->
        record.copy(
            disabledTools = if (enabled) record.disabledTools - tool else record.disabledTools + tool,
        )
    }

    /** web 插件的 WebVPN 开关；required / off 两档不让改。 */
    suspend fun setVpnEnabled(id: String, enabled: Boolean) = updateRecord(id) { record ->
        if (record.webVpnLocked()) record else record.copy(vpnOverride = enabled)
    }

    private suspend fun updateRecord(id: String, transform: (PluginRecord) -> PluginRecord) =
        mutate {
            val next = currentRecords().map { if (it.id == id) transform(it) else it }
            saveRecords(next, id)
        }

    private suspend fun saveRecords(next: List<PluginRecord>, id: String) {
        val before = currentRecords()
        PluginRegistry.write(appContext, next)
        publishRecords(before, next, id)
        if (PluginOverlay.current?.pluginId == id) PluginOverlay.close()
        withContext(Dispatchers.Main) { records = next }
    }

    suspend fun uninstall(id: String) = mutate {
        val before = currentRecords()
        val next = before.filterNot { it.id == id }
        PluginRegistry.write(appContext, next)
        File(PluginRegistry.root(appContext), id).deleteRecursively()
        File(PluginRegistry.root(appContext), "data/$id").deleteRecursively()
        publishRecords(before, next, id)
        if (PluginOverlay.current?.pluginId == id) PluginOverlay.close()
        withContext(Dispatchers.Main) {
            records = next
            brokenIds = brokenIds - id
        }
    }

    // ── 页面 ────────────────────────────────────────────────────────────────

    fun openPage(pluginId: String, pageId: String): OpenedPluginPage? {
        val loaded = synchronized(lock) {
            val manifest = currentRecords().firstOrNull { it.id == pluginId }?.manifest
            manifest?.androidCompatibilityError()?.let { throw IllegalArgumentException(it) }
            load(pluginId)
        } ?: return null
        val page = runCatching { loaded.plugin.pages().firstOrNull { it.id() == pageId } }.getOrNull()
            ?: return null
        return OpenedPluginPage(page, loaded.runtime, loaded.record.manifest.pageTitle(pageId))
    }

    // ── 后台计时 ────────────────────────────────────────────────────────────

    fun scheduleTimer(runtime: PluginRuntime, endsAtMs: Long, focusDnd: Boolean): Boolean = synchronized(lock) {
        val active = loaded[runtime.pluginId] ?: return false
        val records = currentRecords()
        if (active.runtime !== runtime || !active.current() || active.plugin !is PluginTimerListener ||
            records.none { it.enabled && it.id == runtime.pluginId &&
                it.versionCode == active.record.versionCode && it.installedAt == active.record.installedAt }
        ) return false
        if (!timers.schedule(active.record, endsAtMs, focusDnd)) return false
        timers.reconcile(records, consumeDue = false)
        true
    }

    fun cancelTimer(runtime: PluginRuntime): Boolean = synchronized(lock) {
        val active = loaded[runtime.pluginId] ?: return false
        if (active.runtime !== runtime || !active.current() || !timers.cancel(runtime.pluginId)) return false
        timers.reconcile(currentRecords(), consumeDue = false)
        true
    }

    suspend fun refreshTimers() = mutate {
        val due = synchronized(lock) { timers.reconcile(currentRecords(), consumeDue = true) }
        for (timer in due) {
            val active = load(timer.pluginId)?.takeIf { timer.belongsTo(it.record) } ?: continue
            val listener = active.plugin as? PluginTimerListener ?: continue
            try {
                listener.onTimerElapsed(timer.endsAtMs)
            } catch (e: VirtualMachineError) {
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "插件计时回调失败：${timer.pluginId}", t) // l10n-ignore
            }
        }
    }

    // ── 工具 ────────────────────────────────────────────────────────────────

    fun toolDefinitions(): String =
        JsonArray(currentRecords().registeredTools().map { it.definition() }.toList()).toString()

    fun toolDiscoveryScope(name: String): String = currentRecords().registeredTools()
        .firstOrNull { it.name == name }?.record?.let { "${it.id}:${it.versionCode}:${it.installedAt}:${it.signerSha256}" }.orEmpty()

    fun executeTool(name: String, argsJson: String): String {
        val registered = currentRecords().registeredTools().firstOrNull { it.name == name }
            ?: return "error: not_found; tool: $name"
        return registered.execute(argsJson) { validatedArgs -> asAgentTool { runTool(registered, name, validatedArgs) } }
    }

    private fun <T> asAgentTool(block: () -> T): T {
        val outer = agentToolThread.get()
        agentToolThread.set(true)
        try {
            return block()
        } finally {
            agentToolThread.set(outer)
        }
    }

    private fun runTool(registered: RegisteredPluginTool, name: String, validatedArgs: String): String {
        val loaded = synchronized(lock) {
            // A change since validation requires a fresh tool invocation against the new definition.
            val current = currentRecords().registeredTools().firstOrNull { it.name == name }
            if (current == registered) load(registered.record.id) else null
        } ?: return "error: plugin_unavailable; id: ${registered.record.id}"
        val tool = runCatching { loaded.plugin.tools().firstOrNull { it.name() == registered.tool.name } }.getOrNull()
            ?: return "error: not_found; tool: $name"
        return try {
            tool.execute(validatedArgs).take(MAX_TOOL_RESULT)
        } catch (e: VirtualMachineError) {
            throw e
        } catch (t: Throwable) {
            "error: plugin_failed; tool: $name; reason: " +
                (t.message?.take(120) ?: t.javaClass.simpleName)
        }
    }

    // ── 加载 ────────────────────────────────────────────────────────────────

    private fun load(id: String): LoadedPlugin? = synchronized(lock) {
        val record = currentRecords().firstOrNull { it.id == id } ?: return null
        if (!record.enabled || id in brokenIds) return null
        record.manifest.androidCompatibilityError()?.let {
            Log.w(TAG, "无法加载插件 $id：$it") // l10n-ignore
            return null
        }
        loaded[id]?.takeIf { it.record.versionCode == record.versionCode && it.current() }?.let { return it }

        if (record.manifest.type != "dex") return null
        val apk = PluginRegistry.apkFile(appContext, record)
        if (!apk.isFile) return null
        val dexDir = File(appContext.codeCacheDir, "plugin_dex/$id/${record.versionCode}")
        if (!dexDir.exists() && !dexDir.mkdirs()) {
            Log.w(TAG, "无法创建 dex 目录 $dexDir") // l10n-ignore
            return null
        }
        val demo = com.xjtu.toolbox.dev.DemoOptions.schedule
        val current = com.xjtu.toolbox.dev.DemoOptions.captureSession(demo)
        if (!current()) return null
        return try {
            val loader = PluginDexLoader(apk.absolutePath, dexDir, appContext.classLoader)
            val cls = Class.forName(record.manifest.entryClass, true, loader)
            val entry = cls.getDeclaredConstructor().newInstance() as PluginEntry
            val runtime = PluginRuntime(
                appContext = appContext,
                pluginId = id,
                loginState = ProcessLoginState.get(appContext).loginState,
                apkFile = apk,
                packageDir = PluginRegistry.packageDir(appContext, record),
                versionCode = record.versionCode,
                casSites = record.manifest.casSites,
                demo = demo,
                current = current,
            )
            val plugin: Plugin = entry.create(runtime)
            LoadedPlugin(record, loader, plugin, runtime, current).takeIf { current() }?.also { loaded[id] = it }
        } catch (e: VirtualMachineError) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "加载插件 $id 失败", t) // l10n-ignore
            null
        }
    }

    // ── 内部 ────────────────────────────────────────────────────────────────

    private suspend fun <T> mutate(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        mutationLock.withLock { block() }
    }

    /**
     * 发布新的插件记录（#631）：先注销不再生效的站点会话（插件停用 / 卸载、站点删掉或配置改了），
     * 清掉它们在所有账号命名空间里的快照并等落盘，再在同一把 [siteLock] 内换上新记录——
     * [siteSession] 看到新记录时，旧配置的会话与快照都已不在。不可取消：注册表已写盘，这一步不能半途而废。
     */
    private suspend fun publishRecords(before: List<PluginRecord>, next: List<PluginRecord>, id: String? = null) =
        withContext(Dispatchers.IO + NonCancellable) {
            val wanted = next.filter { it.enabled }.flatMap { r -> r.manifest.casSites.map { pluginSiteKey(r.id, it.id) to it } }.toMap()
            synchronized(siteLock) {
                val stale = before.flatMap { r -> r.manifest.casSites.map { pluginSiteKey(r.id, it.id) to it } }
                    .filter { (key, site) -> wanted[key] != site }.mapTo(HashSet()) { it.first }
                // 不强创建登录态：没有就只清快照，会话等 siteRequest / 插件网页按需注册
                ProcessLoginState.getOrNull()?.sessionManager?.let { mgr ->
                    stale += mgr.registeredSiteKeys().filter { key ->
                        key.startsWith("plugin:") && (mgr.getSiteOrNull(key) as? PluginCasSiteSession)
                            ?.let { wanted[key]?.run { entryUrl == it.entryUrl && mustUseWebVpn == it.mustUseWebVpn } } != true
                    }
                    stale.forEach(mgr::unregister)
                }
                if (stale.isNotEmpty()) runCatching {
                    val suffixes = AccountStore().list().map { AccountContext.suffixFor(it.accountId) } + SessionManager.ANONYMOUS_SUFFIX
                    suffixes.distinct().forEach { SessionBackend.removeSnapshots(it, stale) }
                    SiteSnapshots.awaitPending()
                }.onFailure { Log.w(TAG, "清理插件站点快照失败：${it.message}") } // l10n-ignore
                cachedRecords = next
            }
            synchronized(lock) {
                cachedRecords = next
                id?.let(loaded::remove)
                timers.reconcile(next, consumeDue = false)
            }
        }

    private fun currentRecords(): List<PluginRecord> = synchronized(lock) {
        cachedRecords ?: PluginRegistry.read(appContext).also { cachedRecords = it }
    }

    private fun validateEntryClass(apk: File, manifest: PluginManifest) {
        val dexDir = File(appContext.codeCacheDir, "plugin_dex/_inspect/${System.nanoTime()}")
        dexDir.mkdirs()
        try {
            val loader = PluginDexLoader(apk.absolutePath, dexDir, appContext.classLoader)
            val cls = try {
                Class.forName(manifest.entryClass, false, loader)
            } catch (e: ClassNotFoundException) {
                throw IllegalArgumentException(AppStrings.current.pluginEntryNotFound(manifest.entryClass))
            } catch (e: LinkageError) {
                throw IllegalArgumentException(AppStrings.current.pluginEntryLoadFailed(e.message.orEmpty()))
            }
            require(PluginEntry::class.java.isAssignableFrom(cls)) {
                AppStrings.current.pluginEntryBadType(manifest.entryClass)
            }
            val dexCount = ZipFile(apk).use { zip ->
                zip.entries().asSequence().count { it.name.matches(Regex("classes\\d*\\.dex")) }
            }
            require(dexCount in 1..MAX_DEX_FILES) { "dex 文件数 $dexCount 超出 1–$MAX_DEX_FILES" } // l10n-ignore
        } finally {
            runCatching { dexDir.deleteRecursively() }
        }
    }

    private class LoadedPlugin(
        val record: PluginRecord,
        @Suppress("unused") val loader: PluginDexLoader,
        val plugin: Plugin,
        val runtime: PluginRuntime,
        val current: () -> Boolean,
    )

    companion object {
        @Volatile
        private var instance: PluginManager? = null

        fun get(context: Context): PluginManager = instance ?: synchronized(this) {
            instance ?: PluginManager(context.applicationContext).also { instance = it }
        }
    }
}

/** New UI extensions opt in; updates inherit only the same target, and type changes opt out. */
internal fun pluginShouldStartEnabled(manifest: PluginManifest, previous: PluginRecord?): Boolean = when {
    manifest.isWebUi -> previous?.manifest?.isWebUi == true &&
        previous.manifest.webUiTarget == manifest.webUiTarget && previous.enabled
    previous?.manifest?.isWebUi == true -> false
    // 更新沿用原来的开关：停用过的不因为更新又开起来
    else -> previous?.enabled ?: true
}
