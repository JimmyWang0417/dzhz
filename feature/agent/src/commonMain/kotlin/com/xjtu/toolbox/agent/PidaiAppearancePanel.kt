package com.xjtu.toolbox.agent

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.AppInsetColor
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.controls.SwatchRow
import io.github.dzhz.ui.controls.PictureChoices
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.bot.BOT_COLORS
import com.xjtu.toolbox.agent.bot.BOT_COLOR_AUTO
import com.xjtu.toolbox.agent.bot.BOT_SHAPES
import com.xjtu.toolbox.agent.bot.botColorById
import com.xjtu.toolbox.agent.bot.botShapeById
import com.xjtu.toolbox.agent.bot.cast.CAST
import com.xjtu.toolbox.agent.bot.cast.CastCharacter
import com.xjtu.toolbox.agent.bot.cast.RIG_CAST
import com.xjtu.toolbox.agent.bot.cast.RigCast
import com.xjtu.toolbox.agent.bot.cast.castById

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
fun PidaiAppearancePanel(
    modifier: Modifier = Modifier,
    /** 这一端拼不拼得进角色提示词；拼不进就不给改。 */
    persona: Boolean = true,
    registeredOnly: Boolean = false,
    /** 同一张卡片底下接着放的端上设置（安卓：主动提醒）。 */
    footer: @Composable () -> Unit = {},
) {
    val characterId = PidaiAppearanceHost.characterId
    val colorId = PidaiAppearanceHost.colorId
    val plain = PidaiAppearanceHost.plain
    // 经典小岱那一格画用户选的形状
    val shape = botShapeById(PidaiAppearanceHost.shapeId)?.radii
    // 选中的墨色：跟随主题时用底栏前景色，深浅色都有对比度
    val ink = pidaiInk(colorId)

    Column(modifier) {
        SmallTitle("小岱形象")
        SettingsCard { Column {
            // 朴素图标：角色选择照样保留在存档里，只是暂时不画。颜色选择不受影响。
            SwitchPreference("朴素图标", plain, { PidaiAppearanceHost.setPlain(it) }, summary = "只显示一个静态图标")
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                if (plain) "角色（朴素图标开启时不生效）" else "角色",
                style = DzhzTheme.type.small,
                fontWeight = FontWeight.Medium,
                color = if (plain) DzhzTheme.colors.muted else DzhzTheme.colors.ink,
            )
            // 3 列网格：经典小岱打头，后面是全部角色。缩略图直接画角色采出的一帧
            val rigs = if (registeredOnly) RIG_CAST.filter { it.id in PidaiRigHost.renderers } else RIG_CAST
            val choices = listOf<Pair<String, CastCharacter?>>(CLASSIC_ID to null) + (CAST + rigs).map { it.id to it }
            PictureChoices(
                choices.map { it.second?.label ?: "经典小岱" }, choices.indexOfFirst { it.first == characterId },
                { PidaiAppearanceHost.set(character = choices[it].first) }, columns = 3, enabled = { !plain },
            ) { CharacterPicture(ink, choices[it].second, shape) }

            (castById(characterId) as? RigCast)?.takeIf { it.credit.isNotEmpty() }?.let {
                Text(it.credit, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
            }

            if (persona) PersonaRow(characterId)

            // 形状只对经典小岱生效。4 列：8 种形状刚好两行
            if (characterId == CLASSIC_ID && !plain) {
                Text(
                    "形状",
                    style = DzhzTheme.type.small,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                PictureChoices(
                    BOT_SHAPES.map { it.label }, BOT_SHAPES.indexOfFirst { it.id == PidaiAppearanceHost.shapeId },
                    { PidaiAppearanceHost.set(shape = BOT_SHAPES[it].id) }, columns = 4,
                ) { CharacterPicture(ink, null, BOT_SHAPES[it].radii) }
            }

            // 颜色只对经典小岱生效：新角色自带配色
            if (characterId == CLASSIC_ID || plain) {
            Text(
                "颜色",
                style = DzhzTheme.type.small,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 4.dp),
            )
            val swatches = remember { BOT_COLORS.mapNotNull { def -> def.argb?.let { Color(it) to def } } }
            SwatchRow(
                swatches.map { it.first }, botColorById(colorId)?.argb?.let { Color(it) },
                { color -> PidaiAppearanceHost.set(color = swatches.first { it.first == color }.second.id) },
                // 跟随主题没有固定色值，就是「自动」那一颗
                onAuto = { PidaiAppearanceHost.set(color = BOT_COLOR_AUTO) },
                label = { swatches[it].second.label },
            )
            }

            }
            footer()
        } }
    }
}

/** 缩略图定格的时刻：与 bloub 的 `POSES.idle` 一致，是最有代表性的静息脸。 */
private const val PREVIEW_AT = 1.0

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
    SolidCard(Modifier.fillMaxWidth(), color = AppInsetColor, corner = Corners.Block) {
        PreferenceItem(
            "角色提示词", summary = current.ifBlank { "未设置：小岱按默认语气说话" },
            value = "编辑", showChevron = true, onClick = { editing = true },
        )
    }
    if (!editing) return
    var draft by remember(characterId) { mutableStateOf(current) }
    io.github.dzhz.ui.overlay.RoundDialog(
        show = true,
        title = "角色提示词",
        summary = "调整回复语气，新对话生效",
        onDismissRequest = { editing = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            io.github.dzhz.ui.fields.TextField(
                value = draft,
                onValueChange = { if (it.length <= 500) draft = it },
                label = "留空则按默认语气",
                singleLine = false,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
            DialogButtons(
                "保存",
                {
                    PidaiAppearanceHost.setPersona(characterId, draft)
                    revision++
                    editing = false
                },
                cancel = "恢复默认",
                onCancel = {
                    PidaiAppearanceHost.resetPersona(characterId)
                    revision++
                    editing = false
                },
            )
        }
    }
}

@Composable
private fun CharacterPicture(ink: Color, cast: CastCharacter?, shape: DoubleArray?) = BloubBotIcon(
    beat = PidaiBeat.REST,
    ink = ink,
    paper = AppCardColor,
    cast = cast,
    shape = shape,
    frozenAt = PREVIEW_AT,
    modifier = Modifier.size(46.dp),
)

/** 形象墨色：跟随主题时取底栏前景色，否则取所选色。 */
@Composable
private fun pidaiInk(colorId: String): Color =
    botColorById(colorId)?.argb?.let { Color(it) } ?: DzhzTheme.colors.ink
