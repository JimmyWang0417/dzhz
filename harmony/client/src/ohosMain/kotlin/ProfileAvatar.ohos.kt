@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import com.xjtu.toolbox.account.PROFILE_AVATAR_EDGE
import com.xjtu.toolbox.account.PROFILE_AVATAR_JPEG_QUALITY
import com.xjtu.toolbox.account.ProfileCustomAvatar
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.auth.helloPortrait
import com.xjtu.toolbox.platform.base64UrlEncode
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.profile.profileAvatarFileName
import com.xjtu.toolbox.profile.profilePortraitCacheName
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.impl.use
import platform.posix.ENOENT
import platform.posix.SEEK_END
import platform.posix.errno
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.rename
import platform.posix.rewind
import platform.posix.unlink

private fun avatarPath(accountId: String, custom: Boolean) =
    "${Host.directory}/${profileAvatarFileName(accountId, custom)}"

private fun portraitCache(accountId: String) = keyValueStore(profilePortraitCacheName(accountId))

private fun removeAvatar(path: String): Boolean = unlink(path) == 0 || errno == ENOENT

internal fun clearProfileAvatarFiles(accountId: String) {
    val cleanup = com.xjtu.toolbox.account.AccountCleanup()
    cleanup.step { check(removeAvatar(avatarPath(accountId, custom = true))) { "自定义头像没删干净" } }
    cleanup.step { check(removeAvatar(avatarPath(accountId, custom = false))) { "头像缓存没删干净" } }
    cleanup.step { portraitCache(accountId).erasePartition() }
    cleanup.finish()
}

private fun readAvatar(accountId: String, custom: Boolean): ProfileCustomAvatar? {
    val input = fopen(avatarPath(accountId, custom), "rb") ?: return null
    try {
        if (fseek(input, 0, SEEK_END) != 0) return ProfileCustomAvatar(null)
        val size = ftell(input)
        if (size !in 1L..(PROFILE_AVATAR_EDGE.toLong() * PROFILE_AVATAR_EDGE * 4)) return ProfileCustomAvatar(null)
        rewind(input)
        val bytes = ByteArray(size.toInt())
        val read = bytes.usePinned { fread(it.addressOf(0), 1uL, size.toULong(), input) }
        return ProfileCustomAvatar(if (read == size.toULong()) decodePortrait(bytes) else null)
    } finally {
        fclose(input)
    }
}

internal suspend fun cachedAccountAvatar(accountId: String, current: () -> Boolean): ImageBitmap? =
    withContext(Dispatchers.Default) {
        if (!current()) return@withContext null
        val image = readAvatar(accountId, custom = true)?.image ?: readAvatar(accountId, custom = false)?.image
        image.takeIf { current() }
    }

internal class ProfileAvatarStorage(private val epoch: Long, private val accountId: String) {
    fun isCurrent(): Boolean = mobileAccounts.ownsSession(epoch, accountId)

    suspend fun readCustom(): ProfileCustomAvatar? = withContext(Dispatchers.Default) {
        if (!isCurrent()) null else readAvatar(accountId, custom = true).takeIf { isCurrent() }
    }

    suspend fun writeCustom(bitmap: ImageBitmap): Boolean = writeAvatar(bitmap, custom = true)

    private suspend fun writeAvatar(bitmap: ImageBitmap, custom: Boolean, fingerprint: String? = null): Boolean {
        if (!isCurrent()) return false
        return try {
            val bytes = withContext(Dispatchers.Default) {
                Image.makeFromBitmap(bitmap.asSkiaBitmap()).use { image ->
                    image.encodeToData(EncodedImageFormat.JPEG, PROFILE_AVATAR_JPEG_QUALITY)?.use { it.bytes }
                }
            } ?: return false
            withStagedExport(bytes) { token ->
                currentCoroutineContext().ensureActive()
                mobileAccounts.withIdentityLock {
                    val written = isCurrent() && rename(stagedExportPath(token), avatarPath(accountId, custom)) == 0
                    if (written && fingerprint != null) portraitCache(accountId).putString("fingerprint", fingerprint)
                    written
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
    }

    suspend fun removeCustom(): Boolean = withContext(Dispatchers.Default) {
        mobileAccounts.withIdentityLock { isCurrent() && removeAvatar(avatarPath(accountId, custom = true)) }
    }

    suspend fun schoolPortrait(url: String): ImageBitmap? {
        val cached = withContext(Dispatchers.Default) {
            if (isCurrent()) readAvatar(accountId, custom = false)?.image else null
        }
        if (!isCurrent()) return null
        if (url.isBlank()) return cached
        return try {
            val (fingerprint, matchesCache) = withContext(Dispatchers.Default) {
                val hash = base64UrlEncode(casSha256(url.encodeToByteArray()))
                hash to (cached != null && portraitCache(accountId).getString("fingerprint") == hash)
            }
            if (matchesCache || !isCurrent()) return cached.takeIf { isCurrent() }
            val bytes = mobileAccounts.withAccount(epoch) { it.helloPortrait(url) }
            val fresh = withContext(Dispatchers.Default) { bytes?.let(::decodePortrait) }
            if (!isCurrent()) return null
            if (fresh != null) writeAvatar(fresh, custom = false, fingerprint = fingerprint)
            (fresh ?: cached).takeIf { isCurrent() }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            cached.takeIf { isCurrent() }
        }
    }
}

private fun decodePortrait(bytes: ByteArray): ImageBitmap? =
    decodeImageSize(bytes)?.let { decodeImage(bytes, it, PROFILE_AVATAR_EDGE) }
