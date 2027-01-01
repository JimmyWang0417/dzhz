package com.xjtu.toolbox.account

import androidx.compose.ui.semantics.Role
import io.github.dzhz.ui.controls.CornerMark
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.controls.Avatar
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.controls.Tag
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Settings
import io.github.dzhz.ui.adaptive.readableWidth
import io.github.dzhz.ui.lists.SectionDivider
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Feedback
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import com.xjtu.toolbox.settings.SponsorPrefs
import io.github.dzhz.ui.page.LocalPageVisible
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
import com.xjtu.toolbox.account.l10n.AccountStrings
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.rememberSeamlessOpen
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.nav.rememberZoomOrigin
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.lists.PreferenceSpec
import io.github.dzhz.ui.motion.HeroMesh
import io.github.dzhz.ui.surface.appCardShadow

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
    val strings = AccountStrings.current
    val primary = DzhzTheme.colors.accent
    val muted = DzhzTheme.colors.muted
    SolidCard(
        modifier.fillMaxWidth().appCardShadow(shape = ContinuousRoundedShape(Corners.Card), strong = true),
        onClick = if (isLoggedIn) onClick else null,
    ) { Box {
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
                // 右下角的小相机：告诉人「头像可以点」
                CornerMark(isLoggedIn && onAvatarClick != null, color = primary, size = 24.dp, bottom = true, mark = { Icon(Icons.Default.PhotoCamera, null, Modifier.size(13.dp)) }) {
                Avatar(
                    name = if (isLoggedIn) name else "",
                    modifier = Modifier
                        .clip(CircleShape)
                        .border(3.dp, AppCardColor, CircleShape)
                        .then(if (isLoggedIn && onAvatarClick != null) Modifier.clickable(role = Role.Button, onClickLabel = strings.avatarDialogTitle, onClick = onAvatarClick) else Modifier),
                    size = 76.dp,
                    color = primary,
                    loaded = !isLoggedIn || avatar != null,
                ) {
                    if (!isLoggedIn) Icon(Icons.Default.Person, null, Modifier.size(38.dp), tint = Color.White)
                    else if (avatar != null) Image(
                        bitmap = avatar,
                        contentDescription = strings.avatarContentDesc,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (isLoggedIn) name else strings.appName,
                    style = DzhzTheme.type.title,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    if (isLoggedIn) subtitle else strings.heroLoginPrompt,
                    style = DzhzTheme.type.note,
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
                                Tag(tag)
                            }
                        }
                    } else {
                        Text(strings.heroManageAccountHint, style = DzhzTheme.type.note, color = primary)
                    }
                }
            }
            if (isLoggedIn) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp), tint = muted.copy(alpha = 0.6f))
            }
        }
    } }
}

/**
 * 菜单行：纯图标（不带底块）+ 标题 / 说明 + 右箭头，行高、字号、图标尺寸都跟设置页那套
 * COUI 规格走（[PreferenceSpec]）。[route] 非空时点开的页面从这一行一镜到底（ROM 支持才生效）。
 */
@Composable
fun ProfileMenuRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    onClick: () -> Unit,
    subtitle: String? = null,
    /** 代替右箭头的图标，例如跳到外面。 */
    trailingIcon: ImageVector? = null,
    route: AppRoute? = null,
) {
    val origin = rememberZoomOrigin(16.dp, zoom = false)
    val seamless = rememberSeamlessOpen()
    PreferenceItem(
        title,
        if (route != null) origin.modifier else Modifier,
        summary = subtitle,
        icon = {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(PreferenceSpec.iconSize))
            Spacer(Modifier.width(PreferenceSpec.iconSpacing))
        },
        showChevron = trailingIcon == null,
        trailing = trailingIcon?.let {
            { Icon(it, null, Modifier.size(20.dp), tint = DzhzTheme.colors.muted.copy(alpha = 0.55f)) }
        },
        onClick = { if (route != null) seamless(origin, route, fallback = onClick) else onClick() },
    )
}

/** 一组菜单行的外壳。 */
@Composable
fun ProfileMenuGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = SolidCard(modifier.fillMaxWidth(), content = content)

/** 账号管理那一行；[accountCount] 为 0 时说明退回「切换或添加账号」。 */
@Composable
fun ProfileAccountsRow(tint: Color, accountCount: Int, onNavigate: (AppRoute) -> Unit) {
    val strings = AccountStrings.current
    ProfileMenuRow(
        Icons.Default.ManageAccounts, tint, strings.menuAccountsTitle,
        onClick = { onNavigate(AppRoute.Accounts) },
        subtitle = if (accountCount > 0) strings.menuAccountsSubtitleCount(accountCount) else strings.menuAccountsSubtitleEmpty,
        route = AppRoute.Accounts,
    )
}

