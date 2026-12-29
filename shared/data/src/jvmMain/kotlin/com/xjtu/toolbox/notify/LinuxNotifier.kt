package com.xjtu.toolbox.notify

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.platform.Log
import java.util.concurrent.TimeUnit

/**
 * Linux 桌面通知：`org.freedesktop.Notifications.Notify`，经 `gdbus call`，没有就换 `notify-send`。
 * 命令一律走参数数组（不经 shell）；正文来自不可信数据，GVariant 里统一加引号转义，
 * `notify-send` 在 `--` 之后才放标题正文，所以以 `-` 开头的文本不会被当成选项。
 * 每条命令最多等 [TIMEOUT_SECONDS] 秒，超时杀掉并算失败。
 */
class LinuxNotifier(
    private val run: (List<String>) -> Boolean = ::execute,
    private val iconName: String = ICON,
) : DesktopNotifier {

    @Volatile
    private var broken = false

    override val available: Boolean
        get() = !broken && System.getProperty("os.name").orEmpty().lowercase().contains("linux")

    override fun notify(notice: DesktopNotice): Boolean {
        if (!available) return false
        val n = notice.sanitized()
        val ok = if (n.launch != null) notifyWithAction(n) else commands(n).any { run(it) }
        if (!ok) broken = true
        return ok
    }

    /**
     * 带默认点击操作的通知：`notify-send --wait` 会一直等到用户点掉或关掉，所以放到后台线程读它打印的操作名，
     * 点了 `default` 就用 `xdg-open` 打开深链（应用注册了 `xjtu://` 就会跳回对应页面）。
     *
     * 服务器 / 版本不支持 `--action` 时命令会立刻以非 0 退出，退回普通通知（点了没反应，但至少送得到）。
     */
    private fun notifyWithAction(n: DesktopNotice): Boolean {
        val launch = n.launch ?: return commands(n).any { run(it) }
        val command = listOf(
            "notify-send", "--app-name=$APP_NAME", "--icon=$iconName", "--hint=string:desktop-entry:$DESKTOP_ENTRY",
            "--expire-time=5000", "--action=default=${SharedDataStrings.current.platformNotifyActionOpen}", "--wait", "--", n.title, n.text,
        )
        val process = try {
            ProcessBuilder(command).redirectErrorStream(true).start()
        } catch (_: Exception) {
            return commands(n).any { run(it) }
        }
        return try {
            // 先等一小会儿：不支持这两个参数的版本会立刻报错退出
            if (process.waitFor(300, TimeUnit.MILLISECONDS) && process.exitValue() != 0) {
                return commands(n).any { run(it) }
            }
            // 看门狗先起：`readBytes` 会一直阻塞到进程关闭输出（也就是退出），超时只能在另一个线程里判
            Thread {
                runCatching {
                    if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) process.destroyForcibly()
                }
            }.apply { isDaemon = true }.start()
            Thread {
                runCatching {
                    val out = process.inputStream.readBytes().toString(Charsets.UTF_8)
                    if (out.lineSequence().any { it.trim() == "default" }) {
                        ProcessBuilder("xdg-open", launch).start()
                    }
                }
            }.apply { isDaemon = true }.start()
            true
        } catch (_: Exception) {
            process.destroyForcibly()
            false
        }
    }

    /** 依次尝试的命令（纯函数，便于单测）。 */
    fun commands(notice: DesktopNotice): List<List<String>> {
        val n = notice.sanitized()
        return listOf(
            listOf(
                "gdbus", "call", "--session",
                "--dest", "org.freedesktop.Notifications",
                "--object-path", "/org/freedesktop/Notifications",
                "--method", "org.freedesktop.Notifications.Notify",
                gvariantString(APP_NAME), "0", gvariantString(iconName), gvariantString(n.title), gvariantString(n.text),
                "[]", "{'desktop-entry': <${gvariantString(DESKTOP_ENTRY)}>}", "5000",
            ),
            listOf(
                "notify-send", "--app-name=$APP_NAME", "--icon=$iconName", "--hint=string:desktop-entry:$DESKTOP_ENTRY",
                "--expire-time=5000", "--", n.title, n.text,
            ),
        )
    }

    companion object {
        private const val TAG = "LinuxNotifier"
        const val APP_NAME = "岱宗盒子" // l10n-ignore // l10n-ignore
        const val ICON = "xjtu-dzhz"
        const val DESKTOP_ENTRY = "xjtu-dzhz"
        const val TIMEOUT_SECONDS = 5L

        /** GVariant 文本格式的字符串字面量。 */
        fun gvariantString(s: String): String = buildString {
            append('\'')
            for (c in s) when (c) {
                '\\' -> append("\\\\")
                '\'' -> append("\\'")
                '\n' -> append("\\n")
                else -> append(c)
            }
            append('\'')
        }

        private fun execute(command: List<String>): Boolean = try {
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            process.outputStream.close()
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                Log.w(TAG, "${command.first()} 超时") // l10n-ignore // l10n-ignore
                false
            } else {
                process.inputStream.readBytes()
                process.exitValue() == 0
            }
        } catch (e: Exception) {
            // 命令不存在（IOException）等：换下一个
            false
        }
    }
}
