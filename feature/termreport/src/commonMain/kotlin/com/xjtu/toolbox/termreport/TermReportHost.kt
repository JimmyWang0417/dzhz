package com.xjtu.toolbox.termreport

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** 手账页面要各端给的东西：取数的 [env]，和网页、音乐、出图这几件要调系统的事。 */
interface TermReportHost {
    val env: TermReportEnv

    /** 应用图标的 data URI，嵌进海报二维码中间；拿不到为 null。 */
    fun logoDataUri(): String?

    /** 调试包才显示的示例预览和指定学期。 */
    val debugTools: Boolean get() = false

    /** 看手账时循环放的背景音乐，不占画面。暂停、退到后台时停下；取不到时调 [onFailed]。 */
    @Composable
    fun Music(songId: Long, playing: Boolean, onStateChange: (MusicState) -> Unit, onFailed: () -> Unit)

    /**
     * 手账本身，一个铺满的网页。要求：
     * - 开脚本；文字缩放锁在 100%；只放 https 链接出去，交给浏览器，不在页内跳；
     * - 网页里的 `DzHaptic.tick()` 接到系统触感，遵守 App 的触感开关；
     * - 网页进程没了调 [ReportWebEvents.onGone]，不能让 App 跟着退出。
     */
    @Composable
    fun Web(content: ReportWebContent, events: ReportWebEvents, modifier: Modifier)
}

/** 要显示的网页。[html] 变了才重新加载，加载的是 [prepared] 当时给的那一份。 */
class ReportWebContent(
    val html: String,
    /** 年度手账是米白纸面：底色跟着换，加载前不闪一下深色。 */
    val paper: Boolean,
    val prepared: () -> String,
)

class ReportWebEvents(
    /** 网页可以用了；null = 不能再用。 */
    val onPage: (ReportWebPage?) -> Unit,
    /** 每次加载完一份。 */
    val onLoaded: (ReportWebPage) -> Unit,
    val onGone: () -> Unit,
)

/** 正在显示的那个网页。 */
interface ReportWebPage {
    /** 跑一段脚本；[onResult] 收到结果的 JSON 写法（`true`、`"文字"`、`null`）。 */
    fun eval(script: String, onResult: ((String?) -> Unit)? = null)

    /** 把正在看的这一页截成图，交给系统分享。 */
    suspend fun shareCurrent(title: String)

    /** 每页一张存进相册。[onProgress] 报 (已完成的页, 总页数)。 */
    suspend fun exportAll(album: String, onProgress: (Int, Int) -> Unit): ReportExport
}

/** 一键导出的结果。 */
class ReportExport(
    /** 存下来几张。 */
    val saved: Int,
    /** 没存下来的页，从 1 数。 */
    val failedPages: List<Int>,
    /** 把存下来的那些一次交给系统分享。 */
    val share: (title: String) -> Unit,
)

enum class MusicState { OFF, LOADING, PLAYING }

/** 学期手账的背景音乐：知晏、Zenn白景《当此刻听见你我》。 */
internal const val TERM_SONG_ID = 3332739305L

/** 年度手账的背景音乐：欧阳娜娜、Wing《我们终将在音乐里相遇》（纯音乐）。 */
internal const val YEAR_SONG_ID = 2107579370L
