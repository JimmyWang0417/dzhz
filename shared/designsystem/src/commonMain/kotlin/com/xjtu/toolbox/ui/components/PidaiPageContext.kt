package com.xjtu.toolbox.ui.components

import io.github.dzhz.ui.page.LocalPageVisible
import io.github.dzhz.ui.page.PageSignal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.l10n.CommonStrings

/**
 * 一个窗口（Activity）里的小岱宿主：没登记快照的页靠它报页名、读界面文字，点球时的截图也存在它那儿。
 *
 * 同一进程里可能同时活着几个窗口（主界面、一镜到底的独立窗口），各自的页面都在组合里、各自都觉得自己
 * 「看得见」。登记、兜底和截图都按宿主分开记，读的时候只认用户此刻在用的那个窗口（[PidaiPageContext.activate]），
 * 否则小岱读到的是另一个窗口里那页的内容。桌面、Web 只有一个窗口，不提供宿主（null），行为照旧。
 */
interface PidaiPageHost {
    /** 没登记快照的页至少报个名字（栈顶子页或底栏当前那格）。 */
    fun fallbackTitle(): String?

    /** 没登记快照的页上此刻看得见的文字；读不到返回 null。可能在后台线程调。 */
    fun fallbackText(): String?

    /** 用户叫出小岱那一刻这页的截图（本机文件路径）；页面已经换了就不再给。 */
    fun screenshot(): String?
}

/**
 * 没登记快照的页由宿主从无障碍语义树里读「看得见的文字」。还留在组合里、但用户看不见的那些
 * （预组合着、透明藏起的底栏页，被子页整个盖住的主界面）在语义树里照样有字，读屏时整棵子树跳过。
 */
val PageTextExcluded = androidx.compose.ui.semantics.SemanticsPropertyKey<Boolean>("PageTextExcluded")

/** [excluded] 为真时这一块不算这页看得见的文字（见 [PageTextExcluded]）。读屏软件照旧，不受影响。 */
fun androidx.compose.ui.Modifier.excludeFromPageText(excluded: Boolean): androidx.compose.ui.Modifier =
    if (!excluded) this else this.then(androidx.compose.ui.Modifier.semantics { this[PageTextExcluded] = true })

/** 本窗口的小岱宿主：页面登记时带上，读的时候只认当前窗口的。 */
val LocalPidaiPageHost = androidx.compose.runtime.staticCompositionLocalOf<PidaiPageHost?> { null }

/**
 * 小岱的「这一页」：页面用 [ReportToPidai] 报上自己叫什么、此刻在显示什么。
 * 发消息时只告诉小岱用户在哪一页（[title]），内容和截图由它自己用工具取。
 */
object PidaiPageContext {
    class Entry internal constructor(
        val title: String,
        /** 这页第一次出现小岱球时冒的那句提议（点了就带着这页问出去）；null 不冒。 */
        val hint: String?,
        internal val visible: PageSignal,
        /** 登记在哪个窗口里（见 [PidaiPageHost]）。 */
        internal val host: PidaiPageHost?,
        private val read: () -> String?,
        private val shootable: () -> Boolean,
        private val bottomClearance: () -> Dp,
    ) {
        /** 这页此刻显示的内容；读的时候现取，页面数据变了就是新的。 */
        fun snapshot(): String? = runCatching { read() }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }

        /** 此刻能不能截图（登录页、有密码框时不能）。 */
        fun screenshotAllowed(): Boolean = runCatching { shootable() }.getOrDefault(false)

