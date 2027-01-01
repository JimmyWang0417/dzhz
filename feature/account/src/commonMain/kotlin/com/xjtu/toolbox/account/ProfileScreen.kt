package com.xjtu.toolbox.account

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.account.l10n.AccountStrings
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.BuildNotice
import com.xjtu.toolbox.ui.components.LocalBuildNotices
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.adaptive.readableWidth
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.overScrollVertical
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.lists.SettingsIcon
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.platform.sensitive
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme

// 固定图标配色（与 SettingsColors 同色板）：feature:account 不依赖 feature:settings。
private val PROFILE_TINT_PURPLE = Color(0xFF7E57C2)
private val PROFILE_TINT_BLUE = Color(0xFF42A5F5)
private val PROFILE_TINT_TEAL = Color(0xFF26A69A)
private val PROFILE_TINT_INDIGO = Color(0xFF5C6BC0)
private val PROFILE_TINT_ORANGE = Color(0xFFFFA726)

/** 未登录态「我的」页内嵌统一身份认证表单的状态。 */
data class ProfileInlineLoginState(
    val username: String,
    val onUsernameChange: (String) -> Unit,
    val password: String,
    val onPasswordChange: (String) -> Unit,
    val isBusy: Boolean,
    val error: String? = null,
    val progress: (() -> Float)? = null,
    val busyText: String? = null,
    val title: String? = null,
    val subtitle: String? = null,
    val buttonLabel: String? = null,
    val localHint: String? = null,
    val onSubmit: () -> Unit,
)

/** 点击退出登录行后弹出的确认框文案。 */
data class ProfileLogoutDialogState(
    val title: String,
    val summary: String,
    val confirmLabel: String,
    val cancelLabel: String? = null,
    val danger: Boolean = true,
)

/**
 * 统一的「我的」页（以 Android `ProfileTab` 为基准）。
 *
 * 各端只负责提供身份、头像编辑、登录/退出动作和本端支持的能力开关。
 */
