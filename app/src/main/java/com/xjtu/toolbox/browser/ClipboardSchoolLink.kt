package com.xjtu.toolbox.browser

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.agent.ProactiveMessage
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.singletonState
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 校园链接的「剪贴板识别」：和「默认打开」并列的另一条进浏览器的路。
 *
 * 默认打开靠系统把链接派给本应用；这里不依赖系统授权——盒子自己在前台看一眼剪贴板，
 * 发现整条内容就是一条校园链接，就让小岱冒个泡（不在主界面、或主界面有半屏抽屉盖着时底部弹消息条），
 * 点它直接用内置浏览器打开（external = true，带登录态）。
 *
 * 通过系统「默认打开」进入盒子时（剪贴板里往往就是刚点的那条链接）这一趟不冒提醒：
 * [suppressNextAlert] 由启动入口把闸门选定的路由地址传进来，监听器在导航落地前只压住剪贴板里**与它相同的那条**，
 * 导航真正打开（`router.tryOpen` 返回 true）后才由 [commitSuppressedLaunch] 记为已提醒；
 * 被后来的启动替换、离线或维护没打开的，用 [cancelSuppressedLaunch] 撤销，不写盘、不吞掉那次提醒。
 * 抑制按 [LaunchHold] 的**对象身份**认领：同地址的两次启动各有各的凭据，旧启动迟到的结清 / 撤销动不了新启动的抑制；
 * 结清只在窗口 RESUMED 且有焦点时读剪贴板：此刻不满足、或读取本身失败（异常）都不算「没有」，保留抑制并记为已落地，
 * 由前台有焦点的扫描补结清（[settleLandedLaunch]）。
 * 剪贴板里是别的链接时照常提醒，免得被一次无关的启动吞掉。
 *
 * 几条规矩：
 * - 开关默认关，关着时一次也不读剪贴板；
 * - 只在前台、窗口有焦点时读（Android 10+ 后台本来就读不到，也不该在后台窥探剪贴板）；
 * - 只认「整条剪贴内容就是一条校园链接」：带协议头的、省了协议的（`jwxt.xjtu.edu.cn/...`、`jwxt.xjtu.edu.cn`）
 *   都认，省协议的按 https 补全；带别的话的分享文案、多条目剪贴内容、没有点的主机名、普通文字都不猜；
 * - **同一次复制只提醒一次**：记住的是「解析后的目标地址（http 升级、登录中转还原之后）+ 这次复制的时间戳」。
 *   点开、划掉、自动收起、来回切前后台都算这一次已经提醒过，不再为它弹；
 *   用户**重新复制一次**（哪怕还是同一条链接，剪贴板时间戳变了）才会再提醒。
 *   以前按「提醒过的链接永久拉黑」记的，重新复制同一条永远不会再弹，看起来就像功能坏了——所以改成按次记；
 * - 剪贴板内容只在本机比对域名，不外传；落盘的只有「提醒过的目标地址 + 时间戳」，关掉开关即清掉，
 *   该偏好文件也不参与 Android 备份与换机迁移（见 `res/xml/data_extraction_rules.xml`）。
 * - 多条目剪贴内容（一个 ClipData 里不止一条）整条不认：只认唯一的文本条目就是一条校园链接（审核 #1131 三轮）。
 */
internal object ClipboardSchoolLink {
    private const val PREFS = "school_link_clipboard"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST_TARGET = "last_alerted_target"
    private const val KEY_LAST_STAMP = "last_alerted_stamp"

    /** 旧版本把「提醒过的链接」永久记下来的键；升级后清掉，免得旧记录继续压着新提醒。 */
    private const val LEGACY_KEY_BUBBLED = "bubbled_links"

    /** 小岱气泡的 id：主界面气泡靠它认「这是剪贴板提醒」。 */
    const val MESSAGE_ID = "clipboard_link"

    /**
     * 开关（默认关）。用 [singletonState] 是为了让正在前台的气泡监听立刻跟着变：
     * 打开时马上检查一次剪贴板，关掉时不再检查。
     */
    var enabled by singletonState { mutableStateOf(false) }

    /** 开关是否已从磁盘读出来（[load] 跑过）。监听器靠它分清「还没读完」和「开关关着」。 */
    var loaded by singletonState { mutableStateOf(false) }
        private set

