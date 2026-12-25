package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.ScheduleAgentResult
import com.xjtu.toolbox.zyxf.ZyxfAgentQuery
import com.xjtu.toolbox.zyxf.ZyxfTransfer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

internal suspend fun readAgentZyxf(args: JsonObject): ScheduleAgentResult = withContext(Dispatchers.IO) {
    ZyxfAgentQuery(ZyxfTransfer(campusPublicClient)).query(args, canSave = true)
}

internal suspend fun readAgentZyxfBytes(fileId: Int, maxBytes: Long = 24L * 1024 * 1024): Pair<String, ByteArray>? =
    withContext(Dispatchers.IO) {
        if (fileId <= 0) return@withContext null
        try {
            val transfer = ZyxfTransfer(campusPublicClient)
            val buffer = ArrayList<ByteArray>()
            var total = 0L
            val meta = transfer.download(fileId) { chunk ->
                total += chunk.size
                check(total <= maxBytes) { "file_too_large" }
                buffer += chunk.copyOf()
            }
            val merged = ByteArray(total.toInt())
            var offset = 0
            for (part in buffer) {
                part.copyInto(merged, offset)
                offset += part.size
            }
            meta.name to merged
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
