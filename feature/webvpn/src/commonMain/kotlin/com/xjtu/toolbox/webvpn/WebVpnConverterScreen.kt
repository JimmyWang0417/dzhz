package com.xjtu.toolbox.webvpn

import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.glass.rememberPageGlass
import io.github.dzhz.ui.glass.rememberReportedScrollState
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.glass.PageScaffold

import io.github.dzhz.ui.glass.tabContentBottomPadding
import com.xjtu.toolbox.util.redactUrl
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cached
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.runtime.*
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.webvpn.l10n.WebVpnStrings
import kotlinx.coroutines.launch
import com.xjtu.toolbox.platform.Log
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.feedback.overScrollVertical

/** Android / 桌面那条路：本端有同步实现（`:data` 的 `WebVpnUtil`，纯字符串运算）⇒包一层 [asAsyncCodec] 交给下面那个实现。 */
@Composable
fun WebVpnConverterScreen(
    codec: WebVpnCodec,
    onOpenWithWebVpn: (vpnUrl: String) -> Unit,
    onBack: () -> Unit,
    onOpenApply: (() -> Unit)? = null,
) = WebVpnConverterScreen(codec.asAsyncCodec(), onOpenWithWebVpn, onBack, onOpenApply)

/**
 * WebVPN 网址互转工具：
 * - 校内 URL ↔ WebVPN URL 双向转换
 * - 转换后可通过内置浏览器（自动复用 WebVPN session）打开
 *
 * 这是**那个实现**（转换本体是异步的）。为什么要有两个重载：两个形态的类型不同
 * （[WebVpnCodec] / [WebVpnAsyncCodec]），而 Kotlin 接口不能同时声明同步与 `suspend` 的同名方法 ⇒
 * 「本端有实现」与「转换在别处」只能各占一条（见 [WebVpnAsyncCodec] 的 KDoc）。真实的实现都只实现
 * 其中之一，所以重载解析没有歧义。
 *
 * @param codec 两个方向的转换本体（[WebVpnAsyncCodec]）。为什么是**参数**而不是直接调
 *              `:data` 的 `WebVpnUtil`：那个对象要用 `javax.crypto` 的 AES-128-CFB 加密域名，
 *              而这一屏在 `:core` 的 commonMain（三个目标，含 wasmJs）⇒ 实现按平台的能力缝由宿主
 *              注入：Android / 桌面传同步那份 `WebVpnUtil`（走上面那个同名的重载），`:web` 传
 *              `CampusWebVpnApi`（转换在服务端，`POST /api/webvpn/convert`）。
 * @param onOpenWithWebVpn 用户点击访问按钮时调用，参数为最终要访问的（已转为 WebVPN 域的）URL。
 *                        `:app` 那侧外层没连上 WebVPN 时会用已存账号自动登录，再进入 BrowserScreen；
 *                        桌面端没有内置浏览器，直接把地址交给系统浏览器。
 * @param onOpenApply 「去申请 WebVPN 权限」（打开 [WebVpnDenied.APPLY_URL]）；为 null 的端不显示申请按钮。
 */
