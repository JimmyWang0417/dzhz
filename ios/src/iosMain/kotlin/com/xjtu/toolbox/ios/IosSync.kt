package com.xjtu.toolbox.ios

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryFile
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPlan
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.ArchivePlanOutcome
import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.ImportResult
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.remote.RemoteBackupChannel
import com.xjtu.toolbox.archive.remote.RemoteBackupHost
import com.xjtu.toolbox.archive.remote.WebDavBackupChannel
import com.xjtu.toolbox.archive.remote.WebDavSyncStore
import com.xjtu.toolbox.archive.sync.SyncBaseline
import com.xjtu.toolbox.archive.sync.SyncBaselineStorage
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.archive.sync.SyncRollbackStorage
import com.xjtu.toolbox.archive.sync.SyncSnapshotProvider
import com.xjtu.toolbox.archive.sync.SyncTransport
import com.xjtu.toolbox.archive.sync.SyncTrigger
import com.xjtu.toolbox.archive.sync.SyncZipCodec
import com.xjtu.toolbox.archive.sync.UnifiedSyncEngine
import com.xjtu.toolbox.archive.sync.WebDavSyncTransport
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta
import com.xjtu.toolbox.core.net.webdav.WebDavClient
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.core.net.webdav.WebDavObjectResult
import com.xjtu.toolbox.platform.AnonymousId
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootPath
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.AppJson
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.ContentType
import io.ktor.http.URLProtocol
import kotlin.concurrent.Volatile
import kotlin.native.concurrent.ThreadLocal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import platform.Foundation.NSFileManager
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_interface_type_wired
import platform.Network.nw_path_get_status
import platform.Network.nw_path_is_expensive
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_uses_interface_type
import platform.UIKit.UIDevice
import platform.UIKit.UIUserInterfaceIdiomPad
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_queue_create
import com.xjtu.toolbox.ios.l10n.IosStrings

private const val TAG = "IosSync"

/** 只接受 HTTPS：公共层还放行局域网的明文地址，密码会跟着请求明文出去。 */
private val httpsOnly = createClientPlugin("HttpsOnly") {
    onRequest { request, _ ->
        require(request.url.protocol == URLProtocol.HTTPS) { IosStrings.current.syncHttpsOnly }
    }
}

private fun webDavClient() = WebDavClient(clientProvider = {
    HttpClient(toolboxEngine()) {
        expectSuccess = false
        // 跟着跳转走会把密码带到别的站点
        followRedirects = false
        install(httpsOnly)
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            requestTimeoutMillis = 60_000
            socketTimeoutMillis = 30_000
        }
    }
})

/** 这个线程刚读出来的地址。预览和同步会同时读，按线程分开才不会拿错。 */
@ThreadLocal
private var latestConfig: WebDavConfig? = null

/** WebDAV 备份与多端同步，整个 App 一份：手动和自动用同一个引擎，不会同时跑两次。 */
internal object IosSync {
    /** 地址、选项放普通存储，用户名和密码只进钥匙串。两份都不进存档。 */
    val store: WebDavSyncStore by lazy {
        WebDavSyncStore(
            configStore = keyValueStore(ArchiveRegistry.WEBDAV_SYNC_STORE),
            credentialStore = secureKeyValueStore(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE),
        )
    }

    /** 同步改了本机数据之后在主线程调用。 */
    @Volatile
    var refreshAppearance: () -> Unit = {}

    /** 不直接放在存储根目录：那里的 json 会被当成一份存储。 */
    private val folder: String get() = "${keyValueStoreRootPath()}/sync"
    private val rollbackPath: String get() = "$folder/rollback.json"

    private val baselines = IosBaselineStorage("$folder/baseline.json")

    /**
     * 删除账号时调用。撤销记录里有改之前的对话、课表原文；基线则必须一起删：
     * 它记着「上次两边都有」，本机清空以后再登录，三方合并会当成用户在这台手机上删了，把云端和其他设备的也删掉。
     */
    fun forgetHistory() {
        NSFileManager.defaultManager.removeItemAtPath(rollbackPath, null)
        forgetBaseline()
    }

    /** 本机少掉的东西不是用户逐条删的时候调用。没有基线，下次同步两边取并集，只补不删。 */
    fun forgetBaseline() = baselines.forget()

