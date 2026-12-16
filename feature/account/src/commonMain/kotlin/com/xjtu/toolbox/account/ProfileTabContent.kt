package com.xjtu.toolbox.account

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.School
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.CouiPreferenceSpec
import com.xjtu.toolbox.ui.components.CouiSectionDivider
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior
import com.xjtu.toolbox.ui.glass.rememberReportedScrollState
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/** 由宿主传入设置页色板，避免账号模块依赖设置模块。 */
data class ProfileMenuColors(val teal: Color, val blue: Color, val indigo: Color, val orange: Color)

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

/** “我的”共用同一套滚动、入场动画、菜单和退出确认。认证方式由宿主选择。 */
@Composable
fun ProfileTabContent(
    account: ProfileTabAccount?,
    colors: ProfileMenuColors,
    onNavigate: (AppRoute) -> Unit,
    onLogout: () -> Unit,
    logoutSummary: String,
    scrollBehavior: CouiTopBarScrollBehavior?,
    contentTopPadding: Dp,
    extraBottomPadding: Dp,
    onAvatarClick: (() -> Unit)? = null,
    feedbackSummary: String? = null,
    showStudentInfo: Boolean = true,
    showPlugins: Boolean = true,
    loginCard: @Composable (Modifier) -> Unit,
) {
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
                loginCard(Modifier.enterOnce(1))
                Spacer(Modifier.height(PROFILE_GAP))
                // 没登录的多半是新人：小贴士单独一组放在最前
                ProfileMenuGroup(Modifier.enterOnce(2)) { ProfileTipsRow(colors.orange, onNavigate) }

                Spacer(Modifier.height(PROFILE_GAP))
                ProfileMenuGroup(Modifier.enterOnce(2)) {
                    ProfileFeedbackRow(colors.blue, onNavigate, feedbackSummary)
                }
            } else {
                // ━━ 已登录 ━━
                if (showStudentInfo) {
                    // #857：个人档案是独立功能页，这里只留入口
                    ProfileMenuGroup(Modifier.enterOnce(1)) {
                        ProfileMenuRow(
                            Icons.Default.School, colors.blue, "个人档案",
                            onClick = { onNavigate(AppRoute.StudentInfo) },
                            subtitle = "学籍、老师与联系方式",
                            route = AppRoute.StudentInfo,
                        )
                    }
                    Spacer(Modifier.height(PROFILE_GAP))
                }

                // #720：在读证明收进首页「证明材料」，这里不再单列

                ProfileMenuGroup(Modifier.enterOnce(3)) {
                    ProfileAccountsRow(colors.indigo, account.accountCount, onNavigate, account.accountSummary)
                    CouiSectionDivider()
                    ProfileDownloadsRow(colors.orange, account.downloadSummary, onNavigate)
                    if (showPlugins) {
                        CouiSectionDivider()
                        ProfileMenuRow(
                            Icons.Default.Extension, colors.teal, "插件",
                            onClick = { onNavigate(AppRoute.Plugins) },
                            subtitle = "安装与管理功能扩展",
                            route = AppRoute.Plugins,
                        )
                    }
                    CouiSectionDivider()
                    ProfileTipsRow(colors.orange, onNavigate)
                }
                Spacer(Modifier.height(PROFILE_GAP))
                ProfileMenuGroup(Modifier.enterOnce(4)) {
                    ProfileFeedbackRow(colors.blue, onNavigate, feedbackSummary)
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
                        summary = logoutSummary,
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

/** 使用学校网页认证的宿主省略 [fields]，输入框和校验只在需要时组成登录卡。 */
@Composable
fun ProfileLoginCard(
    hint: String,
    privacyNote: String,
    isLoggingIn: Boolean,
    loginStage: String,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
    loginProgress: Float? = null,
    fields: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Column(
        modifier
            .fillMaxWidth()
            .squircleClip(PROFILE_RADIUS)
            .background(AppCardColor)
            .padding(20.dp)
    ) {
        Text("统一身份认证", style = MiuixTheme.textStyles.title4, fontWeight = FontWeight.Bold)
        Text(
            hint,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
        if (fields != null) {
            Spacer(Modifier.height(18.dp))
            fields()
        }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = onLogin,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            enabled = !isLoggingIn,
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
                privacyNote,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f),
                textAlign = TextAlign.Center,
            )
        }
    }
}