    /**
     * 当前抑制的凭据（[LaunchHold]：带地址比较键和「导航已落地、待前台补结清」标记）；null = 没有抑制。
     *
     * 只压住「剪贴板里正是刚打开的这一条」：它本来就是要打开的，不必再冒提醒；
     * 但**导航落地前不记为已提醒**（[commitSuppressedLaunch] 才会写盘），失败或被替换时撤销抑制后照常提醒。
     * 剪贴板里若是另一条链接，不吞掉它（否则用户再也收不到那一条的提醒）。
     * 由启动后的导航落地/撤销或监听器读盘时清掉（一次默认打开只压住这一趟）。
     */
    private var suppression by singletonState { mutableStateOf<LaunchHold?>(null) }

    /**
     * 通过系统「默认打开」交给盒子的那条链接（比较键，见 [clipboardTargetKey]）；null = 没有抑制。
     * 在组合里读会跟着抑制变化重组。
     */
    val suppressedTarget: String? get() = suppression?.targetKey

    /** 这一趟是不是系统「默认打开」进来的（有抑制目标待处理）。 */
    val suppressed: Boolean get() = suppressedTarget != null

    /**
     * 开关状态、「上次提醒」落盘、抑制状态与剪贴板读取的互斥锁：
     * - 关掉识别要清掉盘上的目标，而监听器可能正在别的线程（IO）里写它；两边在同一把锁里做「检查开关 + 改盘」，
     *   关掉之后迟到的写入不会再把它写回来（审核 #1131 二轮）。
     * - [findNew] 的「检查开关 + 读剪贴板」也在锁内：关掉识别不可能夹在这两步之间，
     *   关掉之后不会再有一次已经在途的读取真正碰到剪贴板（审核 #1131 三轮）。
     */
    private val lock = Any()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 从磁盘读一次开关状态写进 [enabled]。幂等；窗口创建时调一次，之后 Compose 里读到的就是可观察状态。 */
    fun load(context: Context) {
        val p = prefs(context)
        synchronized(lock) {
            enabled = p.getBoolean(KEY_ENABLED, false)
            // 旧版本的永久黑名单：只清一次，清完旧的同一条链接也能重新提醒
            if (p.contains(LEGACY_KEY_BUBBLED)) p.edit().remove(LEGACY_KEY_BUBBLED).apply()
            loaded = true
        }
    }

    /** 当前开关；还没读过盘就先读一次。Compose 里读它会跟着开关重组。 */
    fun isEnabled(context: Context): Boolean {
        if (!loaded) load(context)
        return enabled
    }

    fun setEnabled(context: Context, value: Boolean) {
        synchronized(lock) {
            enabled = value
            loaded = true
            val editor = prefs(context).edit().putBoolean(KEY_ENABLED, value)
            // 关掉识别就把「上一次提醒过的目标」一并清掉：它可能带着路径 / 参数，用户关了就不该继续留在盘上
            if (!value) editor.remove(KEY_LAST_TARGET).remove(KEY_LAST_STAMP)
            editor.apply()
        }
    }

    /**
     * 系统「默认打开」把 [target] 交给盒子：这一趟不提醒剪贴板里与它相同的那条。
     *
     * [target] 必须是闸门选定的路由地址（[com.xjtu.toolbox.browser.schoolLinkTarget] 的结果）：
     * 这里只按 [clipboardTargetKey] 做「同一条链接」的比较键归一化（http 升级、主机名小写），
     * **不再**走剪贴板解析器把登录中转页还原成目标地址——闸门明确拒绝改写时路由保留的是中转地址，
     * 不能在这里越过闸门把它当成目标地址去吞掉目标的提醒（审核 #1131 三轮）。
     * 真正的「已提醒」要等导航落地后由 [commitSuppressedLaunch] 记录。
     * @return 这次抑制的凭据（结清 / 撤销都要交回同一个）；[target] 空得不像地址时返回 null、不置抑制。
     */
    fun suppressNextAlert(target: String): LaunchHold? {
        val key = target.trim().takeIf { it.isNotEmpty() }?.let(::clipboardTargetKey) ?: return null
        val hold = LaunchHold(key)
        synchronized(lock) { suppression = hold }
        return hold
    }