@Composable
fun ProfileDownloadsRow(tint: Color, summary: String?, onNavigate: (AppRoute) -> Unit) {
    val strings = AccountStrings.current
    ProfileMenuRow(
        Icons.Default.Download, tint, strings.menuDownloadsTitle,
        onClick = { onNavigate(AppRoute.DownloadManager()) },
        subtitle = summary ?: strings.menuDownloadsSubtitle,
        route = AppRoute.DownloadManager(),
    )
}

@Composable
fun ProfileTipsRow(tint: Color, onNavigate: (AppRoute) -> Unit) {
    val strings = AccountStrings.current
    ProfileMenuRow(
        Icons.Default.Lightbulb, tint, strings.menuTipsTitle, subtitle = strings.menuTipsSubtitle,
        onClick = { onNavigate(AppRoute.Tips) }, route = AppRoute.Tips,
    )
}

/** 「投喂小岱」只在第一次看到「我的」时出现，离开后不再显示，之后在设置里找。[gap] 是和上一组的间距。 */
@Composable
fun ProfileSponsorOnce(tint: Color, onNavigate: (AppRoute) -> Unit, modifier: Modifier = Modifier, gap: Dp = 0.dp) {
    var show by remember { mutableStateOf(!SponsorPrefs.seen) }
    if (!show) return
    val visible = LocalPageVisible.current.value
    var looked by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible) {
            looked = true
            SponsorPrefs.seen = true
        } else if (looked) {
            show = false
        }
    }
    if (gap > 0.dp) Spacer(Modifier.height(gap))
    val strings = AccountStrings.current
    ProfileMenuGroup(modifier) {
        ProfileMenuRow(
            Icons.Default.Favorite, tint, strings.menuSponsorTitle, subtitle = strings.menuSponsorSubtitle,
            onClick = {
                SponsorPrefs.requestOpen()
                onNavigate(AppRoute.Settings)
            },
            route = AppRoute.Settings,
        )
    }
}

@Composable
fun ProfileFeedbackRow(tint: Color, onNavigate: (AppRoute) -> Unit) {
    val strings = AccountStrings.current
    ProfileMenuRow(
        Icons.Default.Feedback, tint, strings.menuFeedbackTitle, subtitle = strings.menuFeedbackSubtitle,
        onClick = { onNavigate(AppRoute.Feedback) }, route = AppRoute.Feedback,
    )
}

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
    /** 演示账号不显示投喂入口。 */
    sponsor: Boolean = false,
    avatar: ImageBitmap? = null,
    avatarVersion: Int = 0,
    onAvatarClick: (() -> Unit)? = null,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    val strings = AccountStrings.current
    val commonStrings = CommonStrings.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .readableWidth()
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = topPadding + 12.dp, end = 16.dp, bottom = bottomPadding + 56.dp),
            verticalArrangement = Arrangement.spacedBy(PROFILE_GAP),
        ) {
            ProfileHeroCard(
                isLoggedIn = accountId.isNotEmpty(),
                name = name,
                subtitle = listOfNotNull(accountId.takeIf { it != name }, subtitle).joinToString("\n"),
                tags = emptyList(),
                avatar = avatar,
                avatarVersion = avatarVersion,
                onClick = { onNavigate(AppRoute.Accounts) },
                onAvatarClick = onAvatarClick,
            )
            ProfileMenuGroup {
                ProfileAccountsRow(Color(0xFF5C6BC0), accountCount, onNavigate)
                SectionDivider()
                ProfileDownloadsRow(Color(0xFFFFA726), null, onNavigate)
                SectionDivider()
                ProfileTipsRow(Color(0xFFFFA726), onNavigate)
            }
            ProfileMenuGroup {
                ProfileFeedbackRow(Color(0xFF42A5F5), onNavigate)
                SectionDivider()
                ProfileMenuRow(
                    Icons.Default.Forum, Color(0xFF26A69A), strings.menuCommunityTitle, subtitle = strings.menuCommunitySubtitle,
                    onClick = { onNavigate(AppRoute.Community) }, route = AppRoute.Community,
                )
            }
            ProfileMenuGroup {
                ProfileMenuRow(
                    Icons.Default.Settings, Color(0xFF7E57C2), commonStrings.settings, subtitle = strings.menuSettingsSubtitle,
                    onClick = { onNavigate(AppRoute.Settings) }, route = AppRoute.Settings,
                )
            }
            if (sponsor) ProfileSponsorOnce(Color(0xFFFFA726), onNavigate)
            extra()
        }
    }
}
