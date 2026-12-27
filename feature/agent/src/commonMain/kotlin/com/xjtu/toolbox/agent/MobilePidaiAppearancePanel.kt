package com.xjtu.toolbox.agent

import androidx.compose.foundation.background
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.bot.BOT_COLORS
import com.xjtu.toolbox.agent.bot.BOT_SHAPES
import com.xjtu.toolbox.agent.bot.botColorById
import com.xjtu.toolbox.agent.bot.botShapeById
import com.xjtu.toolbox.agent.bot.cast.CAST
import com.xjtu.toolbox.agent.bot.cast.CastCharacter
import com.xjtu.toolbox.agent.bot.cast.RIG_CAST
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback

/**
 * 小岱形象选择：角色，以及经典小岱的颜色。
 *
 * 缩略图**冻结**在同一时刻（[PREVIEW_AT]），不是会动的：一排各自跑帧循环的缩略图
 * 既费电又让人眼花，而且静止帧就足以挑角色。底栏那张才是活的。
 *
 * 改动即时生效且设备级持久化（[PidaiAppearanceHost]）：不进 [AgentConfig]，因为形象
 * 是外观偏好而不是某个账号的业务数据；也不做「保存」按钮，选完就该看见底栏变了。
 */
@Composable
fun MobilePidaiAppearancePanel(
    modifier: Modifier = Modifier,
    supportsPersona: Boolean = true,
    pushPreferences: (@Composable () -> Unit)? = null,
) {
    val characterId = PidaiAppearanceHost.characterId
    val colorId = PidaiAppearanceHost.colorId
    val plain = PidaiAppearanceHost.plain
    // 经典小岱那一格画用户选的形状
    val shape = botShapeById(PidaiAppearanceHost.shapeId)?.radii
    // 选中的墨色：跟随主题时用底栏前景色，深浅色都有对比度
    val ink = pidaiInk(colorId)

    Card(
        modifier = modifier,
        colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("小岱形象", style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.Bold)

            // 朴素图标：不砍功能，角色选择照样保留在存档里，只是暂时不画。颜色选择不受影响。
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("朴素图标", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
                    Text(
                        "不播动画、没有装饰，只显示一个静态图标",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(checked = plain, onCheckedChange = { PidaiAppearanceHost.setPlain(it) })
            }

            Text(
                if (plain) "角色（朴素图标开启时不生效）" else "角色",
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Medium,
                color = if (plain) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.onSurface,
            )
            // 3 列网格：经典小岱打头，后面是全部角色。缩略图直接画角色采出的一帧
            val rigs = RIG_CAST.filter { it.id in PidaiRigHost.renderers }
            val choices = listOf<Pair<String, CastCharacter?>>(CLASSIC_ID to null) + (CAST + rigs).map { it.id to it }
            choices.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (id, cast) ->
                        CharacterTile(
                            label = cast?.label ?: "经典小岱",
                            selected = id == characterId,
                            ink = ink,
                            cast = cast,
                            shape = shape,
                            enabled = !plain,
                            onClick = { PidaiAppearanceHost.set(character = id) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    // 补齐空位，保持每格等宽
                    repeat(3 - row.size) {
                        Box(Modifier.weight(1f))
                    }
                }
            }

            rigs.firstOrNull { it.id == characterId && it.credit.isNotEmpty() }?.let {
                Text(it.credit, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            if (supportsPersona) PersonaRow(characterId)
            else Text("当前对话仅使用可见消息，形象设置不改变模型口吻。", style = MiuixTheme.textStyles.body2)

            // 形状只对经典小岱生效。4 列：8 种形状刚好两行，缩略图能看出眼睛有没有被轮廓啃掉
            if (characterId == CLASSIC_ID && !plain) {
                Text(
                    "形状",
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                BOT_SHAPES.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { def ->
                            CharacterTile(
                                label = def.label,
                                selected = def.id == PidaiAppearanceHost.shapeId,
                                ink = ink,
                                cast = null,
                                shape = def.radii,
                                kind = "形状",
                                onClick = { PidaiAppearanceHost.set(shape = def.id) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(4 - row.size) { Box(Modifier.weight(1f)) }
                    }
                }
            }

            // 颜色只对经典小岱生效：新角色自带配色
            if (characterId == CLASSIC_ID || plain) {
            Text(
                "颜色",
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 4.dp),
            )
            BOT_COLORS.chunked(6).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { def ->
                        ColorDot(
                            label = def.label,
                            selected = def.id == colorId,
                            // 跟随主题没有固定色值，用底栏前景色示意
                            swatch = def.argb?.let { Color(it) } ?: MiuixTheme.colorScheme.onSurface,
                            auto = def.argb == null,
                            onClick = { PidaiAppearanceHost.set(color = def.id) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(6 - row.size) {
                        Box(Modifier.weight(1f))
                    }
                }
            }
            }

            pushPreferences?.invoke()
        }
    }
}

/** 缩略图定格的时刻：与 bloub 的 `POSES.idle` 一致，是最有代表性的静息脸。 */
private const val PREVIEW_AT = 1.0

private val TILE_RADIUS = 14.dp

/**
 * 角色提示词（#423）：当前角色的说话口吻，拼进小岱的系统提示，新对话生效。
 * 经典小岱默认空，其余角色默认填好各自的口吻；都能改，也能恢复默认。
 */
@Composable
private fun PersonaRow(characterId: String) {
    var revision by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val current = remember(characterId, revision) { PidaiAppearanceHost.persona(characterId) }
    var editing by remember { mutableStateOf(false) }
    // 做成一块浅底卡片 + 右侧「编辑」：只是一行字的话看不出能点
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.05f))
            .clickable { editing = true }
            .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("角色提示词", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
            Text(
                current.ifBlank { "未设置：小岱按默认语气说话" },
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            top.yukonga.miuix.kmp.basic.Icon(
                androidx.compose.material.icons.Icons.Outlined.Edit,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text("编辑", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.primary)
        }
    }
    if (!editing) return
    var draft by remember(characterId) { mutableStateOf(current) }
    top.yukonga.miuix.kmp.window.WindowDialog(
        show = true,
        title = "角色提示词",
        summary = "调整回复语气，新对话生效",
        onDismissRequest = { editing = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            com.xjtu.toolbox.ui.components.TextField(
                value = draft,
                onValueChange = { if (it.length <= 500) draft = it },
                label = "留空则按默认语气",
                singleLine = false,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                top.yukonga.miuix.kmp.basic.TextButton(
                    text = "恢复默认",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        PidaiAppearanceHost.resetPersona(characterId)
                        revision++
                        editing = false
                    },
                )
                top.yukonga.miuix.kmp.basic.TextButton(
                    text = "保存",
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        PidaiAppearanceHost.setPersona(characterId, draft)
                        revision++
                        editing = false
                    },
                )
            }
        }
    }
}

@Composable
private fun CharacterTile(
    label: String,
    selected: Boolean,
    ink: Color,
    cast: CastCharacter?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: DoubleArray? = null,
    kind: String = "角色",
    enabled: Boolean = true,
) {
    val paper = MiuixTheme.colorScheme.surfaceVariant
    val borderColor = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.outline
    Column(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .squircleSurface(color = paper, cornerRadius = TILE_RADIUS)
            .squircleBorder(
                width = { if (selected) 2.dp else 1.dp },
                color = { borderColor },
                cornerRadius = TILE_RADIUS,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = SinkFeedback(),
                enabled = enabled,
            ) { onClick() }
            .semantics {
                contentDescription = "$kind：$label"
                this.selected = selected
            }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        BloubBotIcon(
            beat = PidaiBeat.REST,
            ink = ink,
            paper = paper,
            cast = cast,
            shape = shape,
            frozenAt = PREVIEW_AT,
            modifier = Modifier.size(46.dp),
        )
        Text(
            label,
            style = MiuixTheme.textStyles.footnote2,
            maxLines = 1,
            textAlign = TextAlign.Center,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MiuixTheme.colorScheme.primary
            else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun ColorDot(
    label: String,
    selected: Boolean,
    swatch: Color,
    auto: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(46.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = SinkFeedback(),
            ) { onClick() }
            .semantics {
                contentDescription = "颜色：$label"
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        val ringColor =
            if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.outline
        Box(
            Modifier
                .size(32.dp)
                .squircleBorder(
                    width = { if (selected) 2.dp else 1.dp },
                    color = { ringColor },
                    cornerRadius = 16.dp,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (auto) {
                // 跟随主题：左半 = 前景色、右半 = 背景色，一眼看出「随明暗自动」
                Row(Modifier.size(22.dp).clip(CircleShape)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(MiuixTheme.colorScheme.onSurface)
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(MiuixTheme.colorScheme.surface)
                    )
                }
            } else {
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(swatch)
                )
            }
        }
    }
}

/** 形象墨色：跟随主题时取底栏前景色，否则取所选色。 */
@Composable
private fun pidaiInk(colorId: String): Color =
    botColorById(colorId)?.argb?.let { Color(it) } ?: MiuixTheme.colorScheme.onSurface
