package com.xjtu.toolbox.hello

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.xjtu.toolbox.account.PROFILE_AVATAR_EDGE
import com.xjtu.toolbox.account.PROFILE_AVATAR_JPEG_QUALITY
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountActivation
import com.xjtu.toolbox.account.AccountManager
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.data.DataCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Request
import java.io.File

/**
 * 个人档案的取数与缓存。
 *
 * 策略：**缓存优先，网络兜后**。
 * - 登录时抓一次，落盘（[DataCache]，按账号隔离）；
 * - "我的"页直接读缓存，0 等待；
 * - 缓存超过 [HelloProfile.REFRESH_AFTER_MS] 或不存在时静默重拉，失败吞掉。重拉在"我的"页和首页后台刷新
 *   两处都会触发：换包会清空 DataCache，只靠"我的"页的话，匹配交友等读缓存的地方要等用户点过它。
 *
 * 档案是学籍数据，一学期都不会变，没有任何理由让用户每次进页面都等一次网络往返。
 */
object HelloProfileStore {

    private const val TAG = "HelloProfile"
    // 旧键可能含有切号期间归属不明的档案。新键只由通过激活校验的请求写入。
    private const val CACHE_KEY = "hello_profile_v2"

    /** 防止"我的"页反复进出触发并发抓取。 */
    private val fetchLock = Mutex()

    // 显示用不设过期：学籍信息一学期都不变，过期了页面只剩学号反而更糟。
    // 要不要重新拉由 fetchedAt 与 [HelloProfile.REFRESH_AFTER_MS] 决定。
    private fun DataCache.readProfile(): HelloProfile? = read<HelloProfile>(CACHE_KEY, Long.MAX_VALUE)

    private fun DataCache.writeProfile(profile: HelloProfile) = write(CACHE_KEY, profile)

    /** 读过 / 写过的档案留一份在内存，按账号认：「我的」页组合时命中它就不同步读盘解 JSON。 */
    private class Held(val accountId: String?, val profile: HelloProfile?)

    @Volatile
    private var held: Held? = null

    /** 按明确账号读取缓存；调用方不依赖读取期间可能变化的全局活动账号。 */
    fun cached(context: Context, account: String?): HelloProfile? {
        held?.takeIf { it.accountId == account }?.let { return it.profile }
        val profile = DataCache(context, account).readProfile()
        held = Held(account, profile)
        return profile
    }

    fun cached(context: Context): HelloProfile? =
        cached(context, AccountContext.activeAccountId)

    /** 冷启动时在后台线程先读进内存。 */
    fun preload(context: Context) {
        cached(context)
    }