    /** 这一趟默认打开的抑制已经处理完（或开关关掉），恢复正常检查。 */
    internal fun clearSuppressed() {
        synchronized(lock) { suppression = null }
    }

    /**
     * 导航已经落地（`router.tryOpen` 返回 true）：给这条启动的凭据 [owner] 记上「已落地」。
     * 之后即便 Activity 被销毁重建、或结清时窗口不在前台有焦点，这次复制仍由前台有焦点的扫描补结清
     * （[settleLandedLaunch]），不会被当成没打开过而回头再提醒一遍。
     * 凭据已被新启动替换 / 已结清时返回 false，什么都不做。
     */
    internal fun markLaunchLanded(owner: LaunchHold): Boolean = synchronized(lock) {
        if (suppression !== owner) return false
        owner.landed = true
        true
    }

    /**
     * 导航已落地（浏览器页真的打开了）：剪贴板里若正是与这次启动地址相同的那次复制，记为已提醒并解除抑制。
     *
     * 由 `LaunchRouteEffect` 在 `router.tryOpen` 返回 true 后调用；导航没落地不要调用，
     * 免得页面没打开却把这次复制永久记成「已提醒」。开关关着时不读剪贴板、不写盘，只解除抑制。
     *
     * 只认自己那次启动的凭据 [owner]：已被新启动替换、撤销或结清时返回 [LaunchSettlement.NotOwner]，什么都不动。
     * 剪贴板只在 [canRead] 为真（窗口 RESUMED 且有焦点）时才读：此刻不满足、或读取本身失败
     * （[ClipboardProbe.Unreadable]）时返回 [LaunchSettlement.Deferred] 并**保留抑制**、记为已落地待结清，
     * 等前台有焦点的扫描补上（[settleLandedLaunch]）——读失败不等于剪贴板里没有那次复制，
     * 不能把已打开的这次复制漏记成「没提醒过」而回头再提醒一遍（审核 #1131 四轮）。
     */
    internal fun commitSuppressedLaunch(
        context: Context,
        launchedUrl: String,
        owner: LaunchHold,
        canRead: () -> Boolean = { true },
        probe: (Context) -> ClipboardProbe = ::probeClipboard,
    ): LaunchSettlement = synchronized(lock) {
        if (suppression !== owner || owner.targetKey != clipboardTargetKey(launchedUrl)) return LaunchSettlement.NotOwner
        settleOwnedLocked(context, owner, canRead, probe)
    }

    /**
     * 前台有焦点的扫描补结清：上次默认打开导航已落地、但结清时窗口不在前台有焦点或读取失败，
     * 抑制还留着（[LaunchHold.landed]）。照常读一次剪贴板：还是刚打开的那条复制就记为已提醒，
     * 确定不在了（空 / 敏感 / 多条目）或换成了别的复制就只解除抑制；这次还读不成继续保留。
     *
     * 只由 [com.xjtu.toolbox.main.ClipboardLinkWatcher] 在 RESUMED 且有焦点的扫描里调用；
     * 没有待结清的抑制时什么都不做、返回 null。
     */
    internal fun settleLandedLaunch(
        context: Context,
        probe: (Context) -> ClipboardProbe = ::probeClipboard,
    ): LaunchSettlement? = synchronized(lock) {
        val owner = suppression?.takeIf { it.landed } ?: return null
        settleOwnedLocked(context, owner, canRead = { true }, probe = probe)
    }

    /** 调用方必须持有 [lock]。 */
    private fun settleOwnedLocked(
        context: Context,
        owner: LaunchHold,
        canRead: () -> Boolean,
        probe: (Context) -> ClipboardProbe,
    ): LaunchSettlement {
        // 开关关着：不读剪贴板、不写盘，只解除抑制
        if (!isEnabled(context)) {
            suppression = null
            return LaunchSettlement.Settled
        }
        // 只在窗口 RESUMED 且有焦点时读；此刻不满足就不碰剪贴板，保留抑制等前台扫描补结清
        if (!canRead()) {
            owner.landed = true
            return LaunchSettlement.Deferred
        }
        when (val result = probe(context)) {
            // 读取本身失败：剪贴板里可能还是刚打开的那条，保留抑制，等下次前台有焦点时再结清
            ClipboardProbe.Unreadable -> {
                owner.landed = true
                return LaunchSettlement.Deferred
            }
            // 确定没有可用文本（空 / 敏感 / 多条目 / 不是文本）：那次复制已经不在剪贴板里，只解除抑制
            ClipboardProbe.Absent -> Unit
            is ClipboardProbe.Text -> recordLaunchedCopyLocked(context, owner.targetKey, result.snapshot)
        }
        suppression = null
        return LaunchSettlement.Settled
    }

