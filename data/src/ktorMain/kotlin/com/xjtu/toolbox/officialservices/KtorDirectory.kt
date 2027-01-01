package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.account.AccountCleanup
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.BrowserLoginScope
import com.xjtu.toolbox.account.BrowserSessionHandoff
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.browserCookieInstalls
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.auth.SiteRules
import com.xjtu.toolbox.auth.YwtbToken
import com.xjtu.toolbox.auth.campusIcon
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.auth.casText
import com.xjtu.toolbox.auth.channel
import com.xjtu.toolbox.auth.ktorCampusPublicClient
import com.xjtu.toolbox.browser.browserCarriesCampusSession
import com.xjtu.toolbox.browser.browserHost
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.settings.cacheOwnerFilter
import com.xjtu.toolbox.settings.visitAppCache
import io.github.dzhz.ui.platform.BitmapLruCache
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import kotlin.concurrent.Volatile
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

internal const val OFFICIAL_SERVICE_ICON_CACHE_DIR = "official_service_icons"
private const val OFFICIAL_SERVICES_CACHE_PREFIX = "official_services_cache_"
private const val MAX_OFFICIAL_SERVICES_CACHE_BYTES = 4 * 1024 * 1024
private const val MAX_ICON_BYTES = 512 * 1024
private const val MAX_ICON_FILES = 128
private const val MAX_ICON_TOTAL_BYTES = 16L * 1024 * 1024

@Volatile
private var knownOfficialCacheRoot: String? = null

private fun officialServicesPartition(accountId: String): String =
    casSha256(accountId.encodeToByteArray()).toHexString()

private fun officialServicesCacheStoreName(accountId: String): String =
    OFFICIAL_SERVICES_CACHE_PREFIX + officialServicesPartition(accountId)

private fun officialServiceIconFileName(url: String): String =
    casSha256(url.encodeToByteArray()).toHexString() + ".img"

private fun officialServiceIconDir(root: String, accountId: String): Path =
    Path(root, OFFICIAL_SERVICE_ICON_CACHE_DIR, officialServicesPartition(accountId))

private fun clearOfficialServicesRawStore(accountId: String) {
    keyValueStore(officialServicesCacheStoreName(accountId)).erasePartition()
}

private fun deleteDirectoryContents(dir: Path) {
    val fs = SystemFileSystem
    if (!fs.exists(dir) || fs.resolve(dir) != dir) return
    for (entry in fs.list(dir)) {
        if (entry.parent != dir) continue
        val metadata = fs.metadataOrNull(entry) ?: continue
        if (fs.resolve(entry) != entry) continue
        if (metadata.isRegularFile) fs.delete(entry, mustExist = false)
    }
    fs.delete(dir, mustExist = false)
}

/** Wipe one account's cached official services JSON and its cached icons. */
internal suspend fun clearOfficialServicesCache(
    accountId: String,
    cacheDirectory: suspend () -> String,
) {
    if (accountId.isBlank()) return
    val cleanup = AccountCleanup()
    cleanup.step { clearOfficialServicesRawStore(accountId) }
    cleanup.step {
        val root = knownOfficialCacheRoot ?: cacheDirectory().also { knownOfficialCacheRoot = it }
        deleteDirectoryContents(officialServiceIconDir(root, accountId))
    }
    cleanup.finish()
}

/** Measure or clear one account's raw JSON cache and disk-backed icon cache. */
internal suspend fun visitOfficialServicesCache(
    accountId: String,
    clear: Boolean,
    cacheDirectory: suspend () -> String,
): Long {
    if (accountId.isBlank()) return 0L
    val rawBytes = runCatching {
        val store = keyValueStore(officialServicesCacheStoreName(accountId))
        val size = store.withFreshSnapshot {
            store.getString(OfficialServicesQuery.CACHE_KEY)?.encodeToByteArray()?.size?.toLong() ?: 0L
        }
        if (clear) store.erasePartition()
        size
    }.getOrDefault(0L)
    val root = try {
        cacheDirectory().also { knownOfficialCacheRoot = it }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        return rawBytes
    }
    val partition = officialServicesPartition(accountId)
    val iconBytes = visitAppCache(
        root = root,
        clear = clear,
        directories = setOf(OFFICIAL_SERVICE_ICON_CACHE_DIR),
        include = cacheOwnerFilter(listOf(OFFICIAL_SERVICE_ICON_CACHE_DIR), partition),
    )
    return rawBytes + iconBytes
}

