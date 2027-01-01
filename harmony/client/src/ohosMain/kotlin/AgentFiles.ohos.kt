@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.AgentSessionFiles
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.platform.withFreshSnapshot
import kotlinx.cinterop.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.posix.*
import kotlin.io.encoding.Base64

private val convoName = Regex("convo_[A-Za-z0-9_-]{1,128}[.]json")
private val imageName = Regex("agent-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}[.]jpg")
private const val maxConversationBytes = 16 * 1024 * 1024
private const val jpegLimit = 4 * 1024 * 1024

private fun sessionName(name: String) = name == "index.json" || convoName.matches(name)

internal fun isAgentSessionFileName(name: String): Boolean = sessionName(name)

private fun accountDirectory(kind: String, accountId: String): String {
    val key = if (accountId.isEmpty()) "guest" else "account-${base64UrlEncode(accountId.encodeToByteArray())}"
    return "${Host.directory}/agent_${kind}_$key"
}

private fun entries(path: String): List<String> {
    val dir = opendir(path) ?: return emptyList()
    return try {
        buildList {
            while (true) {
                val entry = readdir(dir) ?: break
                add(entry.pointed.d_name.toKString())
            }
        }
    } finally {
        closedir(dir)
    }
}

private fun ensurePrivateDirectory(path: String) {
    check(mkdir(path, 0x1c0u) == 0 || errno == EEXIST) { "无法创建小岱本地目录" }
    memScoped {
        val info = alloc<stat>()
        check(lstat(path, info.ptr) == 0 && (info.st_mode.toUInt() and S_IFMT.toUInt()) == S_IFDIR.toUInt())
    }
}

private fun sessionIndex(accountId: String) = com.xjtu.toolbox.platform.keyValueStore(
    "agent_index_" + base64UrlEncode(accountId.encodeToByteArray()),
)

internal fun deleteAgentAccountFiles(accountId: String) {
    val cleanup = com.xjtu.toolbox.account.AccountCleanup()
    cleanup.step {
        val index = sessionIndex(accountId)
        index.withFreshSnapshot {
            index.clear()
            // Suppress fallback to index.json even if deleting the old file is interrupted.
            index.putStringDurably("index", "[]")
        }
    }
    val conversations = accountDirectory("sessions", accountId)
    val photos = accountDirectory("images", accountId)
    cleanup.step {
        entries(conversations).filter(::sessionName).forEach {
            check(unlink("$conversations/$it") == 0 || errno == ENOENT) { "对话文件没删干净" }
        }
        rmdir(conversations)
    }
    cleanup.step {
        entries(photos).filter(imageName::matches).forEach {
            check(unlink("$photos/$it") == 0 || errno == ENOENT) { "图片缓存没删干净" }
        }
        rmdir(photos)
    }
    cleanup.finish()
}

internal class PhoneAgentFiles(accountId: String, private val current: () -> Boolean) : AgentSessionFiles {
    private val sessions = accountDirectory("sessions", accountId)
    private val images = accountDirectory("images", accountId)

    override fun names(): List<String> = if (current()) entries(sessions) else emptyList()

    override fun modifiedAt(name: String): Long? = memScoped {
        val info = alloc<stat>()
        if (current() && sessionName(name) && lstat("$sessions/$name", info.ptr) == 0) info.st_mtim.tv_sec * 1000L
        else null
    }

    private val index = sessionIndex(accountId)

    override fun <T> editIndexRows(fallback: () -> T, edit: CollectionRows.Editor.() -> T): T {
        val rows = (index as? CollectionRows.Store)?.takeIf { it.supportsRows("index") } ?: return fallback()
        return mobileAccounts.withIdentityLock {
            if (!current()) throw CancellationException("账号已切换")
            index.withFreshSnapshot {
                if (!index.contains("index")) {
                    readPrivateFile("$sessions/index.json", maxConversationBytes)?.decodeToString()
                        ?.let { index.putStringDurably("index", it) }
                }
                rows.editRows("index") {
                    edit().also { if (!current()) throw CancellationException("账号已切换") }
                }
            }
        }
    }

    override fun read(name: String): String? {
        if (!current() || !sessionName(name)) return null
        if (name != "index.json") return readPrivateFile("$sessions/$name", maxConversationBytes)?.decodeToString()
        return mobileAccounts.withIdentityLock {
            if (!current()) return@withIdentityLock null
            index.getString("index") ?: readPrivateFile("$sessions/$name", maxConversationBytes)?.decodeToString()
                ?.also { index.putStringDurably("index", it) }
        }
    }

