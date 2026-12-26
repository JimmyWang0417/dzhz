package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.calendar.SchoolCalendarSourceCore
import com.xjtu.toolbox.feedback.publicTextOrNull
import kotlinx.coroutines.withTimeout

internal actual fun reportCalendar(): SchoolCalendarSource = SchoolCalendarSourceCore(
    get = { url -> publicTextOrNull(url) ?: error("校历接口无响应") },
)

internal actual suspend fun fetchPublicText(url: String): String? = withTimeout(8_000) { publicTextOrNull(url) }