    /** 调用方必须持有 [lock]。剪贴板里还是这次启动打开的那条链接时才把它记为已提醒。 */
    private fun recordLaunchedCopyLocked(context: Context, targetKey: String, snapshot: ClipboardSnapshot) {
        val last = lastAlerted(context)
        val hit = announceableClipboardLink(snapshot.text, snapshot.stamp, last?.target, last?.stamp ?: 0L)
        if (hit != null && clipboardTargetKey(hit.target) == targetKey) writeAlertedLocked(context, hit)
    }

    /**
     * 这次默认打开的导航没有落地（离线、维护、被后来的启动替换）：只撤销 [owner] 自己置的那次抑制，
     * 不记已提醒、不读剪贴板；监听器随后会把同一次复制照常提醒出来。
     * 抑制已经被另一次启动替换 / 结清时什么都不做（返回 false）。
     */
    internal fun cancelSuppressedLaunch(owner: LaunchHold): Boolean = synchronized(lock) {
        if (suppression !== owner || owner.landed) return false
        suppression = null
        true
    }

    /**
     * 交还 [owner] 这条启动的抑制，前提是它**还没落地**（导航没完成，不会再有结清结果了）：
     * - 被新启动替换：撤销旧抑制、不记已提醒，同一次复制照常提醒；
     * - 拥有它的 Activity 实例销毁（含进程内重建）：单例里的抑制带不走也结不清了，撤销它，
     *   否则新实例的监听器会一直压着匹配的提醒，而新实例又没有旧启动可以结清（审核 #1131 四轮）。
     * 已经落地（[LaunchHold.landed]）、只差前台扫描补结清的留给监听器；凭据已不是当前抑制时什么都不做。
     */
    internal fun abandonUnlandedLaunch(owner: LaunchHold) {
        synchronized(lock) {
            if (suppression === owner && !owner.landed) suppression = null
        }
    }

    /**
     * 当前抑制凭据若正好是 [url] 这一条则返回它；没有抑制、或抑制的是别的地址返回 null。
     * 给不持有凭据的调用方（单测、只按路由结清的旧路径）按地址找回凭据用；持有 [LaunchHold] 的调用方应直接交回凭据。
     */
    internal fun pendingLaunchFor(url: String): LaunchHold? = synchronized(lock) {
        suppression?.takeIf { it.targetKey == clipboardTargetKey(url) }
    }

    /**
     * 剪贴板里这条（解析后的目标）是不是就是这次「默认打开」刚打开的那条。
     * 两边都按 [clipboardTargetKey] 归一化成「同一条链接」再比：协议统一 https、主机名小写（HTTP 启动路由里的
     * 主机是小写的，剪贴板里可能是 `JWXT.XJTU.EDU.CN`），路径与查询参数原样保留、不同路径不算同一条。
     * 传进来的应已是解析后的目标（剪贴板识别 / 路由解析的结果）；这里**不**再调用 [clipboardSchoolLink]，
     * 免得把闸门拒绝还原、路由原样保留的登录中转地址又私自还原成目标地址（审核 #1131 三轮）。
     */
    internal fun isSuppressedTarget(target: String): Boolean {
        val want = suppression?.targetKey ?: return false
        return clipboardTargetKey(target) == want
    }


    /** 上一次真正提醒出去的那次复制；没提醒过返回 null。 */
    fun lastAlerted(context: Context): ClipboardLinkHit? {
        val p = prefs(context)
        val target = p.getString(KEY_LAST_TARGET, null) ?: return null
        return ClipboardLinkHit(target, p.getLong(KEY_LAST_STAMP, 0L))
    }

    /** 记下「这一次复制已经提醒过」。 */
    fun markAlerted(context: Context, hit: ClipboardLinkHit) {
        synchronized(lock) {
            // 锁内再看一次开关：关掉识别与这里写盘是互斥的，关掉之后迟到的写入不再落盘
            if (!enabled) return
            writeAlertedLocked(context, hit)
        }
    }