@Composable
fun ProfileScreen(
    isLoggedIn: Boolean,
    name: String,
    subtitle: String,
    onNavigate: (AppRoute) -> Unit,
    modifier: Modifier = Modifier,
    tags: List<String> = emptyList(),
    avatar: ImageBitmap? = null,
    avatarVersion: Int = 0,
    onHeroClick: () -> Unit = { onNavigate(AppRoute.Accounts) },
    onAvatarClick: (() -> Unit)? = null,
    accountCount: Int = 0,
    downloadSummary: String? = null,
    showStudentInfo: Boolean = false,
    studentInfoSubtitle: String? = null,
    showAccounts: Boolean = true,
    showDownloads: Boolean = true,
    showPlugins: Boolean = false,
    pluginsTitle: String? = null,
    pluginsSubtitle: String? = null,
    showTips: Boolean = true,
    showFeedback: Boolean = true,
    showCommunity: Boolean = false,
    showSettings: Boolean = false,
    showSponsor: Boolean = false,
    inlineLogin: ProfileInlineLoginState? = null,
    logoutLabel: String? = null,
    onLogoutClick: (() -> Unit)? = null,
    logoutDialog: ProfileLogoutDialogState? = null,
    scrollState: ScrollState = rememberScrollState(),
    scrollConnection: NestedScrollConnection? = null,
    topPadding: Dp = 0.dp,
    bottomPadding: Dp = 0.dp,
    useReadableWidth: Boolean = false,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    val strings = AccountStrings.current
    val commonStrings = CommonStrings.current
    var showLogoutDialog by remember(isLoggedIn, name) { mutableStateOf(false) }

    Column(
        modifier
            .fillMaxSize()
            // 顶栏的连接挂在回弹里面（#958）：下拉的余量先给顶栏展开大标题，剩下的才给回弹。
            .overScrollVertical()
            .then(if (scrollConnection != null) Modifier.nestedScroll(scrollConnection) else Modifier)
            .verticalScroll(scrollState),
    ) {
        Spacer(Modifier.height(topPadding))
        val body: @Composable ColumnScope.() -> Unit = {
            ProfileHeroCard(
                isLoggedIn = isLoggedIn,
                name = name,
                subtitle = subtitle,
                tags = tags,
                avatar = avatar,
                avatarVersion = avatarVersion,
                onAvatarClick = onAvatarClick,
                onClick = onHeroClick,
                modifier = Modifier.enterOnce(),
            )
            Spacer(Modifier.height(PROFILE_GAP))

            if (!isLoggedIn) {
                if (inlineLogin != null) {
                    ProfileInlineLoginCard(inlineLogin, strings)
                    if (showTips) {
                        Spacer(Modifier.height(PROFILE_GAP))
                        ProfileMenuGroup(Modifier.enterOnce()) { ProfileTipsRow(PROFILE_TINT_ORANGE, onNavigate) }
                    }
                    if (showFeedback) {
                        Spacer(Modifier.height(PROFILE_GAP))
                        ProfileMenuGroup(Modifier.enterOnce()) { ProfileFeedbackRow(PROFILE_TINT_BLUE, onNavigate) }
                    }
                } else {
                    var hasPrev = false
                    if (showAccounts) {
                        ProfileMenuGroup(Modifier.enterOnce()) {
                            ProfileAccountsRow(PROFILE_TINT_INDIGO, accountCount, onNavigate)
                        }
                        hasPrev = true
                    }
                    if (showTips) {
                        if (hasPrev) Spacer(Modifier.height(PROFILE_GAP))
                        ProfileMenuGroup(Modifier.enterOnce()) {
                            ProfileTipsRow(PROFILE_TINT_ORANGE, onNavigate)
                        }
                        hasPrev = true
                    }
                    if (showFeedback || showCommunity) {
                        if (hasPrev) Spacer(Modifier.height(PROFILE_GAP))
                        ProfileMenuGroup(Modifier.enterOnce()) {
                            if (showFeedback) ProfileFeedbackRow(PROFILE_TINT_BLUE, onNavigate)
                            if (showCommunity) {
                                ProfileMenuRow(
                                    Icons.Default.Forum, PROFILE_TINT_TEAL, strings.menuCommunityTitle,
                                    subtitle = strings.menuCommunitySubtitle,
                                    onClick = { onNavigate(AppRoute.Community) },
                                    route = AppRoute.Community,
                                )
                            }
                        }
                        hasPrev = true
                    }
                    if (showSettings) {
                        if (hasPrev) Spacer(Modifier.height(PROFILE_GAP))
                        ProfileMenuGroup(Modifier.enterOnce()) {
                            ProfileMenuRow(
                                Icons.Default.Settings, PROFILE_TINT_PURPLE, commonStrings.settings,
                                subtitle = strings.menuSettingsSubtitle,
                                onClick = { onNavigate(AppRoute.Settings) },
                                route = AppRoute.Settings,
                            )
                        }
                    }
                }
            } else {
                var hasPrev = false
                if (showStudentInfo) {
                    ProfileMenuGroup(Modifier.enterOnce()) {
                        ProfileMenuRow(
                            Icons.Default.School, PROFILE_TINT_BLUE, strings.profileStudentInfoTitle,
                            onClick = { onNavigate(AppRoute.StudentInfo) },
                            subtitle = studentInfoSubtitle ?: strings.profileUnifiedStudentInfoSubtitle,
                            route = AppRoute.StudentInfo,
                        )
                    }
                    hasPrev = true
                }

                if (showAccounts || showDownloads || showPlugins || showTips) {
                    if (hasPrev) Spacer(Modifier.height(PROFILE_GAP))
                    ProfileMenuGroup(Modifier.enterOnce()) {
                        if (showAccounts) ProfileAccountsRow(PROFILE_TINT_INDIGO, accountCount, onNavigate)
                        if (showDownloads) ProfileDownloadsRow(PROFILE_TINT_ORANGE, downloadSummary, onNavigate)
                        if (showPlugins) {
                            ProfileMenuRow(
                                Icons.Default.Extension, PROFILE_TINT_TEAL,
                                pluginsTitle ?: strings.profileUnifiedPluginsTitle,
                                onClick = { onNavigate(AppRoute.Plugins) },
                                subtitle = pluginsSubtitle ?: strings.profileUnifiedPluginsSubtitle,
                                route = AppRoute.Plugins,
                            )
                        }
                        if (showTips) ProfileTipsRow(PROFILE_TINT_ORANGE, onNavigate)
                    }
                    hasPrev = true
                }

                if (showFeedback || showCommunity) {
                    if (hasPrev) Spacer(Modifier.height(PROFILE_GAP))
                    ProfileMenuGroup(Modifier.enterOnce()) {
                        if (showFeedback) ProfileFeedbackRow(PROFILE_TINT_BLUE, onNavigate)
                        if (showCommunity) {
                            ProfileMenuRow(
                                Icons.Default.Forum, PROFILE_TINT_TEAL, strings.menuCommunityTitle,
                                subtitle = strings.menuCommunitySubtitle,
                                onClick = { onNavigate(AppRoute.Community) },
                                route = AppRoute.Community,
                            )
                        }
                    }
                    hasPrev = true
                }

                if (showSettings) {
                    if (hasPrev) Spacer(Modifier.height(PROFILE_GAP))
                    ProfileMenuGroup(Modifier.enterOnce()) {
                        ProfileMenuRow(
                            Icons.Default.Settings, PROFILE_TINT_PURPLE, commonStrings.settings,
                            subtitle = strings.menuSettingsSubtitle,
                            onClick = { onNavigate(AppRoute.Settings) },
                            route = AppRoute.Settings,
                        )
                    }
                    hasPrev = true
                }

                if (showSponsor) {
                    ProfileSponsorOnce(PROFILE_TINT_ORANGE, onNavigate, Modifier.enterOnce(), gap = if (hasPrev) PROFILE_GAP else 0.dp)
                }

                if (onLogoutClick != null) {
                    Spacer(Modifier.height(PROFILE_GAP))
                    ProfileMenuGroup(Modifier.enterOnce()) {
                        PreferenceItem(
                            logoutLabel ?: strings.profileUnifiedLogout,
                            icon = { SettingsIcon(Icons.AutoMirrored.Filled.Logout, DzhzTheme.colors.danger) },
                            danger = true,
                            onClick = {
                                if (logoutDialog != null) showLogoutDialog = true
                                else onLogoutClick()
                            },
                        )
                    }
                }
            }
            extra()
        }

        if (useReadableWidth) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier
                        .readableWidth()
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(top = 8.dp),
                    content = body,
                )
            }
        } else {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp),
                content = body,
            )
        }
        Spacer(Modifier.height(PROFILE_GAP + bottomPadding))
    }

    if (isLoggedIn && logoutDialog != null && onLogoutClick != null) {
        if (showLogoutDialog) BackHandler { showLogoutDialog = false }
        RoundDialog(
            show = showLogoutDialog,
            title = logoutDialog.title,
            summary = logoutDialog.summary,
            onDismissRequest = { showLogoutDialog = false },
        ) {
            DialogButtons(
                confirm = logoutDialog.confirmLabel,
                onConfirm = {
                    showLogoutDialog = false
                    onLogoutClick()
                },
                cancel = logoutDialog.cancelLabel ?: commonStrings.cancel,
                onCancel = { showLogoutDialog = false },
                danger = logoutDialog.danger,
            )
        }
    }
}

