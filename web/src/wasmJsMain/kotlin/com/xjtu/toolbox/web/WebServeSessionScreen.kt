package com.xjtu.toolbox.web

import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.PillButton
import kotlinx.coroutines.launch
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.fields.TextField
import com.xjtu.toolbox.web.l10n.WebStrings

/** serve 模式的会话屏：登录 / 登出。 */
@Composable
fun WebServeSessionScreen(
    session: WebServeSession,
    onOpenSettings: () -> Unit,
    onOpenAccounts: () -> Unit,
    onAuthorizationChanged: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val colors = DzhzTheme.colors
    val strings = WebStrings.current
    val scope = rememberCoroutineScope()

    /** `null` = 还没问过 `:server`。 */
    var authenticated by remember { mutableStateOf<Boolean?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    var tokenAttempt by remember { mutableStateOf(0) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var tokenInput by remember { mutableStateOf("") }
    // 问会话失败（多半是令牌不对被闸门拒了）：令牌框要留着让人改，不然只能刷新页面
    var sessionFailed by remember { mutableStateOf(false) }

    suspend fun refresh() {
        val revision = session.tokenRevision
        val result = session.sessionState()
        if (revision != session.tokenRevision) return
        onAuthorizationChanged(result.isSuccess)
        result.fold(
            onSuccess = { authenticated = it; error = null; sessionFailed = false },
            onFailure = {
                authenticated = false
                sessionFailed = true
                error = it.message ?: it.toString()
            },
        )
    }

    // 进屏先问一次「有没有会话」：带 cookie 的浏览器这里就答 true（冷启动从落盘凭据静默恢复）。
    // 这一发同时也是「令牌换 cookie」的那一步。
    LaunchedEffect(tokenAttempt) {
        try {
            refresh()
        } finally {
            busy = false
        }
    }

    fun doLogin() {
        error = null
        busy = true
        scope.launch {
            // 要短信验证码时这一发会一直等着，验证码在页面根部的弹窗里填（见 WebMfaHost）
            session.login(username.trim(), password).fold(
                onSuccess = {
                    // 登上来的可能是另一个人：浏览器里那份不分账号的缓存先丢掉
                    clearServeAccountCaches()
                    onAuthorizationChanged(true)
                    authenticated = true
                    password = ""
                    // 回到被 401 打断前的那一页
                    onBack()
                },
                onFailure = { authenticated = false; error = it.message ?: it.toString() },
            )
            busy = false
        }
    }

    fun doLogout() {
        error = null
        busy = true
        scope.launch {
            session.logout().fold(
                onSuccess = {
                    // 登出了就别把这个人的消息、课表留在浏览器里给下一个人看
                    clearServeAccountCaches()
                    authenticated = false
                },
                onFailure = { error = it.message ?: it.toString() },
            )
            busy = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row {
            Text(strings.serveSessionTitle, color = colors.ink, fontSize = TextSizes.Title, modifier = Modifier.weight(1f))
            TextLink(text = strings.serveSessionBack, onClick = onBack, chevron = true, enabled = !busy)
            if (!busy) {
                TextLink(text = strings.serveSessionSettings, onClick = onOpenSettings)
                TextLink(text = strings.serveSessionAccounts, onClick = onOpenAccounts)
            }
        }

        // 访问令牌是 `:server` 启动横幅里打印的那一行；只存页面内存，不写 localStorage
        if (authenticated != true && (!session.hasToken || sessionFailed)) {
            Text(
                if (session.hasToken) strings.serveSessionTokenRetry else strings.serveSessionTokenPrompt,
                color = colors.muted,
                fontSize = TextSizes.Note,
            )
            TextField(
                value = tokenInput,
                onValueChange = { tokenInput = it },
                label = strings.serveSessionTokenLabel,
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            PillButton(
                text = strings.serveSessionConfirm,
                onClick = {
                    busy = true
                    session.setToken(tokenInput)
                    tokenAttempt++
                },
                enabled = tokenInput.isNotBlank() && !busy,
                modifier = Modifier.fillMaxWidth(),
                primary = true,
            )
        }

        when (authenticated) {
            null -> Text(strings.serveSessionChecking, color = colors.ink, fontSize = TextSizes.Note)
            true -> SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(strings.serveSessionLoggedIn, color = colors.ink, fontSize = TextSizes.Small)
                    TextLink(text = strings.serveSessionLogout, onClick = { doLogout() }, enabled = !busy, color = colors.danger)
                }
            }
            false -> SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextField(
                        value = username,
                        onValueChange = { username = it },
                        label = strings.serveSessionUsernameLabel,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextField(
                        value = password,
                        onValueChange = { password = it },
                        label = strings.serveSessionPasswordLabel,
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PillButton(
                        text = if (busy) strings.serveSessionLoggingIn else strings.serveSessionLoginAction,
                        onClick = { doLogin() },
                        enabled = !busy && username.isNotBlank() && password.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        primary = true,
                    )
                }
            }
        }

        error?.let {
            Text(it, color = colors.danger, fontSize = TextSizes.Note)
        }
        Spacer(Modifier.height(8.dp))
    }
}