    /** 调用方必须持有 [lock]。 */
    private fun writeAlertedLocked(context: Context, hit: ClipboardLinkHit) {
        prefs(context).edit()
            .putString(KEY_LAST_TARGET, hit.target)
            .putLong(KEY_LAST_STAMP, hit.stamp)
            .apply()
    }

    /**
     * 读一次剪贴板，返回「这次复制还没提醒过的校园链接」；开关关着、剪贴板里不是校园链接、
     * 或这一次复制已经提醒过，都返回 null。
     *
     * 只读不写：标记已提醒由调用方在气泡 / 消息条真的显示出去时做（[markAlerted]），
     * 免得被别的气泡挡下、或关掉开关的那次也算「提醒过了」。
     * 调用方负责只在 App 处于前台、窗口有焦点时调用。
     */
    fun findNew(context: Context): ClipboardLinkHit? = findNew(context) { readClipboardSnapshot(context) }

    /**
     * 同 [findNew]，但剪贴板读取由调用方提供（单测用来把「开关检查」与「读剪贴板」之间的时序卡住验证互斥）。
     * 「检查开关 + 读剪贴板」整段在 [lock] 内：关掉识别要么发生在这之前（直接返回 null、不读），
     * 要么等这次读取结束——不会出现关掉已完成、在途读取却还在读剪贴板的情况。
     */
    internal fun findNew(context: Context, readSnapshot: () -> ClipboardSnapshot?): ClipboardLinkHit? = synchronized(lock) {
        if (!isEnabled(context)) return null
        val snapshot = readSnapshot() ?: return null
        val last = lastAlerted(context)
        announceableClipboardLink(snapshot.text, snapshot.stamp, last?.target, last?.stamp ?: 0L)
    }

    /**
     * 监听器展示前复核用（[com.xjtu.toolbox.main.recheckPending]）：在 [lock] 内一次性完成
     * 「开关还开着吗 + 这次复制还是待显示的那次吗 + 它是不是被默认打开抑制着」。
     *
     * 复核和导航落地/撤销可能在两个线程上先后发生：如果分开调 `findNew` 再读 `isSuppressedTarget`，
     * 中间可能恰好落地（已经记了已提醒）或撤销（已经该提醒），读到的是过期结论。合并到同一把锁里后：
     * - 导航已落地记了已提醒 → [PendingRecheck.Done]；
     * - 仍被抑制着 → [PendingRecheck.Deferred]（继续等落地/撤销，不冒提醒）；
     * - 剪贴板变了 → [PendingRecheck.Changed]；
     * - 开关关了 → [PendingRecheck.Done]。
     */
    internal fun recheckPending(context: Context, hit: ClipboardLinkHit): PendingRecheck = synchronized(lock) {
        if (!enabled) return PendingRecheck.Done
        val snapshot = readClipboardSnapshot(context) ?: return PendingRecheck.Done
        val last = lastAlerted(context)
        val now = announceableClipboardLink(snapshot.text, snapshot.stamp, last?.target, last?.stamp ?: 0L)
        when {
            now == null -> PendingRecheck.Done
            now != hit -> PendingRecheck.Changed(now)
            isSuppressedTarget(now.target) -> PendingRecheck.Deferred
            else -> PendingRecheck.Current
        }
    }

    /**
     * 一次「默认打开」置下的抑制凭据（[suppressNextAlert] 返回）：[targetKey] 是那次打开的地址比较键。
     * 按对象身份认领（不是 data class，也不重写 equals）：同地址的两次启动各有各的凭据，
     * 前一次的结清 / 撤销不会动到后一次的抑制（审核 #1131 四轮）。
     */
    class LaunchHold internal constructor(internal val targetKey: String) {
        /**
         * 导航已经落地（浏览器页打开了），只差在前台有焦点时读一次剪贴板把那次复制记为已提醒。
         * 结清时窗口不在前台有焦点 / 读取失败就置位并保留抑制，由监听器前台有焦点的扫描补结清
         * （[ClipboardSchoolLink.settleLandedLaunch]）；读写都在 [ClipboardSchoolLink] 的锁内。
         */
        internal var landed: Boolean = false
    }
}

