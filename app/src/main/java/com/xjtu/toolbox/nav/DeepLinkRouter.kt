package com.xjtu.toolbox.nav

import android.content.Intent
import android.net.Uri
import com.xjtu.toolbox.agent.AgentArticleLink
import com.xjtu.toolbox.agent.AgentVision
import com.xjtu.toolbox.browser.schoolLinkTarget
import androidx.core.content.IntentCompat

/** xjtu 深链与“用屁岱阅读”入口。 */
object DeepLinkRouter {
    private const val SCHEME = "xjtu"
    private val BARE_URL = Regex("""https?://\S+""")
    const val PIDAI_LINK_ALIAS = "com.xjtu.toolbox.agent.ReadWithPidai"
    const val PIDAI_SHARE_ALIAS = "com.xjtu.toolbox.agent.ShareWithPidai"
    /** 通知栏「问小岱」专用，manifest 里不导出，外部应用发不了。 */
    const val PIDAI_NOTICE_ALIAS = "com.xjtu.toolbox.agent.AskPidaiFromNotice"

    data class DeepLinkTarget(
        val route: AppRoute,
        /** 额外的 prompt，agent 场景会用到。 */
        val prompt: String? = null,
        val autoSend: Boolean = false,
        val imageUris: List<String> = emptyList(),
        val imageCount: Int = imageUris.size,
        val sharedMaterial: Boolean = false,
        val mimeType: String? = null,
    )

    /**
     * [schoolLinksApproved] 是「用户有没有在系统里批准本应用接管这条学校链接」的闸门（#1056 审查）。
     *
     * `MainActivity` 是 exported，任何已安装应用都能显式拉起它并塞一个 `https://jwxt.xjtu.edu.cn/...`；
     * 只看网址的话，用户没开启（或后来关掉）「打开支持的链接」也能被别的应用借道发起带统一认证会话的校内请求，
     * 补新还可能弹短信验证。所以 http / https 学校链接还必须是 `ACTION_VIEW`、且系统授权状态不是明确的「未批准」
     * （[com.xjtu.toolbox.browser.SchoolLinkGate]，读不到状态时不拦，见那里）。
     * 登录中转页会被还原成原始校务地址（换掉去处），还原后的目标域名也走同一个闸门——见 [schoolLinkGate]。
     * 应用内「学校链接」页的粘贴入口不经过这里，直接 `router.open`，不受影响。
     * 生产代码只有 [com.xjtu.toolbox.MainActivity] 的 `resolveLaunchIntent` 一处调用，闸门在那里算好传进来。
     */
    fun resolve(intent: Intent, schoolLinksApproved: Boolean): DeepLinkTarget? =
        resolve(intent) { if (schoolLinksApproved) com.xjtu.toolbox.browser.SchoolLinkGate.APPROVED else com.xjtu.toolbox.browser.SchoolLinkGate.NOT_APPROVED }

