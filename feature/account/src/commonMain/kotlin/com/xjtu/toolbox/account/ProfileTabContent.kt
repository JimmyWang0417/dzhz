package com.xjtu.toolbox.account

import com.xjtu.toolbox.ui.components.BuildNotice
import com.xjtu.toolbox.ui.components.LocalBuildNotices
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.settings.SettingsColors
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.CouiPreferenceSpec
import com.xjtu.toolbox.ui.components.CouiSectionDivider
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior
import com.xjtu.toolbox.ui.glass.rememberReportedScrollState
import com.xjtu.toolbox.ui.sensitive
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import com.xjtu.toolbox.ui.components.TextField
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.components.overScrollVertical

/** 身份卡及菜单中要展示的内容。未登录时整项传 null。 */
data class ProfileTabAccount(
    val name: String,
    val subtitle: String,
    val tags: List<String> = emptyList(),
    val avatar: ImageBitmap? = null,
    val avatarVersion: Int = 0,
    val accountCount: Int = 0,
    val accountSummary: String? = null,
    val downloadSummary: String? = null,
)

/** 两端按相同顺序组装身份卡，专业与标签都只取自本次登录的档案。 */
fun mobileProfileAccount(
    username: String,
    fallbackName: String,
    profile: com.xjtu.toolbox.hello.HelloProfile?,
    accountCount: Int,
) = ProfileTabAccount(
    name = profile?.name?.takeIf { it.isNotBlank() } ?: fallbackName,
    subtitle = listOfNotNull(username, profile?.professionName?.takeIf { it.isNotBlank() }).joinToString("\n"),
    tags = listOfNotNull(
        profile?.academyName?.takeIf { it.isNotBlank() },
        profile?.className?.takeIf { it.isNotBlank() },
    ),
    accountCount = accountCount,
)

private const val PROFILE_LOGOUT_SUMMARY = "账号和缓存会保留，之后可在「账号管理」一键切回。"

/**
 * “我的”页的身份卡、登录表单、菜单与退出确认。
 * [canLogin] 控制表单是否可用，[isLoggingIn] 表示登录请求正在执行。
 * [loginProgress] 为 null 时只显示等待动画。
 */