/** [ClipboardSchoolLink.commitSuppressedLaunch] / [ClipboardSchoolLink.settleLandedLaunch] 的结果。 */
internal enum class LaunchSettlement {
    /** 不是当前这次启动的抑制（已被新启动替换、已撤销或已结清）：什么都没动。 */
    NotOwner,
    /** 结清了：抑制已解除（那次复制已记为已提醒，或剪贴板里已经确定不是那次复制）。 */
    Settled,
    /** 还没结清（窗口不在前台有焦点，或剪贴板这次没读成）：抑制保留并记为已落地，等前台有焦点的扫描补结清。 */
    Deferred,
}

/** 一次剪贴板探测的结果（[probeClipboard]）：读到了可用的一条文本 / 确定没有可用文本 / 读取本身失败。 */
internal sealed interface ClipboardProbe {
    data class Text(val snapshot: ClipboardSnapshot) : ClipboardProbe

    /** 确定没有可用文本：空剪贴板、标了敏感、多条目、不是非空文本。 */
    data object Absent : ClipboardProbe

    /** 读取本身失败（剪贴板服务不可用、读取抛异常）：剪贴板里可能还是那条链接，不能当成没有。 */
    data object Unreadable : ClipboardProbe
}

/** 展示前复核的结果（见 [ClipboardSchoolLink.recheckPending]）。 */
internal sealed interface PendingRecheck {
    /** 剪贴板里仍是待显示的这一次复制，可以显示。 */
    data object Current : PendingRecheck

    /** 剪贴板已经变了：[next] 是此刻该显示的那次复制；null 表示作废（不再是校园链接 / 已提醒过 / 开关关了）。 */
    data class Changed(val next: ClipboardLinkHit?) : PendingRecheck

    /** 这次复制正被系统默认打开抑制着（导航还没落地，或已落地还差前台扫描补结清）：先不冒，等结清后照常提醒或作废。 */
    data object Deferred : PendingRecheck

    /** 不用再显示：开关关了，或这次复制已经提醒过（例如默认打开落地时记了已提醒）。 */
    data object Done : PendingRecheck
}

/** 剪贴板里读到的一条文本，以及系统记的「这次复制是什么时候放的」（剪贴板时间戳）。 */
internal data class ClipboardSnapshot(val text: String, val stamp: Long)

/** 一条值得提醒的校园链接：解析后的目标地址 + 来源那次复制的剪贴板时间戳。 */
internal data class ClipboardLinkHit(val target: String, val stamp: Long)

/**
 * #1131 审核：系统默认打开派来的地址（路由解析后）与剪贴板里识别出的目标，可能只差主机名大小写
 * （`https://jwxt.xjtu.edu.cn/…` vs `https://JWXT.XJTU.EDU.CN/…`）或 http/https 写法；
 * 这里是「同一条链接」的比较键：协议统一 https、主机名小写（HttpUrl 规范）、去掉默认端口，路径 / 查询 / 锚点原样保留。
 * 省了协议的写法按 https 补全后再规范化（只用于比较，不用于打开）。
 * **不做登录中转还原**：还原要经过系统域名闸门，是 `schoolLinkTarget` / `clipboardSchoolLink` 的职责，比较键只认给它的那个地址。
 * 浏览器的页面地址不经过它（仍然打开原写法），只有抑制与防重复提醒的比较用它；解析不出时退回原串，不做模糊匹配。
 */
internal fun clipboardTargetKey(target: String): String {
    val text = target.trim()
    if (text.isEmpty()) return ""
    val candidate = if (text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)) {
        text
    } else {
        "https://$text"
    }
    val url = candidate.toHttpUrlOrNull() ?: return text
    return url.newBuilder().scheme("https").build().toString()
}

/** 剪贴板提醒气泡 / 消息条的开头：后面跟「域名 + …」，让用户一眼看出是哪条链接（不露路径和参数）。 */
internal const val CLIPBOARD_LINK_PROMPT = "剪贴板校园链接"

/**
 * 气泡 / 消息条里显示的链接摘要：只显示域名，后面跟「…」。
 * 域名取解析后目标地址的主机（小写、去掉末尾根点）；拿不到主机时退回整条地址。
 * 例：`https://jwxt.xjtu.edu.cn/cjcx?xq=1#top` → `jwxt.xjtu.edu.cn…`
 */
