package com.xjtu.toolbox.media

/** 单次下载尝试的 HTTP 续传决策，供各端文件写入器复用。 */
sealed interface DownloadBodyPlan {
    data class Write(
        val start: Long,
        val total: Long,
        val validator: String?,
        val expectedBodyBytes: Long,
    ) : DownloadBodyPlan

    data class Complete(val size: Long) : DownloadBodyPlan
    data object Restart : DownloadBodyPlan
    data object HttpError : DownloadBodyPlan
}

object DownloadByteRange {
    private val satisfied = Regex("""bytes (\d+)-(\d+)/(\d+)""")
    private val unsatisfied = Regex("""bytes \*/(\d+)""")

    fun requestHeaders(existing: Long, validator: String?): Map<String, String> = buildMap {
        if (existing > 0L) {
            put("Range", "bytes=$existing-")
            validator?.let { put("If-Range", it) }
        }
    }

    fun response(
        status: Int,
        existing: Long,
        contentRange: String?,
        contentLength: Long,
        etag: String?,
        lastModified: String?,
    ): DownloadBodyPlan {
        if (status == 416 && existing > 0L) {
            return planUnsatisfied(existing, contentRange)
        }
        if (status !in 200..299) return DownloadBodyPlan.HttpError
        val validator = etag?.takeIf { !it.startsWith("W/") } ?: lastModified
        if (status != 206) {
            return DownloadBodyPlan.Write(0L, contentLength, validator, contentLength)
        }
        return planPartial(existing, contentRange, contentLength, validator)
    }

    private fun planUnsatisfied(existing: Long, contentRange: String?): DownloadBodyPlan {
        val total = contentRange?.let(unsatisfied::matchEntire)?.groupValues?.get(1)?.toLongOrNull()
        return if (total == existing) DownloadBodyPlan.Complete(existing) else DownloadBodyPlan.Restart
    }

    private fun planPartial(
        existing: Long,
        contentRange: String?,
        contentLength: Long,
        validator: String?,
    ): DownloadBodyPlan {
        val range = contentRange?.let(satisfied::matchEntire)?.groupValues ?: return DownloadBodyPlan.Restart
        val start = range[1].toLongOrNull() ?: return DownloadBodyPlan.Restart
        val end = range[2].toLongOrNull() ?: return DownloadBodyPlan.Restart
        val total = range[3].toLongOrNull() ?: return DownloadBodyPlan.Restart
        val bodyBytes = end - start + 1
        val invalid = start != existing || end < start || end >= total || (contentLength >= 0 && contentLength != bodyBytes)
        return if (invalid) DownloadBodyPlan.Restart else DownloadBodyPlan.Write(start, total, validator, bodyBytes)
    }
}