        /** 底部操作栏占用高度，悬浮球自动让出这段空间不遮挡主操作按钮。 */
        fun orbBottomClearance(): Dp = runCatching { bottomClearance() }.getOrDefault(0.dp)
    }

    // 只在主线程增删，整份替换；是 Compose 状态，悬浮球跟着它换气泡。工具线程读的是某一刻的完整列表
    private var entries: List<Entry> by androidx.compose.runtime.mutableStateOf(emptyList())

    /** 活着的窗口宿主，最近回到前台的在最后；只在主线程增删、整份替换。 */
    private var hosts: List<PidaiPageHost> by androidx.compose.runtime.mutableStateOf(emptyList())

    /** 用户此刻在用的那个窗口；没有宿主的端（桌面、Web）为 null，登记时也是 null，正好对上。 */
    private fun activeHost(): PidaiPageHost? = hosts.lastOrNull()

    /** 窗口回到前台：之后读的都是它的页（主线程调）。 */
    fun activate(host: PidaiPageHost) { hosts = hosts - host + host }

    /** 窗口销毁：从表里拿掉，回到上一个窗口（主线程调）。 */
    fun deactivate(host: PidaiPageHost) { hosts = hosts - host }

    /** 正显示着的、最后登记的那页；只认当前窗口里登记的。 */
    fun current(): Entry? {
        val host = activeHost()
        return entries.lastOrNull { it.host === host && it.visible.value }
    }

    /** 用户叫出小岱那一刻的页面截图（本机文件路径）；宿主在点球时存、小岱收起或换页后不再给。 */
    val screenshot: String? get() = activeHost()?.screenshot()

    /** 用户此刻在哪一页；不在任何功能页上（首页、小岱页）时为 null。 */
    fun title(): String? = current()?.title ?: activeHost()?.fallbackTitle()

    /** 给小岱的「这一页」：登记过的给快照，没登记的给页名和读到的界面文字；什么都不知道返回 null。 */
    fun describe(): Pair<String, String>? {
        val strings = CommonStrings.current
        current()?.let { return it.title to (it.snapshot() ?: strings.pidaiPageNoReadableData) }
        val host = activeHost() ?: return null
        return host.fallbackTitle()?.let { title ->
            val text = runCatching { host.fallbackText() }.getOrNull()
            title to (text?.let { t -> strings.pidaiPageVisibleText(t) } ?: strings.pidaiPageTitleOnly)
        }
    }

    internal class PanelEntry(val panel: PidaiPanel, val visible: PageSignal, val host: PidaiPageHost?)

    /** 各页登记的专属面板（见 [RegisterPidaiPanel]）；当前窗口里最后一个看得见的那个就是这一页的。 */
    private var panels: List<PanelEntry> by androidx.compose.runtime.mutableStateOf(emptyList())

    /** 这一页点小岱球时先出来的面板；null = 这页没有，直接进对话。 */
    fun panel(): PidaiPanel? {
        val host = activeHost()
        return panels.lastOrNull { it.host === host && it.visible.value }?.panel
    }

    /** 面板里这次的数据和结果，交给对话（用户在面板底部一开口就带上）；还没结果时返回 null。是状态：外壳据此决定出不出推荐问法。 */
    var panelChat: () -> String? by androidx.compose.runtime.mutableStateOf({ null })

    internal fun addPanel(p: PanelEntry) { panels = panels + p }
    internal fun removePanel(p: PanelEntry) { panels = panels - p }

    internal fun add(e: Entry) { entries = entries + e }

    internal fun remove(e: Entry) { entries = entries - e }
}

val LocalReportToPidaiEnabled = androidx.compose.runtime.staticCompositionLocalOf { true }

/**
 * 把这页登记给小岱。放在页面算完要显示的列表**之后**，[snapshot] 读的就是用户此刻看到的那几份
 * （筛选条件、各段列表），而不是 ViewModel 里另拼一份——页内现算的筛选只有这里看得到。
 * 格式用 [pidaiSnapshot]。[hint] 是这页第一次出现小岱球时冒的提议；[screenshotAllowed] 为假时不截图。
 * 只在这页真显示着时算数。
 */
@Composable
fun ReportToPidai(
    title: String,
    hint: String? = null,
    screenshotAllowed: () -> Boolean = { true },
    orbBottomClearance: () -> Dp = { 0.dp },
    snapshot: () -> String?,
) {
    if (!LocalReportToPidaiEnabled.current) return
    val visible = LocalPageVisible.current
    val host = LocalPidaiPageHost.current
    val read by rememberUpdatedState(snapshot)
    val shootable by rememberUpdatedState(screenshotAllowed)
    val clearance by rememberUpdatedState(orbBottomClearance)
    DisposableEffect(title, hint, visible, host) {
        val e = PidaiPageContext.Entry(title, hint, visible, host, { read() }, { shootable() }, { clearance() })
        PidaiPageContext.add(e)
        onDispose { PidaiPageContext.remove(e) }
    }
}

