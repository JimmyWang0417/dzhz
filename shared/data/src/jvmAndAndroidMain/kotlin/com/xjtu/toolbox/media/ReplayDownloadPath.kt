package com.xjtu.toolbox.media

import java.io.File

/** 只允许删除下载根目录或其下一级课程目录里的回放，拒绝越界路径和跳到别处的链接。 */
fun ownsReplayDownload(root: File, path: String): Boolean = runCatching {
    val base = root.canonicalFile
    val file = File(path)
    if (!file.isAbsolute || !file.name.endsWith(".mp4") || file.isDirectory) return false
    val parent = file.parentFile ?: return false
    val course = if (parent == root.absoluteFile) base else {
        if (parent.parentFile != root.absoluteFile || parent.name in setOf(".", "..")) return false
        File(base, parent.name)
    }
    file.canonicalFile == File(course, file.name)
}.getOrDefault(false)
