package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.calendar.SchoolCalendarApi
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

private object ReportAssets

internal actual fun reportAsset(name: String): String {
    val path = "termreport/$name"
    return checkNotNull(ReportAssets::class.java.classLoader?.getResourceAsStream(path)) { "安装包里没有 $path" }
        .use { it.readBytes().decodeToString() }
}

internal actual fun reportCalendar(): SchoolCalendarSource = SchoolCalendarApi()

internal actual suspend fun fetchPublicText(url: String): String? = withContext(Dispatchers.IO) {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.connectTimeout = 4000
    conn.readTimeout = 4000
    try {
        if (conn.responseCode == 200) conn.inputStream.bufferedReader().readText() else null
    } finally {
        conn.disconnect()
    }
}

/** 存档放在磁盘上的一个目录里。 */
class DirReportFiles(private val dir: File) : ReportFiles {
    override fun read(name: String): String? = File(dir, name).takeIf { it.isFile }?.readText()

    override fun write(name: String, text: String) {
        dir.mkdirs()
        File(dir, name).writeText(text)
    }

    override fun delete(name: String) {
        File(dir, name).delete()
    }

    override fun names(): List<String> = dir.listFiles { f -> f.isFile }?.map { it.name }.orEmpty()

    override fun folder(name: String): ReportFiles = DirReportFiles(File(dir, name))
}
