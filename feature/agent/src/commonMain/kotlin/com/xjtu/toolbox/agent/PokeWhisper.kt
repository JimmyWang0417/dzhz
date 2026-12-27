package com.xjtu.toolbox.agent

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.LayerColors
import io.github.dzhz.ui.surface.BubbleTail
import io.github.dzhz.ui.feedback.BubbleHost
import io.github.dzhz.ui.feedback.Bubble
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 「戳一下底栏小岱」的回应气泡，由宿主交给 [AgentScreen] 的 `pokeWhisper`。 */
@Composable
fun PokeWhisper(modifier: Modifier = Modifier) {
    PokeWhisper(ProactiveBubbleHost.heroLine, ProactiveBubbleHost.heroPokes, modifier)
}

/** 已在对话里时，点底栏小岱只显示一条临时回应。 */
@Composable
fun PokeWhisper(heroLine: String?, heroPokes: Int, modifier: Modifier = Modifier) {
    val seen = remember { intArrayOf(heroPokes) }
    var text by remember { mutableStateOf<String?>(null) }
    var visible by remember { mutableStateOf(false) }
    val gaze = rememberPidaiGaze()
    LaunchedEffect(heroPokes) {
        if (heroPokes == seen[0]) return@LaunchedEffect
        seen[0] = heroPokes
        text = heroLine ?: return@LaunchedEffect
        visible = true
        kotlinx.coroutines.delay(3500)
        visible = false
    }
    val look = pidaiNavAppearance()
    // 在输入框正上方居中，没有朝向，从底边中点弹出来
    BubbleHost(visible && text != null, BubbleTail.None, modifier) {
        Bubble(floating = true, padding = PaddingValues(start = 8.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), onClick = { visible = false }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BloubBotIcon(
                    beat = PidaiBeat.IDLE,
                    ink = look.ink,
                    paper = LayerColors.card,
                    cast = look.cast,
                    shape = look.shape,
                    gaze = gaze.look,
                    modifier = Modifier.then(gaze.track).size(26.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text.orEmpty(),
                    style = DzhzTheme.type.small,
                    color = DzhzTheme.colors.ink,
                    maxLines = 2,
                )
            }
        }
    }
}
