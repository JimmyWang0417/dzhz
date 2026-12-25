package com.xjtu.toolbox.ui.effect

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.glass.coui.DesktopGraphics
import com.xjtu.toolbox.ui.markdown.MarkdownText
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.Image
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 真画一遍：动画途中看得到、走完和普通文字一模一样。看图给环境变量 `COUI_SCENE_DIR`。 */
@OptIn(ExperimentalComposeUiApi::class)
class TextEffectsSceneTest {
    @AfterTest fun reset() { DesktopGraphics.accelerated = false }

    private val answer = "今天第一节是**高等数学**，在主楼 A-203。\n\n- 带上作业\n- 课后去图书馆还书\n\n`Ctrl+R` 可以刷新课表，这一段故意写长一点，看看换行以后新来的字是不是还从原来的位置冒出来。"

    @Test fun streamedAnswerEndsUpLikeAPlainOne() {
        DesktopGraphics.accelerated = true
        val text = mutableStateOf("")
        val streamed = scene { MarkdownText(text.value, MiuixTheme.colorScheme.onSurface, reveal = true) }
        val plain = scene { MarkdownText(answer, MiuixTheme.colorScheme.onSurface) }
        try {
            var now = 0L
            fun Scene.frame(): Image { now += 16; return render(now * 1_000_000) }
            for (end in 3..answer.length step 3) { text.value = answer.take(end); streamed.frame().use { save(it, "answer-$end", end % 30 == 0) } }
            text.value = answer
            repeat(60) { streamed.frame().close() }
            plain.frame().close()
            streamed.frame().use { a -> plain.frame().use { b -> assertContentEquals(b.pixels(), a.pixels()) } }
        } finally { streamed.close(); plain.close() }
    }

    @Test fun softwareRenderingFadesInstead() {
        val scene = scene { BlurRevealText("早上好，同学") }
        try {
            val blank = scene.render(0).use { it.pixels() }
            repeat(4) { scene.render((it + 1) * 16_000_000L).close() }
            val half = scene.render(5 * 16_000_000L).use { save(it, "greeting", true); it.pixels() }
            assertTrue(!blank.contentEquals(half), "还是空的")
        } finally { scene.close() }
    }

    @Test fun statusLineFliesInAndOverflows() {
        DesktopGraphics.accelerated = true
        val text = mutableStateOf("正在查课表…")
        val scene = scene { StreamingText(text.value, Modifier.width(120.dp)) }
        try {
            for (i in 0..150) {
                if (i == 60) text.value = "正在查今天下午的空闲教室和图书馆座位…"
                scene.render(i * 16_000_000L).use { save(it, "status-$i", i in 0..150 step 6) }
            }
        } finally { scene.close() }
    }

    private fun scene(content: @androidx.compose.runtime.Composable () -> Unit) = ImageComposeScene(360, 420, Density(1f)) {
        XJTUToolBoxTheme(darkModeOverride = "light") {
            Column(Modifier.fillMaxSize().background(Color.White).padding(30.dp)) { content() }
        }
    }

    private fun Image.pixels(): ByteArray = org.jetbrains.skia.Bitmap.makeFromImage(this).use { checkNotNull(it.readPixels()) }

    private fun save(image: Image, name: String, wanted: Boolean) {
        if (wanted) System.getenv("COUI_SCENE_DIR")?.let { File(it, "$name.png").writeBytes(checkNotNull(image.encodeToData()).bytes) }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private typealias Scene = ImageComposeScene
