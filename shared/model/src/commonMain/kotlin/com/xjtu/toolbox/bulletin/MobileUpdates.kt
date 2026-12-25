package com.xjtu.toolbox.bulletin

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Instant

/** 安装器优先认版本码。开发版的本地构建日期只在版本码无法区分时参与。 */
fun isNewerMobileVersion(
    current: String, currentCode: Int, candidate: String, candidateCode: Int,
    localBuild: () -> Boolean? = { null },
): Boolean {
    if (currentCode > 0 && candidateCode > 0 && currentCode != candidateCode) return candidateCode > currentCode
    return localBuild() ?: (BulletinRules.compareVersions(current, candidate) < 0)
}

/** 渠道只返回本应用、当前平台可安装的版本。公告不提供下载安装地址。 */
interface MobileUpdateChannel {
    val id: String
    suspend fun latest(): MobileRelease?
    suspend fun open(release: MobileRelease): Boolean
    /** 仅允许渠道自己的应用详情页。没有可信回退入口时保持在当前页面。 */
    suspend fun openListing(): Boolean = false
}

data class MobileRelease(val version: String, val code: Int, val forceBelow: String? = null)

sealed interface MobileUpdateStatus {
    data object Unavailable : MobileUpdateStatus
    data object Unchecked : MobileUpdateStatus
    data object Current : MobileUpdateStatus
    data object Failed : MobileUpdateStatus
    data class Available(val release: MobileRelease, val forced: Boolean) : MobileUpdateStatus
}

class MobileUpdates(
    val version: String,
    val code: Int,
    private val channel: MobileUpdateChannel?,
    private val current: () -> Boolean = { true },
) {
    private val mutex = Mutex()
    private val result = MutableStateFlow<MobileUpdateStatus>(
        if (channel == null) MobileUpdateStatus.Unavailable else MobileUpdateStatus.Unchecked,
    )
    // Only a previously verified synthetic ID may offer a retry. Never retain its install target.
    private val lastSyntheticId = MutableStateFlow<String?>(null)
    fun failedSynthetic(id: String): Boolean =
        current() && result.value == MobileUpdateStatus.Failed && lastSyntheticId.value == id

    val status = result.asStateFlow()
    fun isCurrent() = current()

    suspend fun check(onlyIfUnchecked: Boolean = false): MobileUpdateStatus = mutex.withLock {
        if (!current()) return@withLock MobileUpdateStatus.Unavailable
        val source = channel ?: return@withLock MobileUpdateStatus.Unavailable
        if (onlyIfUnchecked && result.value != MobileUpdateStatus.Unchecked) return@withLock result.value
        val next = try {
            val release = source.latest()
            when {
                release == null -> MobileUpdateStatus.Current
                release.version.isBlank() || release.code < 0 -> MobileUpdateStatus.Failed
                !isNewerMobileVersion(version, code, release.version, release.code) -> MobileUpdateStatus.Current
                else -> MobileUpdateStatus.Available(release, release.forceBelow?.let {
                    it.isNotBlank() && BulletinRules.compareVersions(version, it) < 0 &&
                        BulletinRules.compareVersions(release.version, it) >= 0
                } == true)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MobileUpdateStatus.Failed
        }
        currentCoroutineContext().ensureActive()
        if (!current()) return@withLock MobileUpdateStatus.Unavailable
        if (next != MobileUpdateStatus.Failed) {
            lastSyntheticId.value = (next as? MobileUpdateStatus.Available)?.let { synthetic(it, source).id }
        }
        result.value = next
        next
    }

    private suspend fun attempt(open: suspend () -> Boolean) = try {
        open()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        false
    }

    suspend fun open(item: Bulletin? = null): Boolean = mutex.withLock {
        if (!current() || (item != null && applicable(item)?.requiresUpdater() != true)) return@withLock false
        val source = channel ?: return@withLock false
        val available = result.value as? MobileUpdateStatus.Available ?: return@withLock false
        if (attempt { source.open(available.release) }) return@withLock current()
        if (!current()) return@withLock false
        if (attempt { source.openListing() }) return@withLock current()
        if (!current()) return@withLock false
        result.value = MobileUpdateStatus.Failed
        false
    }

    /** 公告门槛和版本可用性同时满足才提供更新入口；不能兑现的强更不进入弹窗。 */
    fun applicable(item: Bulletin, now: Instant = Clock.System.now()): Bulletin? {
        if (!current() || !BulletinRules.isActive(item, now, version, code)) return null
        val resolved = BulletinRules.resolveForVersion(item, version)
        if (!resolved.requiresUpdater()) return resolved.withoutPackageLink()
        val available = result.value as? MobileUpdateStatus.Available ?: return null
        val release = available.release
        if (item.targetVersionCode != null && release.code < item.targetVersionCode) return null
        if (listOfNotNull(item.targetVersion, item.forceBelow).any {
                it.isNotBlank() && BulletinRules.compareVersions(release.version, it) < 0
            }) return null
        return resolved.copy(url = null, level = if (available.forced) BulletinLevel.FORCE_UPDATE else resolved.level)
    }

    /** 历史副本缺少版本门槛。更新入口必须重新匹配本次源里的完整记录。 */
    fun historical(archived: Bulletin, live: Bulletin?): Bulletin? {
        if (!current()) return null
        if (!archived.requiresUpdater() && archived.forceBelow.isNullOrBlank()) return archived.withoutPackageLink()
        return live?.takeIf { it.id == archived.id && !it.isPoll }?.let { applicable(it) }
    }

    private fun Bulletin.withoutPackageLink() =
        if (url?.isAndroidPackageLink() == true) copy(url = null) else this

    fun synthetic(): Bulletin? {
        if (!current()) return null
        val available = result.value as? MobileUpdateStatus.Available ?: return null
        return synthetic(available, channel ?: return null)
    }

    private fun synthetic(available: MobileUpdateStatus.Available, source: MobileUpdateChannel): Bulletin {
        val release = available.release
        val item = BulletinRules.syntheticUpdate(release.version, source.id)
        return item.copy(
            id = "${item.id}_${release.code}",
            body = "新版本已发布，可前往应用更新渠道查看。",
            synthesized = !available.forced,
            level = if (available.forced) BulletinLevel.FORCE_UPDATE else BulletinLevel.UPDATE,
        )
    }
}

fun String.isAndroidPackageLink() = substringBefore('?').substringBefore('#').endsWith(".apk", ignoreCase = true)

fun BulletinLevel.requiresUpdater() = this == BulletinLevel.UPDATE || this == BulletinLevel.FORCE_UPDATE
fun Bulletin.requiresUpdater() = synthesized || level.requiresUpdater()
