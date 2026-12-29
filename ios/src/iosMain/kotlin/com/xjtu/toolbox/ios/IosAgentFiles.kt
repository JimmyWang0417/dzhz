package com.xjtu.toolbox.ios

import com.xjtu.toolbox.agent.AgentSessionFiles
import com.xjtu.toolbox.agent.AgentFileSessions
import com.xjtu.toolbox.campus.iosAccountSuffix
import com.xjtu.toolbox.platform.keyValueStoreRootPath
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import kotlin.io.encoding.Base64
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import com.xjtu.toolbox.ios.l10n.IosStrings

// 目录名与桌面一致：会话那个数据存档按名字认
private fun sessionsDirectory(accountId: String) = "${keyValueStoreRootPath()}/agent_sessions${iosAccountSuffix(accountId)}"
private fun imagesDirectory(accountId: String) = "${keyValueStoreRootPath()}/agent_images${iosAccountSuffix(accountId)}"

/** 删除账号时清掉它的小岱对话与附图。偏好、配置由账号层清。 */
internal fun deleteIosAgentFiles(accountId: String) {
    val manager = NSFileManager.defaultManager
    for (path in listOf(sessionsDirectory(accountId), imagesDirectory(accountId))) {
        if (manager.fileExistsAtPath(path)) check(manager.removeItemAtPath(path, null)) { IosStrings.current.agentDataDeleteIncomplete }
    }
}

/**
 * 某个账号的小岱对话与附图。写入都包在 [commit] 里：账号已经换了就不写。
 *
 * 会话里记的是附图的完整路径，而 App 更新后沙盒目录会变，所以读的时候只认文件名，到当前目录里找；
 * 同时也保证存档里写了别处的路径时读不到、删不掉目录外的东西。
 */
internal class IosAgentFiles(
    private val accountId: String,
    private val commit: (() -> Unit) -> Unit,
) : AgentSessionFiles {
    private val manager = NSFileManager.defaultManager
    private val sessions = sessionsDirectory(accountId)
    private val images = imagesDirectory(accountId)

    private fun ensure(directory: String) {
        if (manager.fileExistsAtPath(directory)) return
        check(manager.createDirectoryAtPath(directory, withIntermediateDirectories = true, attributes = null, error = null)) {
            IosStrings.current.agentDirCreateFailed
        }
    }

    private fun sessionPath(name: String): String? {
        val id = name.removePrefix("convo_").removeSuffix(".json")
        val known = name == "index.json" ||
            (name.startsWith("convo_") && name.endsWith(".json") && AgentFileSessions.isValidSessionId(id))
        return "$sessions/$name".takeIf { known }
    }

    override fun names(): List<String> =
        manager.contentsOfDirectoryAtPath(sessions, null).orEmpty().filterIsInstance<String>()

    override fun modifiedAt(name: String): Long? {
        val path = sessionPath(name) ?: return null
        val modified = manager.attributesOfItemAtPath(path, null)?.get(NSFileModificationDate) as? NSDate ?: return null
        return (modified.timeIntervalSince1970 * 1000).toLong()
    }

    override fun read(name: String): String? =
        sessionPath(name)?.let { NSData.dataWithContentsOfFile(it) }?.toByteArray()?.decodeToString()

    override fun replace(name: String, contents: String) {
        val path = requireNotNull(sessionPath(name)) { IosStrings.current.agentSessionFilenameInvalid }
        var written = false
        commit {
            ensure(sessions)
            check(contents.encodeToByteArray().toNSData().writeToFile(path, atomically = true)) { IosStrings.current.agentStorageFullOrReadonly }
            written = true
        }
        check(written) { IosStrings.current.commonAccountSwitched }
    }

    override fun remove(name: String) {
        val path = sessionPath(name) ?: return
        commit { manager.removeItemAtPath(path, null) }
    }

    private fun imagePath(path: String): String? {
        val name = path.substringAfterLast('/')
        return "$images/$name".takeIf { IMAGE_NAME.matches(name) }
    }

    override fun removeImage(path: String) {
        val target = imagePath(path) ?: return
        commit { manager.removeItemAtPath(target, null) }
    }

    fun imageExists(path: String): Boolean = imagePath(path)?.let { manager.fileExistsAtPath(it) } == true

    fun imageBytes(path: String): ByteArray? =
        imagePath(path)?.let { NSData.dataWithContentsOfFile(it) }?.toByteArray()?.takeIf { it.isNotEmpty() }

    fun imageDataUri(path: String): String? = imageBytes(path)?.let(::jpegDataUri)

    /** 存下压好的 JPEG，返回路径；账号换了或写不下时跳过那几张。 */
    @OptIn(ExperimentalUuidApi::class)
    fun saveImages(photos: List<ByteArray>): List<String> {
        val saved = mutableListOf<String>()
        commit {
            ensure(images)
            photos.forEach { jpeg ->
                val path = "$images/agent-${Uuid.random()}.jpg"
                if (jpeg.isNotEmpty() && jpeg.toNSData().writeToFile(path, atomically = true)) saved += path
            }
        }
        return saved
    }

    private companion object {
        val IMAGE_NAME = Regex("""agent-[0-9a-f-]{36}\.jpg""")
    }
}

internal fun jpegDataUri(jpeg: ByteArray): String = "data:image/jpeg;base64," + Base64.encode(jpeg)
