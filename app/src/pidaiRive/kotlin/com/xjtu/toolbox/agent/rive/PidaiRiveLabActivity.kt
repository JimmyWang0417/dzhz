package com.xjtu.toolbox.agent.rive

import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.rive.RiveFileSource
import com.xjtu.toolbox.R
import com.xjtu.toolbox.agent.BloubBotIcon
import com.xjtu.toolbox.agent.PidaiBeat
import com.xjtu.toolbox.agent.PidaiOrb
import com.xjtu.toolbox.agent.PidaiRigHost
import com.xjtu.toolbox.agent.bot.cast.castById
import com.xjtu.toolbox.shell.ShellBarAccessoryForm
import kotlinx.coroutines.delay
import java.io.File
import java.io.IOException
import kotlin.math.sin

/**
 * 截图与测量用的台架，全部由 adb 参数控制：
 * ```
 * am start -n <包名>/com.xjtu.toolbox.agent.rive.PidaiRiveLabActivity \
 *   --es renderer cast|rive|rive_breathe|rive_broken|file|none [--es file x.riv] --es sizes 57,60,72 --es beat REST|…|CYCLE
 * ```
 * sizes 是画布边长（dp）。底栏 38dp、悬浮球 40dp 的画布是 1.5 倍，即 57 / 60。
 * 带 `--ez orb true` 时另外画出真正的 [PidaiOrb]。带 `--ez enable true|false` 时改的是 App 内底栏、悬浮球、对话页的开关，下次启动仍有效。
 */
class PidaiRiveLabActivity : ComponentActivity() {
    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (intent.hasExtra("enable")) {
            val on = intent.getBooleanExtra("enable", false)
            if (PidaiRiveInstaller.setEnabled(this, on)) Log.i(TAG, "enabled=$on") else Log.w(TAG, "开关没有存上，未改动")
            finish()
            return
        }
        val renderer = intent.getStringExtra("renderer") ?: "rive"
        val sizes = intent.getStringExtra("sizes").orEmpty().split(',')
            .mapNotNull { it.trim().toIntOrNull()?.takeIf { size -> size in 1..1000 } }
            .ifEmpty { listOf(57, 60, 72, 160) }
        val beatName = intent.getStringExtra("beat") ?: "REST"
        val orb = intent.getBooleanExtra("orb", false)
        val still = intent.getFloatExtra("gazeX", 0f)
        preview = this
        PidaiRigHost.renderer = when (renderer) {
            "rive" -> PidaiRiveRenderer(RiveFileSource.RawRes(R.raw.pidai_rig, resources))
            "rive_breathe" -> PidaiRiveRenderer(RiveFileSource.RawRes(R.raw.pidai_rig_breathe, resources))
            // 拿一个不是 .riv 的资源，走加载失败的回退
            "rive_broken" -> PidaiRiveRenderer(RiveFileSource.RawRes(R.raw.pidai_rig_broken, resources))
            // 从应用外部文件目录读，用来试不能进仓库的素材：adb push x.riv /sdcard/Android/data/<包名>/files/
            "file" -> {
                val file = File(getExternalFilesDir(null), File(intent.getStringExtra("file").orEmpty()).name)
                try {
                    PidaiRiveRenderer(RiveFileSource.Bytes(file.readBytes()))
                } catch (e: IOException) {
                    Log.w(TAG, "读不了 ${file.name}", e)
                    null
                }
            }
            else -> null
        }
        setContent {
            var beat by remember { mutableStateOf(PidaiBeat.entries.firstOrNull { it.name == beatName } ?: PidaiBeat.REST) }
            var pokes by remember { mutableIntStateOf(0) }
            if (beatName == "CYCLE") {
                LaunchedEffect(Unit) {
                    while (true) {
                        for (next in PidaiBeat.entries) {
                            beat = next
                            if (next == PidaiBeat.TAP || next == PidaiBeat.COMET) pokes++
                            delay(1_500)
                        }
                    }
                }
            }
            Column(
                Modifier.fillMaxSize().background(Color(0xFFF3F4F7)).padding(top = 80.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    // 真正的入口组件：悬浮胶囊上和经典底栏上的
                    if (orb) {
                        for (form in listOf(ShellBarAccessoryForm.FLOATING, ShellBarAccessoryForm.CLASSIC)) {
                            PidaiOrb(form, voice = null, onTap = {}, onHoldStart = {}, onHoldEnd = {}, onBoundsChange = {})
                        }
                    }
                    if (renderer != "none") {
                        for (size in sizes) {
                            BloubBotIcon(
                                beat = beat,
                                ink = Color(0xFF2B2F3A),
                                paper = Color.White,
                                cast = castById("clawd"),
                                gaze = { if (still != 0f) Offset(still, 0f) else null },
                                pokeSerial = pokes,
                                voiceLevel = { (0.5f + 0.5f * sin(System.nanoTime() / 2.0e8)).toFloat() },
                                modifier = Modifier.size(size.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        // 预览换掉的是全 App 共用的渲染器，关掉时按开关还原；已经有新的预览打开就不动
        if (preview === this) {
            preview = null
            PidaiRiveInstaller.applySetting(this)
        }
        super.onDestroy()
    }

    private companion object {
        const val TAG = "PidaiRive"
        var preview: PidaiRiveLabActivity? = null
    }
}
