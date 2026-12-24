package com.xjtu.toolbox.agent

import androidx.compose.ui.draw.shadow
import androidx.compose.animation.scaleIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 「戳一下底栏小岱」的回应气泡，由宿主交给 [AgentScreen] 的 `pokeWhisper`。 */
@Composable
fun PokeWhisper(modifier: Modifier = Modifier) {
    val host = ProactiveBubbleHost
    val seen = remember { intArrayOf(host.heroPokes) }
    var text by remember { mutableStateOf<String?>(null) }
    var visible by remember { mutableStateOf(false) }
    val gaze = rememberPidaiGaze()
    LaunchedEffect(host.heroPokes) {
        if (host.heroPokes == seen[0]) return@LaunchedEffect
        seen[0] = host.heroPokes
        text = host.heroLine ?: return@LaunchedEffect
        visible = true
        kotlinx.coroutines.delay(3500)
        visible = false
    }
    val look = pidaiNavAppearance()
    androidx.compose.animation.AnimatedVisibility(
        visible = visible && text != null,
        enter = androidx.compose.animation.fadeIn(tween(160)) +
            androidx.compose.animation.scaleIn(
                tween(280, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                initialScale = 0.7f,
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f),
            ),
        exit = androidx.compose.animation.fadeOut(tween(220)) +
            androidx.compose.animation.slideOutVertically(tween(220)) { it / 3 },
        modifier = modifier,
    ) {
        Row(
            Modifier
                .shadow(8.dp, RoundedCornerShape(20.dp), ambientColor = MiuixTheme.colorScheme.primary.copy(alpha = 0.25f), spotColor = MiuixTheme.colorScheme.primary.copy(alpha = 0.25f))
                .clip(RoundedCornerShape(20.dp))
                .background(MiuixTheme.colorScheme.surfaceVariant)
                .clickable { visible = false }
                .padding(start = 8.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BloubBotIcon(
                beat = PidaiBeat.IDLE,
                ink = look.ink,
                paper = MiuixTheme.colorScheme.surfaceVariant,
                cast = look.cast,
                shape = look.shape,
                gaze = gaze.look,
                modifier = Modifier.then(gaze.track).size(26.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text.orEmpty(),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 2,
            )
        }
    }
}
