package com.xjtu.toolbox.jiaocai1

/** Local PDF capacity and rendering sizes used by both mobile readers. */
object LocalPdfPolicy {
    const val renderWidth = 1440
    const val thumbnailWidth = 400
    const val maxPixels = 8_000_000
    const val jpegQuality = 88
    const val maxImportBytes = 512L * 1024 * 1024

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
