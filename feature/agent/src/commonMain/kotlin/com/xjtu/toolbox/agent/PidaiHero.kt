package com.xjtu.toolbox.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.ui.VisiblePageEffect
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDateTime
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

const val PIDAI_PROACTIVE_STORE = "pidai_proactive"
const val PIDAI_LEVEL_KEY = "level"
internal const val COMBO_HINT_KEY = "combo_hint_shown"

/** 首次提示不算闲话，不能写入 Android 的已展示句子、生日或一次性事件记录。 */
data class PidaiPokeReply(val text: String, val line: ChatterLine? = null)

/** 只有关闭档禁用点击回应。首次提示按设备记一次，之后才读取情景和近期句子。 */
fun pickPidaiPoke(
    prefs: KeyValueStore,
    recentIds: () -> List<String>,
    facts: () -> ChatterFacts? = { null },
): PidaiPokeReply? {
    if (prefs.getString(PIDAI_LEVEL_KEY) == "OFF") return null
    if (!prefs.getBoolean(COMBO_HINT_KEY, false)) {
        prefs.putBoolean(COMBO_HINT_KEY, true)
        return PidaiPokeReply("悄悄告诉你：连戳我三下有彩蛋")
    }
    val line = ChatterPool.pick(com.xjtu.toolbox.util.nowOnCampus(), recentIds(), null, null, facts()) ?: return null
    return PidaiPokeReply(line.text, line)
}

/** 由宿主随当前账号创建，最近说过的句子只保留在内存里。 */
class PidaiPokeState(open: () -> KeyValueStore = { keyValueStore(PIDAI_PROACTIVE_STORE) }) {
    private val prefs by lazy(open)
    var heroLine by mutableStateOf<String?>(null)
        private set
    var heroPokes by mutableIntStateOf(0)
        private set
    private var recent = emptyList<String>()

    fun poke() {
        // 偏好读取失败时不出声，不影响切换到小岱页。
        val reply = runCatching { pickPidaiPoke(prefs, { recent }) }.getOrNull() ?: return
        reply.line?.let { recent = (listOf(it.id) + recent).distinct().take(12) }
        heroLine = reply.text
        heroPokes++
    }
}

/** 挑一句闲话当问候的第二行；避开推广句和带动作的句子，也避开刚说过的那句。 */
private fun pickLine(facts: WelcomeFacts, now: LocalDateTime, avoid: String?): String? {
    repeat(6) {
        val line = ChatterPool.pick(now, emptyList(), facts.nextToday?.courseName, null, facts = facts.chatter, extra = ChatterPool.themed())
            ?.takeIf { !it.id.startsWith("app_") }
        if (line != null && line.text != avoid) {
            // 首屏问候也算展示过：生日祝了就记下，自动气泡和点一下回话不再重复
            ChatterPool.reportShown(line)
            return line.text
        }
    }
    return null
}

/** 首屏那个「小岱形象 + 问候」，由宿主交给 [AgentScreen] 的 `hero`。 */
@Composable
fun PidaiHero(
    title: String,
    facts: WelcomeFacts,
    now: LocalDateTime,
    heroLine: String? = ProactiveBubbleHost.heroLine,
    heroPokes: Int = ProactiveBubbleHost.heroPokes,
) {
    if (PidaiAppearanceHost.plain) {
        agentWelcomePlainHero(title, facts, now)
        return
    }
    val primary = MiuixTheme.colorScheme.primary
    val look = pidaiNavAppearance()
    var line by remember(facts) {
        mutableStateOf(heroLine ?: pickLine(facts, now, null) ?: "课表、考试、空教室、饭卡，直接问我就行")
    }
    // 进来先眨个眼打招呼，之后回到待命；戳它一下换一句话，连戳放彩蛋
    var beat by remember { mutableStateOf(PidaiBeat.IDLE) }
    val pokes = remember { PidaiPokes() }
    val gaze = rememberPidaiGaze()
    LaunchedEffect(pokes.serial) {
        delay(beat.holdMs(look.cast) ?: return@LaunchedEffect)
        beat = PidaiBeat.REST
    }
    // 已经在屁岱页又点了底栏屁岱：那句闲话由这里说，不从底栏冒泡
    val seenPokes = remember { intArrayOf(heroPokes) }
    LaunchedEffect(heroPokes) {
        if (heroPokes == seenPokes[0]) return@LaunchedEffect
        seenPokes[0] = heroPokes
        heroLine?.let { line = it }
        beat = pokes.poke(beat)
    }
    // 轻轻上下浮动：约 30 帧/秒推进相位，页面不可见就停（和底栏屁岱同一档开销）
    val floatPhase = remember { mutableFloatStateOf(0f) }
    VisiblePageEffect(pauseWhileSettling = true) {
        val start = kotlin.time.TimeSource.Monotonic.markNow()
        while (true) {
            androidx.compose.ui.util.trace("xjtu:loop:pidaiHero") {
                floatPhase.floatValue =
                    (start.elapsedNow().inWholeNanoseconds / 1_000_000_000.0 * 1.6).toFloat()
            }
            delay(33)
        }
    }
    var shown by remember(line) { mutableStateOf(0) }
    VisiblePageEffect(key = line, pauseWhileSettling = true) {
        while (shown < line.length) {
            delay(38)
            shown++
        }
    }

    val enter = rememberEnter(0)
    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = enter.value
                translationY = (1f - enter.value) * 12.dp.toPx()
            }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(88.dp)
                .clip(CircleShape)
                .clickable {
                    beat = pokes.poke(beat)
                    pickLine(facts, com.xjtu.toolbox.util.nowOnCampus(), line)?.let { line = it }
                },
            contentAlignment = Alignment.Center,
        ) {
            BloubBotIcon(
                beat = beat,
                ink = look.ink,
                paper = MiuixTheme.colorScheme.surface,
                cast = look.cast,
                shape = look.shape,
                pokeSerial = pokes.serial,
                kickSerial = pokes.kicks,
                gaze = gaze.look,
                modifier = Modifier
                    .then(gaze.track)
                    .size(72.dp)
                    .graphicsLayer { translationY = -4.dp.toPx() + kotlin.math.sin(floatPhase.floatValue) * 4.dp.toPx() },
            )
        }
        Spacer(Modifier.width(12.dp))
        // 对话气泡：左边一个小尖角指向屁岱
        Column(
            Modifier
                .weight(1f)
                .drawBehind {
                    val r = 7.dp.toPx()
                    val path = androidx.compose.ui.graphics.Path().apply {
                        moveTo(0f, size.height / 2f - r)
                        lineTo(-r, size.height / 2f)
                        lineTo(0f, size.height / 2f + r)
                        close()
                    }
                    drawPath(path, primary.copy(alpha = 0.12f))
                }
                .clip(RoundedCornerShape(20.dp))
                .background(
                    Brush.linearGradient(
                        listOf(primary.copy(alpha = 0.12f), TintViolet.copy(alpha = 0.08f)),
                    )
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(
                title,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Box {
                Text(line, style = MiuixTheme.textStyles.body2, color = Color.Transparent)
                Text(
                    line.take(shown),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}
