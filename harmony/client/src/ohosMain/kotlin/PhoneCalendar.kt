package com.xjtu.toolbox.harmony

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.settings.CalendarExportState
import com.xjtu.toolbox.settings.CalendarSyncHost
import com.xjtu.toolbox.settings.IcsPicker
import com.xjtu.toolbox.settings.SyncedLesson
import com.xjtu.toolbox.settings.SystemCalendarPanel
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.CancellationException

/** 一次课表会话只持有一份待导出数据。启动、刷新和打开面板都不访问系统日历。 */
internal class PhoneCalendar : CalendarSyncHost {
    private val exports = CalendarExportState()

    fun export(content: String, fileName: String, mimeType: String): Boolean {
        if (mimeType != "text/calendar") return false
        exports.offer(fileName, content)
        return true
    }

    @Composable
    fun ExportSheet() = exports.Sheet(this)

    @Composable
    fun Panel(onIcs: (String) -> Unit, onDismiss: () -> Unit) {
        SystemCalendarPanel(
            onIcs = onIcs,
            onDismiss = onDismiss,
            sync = this,
            rememberPicker = { onLoaded ->
                IcsPicker { request { Host.call("calendarPick", "") }?.let(onLoaded) }
            },
        )
    }

    override suspend fun listLessons(): List<SyncedLesson>? = request {
        AppJson.decodeFromString<List<SyncedLesson>>(Host.call("calendarList", ""))
    }

    override suspend fun clearTerm(term: String): Boolean = request {
        Host.notify(Host.call("calendarClear", term))
    } != null

    override suspend fun syncTerm(term: String, content: String): Boolean = request(exporting = true) {
        Host.notify(Host.call("calendarSync", term, content))
    } != null

    override suspend fun saveFile(name: String, content: String): Boolean = request(exporting = true) {
        Host.call("save", content, name)
        Host.notify("课表已保存")
    } != null

    private suspend fun <T : Any> request(exporting: Boolean = false, block: suspend () -> T): T? {
        return try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: HostError) {
            if (exporting) Host.notify(e.message ?: "导出失败")
            else if (!e.message.orEmpty().startsWith("已取消")) Host.notify(e.message ?: "日历操作失败")
            null
        } catch (_: Exception) {
            Host.notify(if (exporting) "导出失败" else "无法读取日历数据，请稍后重试")
            null
        }
    }
}