@Composable
fun ProfileTabContent(
    account: ProfileTabAccount?,
    onNavigate: (AppRoute) -> Unit,
    onLogin: (String, String) -> Unit,
    onLogout: () -> Unit,
    scrollBehavior: CouiTopBarScrollBehavior?,
    contentTopPadding: Dp,
    extraBottomPadding: Dp,
    isLoggingIn: Boolean,
    loginError: String?,
    onLoginErrorChange: (String?) -> Unit,
    onRetryStorage: (() -> Unit)? = null,
    canLogin: Boolean = true,
    loginStage: String = "认证中…",
    loginProgress: Float? = null,
    onAvatarClick: (() -> Unit)? = null,
) {
    val loginFields = remember { ProfileLoginFields() }
    val scroll = rememberReportedScrollState(scrollBehavior)
    Column(
        Modifier
            .fillMaxSize()
            // 顶栏的连接挂在回弹里面（#958）：下拉的余量先给顶栏展开大标题，剩下的才给回弹。
            // 挂在外面时余量先被回弹吃光——这一页内容只比一屏长一点，上滑全被折叠吃掉、正文从没滚过，
            // 「回到顶部」的位置上报也就不会把标题拉回来，大标题收起后再也展不开
            .overScrollVertical()
            .then(if (scrollBehavior != null) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier)
            .verticalScroll(scroll)
    ) {
        // 玻璃顶栏：内容铺到顶栏下面，留白放在滚动内容里
        Spacer(Modifier.height(contentTopPadding))
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp),
        ) {
            ProfileHeroCard(
                isLoggedIn = account != null,
                name = account?.name.orEmpty(),
                subtitle = account?.subtitle.orEmpty(),
                tags = account?.tags.orEmpty(),
                avatar = account?.avatar,
                avatarVersion = account?.avatarVersion ?: 0,
                onAvatarClick = onAvatarClick,
                onClick = { onNavigate(AppRoute.Accounts) },
                modifier = Modifier.enterOnce(0),
            )
            Spacer(Modifier.height(PROFILE_GAP))

            if (account == null) {
                ProfileLoginCard(
                    fields = loginFields,
                    isLoggingIn = isLoggingIn,
                    canLogin = canLogin,
                    loginStage = loginStage,
                    loginProgress = loginProgress,
                    loginError = loginError,
                    onLoginErrorChange = onLoginErrorChange,
                    onLogin = onLogin,
                    modifier = Modifier.enterOnce(1),
                    onRetryStorage = onRetryStorage,
                )
                Spacer(Modifier.height(PROFILE_GAP))
                // 没登录的多半是新人：小贴士单独一组放在最前
                ProfileMenuGroup(Modifier.enterOnce(2)) { ProfileTipsRow(SettingsColors.Orange, onNavigate) }

                Spacer(Modifier.height(PROFILE_GAP))
                ProfileMenuGroup(Modifier.enterOnce(2)) {
                    ProfileFeedbackRow(SettingsColors.Blue, onNavigate)
                }
            } else {
                // ━━ 已登录 ━━
                // #857：个人档案是独立功能页，这里只留入口
                ProfileMenuGroup(Modifier.enterOnce(1)) {
                    ProfileMenuRow(
                        Icons.Default.School, SettingsColors.Blue, "个人档案",
                        onClick = { onNavigate(AppRoute.StudentInfo) },
                        subtitle = "学籍、老师与联系方式",
                        route = AppRoute.StudentInfo,
                    )
                }
                Spacer(Modifier.height(PROFILE_GAP))

                // #720：在读证明收进首页「证明材料」，这里不再单列

                ProfileMenuGroup(Modifier.enterOnce(3)) {
                    ProfileAccountsRow(SettingsColors.Indigo, account.accountCount, onNavigate, account.accountSummary)
                    CouiSectionDivider()
                    ProfileDownloadsRow(SettingsColors.Orange, account.downloadSummary, onNavigate)
                    CouiSectionDivider()
                    ProfileMenuRow(
                        Icons.Default.Extension, SettingsColors.Teal, "插件",
                        onClick = { onNavigate(AppRoute.Plugins) },
                        subtitle = "安装与管理功能扩展",
                        route = AppRoute.Plugins,
                    )
                    CouiSectionDivider()
                    ProfileTipsRow(SettingsColors.Orange, onNavigate)
                }
                Spacer(Modifier.height(PROFILE_GAP))
                ProfileMenuGroup(Modifier.enterOnce(4)) {
                    ProfileFeedbackRow(SettingsColors.Blue, onNavigate)
                }
                Spacer(Modifier.height(PROFILE_GAP))

                // 退出登录单独一张：危险操作不和日常入口挤在一组里
                val showLogoutDialog = remember { mutableStateOf(false) }
                ProfileMenuGroup(Modifier.enterOnce(5)) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = CouiPreferenceSpec.rowMinHeight)
                            .profilePressOverlay { showLogoutDialog.value = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.AutoMirrored.Filled.Logout,
                                null,
                                Modifier.size(CouiPreferenceSpec.iconSize),
                                tint = MiuixTheme.colorScheme.error,
                            )
                            Spacer(Modifier.width(CouiPreferenceSpec.iconSpacing))
                            Text(
                                "退出登录",
                                fontSize = CouiPreferenceSpec.titleSize,
                                fontWeight = FontWeight.Medium,
                                color = MiuixTheme.colorScheme.error,
                            )
                        }
                    }
                }

                if (showLogoutDialog.value) {
                    AccountLogoutDialog(
                        summary = PROFILE_LOGOUT_SUMMARY,
                        onDismiss = { showLogoutDialog.value = false },
                        onConfirm = onLogout,
                    )
                }
            }
        }

        Spacer(Modifier.height(PROFILE_GAP + extraBottomPadding))
    }
}

@Composable
internal fun AccountLogoutDialog(
    summary: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    title: String = "确认退出",
    confirmLabel: String = "退出登录",
) {
    BackHandler(onBack = onDismiss)
    OverlayDialog(
        show = true,
        title = title,
        summary = summary,
        onDismissRequest = onDismiss
    ) {
        Row(Modifier.fillMaxWidth()) {
            TextButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(20.dp))
            TextButton(
                text = confirmLabel,
                onClick = {
                    onDismiss()
                    onConfirm()
                },
                modifier = Modifier.weight(1f),
                colors = com.xjtu.toolbox.ui.components.appDangerTextButtonColors()
            )
        }
    }
}

