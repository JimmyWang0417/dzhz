package com.xjtu.toolbox.jiaocai1

/** Local PDF capacity and rendering sizes used by both mobile readers. */
object LocalPdfPolicy {
    const val renderWidth = 1440
    const val thumbnailWidth = 400
    const val maxPixels = 8_000_000
    const val jpegQuality = 88
    const val maxImportBytes = 512L * 1024 * 1024

    /** 缓存只存平台编码器生成的 JPEG。空文件、错误格式和缺少结束标记的截断文件都重画。 */
    fun hasJpegMarkers(bytes: ByteArray): Boolean = bytes.size > 4 &&
        bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() &&
        bytes[bytes.lastIndex - 1] == 0xff.toByte() && bytes.last() == 0xd9.toByte()

    private val localId = Regex("[0-9a-f]{16}")

    fun idOf(ssno: String): String? = ssno.takeIf(::isLocalPdfSsno)
        ?.removePrefix(LOCAL_PDF_PREFIX)?.takeIf(localId::matches)

    fun titleOf(name: String?): String {
        val cleaned = name.orEmpty().filterNot(Char::isISOControl).trim()
        val title = if (cleaned.endsWith(".pdf", ignoreCase = true)) cleaned.dropLast(4).trim() else cleaned
        return title.ifBlank { "本地 PDF" }
    }

    fun handle(ssno: String, pages: Int): Jiaocai1BookHandle {
        require(pages > 0)
        val ranges = List(Jiaocai1Paging.TYPE_COUNT) { type ->
            if (type == Jiaocai1Paging.TYPE_CONTENT) 1..pages else 1..0
        }
        return Jiaocai1BookHandle(ssno = ssno, title = "", jpgPath = "", pageRanges = ranges, bookPages = pages)
    }
}
