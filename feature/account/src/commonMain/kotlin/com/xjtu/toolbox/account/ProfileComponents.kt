package com.xjtu.toolbox.account

import com.xjtu.toolbox.ui.input.appSinkFeedback
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Settings
import com.xjtu.toolbox.ui.adaptive.readableWidth
import com.xjtu.toolbox.ui.components.CouiSectionDivider
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Feedback
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.rememberSeamlessOrigin
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.CouiPreferenceSpec
import com.xjtu.toolbox.ui.components.HeroMesh
import com.xjtu.toolbox.ui.components.appCardShadow
import com.xjtu.toolbox.ui.components.pressHighlight
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 「我的」页各卡的圆角与间距，和首页同一档。 */
val PROFILE_RADIUS = 24.dp
val PROFILE_GAP = 14.dp

/**
 * 顶部的身份卡：头像 + 姓名 + [subtitle]（多行）+ 一行标签。
 *
 * 高度固定：[subtitle]、[tags] 没加载到时换成占位而不是空着，整块不会在数据回来时往下挤。
 * [onAvatarClick] 为 null 时头像不可点、也不画右下角的相机角标。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileHeroCard(
    isLoggedIn: Boolean,
    name: String,
    subtitle: String,
    tags: List<String>,
    avatar: ImageBitmap?,
    avatarVersion: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onAvatarClick: (() -> Unit)? = null,
) {
    val primary = MiuixTheme.colorScheme.primary
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Box(
        modifier
            .fillMaxWidth()
            .appCardShadow(shape = RoundedCornerShape(PROFILE_RADIUS), strong = true)
            .squircleClip(PROFILE_RADIUS)
            .background(AppCardColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = appSinkFeedback(),
                enabled = isLoggedIn,
                onClick = onClick,
            ),
    ) {
        HeroMesh(
            base = AppCardColor,
            accent = primary,
            modifier = Modifier.matchParentSize(),
            runForMillis = 4_000L,
        )
        Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            // 只在用户自己换完头像后弹一下：挂在头像对象上的话，档案每刷新一次就会莫名弹一下
            val pop = remember { Animatable(1f) }
            LaunchedEffect(avatarVersion) {
                if (avatarVersion > 0) {
                    pop.snapTo(0.84f)
                    pop.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
                }
            }
            Box(
                Modifier
                    .graphicsLayer { scaleX = pop.value; scaleY = pop.value }
                    .size(76.dp)
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(primary)
                        .border(3.dp, AppCardColor, CircleShape)
                        .then(if (isLoggedIn && onAvatarClick != null) Modifier.clickable(onClick = onAvatarClick) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        isLoggedIn && avatar != null -> Image(
                            bitmap = avatar,
                            contentDescription = "头像",
                            modifier = Modifier.fillMaxSize().clip(CircleShape),
                            contentScale = ContentScale.Crop,
                        )
                        isLoggedIn -> Text(
                            name.take(1),
                            color = MiuixTheme.colorScheme.onPrimary,
                            style = MiuixTheme.textStyles.title2,
                            fontWeight = FontWeight.Bold,
                        )
                        else -> Icon(Icons.Default.Person, null, Modifier.size(38.dp), tint = MiuixTheme.colorScheme.onPrimary)
                    }
                }
                if (isLoggedIn && onAvatarClick != null) {
                    // 右下角的小相机：告诉人「头像可以点」
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .size(24.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onAvatarClick)
                            .background(AppCardColor)
                            .padding(2.dp)
                            .clip(CircleShape)
                            .background(primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = "更换头像", tint = Color.White, modifier = Modifier.size(12.dp))
                    }
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (isLoggedIn) name else "岱宗盒子",
                    style = MiuixTheme.textStyles.title3,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    if (isLoggedIn) subtitle else "登录以使用全部功能",
                    style = MiuixTheme.textStyles.footnote1,
                    color = muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isLoggedIn) {
                    Spacer(Modifier.height(8.dp))
                    if (tags.isNotEmpty()) {
                        // FlowRow：放不下时换行，不会从字中间把最后一个标签切断
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            tags.forEach { tag ->
                                Text(
                                    tag,
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .squircleBackground(primary.copy(alpha = 0.10f), 8.dp)
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    } else {
                        Text("点这里管理账号", style = MiuixTheme.textStyles.footnote2, color = primary)
                    }
                }
            }
            if (isLoggedIn) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp), tint = muted.copy(alpha = 0.6f))
            }
        }
    }
}

/** 列表行的点击：按压反馈用共享的 [pressHighlight]。 */
@Composable
fun Modifier.profilePressOverlay(enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    return this
        .clickable(interactionSource = interactionSource, indication = null, enabled = enabled, onClick = onClick)
        .pressHighlight(interactionSource)
}

/**
 * 菜单行：纯图标（不带底块）+ 标题 / 说明 + 右箭头，行高、字号、图标尺寸都跟设置页那套
 * COUI 规格走（[CouiPreferenceSpec]）。[route] 非空时点开的页面从这一行一镜到底（ROM 支持才生效）。
 */
