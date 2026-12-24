package com.xjtu.toolbox.home

import com.xjtu.toolbox.ui.input.appSinkFeedback
import com.xjtu.toolbox.ui.input.appCombinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.nav.rememberZoomOrigin
import com.xjtu.toolbox.ui.components.ExpressiveIcon
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.overlay.ElementAnchor
import com.xjtu.toolbox.ui.overlay.MorphDialog
import com.xjtu.toolbox.ui.overlay.morphSource
import com.xjtu.toolbox.ui.overlay.rememberElementAnchor
import com.xjtu.toolbox.ui.overlay.rememberMorphSharedText

/**
 * 首页常用功能：一行 4 个、最多 [MAX_QUICK] 个。可编辑时长按或点「编辑」进入编辑：
 * 拖动排序、点角上的 × 移除、末尾的 + 添加。每次改动都交给 [onChange] 落盘。
 */
@Composable
internal fun QuickActionsGrid(
    pinned: List<HomeServiceRow>,
    all: List<HomeServiceRow>,
    editable: Boolean,
    onChange: (List<String>) -> Unit,
    iconSize: Dp,
    modifier: Modifier = Modifier,
    /** 卡片是深色液体底时传白色，标题 / 「编辑」 / 功能名都跟着提亮；null 用主题色。 */
    contentColor: Color? = null,
) {
    var editing by remember { mutableStateOf(false) }
    // 编辑态下返回只退出编辑，和「完成」一样；切到别的 tab 时不拦
    com.xjtu.toolbox.platform.BackHandler(enabled = editing && com.xjtu.toolbox.ui.components.LocalPageVisible.current.value) { editing = false }
    var picking by remember { mutableStateOf(false) }
    // 「添加常用功能」从末尾那个「添加」长出来，「添加」两个字飞成标题
    val addAnchor = rememberElementAnchor()
    val order = remember { mutableStateListOf<String>() }
    // 普通 Map：滚动时每帧都在更新，写成状态会白白触发失效；拖动时 finger 变化自然会重读它
    val bounds = remember { HashMap<String, Rect>() }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    val commit by rememberUpdatedState { onChange(order.toList()) }
    val byKey = all.associateBy { it.key }
    val keys = if (editing) order.toList() else pinned.map { it.key }
    val shown = keys.mapNotNull { byKey[it] }
    fun startEditing() {
        order.clear()
        order.addAll(pinned.map { it.key })
        editing = true
    }

    Column(modifier.fillMaxWidth()) {
        if (editable) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (editing) "拖动排序，点 × 移除" else "常用功能",
                    style = MiuixTheme.textStyles.footnote1,
                    // 经典分类卡是白纸面：这四个字用纯黑，不再取 onSurfaceVariantSummary 的灰；
                    // 深色液体底上仍跟 contentColor / 主题色，避免纯黑没在深底上
                    color = contentColor?.copy(alpha = 0.78f)
                        ?: if (LocalIsDarkTheme.current) MiuixTheme.colorScheme.onSurface else Color.Black,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (editing) "完成" else "编辑",
                    style = MiuixTheme.textStyles.footnote1,
                    color = contentColor ?: MiuixTheme.colorScheme.primary,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .clickable { if (editing) editing = false else startEditing() }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
        }
        QuickGridLayout {
            shown.forEach { row ->
                key(row.key) {
                    val dragging = dragKey == row.key
                    Box(
                        Modifier
                            .onGloballyPositioned { bounds[row.key] = it.boundsInRoot() }
                            .zIndex(if (dragging) 1f else 0f)
                            .graphicsLayer {
                                val home = bounds[row.key]
                                if (dragging && home != null) {
                                    translationX = finger.x - home.center.x
                                    translationY = finger.y - home.center.y
                                    scaleX = 1.08f
                                    scaleY = 1.08f
                                }
                            }
                            .then(if (!editing) Modifier else Modifier.pointerInput(row.key) {
                                detectDragGestures(
                                    onDragStart = { bounds[row.key]?.let { finger = it.center }; dragKey = row.key },
                                    onDrag = { change, delta ->
                                        change.consume()
                                        finger += delta
                                        val target = order.indexOfFirst { k -> k != row.key && bounds[k]?.contains(finger) == true }
                                        if (target >= 0) order.add(target, order.removeAt(order.indexOf(row.key)))
                                    },
                                    onDragEnd = { dragKey = null; commit() },
                                    onDragCancel = { dragKey = null; commit() },
                                )
                            }),
                    ) {
                        HomeQuickAction(
                            row.icon, row.title, row.color,
                            onClick = { if (!editing) row.onClick() },
                            onLongClick = if (editable && !editing) ::startEditing else null,
                            originKey = row.key.takeUnless { editing },
                            onSeamlessClick = row.onSeamlessClick.takeUnless { editing },
                            iconSize = iconSize,
                            labelColor = contentColor,
                        )
                        if (editing) {
                            Box(
                                Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 6.dp).size(20.dp)
                                    .clip(CircleShape)
                                    .background(MiuixTheme.colorScheme.onSurfaceVariantSummary)
                                    .clickable { order.remove(row.key); commit() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "移除${row.title}",
                                    tint = MiuixTheme.colorScheme.surface, modifier = Modifier.size(13.dp))
                            }
                        }
                    }
                }
            }
            if (editable && (editing || shown.isEmpty()) && shown.size < MAX_QUICK) {
                HomeQuickAction(
                    Icons.Default.Add, "添加", contentColor ?: MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    onClick = { picking = true },
                    iconSize = iconSize,
                    labelColor = contentColor,
                    morphAnchor = addAnchor,
                )
            }
        }
    }

    // 一直留在组合里：关掉时演完缩回「添加」（加完以后「添加」不在了就照标准动效退场）
    MorphDialog(show = picking, title = "添加常用功能", anchor = addAnchor, onDismissRequest = { picking = false }) {
        val candidates = all.filter { it.key !in keys }
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            candidates.forEach { row ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable {
                            if (editing) order.add(row.key)
                            onChange(keys + row.key)
                            picking = false
                        }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ExpressiveIcon(icon = row.icon, color = row.color, size = 34.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(row.title, style = MiuixTheme.textStyles.body1)
                }
            }
        }
    }
}

