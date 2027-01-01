package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.agent.AgentDocBackend
import com.xjtu.toolbox.agent.AgentDocReader
import com.xjtu.toolbox.agent.AgentOcrClient
import com.xjtu.toolbox.agent.AgentToolEnv
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.card.CampusCardStore
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.emptyroom.EmptyRoomStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.JvmZipCodec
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


    override fun profileOrgs(): Pair<String?, String?> = null to null

    override val docBackend: AgentDocBackend = DesktopDocBackend

    override val zyxfSaver: ZyxfSaver = DesktopZyxfSaver()

    override fun saveDownload(name: String, bytes: ByteArray): String? =
        zyxfSaver.save(name, "") { out -> out.write(bytes); bytes.size.toLong() }

    override fun canOpen(route: AppRoute): Boolean = route.id in DESKTOP_OPENABLE_ROUTE_IDS

    override fun onScheduleEventsChanged() = DesktopHomeSignals.onScheduleSynced()
}

/** 桌面的文档读法：没有 PDF 解析库，直说读不了；图片缩到 1600px 长边再交给模型。 */
internal object DesktopDocBackend : AgentDocBackend {
    override val zip = JvmZipCodec

    override suspend fun pdf(name: String, bytes: ByteArray, options: AgentDocReader.Options, ocr: AgentOcrClient?) =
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