    /**
     * 同 [resolve]，但闸门是按主机查询的函数（[com.xjtu.toolbox.browser.readSchoolLinkGateResolver] 的快照）：
     * 原始链接用它判收不收，登录中转还原后的目标域名再判一次能不能换过去（#1056 审查：只批了通配子域、没批根域时，
     * 子域上的中转链接不能借还原把去处换成未批准的根域）。
     */
    internal fun resolve(intent: Intent, schoolLinkGate: (String?) -> com.xjtu.toolbox.browser.SchoolLinkGate): DeepLinkTarget? {
        if (intent.component?.className == PIDAI_SHARE_ALIAS && intent.action in setOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) {
            val streams = if (intent.action == Intent.ACTION_SEND_MULTIPLE)
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            val clips = intent.clipData?.let { data -> (0 until data.itemCount).map { data.getItemAt(it) } }.orEmpty()
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: intent.getStringExtra(Intent.EXTRA_HTML_TEXT)?.let {
                android.text.Html.fromHtml(it, android.text.Html.FROM_HTML_MODE_LEGACY).toString()
            }
            val texts = listOfNotNull(text) +
                (if (text == null) intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT).orEmpty() else emptyList()) + clips.mapNotNull { it.text }
            return sharedTarget(texts.map { it.toString() }, (streams + clips.mapNotNull { it.uri }).map { it.toString() },
                intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString())?.copy(mimeType = intent.type)
        }
        if (intent.component?.className == PIDAI_LINK_ALIAS) {
            // 系统选中文字后点「小岱」：选中的是链接就按读文章准备草稿，否则把文字填进输入框
            if (intent.action == Intent.ACTION_PROCESS_TEXT) {
                return processTextTarget(
                    intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                        ?: intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT_READONLY)?.toString(),
                )
            }
            if (intent.type?.startsWith("image/", ignoreCase = true) == true) {
                val streams = when (intent.action) {
                    Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
                    Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                    else -> emptyList()
                }
                val clips = intent.clipData?.let { data -> (0 until data.itemCount).mapNotNull { data.getItemAt(it).uri } }.orEmpty()
                return imageTarget(intent.component?.className, intent.action, intent.type,
                    listOfNotNull(intent.dataString) + (streams + clips).map { it.toString() })
            }
            val item = intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)
            return articleTarget(intent.component?.className, intent.action, intent.dataString,
                listOfNotNull(intent.getCharSequenceExtra(Intent.EXTRA_TEXT), item?.text, item?.uri?.toString()))
        }
        val uri: Uri = intent.data ?: return null
        // 学校域名接管（#1056）：系统「默认打开」交来的学校链接（http 或 https；选中文字里不带协议的链接点「打开」
        // 时系统按 http 派发），整条交给内置浏览器，不解析路径、不做兜底 UI；http 由 schoolLinkTarget 升级成 https。
        // 未获系统授权时系统不会把链接交给本应用；显式拉起 MainActivity 的第三方 Intent 不是系统派发，也不在用户
        // 批准范围内——只认 ACTION_VIEW + 已获批准（见 resolve 重载）。
        // 注意顺序：上面处理分享 / 选中文字别名时已经先返回，这里不会拦到那些入口（它们不受闸门影响）。
        if (uri.scheme.equals("https", ignoreCase = true) || uri.scheme.equals("http", ignoreCase = true)) {
            // 原始链接的闸门交给 schoolLinkTarget：它用 okhttp 的 HttpUrl 规范化主机（`login。xjtu.edu.cn` 这种
            // 全角句点写法规范化后是 `login.xjtu.edu.cn`）再查，不能拿 Uri.host 的原始字符串查——那样对不上系统里的键，
            // 会被误判成「读不到状态」而放行（#1056 审查）。明确未批准（NOT_APPROVED）时它直接返回 null，整个不接。
            if (intent.action != Intent.ACTION_VIEW) return null
            return schoolLinkTarget(uri.toString(), schoolLinkGate)?.let { DeepLinkTarget(it) }
        }
        if (uri.scheme != SCHEME) return null
        // 白名单与解析在 `:shared:navigation`（桌面通知点击、命令行参数同用）
        return XjtuDeepLink.parse(uri.toString())?.let { DeepLinkTarget(it.route, it.prompt) }
    }

    /**
     * [subject] 是邮件主题式的元数据（EXTRA_SUBJECT）：正文只是一条链接时当它的标题；
     * 否则正文自己说得清，拼进去只会重复（微信转发聊天记录就是邮件式分享，主题与正文首行同义）。
     */
    internal fun sharedTarget(texts: List<String>, uris: List<String>, subject: String? = null): DeepLinkTarget? {
        val body = (texts + uris.filter { it.startsWith("https://") || it.startsWith("http://") })
            .map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val title = subject?.trim()?.takeIf { it.isNotEmpty() && body.singleOrNull()?.matches(BARE_URL) == true }
        val text = (listOfNotNull(title) + body).joinToString("\n\n").take(30_000)
        val images = uris.distinct().filter { it.startsWith("content://") }
        if (text.isEmpty() && images.isEmpty()) return null
        return DeepLinkTarget(AppRoute.Agent, text, imageUris = images.take(AgentVision.MAX_IMAGES_PER_MESSAGE),
            imageCount = images.size, sharedMaterial = true)
    }

    internal fun articleTarget(component: String?, action: String?, data: String?, texts: List<CharSequence> = emptyList()): DeepLinkTarget? {
        if (component != PIDAI_LINK_ALIAS) return null
        val url = when (action) {
            Intent.ACTION_VIEW -> AgentArticleLink.fromUrl(data)
            Intent.ACTION_SEND -> texts.firstNotNullOfOrNull(AgentArticleLink::fromText)
            else -> null
        } ?: return null
        return DeepLinkTarget(AppRoute.Agent, AgentArticleLink.prompt(url), autoSend = false)
    }

    /**
     * 选中文字点「小岱」（ACTION_PROCESS_TEXT）：选中的内容里有网页链接就按「读这篇文章」准备草稿；
     * 没有链接就把选中的文字原样填进小岱输入框，等用户自己补问题。一律只填草稿、不自动发送。
     *
     * 链接可以是带 `http(s)://` 的，也可以是**没写协议的裸链接**（如 `mp.weixin.qq.com/s/abc`、
     * `www.bilibili.com/video/BV1xx`）——选中文字里经常只有这种（#1056 审查）。带协议的优先。
     */
    internal fun processTextTarget(text: String?): DeepLinkTarget? {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val url = AgentArticleLink.fromText(raw) ?: AgentArticleLink.fromBareText(raw)
        val prompt = if (url != null) AgentArticleLink.prompt(url) else raw.take(PROCESS_TEXT_MAX_CHARS)
        return DeepLinkTarget(AppRoute.Agent, prompt, autoSend = false)
    }

    private const val PROCESS_TEXT_MAX_CHARS = 30_000

    internal fun imageTarget(component: String?, action: String?, mime: String?, uris: List<String>): DeepLinkTarget? {
        if (component != PIDAI_LINK_ALIAS || mime?.startsWith("image/", ignoreCase = true) != true ||
            action !in setOf(Intent.ACTION_VIEW, Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) return null
        // 仅允许经系统授权的 content:// URI，禁止 file:// 防止外部应用借本应用 UID 读取私有目录文件
        val all = uris.distinct().filter { it.startsWith("content://") }
        val images = all.take(AgentVision.MAX_IMAGES_PER_MESSAGE)
        if (images.isEmpty()) return null
        return DeepLinkTarget(AppRoute.Agent, "请看看${if (images.size == 1) "这张图片" else "这些图片"}，概括主要内容。", // l10n-ignore
            autoSend = false, imageUris = images, imageCount = all.size)
    }
}