    override fun replace(name: String, contents: String) = mobileAccounts.withIdentityLock {
        if (!current()) throw CancellationException("账号已切换")
        require(sessionName(name))
        val bytes = contents.encodeToByteArray()
        require(bytes.size <= maxConversationBytes)
        if (name == "index.json") return@withIdentityLock index.putStringDurably("index", contents)
        ensurePrivateDirectory(sessions)
        replacePrivateFile("$sessions/$name", bytes)
    }

    override fun remove(name: String) {
        mobileAccounts.withIdentityLock {
            if (current() && sessionName(name)) {
                if (name == "index.json") index.putStringDurably("index", "[]")
                unlink("$sessions/$name")
            }
        }
    }

    /** Remove the session index entry entirely so archive deletion and rollback return absent state. */
    fun removeIndexEntry() {
        mobileAccounts.withIdentityLock {
            if (current()) {
                index.putStringDurably("index", null)
                unlink("$sessions/index.json")
            }
        }
    }

    private fun allowedImage(path: String): Boolean {
        val relative = path.removePrefix("$images/")
        return path != relative && imageName.matches(relative)
    }

    override fun removeImage(path: String) {
        mobileAccounts.withIdentityLock {
            if (allowedImage(path)) unlink(path)
        }
    }

    fun imageBytes(path: String): ByteArray? =
        if (current() && allowedImage(path)) readPrivateFile(path, jpegLimit) else null

    fun imageExists(path: String): Boolean = memScoped {
        val info = alloc<stat>()
        current() && allowedImage(path) && lstat(path, info.ptr) == 0 &&
            (info.st_mode.toUInt() and S_IFMT.toUInt()) == S_IFREG.toUInt()
    }

    fun imageDataUri(path: String): String? = imageBytes(path)?.let { "data:image/jpeg;base64," + Base64.encode(it) }

    suspend fun savePhotos(photos: List<ByteArray>, onPicked: (List<String>) -> Unit) {
        val added = mutableListOf<String>()
        var delivered = false
        try {
            for (jpeg in photos) {
                if (!current()) return
                if (jpeg.size !in 3..jpegLimit || jpeg[0] != 0xff.toByte() || jpeg[1] != 0xd8.toByte()) continue
                val path = try {
                    withStagedExport(jpeg) { token ->
                        withContext(Dispatchers.Default) {
                            mobileAccounts.withIdentityLock {
                                if (!current()) throw CancellationException("账号已切换")
                                ensurePrivateDirectory(images)
                                val target = "$images/agent-$token.jpg"
                                check(rename(stagedExportPath(token), target) == 0)
                                // Track the file before the dispatcher is allowed to cancel the return.
                                added += target
                                target
                            }
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
                if (path == null && !current()) return
            }
            if (!current()) return
            onPicked(added)
            delivered = true
        } finally {
            if (!delivered) added.forEach(::removeImage)
        }
    }

    @OptIn(kotlin.uuid.ExperimentalUuidApi::class)
    fun copyImages(paths: List<String>): List<String> = mobileAccounts.withIdentityLock {
        if (!current()) return@withIdentityLock emptyList()
        val copied = mutableListOf<String>()
        try {
            ensurePrivateDirectory(images)
            for (path in paths) {
                if (!current() || !allowedImage(path)) continue
                val bytes = readPrivateFile(path, jpegLimit) ?: continue
                if (bytes.size !in 3..jpegLimit || bytes[0] != 0xff.toByte() || bytes[1] != 0xd8.toByte()) continue
                val target = "$images/agent-${kotlin.uuid.Uuid.random()}.jpg"
                val fd = open(target, O_WRONLY or O_CREAT or O_EXCL, 0x180)
                check(fd >= 0) { "无法复制分享图片" }
                try {
                    bytes.usePinned { pinned ->
                        var written = 0
                        while (written < bytes.size) {
                            val step = write(fd, pinned.addressOf(written), (bytes.size - written).convert()).toInt()
                            check(step > 0) { "分享图片写入不完整" }
                            written += step
                        }
                    }
                    check(fsync(fd) == 0)
                    copied += target
                } catch (e: Exception) {
                    unlink(target)
                    throw e
                } finally {
                    close(fd)
                }
            }
            copied
        } catch (_: Exception) {
            copied.forEach { unlink(it) }
            emptyList()
        }
    }
}