@Composable
fun ProfileMenuRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    onClick: () -> Unit,
    subtitle: String? = null,
    titleColor: Color = MiuixTheme.colorScheme.onSurface,
    trailingIcon: ImageVector? = Icons.AutoMirrored.Filled.KeyboardArrowRight,
    route: AppRoute? = null,
    subtitleMaxLines: Int = 1,
) {
    val origin = rememberSeamlessOrigin(16.dp, composeFallback = false)
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = CouiPreferenceSpec.rowMinHeight)
            .then(if (route != null) origin.modifier else Modifier)
            .profilePressOverlay(onClick = { if (route != null) origin.open(route, onClick) else onClick() })
            .padding(
                horizontal = CouiPreferenceSpec.rowPaddingHorizontal,
                vertical = CouiPreferenceSpec.rowPaddingVertical,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(CouiPreferenceSpec.iconSize))
        Spacer(Modifier.width(CouiPreferenceSpec.iconSpacing))
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(CouiPreferenceSpec.summarySpacing),
        ) {
            Text(
                title,
                fontSize = CouiPreferenceSpec.titleSize,
                fontWeight = FontWeight.Medium,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    fontSize = CouiPreferenceSpec.summarySize,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailingIcon != null) {
            Icon(
                trailingIcon, null, Modifier.size(20.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.55f),
            )
        }
    }
}

/** 一组菜单行的外壳。 */
@Composable
fun ProfileMenuGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .squircleClip(PROFILE_RADIUS)
            .background(AppCardColor),
        content = content,
    )
}

/** 账号管理那一行；[accountCount] 为 0 时说明退回「切换或添加账号」。 */
@Composable
fun ProfileAccountsRow(tint: Color, accountCount: Int, onNavigate: (AppRoute) -> Unit, summary: String? = null) =
    ProfileMenuRow(
        Icons.Default.ManageAccounts, tint, "账号管理",
        onClick = { onNavigate(AppRoute.Accounts) },
        subtitle = summary ?: if (accountCount > 0) "已保存 $accountCount 个账号" else "切换或添加账号",
        route = AppRoute.Accounts,
    )

@Composable
fun ProfileDownloadsRow(tint: Color, summary: String?, onNavigate: (AppRoute) -> Unit) =
    ProfileMenuRow(
        Icons.Default.Download, tint, "下载管理",
        onClick = { onNavigate(AppRoute.DownloadManager()) },
        subtitle = summary ?: "查看下载进度和记录",
        route = AppRoute.DownloadManager(),
    )

@Composable
fun ProfileTipsRow(tint: Color, onNavigate: (AppRoute) -> Unit) =
    ProfileMenuRow(
        Icons.Default.Lightbulb, tint, "小贴士", subtitle = "冷门功能和常见问题",
        onClick = { onNavigate(AppRoute.Tips) }, route = AppRoute.Tips,
    )

@Composable
fun ProfileFeedbackRow(tint: Color, onNavigate: (AppRoute) -> Unit, summary: String? = null) =
    ProfileMenuRow(
        Icons.Default.Feedback, tint, "反馈中心", subtitle = summary ?: "不用登录，提反馈、看回复、参与投票",
        onClick = { onNavigate(AppRoute.Feedback) }, route = AppRoute.Feedback,
    )

/** Profile layout for hosts with an account summary and the common actions. */
@Composable
fun AccountProfileContent(
    name: String,
    accountId: String,
    subtitle: String?,
    accountCount: Int,
    bottomPadding: androidx.compose.ui.unit.Dp,
    onNavigate: (AppRoute) -> Unit,
    topPadding: androidx.compose.ui.unit.Dp = 0.dp,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .readableWidth()
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = topPadding + 12.dp, end = 16.dp, bottom = bottomPadding + 12.dp),
            verticalArrangement = Arrangement.spacedBy(PROFILE_GAP),
        ) {
            ProfileHeroCard(
                isLoggedIn = accountId.isNotEmpty(),
                name = name,
                subtitle = listOfNotNull(accountId.takeIf { it != name }, subtitle).joinToString("\n"),
                tags = emptyList(),
                avatar = null,
                avatarVersion = 0,
                onClick = { onNavigate(AppRoute.Accounts) },
            )
            ProfileMenuGroup {
                ProfileAccountsRow(Color(0xFF5C6BC0), accountCount, onNavigate)
                CouiSectionDivider()
                ProfileDownloadsRow(Color(0xFFFFA726), null, onNavigate)
                CouiSectionDivider()
                ProfileTipsRow(Color(0xFFFFA726), onNavigate)
            }
            ProfileMenuGroup {
                ProfileFeedbackRow(Color(0xFF42A5F5), onNavigate)
                CouiSectionDivider()
                ProfileMenuRow(
                    Icons.Default.Forum, Color(0xFF26A69A), "社区", subtitle = "提建议 · 报问题",
                    onClick = { onNavigate(AppRoute.Community) }, route = AppRoute.Community,
                )
            }
            ProfileMenuGroup {
                ProfileMenuRow(
                    Icons.Default.Settings, Color(0xFF7E57C2), "设置", subtitle = "外观及应用偏好",
                    onClick = { onNavigate(AppRoute.Settings) }, route = AppRoute.Settings,
                )
            }
            extra()
        }
    }
}