internal fun clipboardLinkDisplay(target: String): String {
    val host = target.toHttpUrlOrNull()?.host?.lowercase()?.removeSuffix(".")?.takeIf { it.isNotEmpty() }
    return (host ?: target) + "…"
}

/** 气泡文案：`剪贴板校园链接：jwxt.xjtu.edu.cn…`。 */
internal fun clipboardLinkBubbleText(target: String): String = "$CLIPBOARD_LINK_PROMPT：${clipboardLinkDisplay(target)}"

/**
 * 剪贴板里发现校园链接时小岱冒的气泡：点一下直接用内置浏览器打开。
 *
 * [AppRoute.Browser.external] 为 true，打开方式与系统「默认打开」、页面粘贴入口一致：
 * 不走电子凭证平台的登录门禁，按学校域名白名单注入统一认证登录态。
 */
internal fun clipboardLinkMessage(target: String): ProactiveMessage = ProactiveMessage(
    id = ClipboardSchoolLink.MESSAGE_ID,
    text = clipboardLinkBubbleText(target),
    // 域名 + … 在窄屏上可能占两行：允许两行完整显示，不截成半截域名
    fullReveal = true,
    openRoute = AppRoute.Browser(target, external = true),
)

/**
 * 剪贴板文本 → 可以打开的校园链接；不是一条校园链接返回 null。
 *
 * 只认「整条文本就是一条校园链接」：
 * - 带协议头的：`https://…`、`http://…`（http 升级 https）；
 * - 省了协议的：`jwxt.xjtu.edu.cn`、`jwxt.xjtu.edu.cn/cjcx?xq=1`、`xjtu.edu.cn`（按 https 补全）；
 * - 带别的话的分享文案（中间有空白）、没有点的主机名、`xjtu://` / `ftp://` / `javascript:` 等非 http(s) 协议不认。
 * 与「校园链接」页输入框同一套解析：http 升级 https、登录中转页还原成原始校务地址、主机只认 xjtu.edu.cn 及子域名。
 */
internal fun clipboardSchoolLink(raw: String?): String? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty() || text.any { it.isWhitespace() }) return null
    // 协议头只看开头：省略了协议的链接，查询串里完全可能带着 `service=https://…` 这样的 `://`，
    // 不能因为正文中间出现 `://` 就当成已带协议头。开头是别的 scheme（xjtu://、ftp://、javascript:…）由
    // parseSchoolLinkInput 统一拒绝（返回 Invalid → 这里得到 null）。
    return (parseSchoolLinkInput(text) as? SchoolLinkInput.Open)?.url
}

/**
 * 这次读到的剪贴板内容该不该提醒：是校园链接，且不是「上一次已经提醒过的那一次复制」。
 *
 * 判据是 [stamp]（系统剪贴板时间戳）：同一次复制反复回前台看，时间戳不变 → 不再提醒；
 * 用户重新复制一次同一条链接，时间戳变了 → 再提醒。个别 ROM 时间戳拿不到（恒为 0）时，
 * 退化成「同一条链接只提醒一次」，至少不会在同一次复制上反复弹。
 * 纯函数，时间与磁盘都不碰，单测直接对着它断言。
 */
internal fun announceableClipboardLink(
    raw: String?,
    stamp: Long,
    lastTarget: String?,
    lastStamp: Long,
): ClipboardLinkHit? {
    val target = clipboardSchoolLink(raw) ?: return null
    // 时间戳相同就是同一次复制；拿不到时间戳（恒为 0）时退化成按比较键「同一条链接只提醒一次」
    if (lastTarget != null && stamp == lastStamp && clipboardTargetKey(target) == clipboardTargetKey(lastTarget)) return null
    return ClipboardLinkHit(target, stamp)
}

/**
 * 读剪贴板里唯一的文本条目，连同系统记的剪贴板时间戳；读不到（后台无焦点、空剪贴板、厂商限制）返回 null，绝不抛。
 * 只认**单条目**剪贴内容：多条目剪贴内容整条不认，不取其中第一条文本、不展示也不落盘（审核 #1131 三轮）。
 * 密码管理器等标了敏感的内容（EXTRA_IS_SENSITIVE）一律不碰：**先只看元数据**（[ClipDescription]，不含正文），
 * 标了敏感就直接返回，连 `primaryClip` 都不取；取回后再核一次敏感标记——两次调用之间剪贴板可能被换掉。
 */