@Composable
fun WebVpnConverterScreen(
    codec: WebVpnAsyncCodec,
    onOpenWithWebVpn: (vpnUrl: String) -> Unit,
    onBack: () -> Unit,
    onOpenApply: (() -> Unit)? = null,
) {
    val strings = WebVpnStrings.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    var inputUrl by remember { mutableStateOf("") }
    var convertedUrl by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<UiText?>(null) }
    var isReversed by remember { mutableStateOf(false) } // false=原始→VPN, true=VPN→原始

    /** 转换输入框里的网址；[open] = 转好直接用 WebVPN 打开（常用站点那一排）。 */
    fun convert(open: Boolean = false) {
        val raw = inputUrl.trim()
        if (raw.isBlank()) {
            errorText = UiText.dynamic { lang -> WebVpnStrings.of(lang).inputUrlRequired }
            return
        }
        val reversed = isReversed
        val normalized = if (!reversed && !raw.startsWith("http://") && !raw.startsWith("https://")) "https://$raw" else raw
        // 转换可能是一次 HTTP 往返（`:web` 走服务端），一律走协程；本端同步实现照样立刻拿到结果
        scope.launch {
            errorText = null
            val result = runCatching {
                if (!reversed) codec.toVpnUrl(normalized) else codec.fromVpnUrl(normalized)
            }
            val converted = result.getOrNull()
            if (converted.isNullOrBlank()) {
                convertedUrl = ""
                // 实现自己抛的错（401 闸门 / 网络）用它那句话；from_vpn 解不出来是如实返回 null
                errorText = result.exceptionOrNull()?.let { err ->
                    FriendlyError.uiText(err) { WebVpnStrings.of(it).actionConvert }
                } ?: UiText.dynamic { lang ->
                    val localized = WebVpnStrings.of(lang)
                    if (reversed) localized.reverseConvertFailed else localized.convertFailed
                }
            } else {
                convertedUrl = converted
                if (open && !reversed && converted.startsWith("http")) onOpenWithWebVpn(converted)
            }
            Log.d("WebVpnConverter", "convert reversed=$reversed input=$normalized output=${convertedUrl.redactUrl()}")
        }
    }

    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt
    val glass = rememberPageGlass()
    PageScaffold(
        title = strings.title,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        val introCard: @Composable () -> Unit = {
            SolidCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.VpnKey,
                            contentDescription = null,
                            tint = DzhzTheme.colors.accent,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            strings.whatIsWebvpn,
                            style = DzhzTheme.type.small.strong,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        strings.introDescription,
                        style = DzhzTheme.type.small,
                        color = DzhzTheme.colors.muted
                    )
                    if (onOpenApply != null) {
                        Spacer(Modifier.height(12.dp))
                        PillButton(strings.applyPermission, onClick = onOpenApply, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        Column(
            Modifier
                .fillMaxSize()


                .overScrollVertical()
                .verticalScroll(io.github.dzhz.ui.glass.rememberReportedScrollState(scrollBehavior)).tabContentBottomPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Spacer(Modifier.height(page.top))
            // 宽屏两栏：左边是真正要用的转换卡，右边放说明与申请入口。以前整页限宽 720 居中，
            // 三张卡竖着排，平板横屏两边各空一大块。窄屏转换卡也放到最前面：进来就是为了转网址。
            io.github.dzhz.ui.adaptive.AdaptiveTwoColumns(
                verticalSpacing = 12.dp,
                firstWeight = 1.2f,
                first = {
            // 转换卡
            SolidCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Cached,
                            contentDescription = null,
                            tint = DzhzTheme.colors.accent,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            strings.urlConverter,
                            style = DzhzTheme.type.small.strong,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    AppSegmentedTabs(
                        tabs = listOf(strings.modeOriginalToVpn, strings.modeVpnToOriginal),
                        selectedTabIndex = if (isReversed) 1 else 0,
                        onTabSelected = { tab ->
                            isReversed = tab == 1
                            convertedUrl = ""
                            errorText = null
                        },
                        compact = true,
                    )
                    Spacer(Modifier.height(12.dp))
                    TextField(
                        value = inputUrl,
                        onValueChange = {
                            inputUrl = it
                            convertedUrl = ""
                            errorText = null
                        },
                        label = if (!isReversed) strings.inputCampusUrlLabel else strings.inputVpnUrlLabel,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true, error = errorText?.resolve(),
                    )
                    Spacer(Modifier.height(12.dp))
                    PillButton(
                        text = strings.convertAction,
                        onClick = { convert() },
                        // 出结果以后，主按钮让给「打开」
                        primary = convertedUrl.isBlank(),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (convertedUrl.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text(strings.conversionResult, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                        Spacer(Modifier.height(4.dp))
                        SelectionContainer {
                            Text(
                                convertedUrl,
                                style = DzhzTheme.type.small
                            )
                        }
                        // 仅在「原始→WebVPN」方向显示访问按钮（结果是 webvpn URL，可以直接在浏览器打开）
                        if (!isReversed && convertedUrl.startsWith("http")) {
                            Spacer(Modifier.height(12.dp))
                            // 没连上会自动登录再打开，用户不用先去别处登录
                            PillButton(
                                strings.openWithWebvpn,
                                onClick = { onOpenWithWebVpn(convertedUrl) },
                                modifier = Modifier.fillMaxWidth(),
                                primary = true,
                                icon = Icons.Default.OpenInBrowser,
                            )
                        }
                    }
                }
            }

                },
                second = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SitesCard { site ->
                            isReversed = false
                            inputUrl = site.url
                            convert(open = true)
                        }
                        introCard()
                    }
                },
            )
        }
    }
}

/** 常用站点：校内站 + 图书馆按 IP 授权的数据库，点一下直接走 WebVPN 打开。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SitesCard(onOpen: (WebVpnSite) -> Unit) {
    val strings = WebVpnStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.commonSites, style = DzhzTheme.type.small.strong, fontWeight = FontWeight.Bold)
            listOf(
                strings.categoryCampus to WebVpnSites.campus(strings),
                strings.categoryAcademic to WebVpnSites.academic(strings),
            ).forEach { (title, sites) ->
                Text(title, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    sites.forEach { site -> PillButton(onClick = { onOpen(site) }, text = site.name, small = true) }
                }
            }
        }
    }
}
