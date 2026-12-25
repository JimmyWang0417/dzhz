package com.xjtu.toolbox.community

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.platform.classifyNetworkFailure
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.TextField
import com.xjtu.toolbox.ui.components.TextLink
import com.xjtu.toolbox.ui.components.TextLinkDefaults
import com.xjtu.toolbox.ui.glass.rememberReportedScrollState
import com.xjtu.toolbox.ui.glass.tabContentBottomPadding
import com.xjtu.toolbox.ui.sensitive
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 设备码登录：拿到一次性验证码，用户去 github.com/login/device 输入，这边轮询等授权。 */
@Composable
fun GithubLoginScreen(
    account: GithubAccount,
    auth: GithubDeviceAuthRepository,
    onBack: () -> Unit,
    title: String,
    heading: String,
    /** 一句话说清登录了能做什么。 */
    intro: String,
    /** 见 [CommunityPage]。 */
    root: Boolean = false,
) {
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    // Compose 的多平台剪切板（Android 上它就是平台 ClipboardManager），所以这一屏不必再要 Context。
    // 用的是已标 deprecated 的 LocalClipboardManager：新的 LocalClipboard 要平台自己的 ClipEntry，
    // 把“复制一段文本”这件小事写成了三端各一份 —— 等它在所有端都好用了再迁。
    val clipboard = LocalClipboardManager.current
    var authorization by remember { mutableStateOf<GithubDeviceAuthorization?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var showManualToken by remember { mutableStateOf(false) }
    val colors = MiuixTheme.colorScheme

    val pending = authorization
    LaunchedEffect(pending) {
        if (pending == null) return@LaunchedEffect
        AwaitGithubDeviceAuthorizationUseCase(auth)(pending).fold(
            onSuccess = { token ->
                account.signIn(token).onFailure { message = "授权成功了，但读取 GitHub 账号失败，请重试。" }
            },
            onFailure = { error ->
                message = when (error) {
                    is GithubDeviceAuthorizationDeniedException -> "你在 GitHub 上拒绝了授权。"
                    is GithubDeviceAuthorizationExpiredException -> "验证码过期了，请重新获取。"
                    else -> "连不上 GitHub，检查网络后重试。"
                }
            },
        )
        authorization = null
    }
    if (pending != null) BackHandler { authorization = null }

    CommunityPage(title = title, onBack = onBack, root = root) { top ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberReportedScrollState()).tabContentBottomPadding()
                .padding(horizontal = 16.dp)
                .padding(top = top + 24.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(Icons.Outlined.Forum, null, tint = colors.primary, modifier = Modifier.size(56.dp))
            Text(heading, style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.Bold)
            Text(
                intro,
                style = MiuixTheme.textStyles.body2,
                color = colors.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            when {
                !auth.isConfigured && !auth.supportsManualToken ->
                    Text(
                        "GitHub 登录暂不可用",
                        color = colors.error,
                        style = MiuixTheme.textStyles.body2,
                    )

                // 手机端：用户点了灰色链接，主动切到 token 登录
                showManualToken && pending == null -> ManualTokenLogin(
                    auth = auth,
                    account = account,
                    busy = busy,
                    onBusyChange = { busy = it },
                    onMessage = { message = it },
                )

                // 走不通设备码流程的端（Web）：同一个登录页多一条「粘贴 token」的路，
                // 而不是在那一端另写一个登录界面 —— 用户看到的都是「社区 → 登录」。
                // Web：平台本身不支持设备码，直接给 token 登录，不给取消
                auth.supportsManualToken && pending == null -> ManualTokenLogin(
                    auth = auth,
                    account = account,
                    busy = busy,
                    onBusyChange = { busy = it },
                    onMessage = { message = it },
                )

                pending == null -> Button(
                    onClick = {
                        busy = true; message = null
                        showManualToken = false
                        scope.launch {
                            auth.start().fold(
                                onSuccess = { authorization = it },
                                onFailure = { message = "连不上 GitHub，检查网络后重试。" },
                            )
                            busy = false
                        }
                    },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (busy) CircularProgressIndicator(size = 18.dp) else Text("用 GitHub 登录", color = colors.onPrimary)
                }

                else -> Card(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 16.dp,
                    insideMargin = PaddingValues(16.dp),
                    colors = CardDefaults.defaultColors(color = AppCardColor),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("在 GitHub 页面输入这个验证码", style = MiuixTheme.textStyles.body2, color = colors.onSurfaceVariantSummary)
                        Text(
                            pending.userCode,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 30.sp,
                            letterSpacing = 3.sp,
                        )
                        Button(
                            onClick = {
                                clipboard.setText(AnnotatedString(pending.userCode))
                                uriHandler.openUri(pending.verificationUri)
                            },
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("复制验证码并打开 GitHub", color = colors.onPrimary) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(size = 14.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("授权完成后会自动登录", style = MiuixTheme.textStyles.footnote1, color = colors.onSurfaceVariantSummary)
                        }
                        TextLink(text = "取消", onClick = { authorization = null }, contentPadding = TextLinkDefaults.TouchPadding)
                    }
                }
            }
            message?.let { Text(it, color = colors.error, style = MiuixTheme.textStyles.body2, textAlign = TextAlign.Center) }
            Text(
                text = "没有 GitHub 账号？免费注册一个",
                style = MiuixTheme.textStyles.body2,
                color = colors.primary,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier.clickable { uriHandler.openUri("https://github.com/signup") },
            )

            // 仅手机端：设备码 / token 两种方式互切，Web 端或未配置设备码时不显示
            if (auth.isConfigured && !auth.supportsManualToken && pending == null) {
                Text(
                    text = if (showManualToken) "改用设备码登录" else "手动输入token登录",
                    style = MiuixTheme.textStyles.footnote1,
                    color = colors.onSurfaceVariantSummary,
                    modifier = Modifier.clickable(enabled = !busy) {
                        if (!busy && authorization == null) {
                            message = null
                            showManualToken = !showManualToken
                        }
                    },
                )
            }
        }
    }
}

/** Never echo an exception message from a request containing a credential. */
internal fun githubTokenFailure(error: Throwable): String = when {
    error is GithubApiException && (error.rateLimited || error.statusCode == 429) ->
        "GitHub 请求太频繁，请稍后重试。"
    error is GithubApiException && error.statusCode == 401 -> "token 无效或已过期，请检查后重试。"
    error is GithubApiException && error.statusCode == 403 -> "GitHub 拒绝了登录请求，请检查 token 权限。"
    classifyNetworkFailure(error) != null -> "连不上 GitHub，检查网络后重试。"
    else -> "GitHub 登录失败，请稍后重试。"
}

/** 「粘贴 token」登录——Web 端直接进入，手机端可通过底部切换入口进入。 */
@Composable
private fun ManualTokenLogin(
    auth: GithubDeviceAuthRepository,
    account: GithubAccount,
    busy: Boolean,
    onBusyChange: (Boolean) -> Unit,
    onMessage: (String?) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val colors = MiuixTheme.colorScheme
    var text by remember { mutableStateOf("") }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            if (auth.supportsManualToken && !auth.isConfigured)
                "粘贴有讨论区写权限的 GitHub token 登录。令牌会保存在当前浏览器中。"
            else "粘贴有讨论区写权限的 GitHub token 登录。令牌会保存在本机的安全存储中。",
            style = MiuixTheme.textStyles.body2,
            color = colors.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
        )
        TextField(
            value = text,
            onValueChange = { text = it },
            label = "GitHub token",
            singleLine = true,
            enabled = !busy,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth().sensitive(),
        )
        Button(
            onClick = {
                val raw = text.trim()
                if (raw.isEmpty()) {
                    onMessage("先粘贴一个 token。")
                } else {
                    onBusyChange(true)
                    onMessage(null)
                    scope.launch {
                        val tokenObj = GithubDeviceAccessToken(
                            accessToken = raw,
                            tokenType = "bearer",
                            scopes = emptySet(),
                        )
                        account.signIn(accessToken = tokenObj).fold(
                            onSuccess = { onMessage(null) },
                            onFailure = { onMessage(githubTokenFailure(it)) },
                        )
                        onBusyChange(false)
                    }
                }
            },
            enabled = !busy,
            colors = ButtonDefaults.buttonColorsPrimary(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (busy) CircularProgressIndicator(size = 18.dp) else Text("用 token 登录", color = colors.onPrimary)
        }
        TextLink(
            text = "去 GitHub 创建一个 token",
            onClick = { uriHandler.openUri(GITHUB_NEW_TOKEN_URL) },
            contentPadding = TextLinkDefaults.TouchPadding,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

/** 经典 token 创建页，预勾「公开仓库读写」（`public_repo`）与「讨论区」（`write:discussion`）。 */
private const val GITHUB_NEW_TOKEN_URL =
    "https://github.com/settings/tokens/new?scopes=public_repo,write:discussion&description=XJTU%20Toolbox%20community"
