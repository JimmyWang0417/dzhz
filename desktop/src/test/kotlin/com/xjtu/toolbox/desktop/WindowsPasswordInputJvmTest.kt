package com.xjtu.toolbox.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.input.KeyboardType
import com.xjtu.toolbox.auth.LoginScreen
import com.xjtu.toolbox.auth.LoginUiState
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import java.awt.Canvas
import java.awt.datatransfer.StringSelection
import java.awt.event.KeyEvent as AwtKeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class WindowsPasswordInputJvmTest {
    @Test
    fun `Windows 登录密码框跳过输入法但能直接键入、删除和粘贴，切回账号恢复输入法`() {
        val clock = StandardTestDispatcher()
        val password = mutableStateOf("")
        val requests = mutableListOf<KeyboardType>()
        var activeSessions = 0
        val clipboard = object : Clipboard {
            override suspend fun getClipEntry() = ClipEntry(StringSelection("中文"))
            override suspend fun setClipEntry(clipEntry: ClipEntry?) = Unit
        }
        val scene = ImageComposeScene(520, 900, coroutineContext = clock) {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                InterceptPlatformTextInput({ request, _ ->
                    requests += request.imeOptions.keyboardType
                    activeSessions++
                    try {
                        awaitCancellation()
                    } finally {
                        activeSessions--
                    }
                }) {
                    WindowsPasswordInput(isWindows = true) {
                        XJTUToolBoxTheme {
                            LoginScreen(
                                title = "登录", subtitle = "", username = "", onUsernameChange = {},
                                password = password.value, onPasswordChange = { password.value = it },
                                state = LoginUiState.Idle, onSubmit = {},
                            )
                        }
                    }
                }
            }
        }
        fun settle() {
            clock.scheduler.runCurrent()
            scene.render(System.nanoTime()).close()
            clock.scheduler.runCurrent()
        }
        fun fields(node: SemanticsNode): List<SemanticsNode> =
            if (SemanticsActions.SetText in node.config) listOf(node) else node.children.flatMap(::fields)
        fun focus(index: Int) {
            val field = scene.semanticsOwners.flatMap { fields(it.rootSemanticsNode) }[index]
            assertTrue(field.config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke() == true)
            settle()
        }
        try {
            settle()
            focus(0)
            assertEquals(listOf(KeyboardType.Text), requests)
            assertEquals(1, activeSessions)
            focus(1)
            assertEquals(0, activeSessions, "密码框获得焦点时应已结束账号输入法会话")
            for (c in "A!1") {
                val event = AwtKeyEvent(Canvas(), AwtKeyEvent.KEY_TYPED, 0, 0, AwtKeyEvent.VK_UNDEFINED, c)
                scene.sendKeyEvent(KeyEvent(Key.Unknown, KeyEventType.Unknown, c.code, nativeEvent = event))
                settle()
            }
            assertEquals("A!1", password.value)
            scene.sendKeyEvent(KeyEvent(Key.Backspace, KeyEventType.KeyDown))
            settle()
            assertEquals("A!", password.value)
            scene.sendKeyEvent(KeyEvent(Key.Paste, KeyEventType.KeyDown))
            // Compose 通过 Dispatchers.IO 异步读取 AWT 剪贴板。
            runBlocking {
                withTimeout(5_000) {
                    while (password.value == "A!") {
                        delay(10)
                        settle()
                    }
                }
            }
            assertEquals("A!中文", password.value)
            assertEquals(listOf(KeyboardType.Text), requests)
            focus(0)
            assertEquals(listOf(KeyboardType.Text, KeyboardType.Text), requests)
            assertEquals(1, activeSessions)
        } finally {
            scene.close()
        }
    }
}
