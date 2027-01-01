package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.BoundedZip

/** Keeps the verified archive in memory. Only signed files are accessible by name. */
internal class PluginArchive(bytes: ByteArray, codec: BoundedZip.Codec, supportedApi: Int) {
    private val zip: BoundedZip
    val inspected: InspectedPackage

    init {
        checkPluginDownloadSize(bytes.size.toLong())
        zip = BoundedZip(bytes, MAX_PACKAGE_ENTRIES, MAX_PACKAGE_BYTES, codec)
        inspected = inspectPluginPackage(zip.names, supportedApi, zip::read)
    }

    fun copyVerified(path: String, write: (ByteArray, Int) -> Unit) {
        verifyPluginEntry(zip::read, requireNotNull(inspected.files[path]), write)
    }
}
