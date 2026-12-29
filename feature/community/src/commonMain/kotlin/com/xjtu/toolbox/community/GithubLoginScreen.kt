package com.xjtu.toolbox.community

import androidx.compose.foundation.clickable
import io.github.dzhz.ui.feedback.ClosedState
import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.TextLinkDefaults
import io.github.dzhz.ui.controls.TextLink
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import io.github.dzhz.ui.glass.rememberReportedScrollState
import io.github.dzhz.ui.glass.tabContentBottomPadding
import io.github.dzhz.ui.platform.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.xjtu.toolbox.community.l10n.CommunityStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.fields.TextField
import com.xjtu.toolbox.platform.classifyNetworkFailure
import io.github.dzhz.ui.platform.sensitive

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
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    val common = CommonStrings.current

    val pending = authorization
    LaunchedEffect(pending) {
        if (pending == null) return@LaunchedEffect
        AwaitGithubDeviceAuthorizationUseCase(auth)(pending).fold(
            onSuccess = { token ->
                account.signIn(token).onFailure { message = CommunityStrings.current.githubAuthReadFailed }
            },
            onFailure = { error ->
                val s = CommunityStrings.current
                message = when (error) {
                    is GithubDeviceAuthorizationDeniedException -> s.githubAuthDenied
                    is GithubDeviceAuthorizationExpiredException -> s.githubAuthExpired
                    else -> s.githubNetworkError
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
            Icon(Icons.Outlined.Forum, null, tint = colors.accent, modifier = Modifier.size(56.dp))
            Text(heading, style = DzhzTheme.type.title, fontWeight = FontWeight.Bold)
            Text(
                intro,
                style = DzhzTheme.type.small,
                color = colors.muted,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            when {
                !auth.isConfigured && !auth.supportsManualToken ->
                    ClosedState(strings.githubLoginUnavailable, compact = true)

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
                pending == null -> PillButton(
                    onClick = {
                        busy = true; message = null
                        showManualToken = false
                        scope.launch {
                            auth.start().fold(
                                onSuccess = { authorization = it },
                                onFailure = { message = CommunityStrings.current.githubNetworkError },
                            )
                            busy = false
                        }
                    },
                    text = strings.signInWithGithub,
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                    phase = if (busy) ButtonPhase.Busy else ButtonPhase.Idle,
                    busyText = strings.signingIn,
                )
                else -> SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(strings.enterCodeOnGithub, style = DzhzTheme.type.small, color = colors.muted)
                        Text(
                            pending.userCode,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = TextSizes.Large,
                            letterSpacing = 3.sp,
                        )
                        PillButton(
                            text = strings.copyCodeAndOpenGithub,
                            onClick = {
                                clipboard.setText(AnnotatedString(pending.userCode))
                                uriHandler.openUri(pending.verificationUri)
                            },
                            primary = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LoadingArc(size = 14.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(strings.autoSignInAfterAuth, style = DzhzTheme.type.note, color = colors.muted)
                        }
                        TextLink(text = common.cancel, onClick = { authorization = null }, contentPadding = TextLinkDefaults.TouchPadding)
                    }
                }
            }
            message?.let { Text(it, color = colors.danger, style = DzhzTheme.type.small, textAlign = TextAlign.Center) }
            Text(
                text = CommunityStrings.current.noGithubAccountSignUp,
                style = DzhzTheme.type.small,
                color = colors.accent,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier.clickable { uriHandler.openUri("https://github.com/signup") },
            )

            // 仅手机端：设备码 / token 两种方式互切，Web 端或未配置设备码时不显示
            if (auth.isConfigured && !auth.supportsManualToken && pending == null) {
                Text(
                    text = if (showManualToken) CommunityStrings.current.useDeviceCodeLogin else CommunityStrings.current.useManualTokenLogin,
                    style = DzhzTheme.type.note,
                    color = colors.muted,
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
        CommunityStrings.current.githubLoginScreenTooManyGithubRequestsTry
    error is GithubApiException && error.statusCode == 401 -> CommunityStrings.current.githubLoginScreenInvalidExpiredTokenCheckTry
    error is GithubApiException && error.statusCode == 403 -> CommunityStrings.current.githubLoginScreenGithubRejectedSignRequestCheck
    classifyNetworkFailure(error) != null -> CommunityStrings.current.githubNetworkError
    else -> CommunityStrings.current.githubLoginScreenGithubSignFailedTryAgain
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
    val colors = DzhzTheme.colors
    val strings = CommunityStrings.current
    var text by remember { mutableStateOf("") }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            if (auth.supportsManualToken && !auth.isConfigured)
                CommunityStrings.current.githubLoginScreenPasteGithubTokenWriteAccess
            else CommunityStrings.current.githubLoginScreenPasteGithubTokenWriteAccessDiscussionsSavedSecure,
            style = DzhzTheme.type.small,
            color = colors.muted,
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
        PillButton(
            onClick = {
                val raw = text.trim()
                if (raw.isEmpty()) {
                    onMessage(strings.pasteTokenFirst)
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
            text = strings.signInWithToken,
            primary = true,
            modifier = Modifier.fillMaxWidth(),
            phase = if (busy) ButtonPhase.Busy else ButtonPhase.Idle,
            busyText = strings.signingIn,
        )
        TextLink(
            text = CommunityStrings.current.createGithubToken,
            onClick = { uriHandler.openUri(GITHUB_NEW_TOKEN_URL) },
            contentPadding = TextLinkDefaults.TouchPadding,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

/** 经典 token 创建页，预勾「公开仓库读写」（`public_repo`）与「讨论区」（`write:discussion`）。 */
private const val GITHUB_NEW_TOKEN_URL =
    "https://github.com/settings/tokens/new?scopes=public_repo,write:discussion&description=XJTU%20Toolbox%20community"