    /** 第一次要在主线程取：要看是手机还是平板。 */
    val engine: UnifiedSyncEngine by lazy {
        val channel = IosSyncChannel(WebDavSyncTransport(webDavClient()))
        UnifiedSyncEngine(
            formFactor = formFactor,
            deviceId = AnonymousId.get(),
            transport = channel,
            loadConfig = { store.toWebDavConfig().also { latestConfig = it } },
            loadOptions = {
                // 引擎每同步一次只在开头读一次选项，紧跟在读地址之后、同一个线程里；预览不读选项
                store.loadAutoSyncState().options.also { IosSyncProvider.begin(checkNotNull(latestConfig)) }
            },
            provider = IosSyncProvider,
            zipCodec = channel,
            baselineStorage = baselines,
            rollbackStorage = IosRollbackStorage(rollbackPath),
            onOutcome = { outcome ->
                IosSyncProvider.end()
                if (outcome is SyncOutcome.Synced && outcome.changedLocal) {
                    dispatch_async(dispatch_get_main_queue()) { refreshAfterIosArchive(refreshAppearance) }
                }
            },
        )
    }

    val formFactor: DeviceFormFactor by lazy {
        if (UIDevice.currentDevice.userInterfaceIdiom == UIUserInterfaceIdiomPad) DeviceFormFactor.TABLET_WIDE
        else DeviceFormFactor.MOBILE_COMPACT
    }

