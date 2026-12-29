// l10n-ignore-file
package com.xjtu.toolbox.calendar

import com.xjtu.toolbox.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/** 保留原 JVM 入口，只有阻塞式 HTTP 传输由 OkHttp 执行。 */
class SchoolCalendarApi(url: String = CALENDAR_URL) : SchoolCalendarSource by SchoolCalendarSourceCore(
    url = url,
    get = { target ->
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(target).get().build()
            HttpClients.base.newCall(request).execute().use { resp ->
                resp.body?.string() ?: throw RuntimeException("校历接口无响应")
            }
        }
    },
)