/** 页面快照的统一写法：先一行筛选条件，再按页面上的分段列内容，每段写明总数和列了几条。 */
class PidaiSnapshotBuilder internal constructor() {
    private val filters = mutableListOf<String>()
    private val body = StringBuilder()

    /** 一个筛选条件或状态（校区、楼、日期、节次、模式…）；[value] 为空不写。 */
    fun filter(name: String, value: Any?) {
        val v = value?.toString()?.takeIf { it.isNotBlank() } ?: return
        filters += "$name=$v"
    }

    /** 一段列表，按页面上的顺序；超过 [max] 条只列前面的并写明总数。 */
    fun <T> section(title: String, items: List<T>, max: Int = 25, line: (T) -> String) {
        val strings = CommonStrings.current
        body.append("【").append(title).append("】")
            .append(if (items.size > max) strings.pidaiSnapshotSectionTruncated(items.size, max) else strings.pidaiSnapshotSectionCount(items.size))
            .append('\n')
        items.take(max).forEach { body.append("- ").append(line(it)).append('\n') }
    }

    /** 一句说明（汇总数字、正在看的那一条…）。 */
    fun note(text: String?) {
        if (!text.isNullOrBlank()) body.append(text.trim()).append('\n')
    }

    internal fun build(): String = buildString {
        if (filters.isNotEmpty()) append(CommonStrings.current.pidaiSnapshotFiltersPrefix).append(filters.joinToString("｜")).append('\n')
        append(body)
    }
}

fun pidaiSnapshot(block: PidaiSnapshotBuilder.() -> Unit): String = PidaiSnapshotBuilder().apply(block).build()

/** 面板里能用的：收起大半屏（点了跳页的条目先收起），头部最右边放的东西（「直接聊」）。 */
@androidx.compose.runtime.Stable
class PidaiPanelScope(val close: () -> Unit, val trailing: @Composable () -> Unit)

/**
 * 一页的专属面板：点小岱球先出来它，不是对话。[content] 画在大半屏里，读页面数据要经 rememberUpdatedState。
 * [ask] 是面板有了结果之后，底部输入框上方给的一句推荐问法，点一下就问。
 */
class PidaiPanel(val title: String, ask: String? = null, val content: @Composable (PidaiPanelScope) -> Unit) {
    private val customAsk: String? = ask
    val ask: String get() = customAsk ?: CommonStrings.current.pidaiPanelDefaultAsk
}

/** 这一页看得见时登记 [panel]；这一端没有小岱时不登记。 */
@Composable
fun RegisterPidaiPanel(panel: PidaiPanel) {
    if (!com.xjtu.toolbox.agent.AgentInsightHub.insights.available) return
    val visible = LocalPageVisible.current
    val host = LocalPidaiPageHost.current
    DisposableEffect(panel, visible, host) {
        val p = PidaiPageContext.PanelEntry(panel, visible, host)
        PidaiPageContext.addPanel(p)
        onDispose { PidaiPageContext.removePanel(p) }
    }
}

private var orbHiders by androidx.compose.runtime.mutableIntStateOf(0)

/** 此刻显示着的页不要小岱。 */
val pidaiHiddenByPage: Boolean get() = orbHiders > 0

/**
 * 页面自己声明「这页不要小岱」：全屏视频、实时乐跑这类，它在就挡手。组合着的这段时间它不出来、不冒话、不接手势，
 * 开着的输入框先收起（没发出去的话留着，下次打开还在）；离开这页，它回到原来的位置。
 */
@Composable
fun PidaiHideOrb() {
    DisposableEffect(Unit) { orbHiders++; onDispose { orbHiders-- } }
}