private fun readCachedIconBytes(dir: Path, url: String): ByteArray? {
    val fs = SystemFileSystem
    val file = Path(dir, officialServiceIconFileName(url))
    return try {
        val meta = fs.metadataOrNull(file) ?: return null
        if (!meta.isRegularFile || fs.resolve(file) != file) return null
        if (meta.size !in 1L..MAX_ICON_BYTES) {
            fs.delete(file, mustExist = false)
            return null
        }
        fs.source(file).buffered().use { it.readByteArray() }.takeIf { it.size in 1..MAX_ICON_BYTES }
    } catch (_: Exception) {
        null
    }
}

@OptIn(ExperimentalUuidApi::class)
private fun writeCachedIconBytes(
    dir: Path,
    url: String,
    data: ByteArray,
    lastModifiedMillis: (String) -> Long,
) {
    if (data.size !in 1..MAX_ICON_BYTES) return
    val fs = SystemFileSystem
    try {
        fs.createDirectories(dir)
        if (fs.resolve(dir) != dir) return
        val target = Path(dir, officialServiceIconFileName(url))
        val tmp = Path(dir, ".${Uuid.random()}.tmp")
        try {
            fs.sink(tmp).buffered().use { it.write(data) }
            fs.atomicMove(tmp, target)
        } finally {
            fs.delete(tmp, mustExist = false)
        }
        pruneIconDirectory(dir, preserve = target.name, lastModifiedMillis = lastModifiedMillis)
    } catch (_: Exception) {
        // Best-effort disk cache.
    }
}

private fun pruneIconDirectory(
    dir: Path,
    preserve: String,
    lastModifiedMillis: (String) -> Long,
) {
    val fs = SystemFileSystem
    if (!fs.exists(dir) || fs.resolve(dir) != dir) return
    data class Entry(val path: Path, val size: Long, val mtime: Long)
    val files = fs.list(dir).mapNotNull { entry ->
        if (entry.parent != dir || entry.name.endsWith(".tmp")) return@mapNotNull null
        val meta = fs.metadataOrNull(entry) ?: return@mapNotNull null
        if (!meta.isRegularFile || fs.resolve(entry) != entry) return@mapNotNull null
        Entry(entry, meta.size.coerceAtLeast(0L), lastModifiedMillis(entry.toString()))
    }.sortedBy { it.mtime }
    var count = files.size
    var total = files.sumOf { it.size }
    for (entry in files) {
        if (count <= MAX_ICON_FILES && total <= MAX_ICON_TOTAL_BYTES) break
        if (entry.path.name == preserve) continue
        fs.delete(entry.path, mustExist = false)
        count--
        total -= entry.size
    }
}