internal fun readClipboardSnapshot(context: Context): ClipboardSnapshot? = runCatching {
    (probeClipboard(context) as? ClipboardProbe.Text)?.snapshot
}.getOrNull()

/**
 * [readClipboardSnapshot] 的核心：先取描述（元数据）判断敏感，再取内容，并对取回的内容再核一次。
 * 拆出来是为了单测能直接验证「敏感时根本不调 fetch」。
 */
internal fun readClipboardSnapshot(describe: () -> ClipDescription?, fetch: () -> ClipData?): ClipboardSnapshot? =
    (probeClipboard(describe, fetch) as? ClipboardProbe.Text)?.snapshot

/**
 * 探测剪贴板里有没有一条可用的单条目文本，并把「确定没有」和「读取失败」分开：
 * - [ClipboardProbe.Absent]：剪贴板空、标了敏感、多条目、不是非空文本——确定没有可用文本；
 * - [ClipboardProbe.Unreadable]：剪贴板服务拿不到，或 [describe] / [fetch] / 取条目正文抛异常——这次没读成，不代表没有。
 *
 * 只认**单条目**剪贴内容：多条目剪贴内容整条不认，不取其中第一条文本、不展示也不落盘（审核 #1131 三轮）。
 * 密码管理器等标了敏感的内容（EXTRA_IS_SENSITIVE）一律不碰：**先只看元数据**（[ClipDescription]，不含正文），
 * 标了敏感就直接返回，连 [fetch] 都不调；取回后再核一次敏感标记——两次调用之间剪贴板可能被换掉。
 */
internal fun probeClipboard(describe: () -> ClipDescription?, fetch: () -> ClipData?): ClipboardProbe {
    val described = try {
        describe()
    } catch (e: Exception) {
        return ClipboardProbe.Unreadable
    } ?: return ClipboardProbe.Absent
    if (described.isSensitiveClip()) return ClipboardProbe.Absent
    val clip = try {
        fetch()
    } catch (e: Exception) {
        return ClipboardProbe.Unreadable
    } ?: return ClipboardProbe.Absent
    // 两次调用之间剪贴板可能被换成敏感内容：对真正取回来的这一份再核一次
    if (clip.description.isSensitiveClip()) return ClipboardProbe.Absent
    // 多条目剪贴内容不是「整条内容就是一条校园链接」：不挑第一条，也不落盘
    if (clip.itemCount != 1) return ClipboardProbe.Absent
    // 取条目正文抛异常是读取失败（不等于剪贴板里没有那次复制）；取到 null / 空白才是确定没有可用文本
    val raw = try {
        clip.getItemAt(0).text?.toString()
    } catch (e: Exception) {
        return ClipboardProbe.Unreadable
    }
    val text = raw?.takeIf { it.isNotBlank() } ?: return ClipboardProbe.Absent
    val stamp = runCatching { clip.description?.timestamp ?: 0L }.getOrDefault(0L)
    return ClipboardProbe.Text(ClipboardSnapshot(text, stamp))
}

/** 探测系统剪贴板：读到了给 [ClipboardProbe.Text]，确定没有给 [ClipboardProbe.Absent]，服务拿不到或读取抛异常给 [ClipboardProbe.Unreadable]。 */
internal fun probeClipboard(context: Context): ClipboardProbe {
    val manager = try {
        context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    } catch (e: Exception) {
        null
    } ?: return ClipboardProbe.Unreadable
    return probeClipboard(describe = { manager.primaryClipDescription }, fetch = { manager.primaryClip })
}

/** 读敏感标记单独兜底：个别 ROM 的 extras 取不到时不能把整次读取一起废掉（取不到按不敏感处理）。 */
private fun ClipDescription?.isSensitiveClip(): Boolean = runCatching {
    this?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
}.getOrDefault(false)

/** 只要文本的便捷读法（诊断 / 单测用）。 */
internal fun readClipboardText(context: Context): String? = readClipboardSnapshot(context)?.text
