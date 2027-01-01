package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.calendar.SchoolCalendarSourceCore
import com.xjtu.toolbox.harmony.campusPublicClient
import com.xjtu.toolbox.platform.readRawFileText
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import kotlinx.io.readByteArray

private const val MAX_PUBLIC_TEXT_BYTES = 2_000_000L

/** 从鸿蒙 HAP 的 `rawfile/termreport/` 读手账样式和脚本。 */
internal actual fun reportAsset(name: String): String =
    readRawFileText("termreport", name)

internal actual fun reportCalendar(): SchoolCalendarSource = SchoolCalendarSourceCore(
    get = { url -> fetchPublicText(url) ?: error("校历接口无响应") },
)

internal actual suspend fun fetchPublicText(url: String): String? = withTimeout(8_000) {
    require(url.startsWith("https://"))
    campusPublicClient.prepareGet(url).execute { response ->
        if (response.status.value != 200) return@execute null
        val bytes = response.bodyAsChannel().readRemaining(MAX_PUBLIC_TEXT_BYTES + 1).readByteArray()
        if (bytes.size > MAX_PUBLIC_TEXT_BYTES) throw IOException("响应过大")
        bytes.decodeToString()
    }
}