    /** 设置页「WebDAV 云端备份」用的宿主。[workspace] 为空是没登录时先恢复数据。 */
    fun host(workspace: IosWorkspace?, onChanged: () -> Unit): RemoteBackupHost = object : RemoteBackupHost {
        private var opened: IosArchiveImport? = null

        override val store: WebDavSyncStore = IosSync.store
        override val channel: RemoteBackupChannel = WebDavBackupChannel(store, webDavClient())
        override val platformNotice: String? = null
        override val persistCredentialsSupported: Boolean = true
        override val syncEngine: UnifiedSyncEngine = engine
        override val formFactor: DeviceFormFactor = IosSync.formFactor
        override val supportsWifiOnlyConstraint: Boolean = true

        override suspend fun exportArchiveZip(): Result<ByteArray> = withContext(Dispatchers.IO) {
            try {
                Result.success(IosArchive.export())
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        override suspend fun planRemoteZip(zipBytes: ByteArray, mode: ArchiveImportMode): ArchivePlanOutcome =
            withContext(Dispatchers.IO) {
                val archive = IosArchive.open(zipBytes, workspace)
                opened = archive
                archive.plan(mode)
            }

        override suspend fun applyRemotePlan(plan: ArchiveImportPlan): ImportResult = withContext(Dispatchers.IO) {
            opened?.apply(plan) ?: ImportResult.Failed(IosStrings.current.syncRefetchBackup)
        }

        override fun discardRemotePreview() {
            opened = null
        }

        override fun onUserLocalDataChanged() = onChanged()
    }
}

/**
 * 回到前台时的自动同步。系统不保证后台能跑，所以只在用户打开应用时做：
 * 离上次够久就同步一次，失败按公共层算好的时间退避，密码不对就停下等用户处理。
 */
internal object IosAutoSync {
    /** 选了「仅打开应用」时，来回切应用不必每次都同步。 */
    private const val OPEN_GAP_MINUTES = 10
    private const val MIN_INTERVAL_MINUTES = 30
    private val running = Mutex()

    suspend fun runIfDue(workspace: IosWorkspace) {
        // 演示账号不联网
        if (workspace.session?.isCurrent() != true) return
        if (!running.tryLock()) return
        try {
            if (!withContext(Dispatchers.IO) { isDue() }) return
            val engine = withContext(Dispatchers.Main) {
                IosSync.refreshAppearance = workspace.refreshAppearance
                IosSync.engine
            }
            withContext(Dispatchers.IO) {
                val outcome = engine.syncNow(SyncTrigger.AUTO_APP_START)
                // 没真的跑就不改上次的结果
                if (outcome !is SyncOutcome.Skipped) IosSync.store.recordAutoSyncOutcome(outcome, iosNowMs())
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            // 多半是手机还没解锁、钥匙串读不到，下次回到前台再试
            Log.w(TAG, "自动同步没有进行：${e::class.simpleName}") // l10n-ignore
        } finally {
            running.unlock()
        }
    }

    private suspend fun isDue(): Boolean {
        val state = IosSync.store.loadAutoSyncState()
        if (!state.options.enabled || state.pausedAuth || !IosSync.store.isConfigured()) return false
        val now = iosNowMs()
        if (now < state.nextRetryAtMs) return false
        val minutes = state.options.intervalMinutes.let { if (it <= 0) OPEN_GAP_MINUTES else it.coerceAtLeast(MIN_INTERVAL_MINUTES) }
        // 时钟往回拨过的话上次的时间在未来，按到期算
        if (state.lastAtMs in 1..now && now - state.lastAtMs < minutes * 60_000L) return false
        return !state.options.wifiOnly || IosWifi.isConnected()
    }
}

/** 是不是连着 Wi-Fi（或网线）。别人手机开的热点按流量算。 */
private object IosWifi {
    private val connected = MutableStateFlow<Boolean?>(null)
    private val monitor by lazy {
        nw_path_monitor_create().also { monitor ->
            nw_path_monitor_set_queue(monitor, dispatch_queue_create("com.xjtu.toolbox.sync.network", null))
            nw_path_monitor_set_update_handler(monitor) { path ->
                connected.value = nw_path_get_status(path) == nw_path_status_satisfied && !nw_path_is_expensive(path) &&
                    (nw_path_uses_interface_type(path, nw_interface_type_wifi) ||
                        nw_path_uses_interface_type(path, nw_interface_type_wired))
            }
            nw_path_monitor_start(monitor)
        }
    }

    /** 系统还没回报时等一会儿，等不到按没连算。 */
    suspend fun isConnected(): Boolean {
        monitor
        return withTimeoutOrNull(2_000L) { connected.filterNotNull().first() } == true
    }

    fun isConnectedNow(): Boolean = connected.value == true
}

private data class IosSyncOwner(val accountId: String?, val epoch: Long)

/**
 * 正在进行的一轮同步。[config] 每轮都是新的对象，引擎原样传给每个请求，
 * 靠它分得清一个请求是这一轮的，还是同时在做的预览。
 */
private class IosSyncRun(val config: WebDavConfig, val owner: IosSyncOwner) {
    @Volatile
    var suffixes: List<String>? = null

    /** 这一轮刚取回来的内容，解包时靠它认出是不是这一轮的。 */
    @Volatile
    var fetched: ByteArray? = null
}

/** 给引擎读写本机数据。一轮同步从头到尾只认开始时的那个账号，中途换了就停。 */
private object IosSyncProvider : SyncSnapshotProvider {
    @Volatile
    var run: IosSyncRun? = null
        private set

    private fun current() = IosSyncOwner(AccountContext.activeAccountId, AccountContext.switchEpoch)

    fun begin(config: WebDavConfig) {
        run = IosSyncRun(config, current())
    }

    fun end() {
        run = null
    }

    /** 引擎正常收尾会报结果；中途抛出来（取消、读不到钥匙串）不报，在每个可能抛的地方自己清。 */
    inline fun <T> endOnFailure(block: () -> T): T = try {
        block()
    } catch (e: Throwable) {
        end()
        throw e
    }

    override val createdBy: String = IosArchive.CREATED_BY
    override val appVersion: String get() = IosArchive.appVersion

    /** 这一端没有自定义头像。 */
    override val supportsBinaryFiles: Boolean = false

    override fun acceptsStore(base: String, suffix: String): Boolean = IosArchiveRules.acceptsStore(base)
    override fun acceptsFile(suffix: String, relPath: String): Boolean = IosArchiveRules.acceptsFile(suffix, relPath)

    override fun accounts(): List<ArchiveAccount> {
        val owner = run?.owner
        check(owner == null || owner == current()) { IosStrings.current.syncAccountChangedStop }
        // 没有账号时本机几乎是空的，和云端一比会被当成全删了
        return IosArchiveSnapshot.accounts().also { check(it.isNotEmpty()) { IosStrings.current.syncLoginRequired } }
    }

    override fun readStores(): List<StoreSnapshot> = IosArchiveSnapshot.stores(accounts())
    override fun readFiles(): List<ArchiveFile> = IosArchiveSnapshot.files(accounts())
    override fun readBinaryFiles(): List<ArchiveBinaryFile> = emptyList()

    /** 引擎每轮一开始就要一次，后缀那时算好留着，后面再要就不会抛。 */
    override fun importTarget(): ArchiveImportTarget = endOnFailure {
        val active = run
        val owner = active?.owner ?: current()
        val suffixes = active?.suffixes
            ?: IosArchiveSnapshot.suffixes(IosArchiveSnapshot.accounts()).also { active?.suffixes = it }
        IosArchiveTarget(
            accountId = owner.accountId,
            suffixes = suffixes,
            isCurrent = { current() == owner },
            currentAccount = { AccountContext.activeAccountId },
        )
    }

    override fun isNetworkAllowed(wifiOnly: Boolean): Boolean = !wifiOnly || IosWifi.isConnectedNow()
}

/**
 * 给引擎收发和解压云端的内容，顺带看着这一轮有没有被取消。
 * 预览也走这里，预览被取消不影响正在跑的同步。
 */
private class IosSyncChannel(private val transport: SyncTransport) : SyncTransport, SyncZipCodec {
    override suspend fun getObject(config: WebDavConfig, relativePath: String, maxBytes: Long): Result<WebDavObjectResult> {
        val result = request(config) { transport.getObject(config, relativePath, maxBytes) }
        runOf(config)?.fetched = result.getOrNull()?.bytes
        return result
    }

    override suspend fun headObject(config: WebDavConfig, relativePath: String): Result<RemoteBackupMeta> =
        request(config) { transport.headObject(config, relativePath) }

    override suspend fun putObject(
        config: WebDavConfig,
        relativePath: String,
        bytes: ByteArray,
        contentType: ContentType,
        ifMatch: String?,
        ifNoneMatch: String?,
        maxBytes: Long,
    ): Result<RemoteBackupMeta> = request(config) {
        transport.putObject(config, relativePath, bytes, contentType, ifMatch, ifNoneMatch, maxBytes)
    }

    override suspend fun deleteObject(config: WebDavConfig, relativePath: String): Result<Boolean> =
        request(config) { transport.deleteObject(config, relativePath) }

    private fun runOf(config: WebDavConfig): IosSyncRun? = IosSyncProvider.run?.takeIf { it.config === config }

    /** 取消会让引擎直接退出，不报结果。 */
    private inline fun <T> request(config: WebDavConfig, send: () -> Result<T>): Result<T> = try {
        send().also { if (it.exceptionOrNull() is CancellationException && runOf(config) != null) IosSyncProvider.end() }
    } catch (e: Throwable) {
        if (runOf(config) != null) IosSyncProvider.end()
        throw e
    }

    override fun encode(entries: Map<String, ByteArray>): ByteArray = IosZip.encode(entries)

    override suspend fun decode(bytes: ByteArray): Map<String, ByteArray> {
        val ours = IosSyncProvider.run?.fetched === bytes
        try {
            // 预览在重组前就筛掉用不上的：别的账号有一份解不开的存储时，不能连自己的也看不了
            return withContext(Dispatchers.Default) { IosZip.decode(bytes).let { if (ours) it else IosArchive.forPreview(it) } }
        } catch (cancel: CancellationException) {
            if (ours) IosSyncProvider.end()
            throw cancel
        }
    }
}

@Serializable
private data class IosSavedBaseline(
    /** 存的时候本机有哪些账号。基线里自己也记，这里只为装回旧版本时还读得懂。 */
    val accounts: List<String>,
    val baseline: SyncBaseline,
)

/** 上次同步后两边一致的样子，按云端地址分开记，只有散列。 */
private class IosBaselineStorage(private val path: String) : SyncBaselineStorage {
    private val lock = Any()

    /** 同步跑到一半基线作废了，这一轮算出来的也不能再存回去。 */
    private var forgotten = false

    override fun load(destinationKey: String): SyncBaseline? = IosSyncProvider.endOnFailure {
        synchronizedBlock(lock) {
            forgotten = false
            readAll()[destinationKey]?.baseline
        }
    }

    override fun save(destinationKey: String, baseline: SyncBaseline) = IosSyncProvider.endOnFailure {
        val local = IosArchiveSnapshot.accounts().map { it.accountId }
        synchronizedBlock(lock) {
            if (!forgotten) write(readAll() + (destinationKey to IosSavedBaseline(local, baseline)))
        }
    }

    override fun clear(destinationKey: String) = synchronizedBlock(lock) {
        val all = readAll()
        if (destinationKey in all) write(all - destinationKey)
    }

    fun forget() = synchronizedBlock(lock) {
        forgotten = true
        val files = NSFileManager.defaultManager
        check(!files.fileExistsAtPath(path) || files.removeItemAtPath(path, null)) { IosStrings.current.syncRecordClearFailed }
    }

    private fun write(all: Map<String, IosSavedBaseline>) = writeIosFile(path, AppJson.encodeToString(all).encodeToByteArray())

    private fun readAll(): Map<String, IosSavedBaseline> = runCatching {
        readIosText(path)?.let { AppJson.decodeFromString<Map<String, IosSavedBaseline>>(it) }
    }.getOrNull().orEmpty()
}

/** 最近几次同步改之前的内容，「撤销上次同步」用。 */
private class IosRollbackStorage(private val path: String) : SyncRollbackStorage {
    override fun loadAll(): String? = readIosText(path)
    override fun saveAll(json: String) = IosSyncProvider.endOnFailure { writeIosFile(path, json.encodeToByteArray()) }
}
