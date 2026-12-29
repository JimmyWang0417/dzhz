package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.agent.AgentDocBackend
import com.xjtu.toolbox.agent.AgentDocReader
import com.xjtu.toolbox.agent.AgentToolEnv
import com.xjtu.toolbox.agent.DeepSeekOcr
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.card.CampusCardStore
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.emptyroom.EmptyRoomStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.yellowpage.YellowPageApi
import com.xjtu.toolbox.yellowpage.YellowPageSource
import com.xjtu.toolbox.zyxf.ZyxfSaver
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/** 小岱工具层在桌面上的落点：本机键值缓存、`~/Downloads` 与登录会话；没有那条通路的（校园卡快照、学籍档案、一网通办身份）如实为空。 */
internal class DesktopAgentToolEnv(private val auth: DesktopAuth) : AgentToolEnv {

    override val sessionManager: SessionManager get() = auth.sessionManager

    override val activeUsername: String get() = AccountContext.activeAccountId.orEmpty()

    override val accountType: AccountType get() = AccountContext.activeAccountType

    override val cache: ScheduleCacheStore = desktopAccountCache(AccountContext.activeAccountId)

    override val customCourses: CustomCourseStore =
        KeyValueCustomCourseStore(secureKeyValueStore(DesktopScheduleHost.CUSTOM_COURSE_STORE))

    override val cardStore: CampusCardStore? = null

    override val emptyRoomStore: EmptyRoomStore? = null

    override fun yellowPage(): YellowPageSource = YellowPageApi(yellowPageClient)

    override fun nickname(): String? = auth.accountStore.get(activeUsername)?.nickname?.takeIf { it.isNotBlank() }

    override fun cardInfo(): CardInfo? = null

    override suspend fun ywtbIdentity(site: SiteSession): Pair<String, String>? = null

    override fun profileLines(collegeKnown: Boolean): List<String> = emptyList()

    override fun profileOrgs(): Pair<String?, String?> = null to null

    override val docBackend: AgentDocBackend = DesktopDocBackend

    override val zyxfSaver: ZyxfSaver = DesktopZyxfSaver()

    override fun saveDownload(name: String, bytes: ByteArray): String? =
        zyxfSaver.save(name, "") { out -> out.write(bytes); bytes.size.toLong() }

    override fun canOpen(route: AppRoute): Boolean = route.id in DESKTOP_OPENABLE_ROUTE_IDS

    override fun onScheduleEventAdded() = DesktopHomeSignals.onScheduleSynced()
}

/** 桌面的文档读法：没有 PDF 解析库，直说读不了；图片缩到 1600px 长边再交给模型。 */
internal object DesktopDocBackend : AgentDocBackend {

    override suspend fun pdf(name: String, bytes: ByteArray, options: AgentDocReader.Options, ocr: DeepSeekOcr?) =
        AgentDocReader.Doc(DesktopStrings.current.docPdfUnsupported(name))

    override fun image(name: String, bytes: ByteArray): AgentDocReader.Doc =
        AgentDocReader.imageDoc(name, runCatching { scaledJpeg(bytes) }.getOrNull())

    internal fun scaledJpeg(bytes: ByteArray, maxDim: Int = 1600): ByteArray? {
        val src = ImageIO.read(ByteArrayInputStream(bytes)) ?: return null
        val scale = minOf(1.0, maxDim.toDouble() / maxOf(src.width, src.height))
        val w = (src.width * scale).toInt().coerceAtLeast(1)
        val h = (src.height * scale).toInt().coerceAtLeast(1)
        // JPEG 没有透明通道：先铺白底再画，免得透明 PNG 变成一片黑
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        out.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            color = java.awt.Color.WHITE
            fillRect(0, 0, w, h)
            drawImage(src, 0, 0, w, h, null)
            dispose()
        }
        return ByteArrayOutputStream().also { ImageIO.write(out, "jpg", it) }.toByteArray()
    }
}

/** `app_setting` 在桌面上认的设置项：只有这一端真会照着办的那几项（与设置页同一份存储）。 */
internal val DESKTOP_SETTING_KEYS = listOf("dark_mode", "dynamic_color", "show_quick_actions", "default_tab", "network_mode")

/** 读 / 改桌面设置（`app_setting`）。改完调 [onChanged]（外壳重读外观）与 [onNetworkModeChanged]（重新判校内外）。 */
internal class DesktopAppSettings(
    private val store: com.xjtu.toolbox.settings.SettingsStore,
    private val tabIds: () -> List<String>,
    private val onChanged: () -> Unit,
    private val onNetworkModeChanged: () -> Unit,
) {

    fun read(): String = buildString {
        val strings = DesktopStrings.current
        append(strings.agentSettingsHeader)
        append(strings.agentSettingsDarkMode(store.darkMode))
        append(strings.agentSettingsDynamicColor(store.dynamicColor))
        append(strings.agentSettingsQuickActions(store.showQuickActions))
        append(strings.agentSettingsDefaultTab(store.defaultTab, tabIds().joinToString("/")))
        append(strings.agentSettingsNetworkMode(store.networkMode))
    }

    fun write(key: String, value: String): String {
        val strings = DesktopStrings.current
        val reply = when (key.trim()) {
            "dark_mode" -> {
                val v = value.trim().lowercase()
                if (v !in listOf("system", "light", "dark")) return ToolReply.badValue("dark_mode", "system/light/dark")
                store.darkMode = v
                strings.agentSettingDarkModeSet(v)
            }
            "dynamic_color" -> {
                val b = com.xjtu.toolbox.agent.agentParseBoolSetting(value) ?: return ToolReply.badValue("dynamic_color", "true/false")
                store.dynamicColor = b
                if (b) strings.agentSettingDynamicColorOn else strings.agentSettingDynamicColorOff
            }
            "show_quick_actions" -> {
                val b = com.xjtu.toolbox.agent.agentParseBoolSetting(value) ?: return ToolReply.badValue("show_quick_actions", "true/false")
                store.showQuickActions = b
                if (b) strings.agentSettingQuickActionsOn else strings.agentSettingQuickActionsOff
            }
            "default_tab" -> {
                val v = value.trim().uppercase().let { up -> tabIds().firstOrNull { it.equals(up, ignoreCase = true) } }
                    ?: return ToolReply.badValue("default_tab", tabIds().joinToString("/"))
                store.defaultTab = v
                strings.agentSettingDefaultTabSet(v)
            }
            "network_mode" -> {
                val v = when (value.trim().lowercase()) {
                    "auto", "自动", "自动检测" -> com.xjtu.toolbox.settings.SettingsStore.NETWORK_AUTO // l10n-ignore
                    "direct", "直连", "强制直连" -> com.xjtu.toolbox.settings.SettingsStore.NETWORK_DIRECT // l10n-ignore
                    "vpn", "webvpn", "强制 webvpn" -> com.xjtu.toolbox.settings.SettingsStore.NETWORK_VPN // l10n-ignore
                    else -> return ToolReply.badValue("network_mode", "auto/direct/vpn")
                }
                store.networkMode = v
                onNetworkModeChanged()
                strings.agentSettingNetworkModeSet(v)
            }
            else -> return ToolReply.badValue("key", DESKTOP_SETTING_KEYS.joinToString("/"))
        }
        onChanged()
        return reply
    }
}