/** 等宽 4 列：各格是同一层的兄弟节点，拖动中的那格才能用 zIndex 盖住别的行。 */
@Composable
private fun QuickGridLayout(content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxWidth()) { measurables, constraints ->
        val cell = constraints.maxWidth / QUICK_COLUMNS
        val placeables = measurables.map { it.measure(Constraints.fixedWidth(cell)) }
        val lines = placeables.chunked(QUICK_COLUMNS)
        val heights = lines.map { line -> line.maxOf { it.height } }
        layout(constraints.maxWidth, heights.sum()) {
            var y = 0
            lines.forEachIndexed { i, line ->
                line.forEachIndexed { j, p -> p.place(j * cell, y) }
                y += heights[i]
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeQuickAction(
    icon: ImageVector,
    label: String,
    color: Color,
    onClick: () -> Unit,
    iconSize: Dp,
    onLongClick: (() -> Unit)? = null,
    originKey: String? = null,
    onSeamlessClick: ((SeamlessCardSource) -> Unit)? = null,
    labelColor: Color? = null,
    /** 点它打开的对话框从这一格长出来（交出这一格的样子，名称飞成对话框标题）。 */
    morphAnchor: ElementAnchor? = null,
) {
    val sharedLabel = rememberMorphSharedText(morphAnchor)
    // 图标方块的圆角就是转场起点的圆角
    val origin = rememberZoomOrigin(iconSize * 0.31f) { m ->
        Box(m, contentAlignment = Alignment.Center) {
            ExpressiveIcon(icon = icon, color = color, size = iconSize, iconSize = iconSize * 0.5f)
        }
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
        modifier = Modifier
            .then(if (morphAnchor != null) Modifier.morphSource(morphAnchor, cornerRadius = 18.dp) else Modifier)
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .appCombinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = appSinkFeedback(),
                onLongClick = onLongClick,
                onClick = {
                    // 先登记 Compose 起点：KIT 走独立 Activity 时会被 KitOneTake 清掉，回落时正好用它做放大转场。
                    if (originKey != null) origin.open(originKey, seamless = onSeamlessClick, fallback = onClick) else onClick()
                },
            )
            .padding(horizontal = 4.dp, vertical = 6.dp)
    ) {
        // 转场从图标本身长出来：坐标取图标方块，不含下面的名称。
        Box(
            Modifier.then(if (originKey != null) origin.modifier else Modifier),
        ) {
            ExpressiveIcon(icon = icon, color = color, size = iconSize, iconSize = iconSize * 0.5f)
        }
        Spacer(Modifier.height(6.dp))
        Text(label, sharedLabel.modifier, style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Medium, maxLines = 1,
            color = labelColor ?: MiuixTheme.colorScheme.onSurface, onTextLayout = sharedLabel.onTextLayout)
    }
}

private const val QUICK_COLUMNS = 4
private const val MAX_QUICK = com.xjtu.toolbox.settings.SettingsStore.MAX_PINNED_QUICK_ROUTES

/** 「常用功能」那一排的候选与默认：各端共用，使用记录与置顶由各端自己存。 */
object HomeQuickRoutes {
    const val MAX = 4

    /** 能上这一排的功能（路由 id，按默认次序）。 */
    val CANDIDATE_KEYS: List<String> = listOf(
        AppRoute.CampusCard,
        AppRoute.EmptyRoom,
        AppRoute.PaymentCode,
        AppRoute.Notification,
        AppRoute.JwappScore,
        AppRoute.Coupon,
        AppRoute.Library,
        AppRoute.Lms(),
        AppRoute.Agent,
    ).map { it.id }

    /** 没有使用记录时先用的次序：校园卡、空闲教室、通知在前，其余按候选顺序补。 */
    val FALLBACK_KEYS: List<String> =
        listOf(AppRoute.CampusCard.id, AppRoute.EmptyRoom.id, AppRoute.Notification.id) + CANDIDATE_KEYS

    /** 没有置顶、也没有使用记录时的默认那几项，只留 [openableRouteIds]（null = 不筛）里的。 */
    fun defaults(openableRouteIds: Set<String>?): List<String> =
        FALLBACK_KEYS.filter { openableRouteIds == null || it in openableRouteIds }.distinct().take(MAX)

    /** 路由 id → 目录里的路由：身份看不到的、目录里没有的丢掉。 */
    fun resolve(keys: List<String>, audience: AccountType): List<AppRoute> {
        val catalog = AppServices.homeFor(audience)
        return keys.mapNotNull { key -> catalog.firstOrNull { it.route.id == key }?.route }
    }
}
