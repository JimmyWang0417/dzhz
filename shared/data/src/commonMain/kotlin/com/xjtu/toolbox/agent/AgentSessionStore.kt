package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.dataFilesDir
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** JVM file operations for the existing app-private conversation directories. */
class AgentSessionStore(
    private val rootDirOf: () -> File = { dataFilesDir() },
    private val extraImageDirsOf: () -> List<File> = { emptyList() },
    private val suffixOf: () -> String = AccountContext::safeSuffix,
) : AgentSessionPersistence by AgentFileSessions(
    JvmAgentSessionFiles(rootDirOf, extraImageDirsOf, suffixOf),
    newId = { UUID.randomUUID().toString() },
) {
    override fun forCurrentAccount(): AgentSessionPersistence {
        val root = rootDirOf()
        val suffix = suffixOf()
        val images = extraImageDirsOf().toList()
        return AgentSessionStore({ root }, { images }, { suffix })
    }

    companion object {
        const val DEFAULT_TITLE = AGENT_SESSION_DEFAULT_TITLE

        fun isValidSessionId(id: String): Boolean = AgentFileSessions.isValidSessionId(id)
    }
}

private class JvmAgentSessionFiles(
    private val rootDirOf: () -> File,
    private val extraImageDirsOf: () -> List<File>,
    private val suffixOf: () -> String,
) : AgentSessionFiles {
    private val dir: File
        get() = File(rootDirOf(), "agent_sessions" + suffixOf()).apply { mkdirs() }

    private fun document(name: String): File {
        val base = dir.canonicalFile
        val file = File(base, name).canonicalFile
        check(file.toPath() != base.toPath() && file.toPath().startsWith(base.toPath()))
        return file
    }

    override fun names(): List<String> = dir.list().orEmpty().toList()

    override fun modifiedAt(name: String): Long? = document(name).lastModified().takeIf { it > 0L }

    override fun read(name: String): String? = document(name).takeIf { it.isFile }?.readText()

    override fun replace(name: String, contents: String) {
        val target = document(name)
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(contents)
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    override fun remove(name: String) {
        runCatching { document(name).delete() }
    }

    override fun removeImage(path: String) {
        val file = File(path)
        val target = file.canonicalFile.toPath()
        val allowed = listOf(File(rootDirOf(), "agent_images" + suffixOf())) + extraImageDirsOf()
        if (file.isFile && allowed.any { root ->
            val directory = root.canonicalFile.toPath()
            target != directory && target.startsWith(directory)
        }) file.delete()
    }
}