    /**
     * 确保有档案可用。
     *
     * @param force 忽略新鲜度，强制走网络（用户手动下拉刷新时用）。
     * @return 最新可用档案；网络失败且无缓存时返回 null。
     */
    internal suspend fun ensure(
        context: Context,
        accounts: AccountManager,
        force: Boolean = false,
        silent: Boolean = false,
        expected: AccountActivation? = null,
    ): HelloProfile? = withContext(Dispatchers.IO) {
        val activation = expected ?: accounts.captureActivation() ?: return@withContext null
        val manager = accounts.sessionManager
        val account = activation.accountId
        fetchLock.withLock {
            val cache = DataCache(context, account)
            val local = accounts.withActivation(activation) { cached(context, account) }
            if (!accounts.isCurrentActivation(activation)) return@withLock null
            if (!force && local?.isFreshAt(System.currentTimeMillis()) == true) {
                return@withLock local
            }
            try {
                val site = manager.ensureSite("hello", silent = silent)
                val profile = HelloApi(site).getProfile()
                accounts.withActivation(activation) {
                    cache.writeProfile(profile)
                    held = Held(account, profile)
                    runCatching { MajorHistory.observe(account, local, profile) }
                    true
                } ?: return@withLock null
                downloadAvatar(context, accounts, activation, profile)
                accounts.withActivation(activation) { profile }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "fetch profile failed: ${e.message}")
                accounts.withActivation(activation) { local }
            }
        }
    }

    // ── 头像 ────────────────────────────────────────────────

    /**
     * 头像文件路径（按账号隔离）。头像是二进制，不适合塞进 JSON 缓存，单独落盘。
     *
     * 放 filesDir：cacheDir 会被系统清理和手机管家清掉。cacheDir 里的旧文件仍会读（[legacyAvatarFile]）。
     */
    private fun avatarFile(context: Context): File =
        File(context.filesDir, "avatar${AccountContext.safeSuffix()}.jpg")

    private fun legacyAvatarFile(context: Context): File =
        File(context.cacheDir, "avatar${AccountContext.safeSuffix()}.jpg")

    private fun avatarMarker(context: Context): File =
        File(context.filesDir, "avatar${AccountContext.safeSuffix()}.url")

    /** 按账号 id 定位头像文件：账号管理页要同时显示**其他**账号的头像，不能只看当前激活账号。 */
    private fun avatarFileFor(context: Context, accountId: String?): File {
        val suffix = AccountContext.suffixFor(accountId?.takeIf { it.isNotBlank() })
        return File(context.filesDir, "avatar$suffix.jpg").takeIf { it.exists() }
            ?: File(context.cacheDir, "avatar$suffix.jpg")
    }

    /** 自定义头像优先于学工证件照；都没有则返回 null，调用方退回首字母。在 IO 线程解码。 */
    suspend fun cachedAvatar(context: Context): Bitmap? = withContext(Dispatchers.IO) {
        decode(customAvatarFile(context)) ?: decode(avatarFile(context)) ?: decode(legacyAvatarFile(context))
    }

    /** 指定账号的头像；没有缓存返回 null（调用方退回首字母）。 */
    fun cachedAvatarFor(context: Context, accountId: String?): Bitmap? =
        cachedCustomAvatarFor(context, accountId) ?: cachedDefaultAvatarFor(context, accountId)

    fun cachedCustomAvatarFor(context: Context, accountId: String?): Bitmap? =
        decode(customAvatarFileFor(context, accountId))

    fun cachedDefaultAvatarFor(context: Context, accountId: String?): Bitmap? =
        decode(avatarFileFor(context, accountId))

    /** 按 [PROFILE_AVATAR_EDGE] 降采样解码：头像最大也只显示几十 dp，不解原图。 */
    private fun decode(f: File): Bitmap? {
        if (!f.exists() || f.length() == 0L) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PROFILE_AVATAR_EDGE) sample *= 2
            BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }

    /**
     * 下载头像并落盘。已存在且档案未更新过就跳过——头像 URL 里带内容哈希，
     * URL 没变就说明照片没换。
     */
    private suspend fun downloadAvatar(
        context: Context,
        accounts: AccountManager,
        activation: AccountActivation,
        profile: HelloProfile,
    ) {
        val url = profile.pictureUrl
        if (url.isBlank()) return
        if (!accounts.isCurrentActivation(activation)) return
        val suffix = AccountContext.suffixFor(activation.accountId)
        val marker = File(context.filesDir, "avatar$suffix.url")
        val previous = runCatching { marker.readText() }.getOrNull()
        val target = File(context.filesDir, "avatar$suffix.jpg")
        if (previous == url && target.exists() && target.length() > 0) return

        try {
            val site = accounts.sessionManager.getSiteOrNull("hello") ?: return
            val resp = site.client.newCall(Request.Builder().url(url).get().build()).execute()
            resp.use {
                if (!it.isSuccessful) {
                    Log.w(TAG, "avatar download HTTP ${it.code}")
                    return
                }
                val bytes = it.body.bytes()
                if (bytes.isEmpty()) return
                accounts.withActivation(activation) {
                    // 先写临时文件再改名，避免下载中途被读到半张图
                    val tmp = File(target.absolutePath + ".tmp")
                    tmp.writeBytes(bytes)
                    if (tmp.renameTo(target)) marker.writeText(url)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "avatar download failed: ${e.message}")
        }
    }

    // ── 自定义头像 ────────────────────────


    /** 用户自选的头像。放 filesDir 而不是 cacheDir——用户特意设的东西，不该在系统清缓存时被默默抹掉。 */
    private fun customAvatarFileFor(context: Context, accountId: String?): File =
        File(context.filesDir, "avatar_custom${AccountContext.suffixFor(accountId?.takeIf { it.isNotBlank() })}.jpg")

    private fun customAvatarFile(context: Context): File =
        File(context.filesDir, "avatar_custom${AccountContext.safeSuffix()}.jpg")

    /** 当前账号是否已设自定义头像。 */
    fun hasCustomAvatar(context: Context, accountId: String): Boolean =
        customAvatarFileFor(context, accountId).let { it.exists() && it.length() > 0 }

    /** 编码完成后由账号事务保护替换，切号期间旧结果不能覆盖文件。 */
    suspend fun saveCustomAvatarBitmap(
        context: Context,
        accountId: String,
        bitmap: Bitmap,
        commit: suspend (() -> Boolean) -> Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val target = customAvatarFileFor(context, accountId)
        var stage: File? = null
        try {
            val temp = File.createTempFile(target.name, ".tmp", target.parentFile)
            stage = temp
            temp.outputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, PROFILE_AVATAR_JPEG_QUALITY, out))
            }
            currentCoroutineContext().ensureActive()
            commit { temp.renameTo(target) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "保存头像失败（${e.javaClass.simpleName}）") // l10n-ignore — 内部诊断
            false
        } finally {
            stage?.delete()
        }
    }

    /** 恢复默认：删掉自定义头像，自然回退到学工证件照。 */
    fun clearCustomAvatar(context: Context, accountId: String): Boolean {
        val target = customAvatarFileFor(context, accountId)
        return !target.exists() || target.delete()
    }

    /** 切换/注销账号时清掉，避免上一个账号的头像与档案泄露给下一个人。 */
    fun clear(context: Context) {
        held = null
        runCatching { DataCache(context).invalidate(CACHE_KEY) }
        runCatching { avatarFile(context).delete() }
        runCatching { avatarMarker(context).delete() }
        runCatching { legacyAvatarFile(context).delete() }
        runCatching { File(context.cacheDir, "avatar${AccountContext.safeSuffix()}.url").delete() }
        // 自定义头像不清：同一台设备上按账号隔离已经足够，抹掉只会让用户白设一次。
    }
}
