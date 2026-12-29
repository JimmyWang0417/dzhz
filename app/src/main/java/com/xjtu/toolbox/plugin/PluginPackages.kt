// l10n-ignore-file (internal plugin package validation errors)
package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.util.toHex
import java.io.File
import com.xjtu.toolbox.plugin.api.PluginApi
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * 插件 zip 包的读写：验签、核对 [PluginPackageManifest.files]、解压。
 *
 * 信任模型是 TOFU：第一包装进来时记住签名者指纹，之后同名 id 的更新必须用同一把钥匙、
 * versionCode 更大。包里每个会落到磁盘的文件都必须在 files 里声明，声明了就必须对得上
 * sha256 和大小——解压时再核对一次，防住「校验完再替换」。
 */
internal object PluginPackages {

    /** 包内相对路径的安全检查：不许绝对路径、不许 `..`、不许反斜杠。 */
    fun isSafePath(path: String) = isSafePluginPath(path)

    /** 打开包、验签、核对文件；返回检查结果。任何一步失败都抛 [IllegalArgumentException]。 */
    fun inspect(packageFile: File): InspectedPackage = ZipFile(packageFile).use { zip ->
        inspectPluginPackage(zip.entries().asSequence().take(MAX_PACKAGE_ENTRIES + 1).map { it.name }.toList(),
            PluginApi.VERSION, zip.reader())
    }

    private fun ZipFile.reader() = PluginEntryReader { name, consume ->
        val entry = requireNotNull(getEntry(name)) { "插件包缺少 $name" }
        require(!entry.isDirectory) { "$name 是目录，不是文件" }
        getInputStream(entry).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                consume(buffer, count)
            }
        }
    }

    /**
     * 把 [files] 里的文件解到 [dest]，边写边复核 sha256 和大小。
     * 写完置为只读——Android 14+ 不允许从可写文件加载 dex。
     */
    fun extract(zipFile: File, files: Collection<PluginFileEntry>, dest: File) {
        ZipFile(zipFile).use { zip ->
            files.forEach { declared -> copyEntry(zip, declared, File(dest, declared.path)) }
        }
    }

    /** 只解一个声明过的文件（装包前把 APK 解出来检查入口类）。 */
    fun extractOne(zipFile: File, declared: PluginFileEntry, out: File) {
        ZipFile(zipFile).use { zip -> copyEntry(zip, declared, out) }
    }

    private fun copyEntry(zip: ZipFile, declared: PluginFileEntry, out: File) {
        out.parentFile?.mkdirs()
        try {
            out.outputStream().use { output ->
                verifyPluginEntry(zip.reader(), declared) { bytes, count -> output.write(bytes, 0, count) }
            }
            out.setReadOnly()
        } catch (t: Throwable) {
            runCatching { out.delete() }
            throw t
        }
    }

    /** 算 SHA-256 并转成十六进制。 */
    fun sha256Hex(bytes: ByteArray): String = toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    /** 单纯把字节转十六进制（别再 hash 一遍——[MessageDigest.digest] 返回的已经是摘要）。 */
    fun toHex(bytes: ByteArray): String = bytes.toHex()
}