/** Each committed account owns separate memory, verbatim JSON, and bounded icon caches. */
internal class KtorDirectory(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val owner: String?,
    @Suppress("UNUSED_PARAMETER") cache: ScheduleCacheStore,
    private val cacheDirectory: suspend () -> String,
    private val lastModifiedMillis: (String) -> Long,
    private val isOnline: () -> Boolean?,
) : OfficialServicesSource {
    override val offlineIndex: OfficialServiceIndex? = null
    val icons = BitmapLruCache(4L * 1024 * 1024)

    fun cachedIcon(url: String) = withAccountLock { if (current(owner)) icons[url] else null }

    suspend fun icon(url: String) = try {
        cachedIcon(url) ?: withContext(Dispatchers.Default) {
            val accountId = owner ?: return@withContext null
            if (!current(accountId)) return@withContext null
            val dir = try {
                cacheDirectory().let { root ->
                    knownOfficialCacheRoot = root
                    officialServiceIconDir(root, accountId)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            val diskBytes = dir?.let { readCachedIconBytes(it, url) }
            val diskBitmap = diskBytes?.let(::decodeIconBitmap)
            if (diskBitmap != null) return@withContext diskBitmap
            if (!current(accountId)) return@withContext null
            val data = ktorCampusPublicClient.campusIcon(url) ?: return@withContext null
            val bitmap = decodeIconBitmap(data) ?: return@withContext null
            if (dir != null && current(accountId)) writeCachedIconBytes(dir, url, data, lastModifiedMillis)
            bitmap
        }?.let { bitmap ->
            currentCoroutineContext().ensureActive()
            withAccountLock {
                bitmap.takeIf { current(owner) }?.also { icons[url] = it }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun decodeIconBitmap(data: ByteArray) = run {
        val size = decodeImageSize(data) ?: return@run null
        if (size.width.toLong() * size.height > 4096L * 4096L) return@run null
        decodeImage(data, size, 256)
    }

    override fun accountSnapshot() = OfficialServicesAccountSnapshot(
        AccountContext.switchEpoch, AccountContext.activeAccountId, AccountContext.suffixFor(owner),
    )

    override fun readCache(accountId: String?): String? {
        if (accountId.isNullOrBlank() || !current(accountId)) return null
        return runCatching {
            val store = keyValueStore(officialServicesCacheStoreName(accountId))
            store.withFreshSnapshot { store.getString(OfficialServicesQuery.CACHE_KEY) }
        }.getOrNull()
    }

    override fun writeCache(accountId: String?, raw: String) {
        if (accountId.isNullOrBlank() || !current(accountId)) return
        if (raw.isBlank() || raw.encodeToByteArray().size > MAX_OFFICIAL_SERVICES_CACHE_BYTES) return
        runCatching {
            keyValueStore(officialServicesCacheStoreName(accountId))
                .putStringDurably(OfficialServicesQuery.CACHE_KEY, raw)
        }
    }

    private fun current(id: String?) = owner != null && owner == id && accounts.ownsSession(epoch, owner)

    suspend fun warmUpSso() {
        if (!current(owner)) return
        accounts.withAccount(epoch) { it.prepareBrowserSso() }
    }

    fun browserSession(url: String, scope: BrowserLoginScope = BrowserLoginScope.DIRECTORY_TAP): BrowserSessionHandoff {
        val host = browserHost(url).ifEmpty { null }
        if (!url.startsWith("https://") || !browserCarriesCampusSession(host, destinationHost = null, url = url)) {
            return BrowserSessionHandoff(url, { false }) { emptyList() }
        }
        return BrowserSessionHandoff(url, { current(owner) }) {
            accounts.withAccount(epoch) { it.browserCookieInstalls(url, scope) }
        }
    }

    fun openInBrowser(url: String, pageVisible: () -> Boolean, open: (String) -> Unit) {
        withAccountLock {
            if (current(owner) && pageVisible()) open(url)
        }
    }

    suspend fun offCampus(mode: String): Boolean? {
        fun checkOwner() {
            if (!current(owner)) throw CancellationException(DataStrings.current.ktorAccountSwitched)
        }
        checkOwner()
        val verdict = try {
            accounts.withAccount(epoch) { it.directoryOffCampus(mode, isOnline) }
        } catch (_: AccountSwitchedException) {
            throw CancellationException(DataStrings.current.ktorAccountSwitched)
        }
        checkOwner()
        return verdict
    }

    override suspend fun fetchRaw(accountEpoch: Long): String {
        if (accountEpoch != epoch || !current(owner)) throw AccountSwitchedException("")
        return accounts.withAccount(epoch) { session ->
            val channel = session.channel(LoginType.YWTB, interactive = true)
            val token = channel.token(SiteRules.YWTB_TOKEN)?.takeIf { it.isNotBlank() } ?: throw AuthExpiredException()
            channel.send(
                CasRequest(
                    OfficialServicesQuery.URL,
                    OfficialServicesQuery.headers(YwtbToken.subject(token)) + (YwtbToken.HEADER to token),
                    json = OfficialServicesQuery.BODY,
                ),
                SiteCall.READ,
                followRedirects = false,
            ).text
        }
    }

    override fun <T> withAccountLock(block: () -> T) = accounts.withIdentityLock(block)
    override fun isAccountSwitch(error: Throwable) = error is AccountSwitchedException
}
