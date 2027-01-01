package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.platform.SystemZipCodec
import com.xjtu.toolbox.platform.selectedZipText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun pickZipText(paths: Set<String>): Map<String, String>? {
    val zip = pickArchiveBytes(64 * 1024 * 1024) ?: return null
    return try {
        withContext(Dispatchers.Default) { selectedZipText(zip, paths, SystemZipCodec) }
    } finally {
        zip.fill(0)
    }
}

internal suspend fun saveZip(name: String, bytes: ByteArray, current: () -> Boolean): Boolean =
    withStagedExport(bytes) { token ->
        current() && Host.call("exportFile", token, name).isNotEmpty()
    }