/** 跟随“我的”页的组合存活。输入内容只用 remember，不写入可恢复的页面状态。 */
@Stable
private class ProfileLoginFields {
    var username by mutableStateOf("")
    var password by mutableStateOf("")
}

const val ACCOUNT_STORAGE_UNAVAILABLE = "安全存储暂时不可用，请解锁设备后重试"

@Composable
private fun ProfileLoginCard(
    fields: ProfileLoginFields,
    isLoggingIn: Boolean,
    canLogin: Boolean,
    loginStage: String,
    loginProgress: Float?,
    loginError: String?,
    onLoginErrorChange: (String?) -> Unit,
    onLogin: (String, String) -> Unit,
    modifier: Modifier,
    onRetryStorage: (() -> Unit)?,
) {
    if (onRetryStorage != null) {
        StatusNotice(ACCOUNT_STORAGE_UNAVAILABLE, onRetryStorage)
        return
    }
    Column(
        modifier
            .fillMaxWidth()
            .squircleClip(PROFILE_RADIUS)
            .background(AppCardColor)
            .padding(20.dp)
    ) {
        Text("统一身份认证", style = MiuixTheme.textStyles.title4, fontWeight = FontWeight.Bold)
        Text(
            "用学号（或手机号）和统一认证密码登录",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
        BuildNotice(LocalBuildNotices.current.login, Modifier.padding(top = 12.dp))
        Spacer(Modifier.height(18.dp))
        TextField(
            value = fields.username,
            onValueChange = { fields.username = it; onLoginErrorChange(null) },
            label = "学号 / 手机号",
            singleLine = true,
            enabled = canLogin && !isLoggingIn,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
        )
        Spacer(Modifier.height(12.dp))
        var passwordVisible by remember { mutableStateOf(false) }
        TextField(
            value = fields.password,
            onValueChange = { fields.password = it; onLoginErrorChange(null) },
            label = "密码",
            singleLine = true,
            enabled = canLogin && !isLoggingIn,
            modifier = Modifier.fillMaxWidth().sensitive(),
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = {
                IconButton(onClick = { passwordVisible = !passwordVisible }, modifier = Modifier.padding(end = 8.dp)) {
                    Icon(
                        if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                        contentDescription = if (passwordVisible) "隐藏密码" else "显示密码"
                    )
                }
            }
        )
        if (loginError != null) {
            Spacer(Modifier.height(6.dp))
            Text(loginError, color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.footnote1, modifier = Modifier.padding(start = 4.dp))
        }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = {
                if (fields.username.isBlank() || fields.password.isBlank()) {
                    onLoginErrorChange("请输入学号和密码")
                } else {
                    onLogin(fields.username.trim(), fields.password)
                }
            },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            enabled = canLogin && !isLoggingIn,
            colors = ButtonDefaults.buttonColorsPrimary(),
        ) {
            if (isLoggingIn) {
                CircularProgressIndicator(
                    size = 20.dp,
                    colors = ProgressIndicatorDefaults.progressIndicatorColors(
                        foregroundColor = MiuixTheme.colorScheme.onPrimary
                    ),
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(12.dp))
                Text(loginStage, color = MiuixTheme.colorScheme.onPrimary)
            } else {
                Text("登录", style = MiuixTheme.textStyles.subtitle, color = MiuixTheme.colorScheme.onPrimary)
            }
        }
        if (isLoggingIn && loginProgress != null) {
            Spacer(Modifier.height(14.dp))
            val animatedProgress by animateFloatAsState(
                targetValue = loginProgress,
                animationSpec = tween(320, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                label = "loginProgress"
            )
            LinearProgressIndicator(
                progress = animatedProgress,
                modifier = Modifier.fillMaxWidth(),
                colors = ProgressIndicatorDefaults.progressIndicatorColors(
                    backgroundColor = MiuixTheme.colorScheme.surfaceVariant
                )
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Lock, null, Modifier.size(12.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f))
            Spacer(Modifier.width(4.dp))
            Text(
                "密码加密保存在本机，只发往学校统一认证",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f),
                textAlign = TextAlign.Center,
            )
        }
    }
}
