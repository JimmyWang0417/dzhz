package com.xjtu.toolbox.account

import com.xjtu.toolbox.account.l10n.AccountStrings
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.theme.DzhzTheme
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
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.lists.PreferenceSpec
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import io.github.dzhz.ui.glass.rememberReportedScrollState
import io.github.dzhz.ui.platform.sensitive
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.feedback.overScrollVertical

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

private val PROFILE_LOGOUT_SUMMARY: String get() = AccountStrings.current.profileLogoutConfirmBody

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
    scrollBehavior: GlassTopBarScrollBehavior?,
    contentTopPadding: Dp,
    extraBottomPadding: Dp,
    isLoggingIn: Boolean,
    loginError: String?,
    onLoginErrorChange: (String?) -> Unit,
    onRetryStorage: (() -> Unit)? = null,
    canLogin: Boolean = true,
    loginStage: String = AccountStrings.current.profileAuthInProgress,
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
                modifier = Modifier.enterOnce(),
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
                    modifier = Modifier.enterOnce(),
                    onRetryStorage = onRetryStorage,
                )
                Spacer(Modifier.height(PROFILE_GAP))
                // 没登录的多半是新人：小贴士单独一组放在最前
                ProfileMenuGroup(Modifier.enterOnce()) { ProfileTipsRow(SettingsColors.Orange, onNavigate) }

                Spacer(Modifier.height(PROFILE_GAP))
                ProfileMenuGroup(Modifier.enterOnce()) {
                    ProfileFeedbackRow(SettingsColors.Blue, onNavigate)
                }
            } else {
                // ━━ 已登录 ━━
                // #857：个人档案是独立功能页，这里只留入口
                ProfileMenuGroup(Modifier.enterOnce()) {
                    ProfileMenuRow(
                        Icons.Default.School, SettingsColors.Blue, AccountStrings.current.profileStudentInfoTitle,
                        onClick = { onNavigate(AppRoute.StudentInfo) },
                        subtitle = AccountStrings.current.profileStudentInfoSubtitle,
                        route = AppRoute.StudentInfo,
                    )
                }
                Spacer(Modifier.height(PROFILE_GAP))

                // #720：在读证明收进首页「证明材料」，这里不再单列

                ProfileMenuGroup(Modifier.enterOnce()) {
                    ProfileAccountsRow(SettingsColors.Indigo, account.accountCount, onNavigate, account.accountSummary)
                    SectionDivider()
                    ProfileDownloadsRow(SettingsColors.Orange, account.downloadSummary, onNavigate)
                    SectionDivider()
                    ProfileMenuRow(
                        Icons.Default.Extension, SettingsColors.Teal, AccountStrings.current.profilePluginsTitle,
                        onClick = { onNavigate(AppRoute.Plugins) },
                        subtitle = AccountStrings.current.profilePluginsSubtitle,
                        route = AppRoute.Plugins,
                    )
                    SectionDivider()
                    ProfileTipsRow(SettingsColors.Orange, onNavigate)
                }
                Spacer(Modifier.height(PROFILE_GAP))
                ProfileMenuGroup(Modifier.enterOnce()) {
                    ProfileFeedbackRow(SettingsColors.Blue, onNavigate)
                }
                Spacer(Modifier.height(PROFILE_GAP))

                // 退出登录单独一张：危险操作不和日常入口挤在一组里
                val showLogoutDialog = remember { mutableStateOf(false) }
                ProfileMenuGroup(Modifier.enterOnce()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = PreferenceSpec.rowMinHeight)
                            .clickable { showLogoutDialog.value = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.AutoMirrored.Filled.Logout,
                                null,
                                Modifier.size(PreferenceSpec.iconSize),
                                tint = DzhzTheme.colors.danger,
                            )
                            Spacer(Modifier.width(PreferenceSpec.iconSpacing))
                            Text(
                                AccountStrings.current.profileLogout,
                                fontSize = PreferenceSpec.titleSize,
                                fontWeight = FontWeight.Medium,
                                color = DzhzTheme.colors.danger,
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
    title: String = AccountStrings.current.profileLogoutConfirmTitle,
    confirmLabel: String = AccountStrings.current.profileLogout,
) {
    BackHandler(onBack = onDismiss)
    RoundDialog(
        show = true,
        title = title,
        summary = summary,
        onDismissRequest = onDismiss
    ) {
        Row(Modifier.fillMaxWidth()) {
            PillButton(
                text = AccountStrings.current.cancel,
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(20.dp))
            PillButton(
                text = confirmLabel,
                onClick = {
                    onDismiss()
                    onConfirm()
                },
                modifier = Modifier.weight(1f),
                danger = true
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

val ACCOUNT_STORAGE_UNAVAILABLE: String get() = AccountStrings.current.profileTabContentSecureStorageUnavailableUnlockDevice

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
            .clip(ContinuousRoundedShape(PROFILE_RADIUS))
            .background(AppCardColor)
            .padding(20.dp)
    ) {
        Text(AccountStrings.current.profileLoginTitle, style = DzhzTheme.type.body, fontWeight = FontWeight.Bold)
        Text(
            AccountStrings.current.profileLoginSubtitle,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted
        )
        BuildNotice(LocalBuildNotices.current.login, Modifier.padding(top = 12.dp))
        Spacer(Modifier.height(18.dp))
        TextField(
            value = fields.username,
            onValueChange = { fields.username = it; onLoginErrorChange(null) },
            label = AccountStrings.current.fieldUsernameLabel,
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
            label = AccountStrings.current.fieldPasswordLabel,
            singleLine = true,
            enabled = canLogin && !isLoggingIn,
            modifier = Modifier.fillMaxWidth().sensitive(),
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = {
                AppIconButton(onClick = { passwordVisible = !passwordVisible }, modifier = Modifier.padding(end = 8.dp)) {
                    Icon(
                        if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                        contentDescription = if (passwordVisible) AccountStrings.current.hidePassword else AccountStrings.current.showPassword
                    )
                }
            }
        )
        if (loginError != null) {
            Spacer(Modifier.height(6.dp))
            Text(loginError, color = DzhzTheme.colors.danger, style = DzhzTheme.type.note, modifier = Modifier.padding(start = 4.dp))
        }
        Spacer(Modifier.height(18.dp))
        PillButton(
            onClick = {
                if (fields.username.isBlank() || fields.password.isBlank()) {
                    onLoginErrorChange(AccountStrings.current.errorMissingCredentials)
                } else {
                    onLogin(fields.username.trim(), fields.password)
                }
            },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            enabled = canLogin && !isLoggingIn,
            primary = true,
        ) {
            if (isLoggingIn) {
                LoadingArc(
                    size = 20.dp,
                    color = DzhzTheme.colors.onAccent,
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(12.dp))
                Text(loginStage, color = DzhzTheme.colors.onAccent)
            } else {
                Text(AccountStrings.current.actionLogin, style = DzhzTheme.type.body, color = DzhzTheme.colors.onAccent)
            }
        }
        if (isLoggingIn && loginProgress != null) {
            Spacer(Modifier.height(14.dp))
            val animatedProgress by animateFloatAsState(
                targetValue = loginProgress,
                animationSpec = tween(320, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                label = "loginProgress"
            )
            ProgressLine(
                progress = animatedProgress,
                modifier = Modifier.fillMaxWidth(),
                trackColor = DzhzTheme.colors.fill
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Lock, null, Modifier.size(12.dp), tint = DzhzTheme.colors.muted.copy(alpha = 0.6f))
            Spacer(Modifier.width(4.dp))
            Text(
                AccountStrings.current.profilePasswordLocalHint,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted.copy(alpha = 0.6f),
                textAlign = TextAlign.Center,
            )
        }
    }
}