@Composable
private fun ProfileInlineLoginCard(
    state: ProfileInlineLoginState,
    strings: com.xjtu.toolbox.account.l10n.AccountStringsTable,
) {
    SolidCard(Modifier.enterOnce().fillMaxWidth(), padding = PaddingValues(20.dp)) {
        Text(
            state.title ?: strings.profileUnifiedLoginTitle,
            style = DzhzTheme.type.title,
            fontWeight = FontWeight.Bold,
        )
        Text(
            state.subtitle ?: strings.profileUnifiedLoginSubtitle,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
        BuildNotice(LocalBuildNotices.current.login, Modifier.padding(top = 12.dp))
        Spacer(Modifier.height(18.dp))
        TextField(
            value = state.username,
            onValueChange = state.onUsernameChange,
            label = strings.fieldUsernameLabel,
            singleLine = true,
            enabled = !state.isBusy,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
        )
        Spacer(Modifier.height(12.dp))
        var passwordVisible by remember { mutableStateOf(false) }
        TextField(
            value = state.password,
            onValueChange = state.onPasswordChange,
            label = strings.fieldPasswordLabel,
            singleLine = true,
            enabled = !state.isBusy,
            modifier = Modifier.fillMaxWidth().sensitive(),
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = {
                AppIconButton(onClick = { passwordVisible = !passwordVisible }, modifier = Modifier.padding(end = 8.dp)) {
                    Icon(
                        if (passwordVisible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                        contentDescription = if (passwordVisible) strings.hidePassword else strings.showPassword,
                    )
                }
            },
        )
        state.error?.let { msg ->
            Spacer(Modifier.height(6.dp))
            Text(
                msg,
                color = DzhzTheme.colors.danger,
                style = DzhzTheme.type.note,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        Spacer(Modifier.height(18.dp))
        PillButton(
            text = state.buttonLabel ?: strings.loginButton,
            onClick = state.onSubmit,
            modifier = Modifier.fillMaxWidth(),
            primary = true,
            phase = if (state.isBusy) ButtonPhase.Busy else ButtonPhase.Idle,
            progress = state.progress,
            busyText = state.busyText ?: strings.loginBusy,
        )
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Lock,
                null,
                Modifier.size(12.dp),
                tint = DzhzTheme.colors.muted.copy(alpha = 0.6f),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                state.localHint ?: strings.profileUnifiedPasswordLocalHint,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted.copy(alpha = 0.6f),
                textAlign = TextAlign.Center,
            )
        }
    }
}
