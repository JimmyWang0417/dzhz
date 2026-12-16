package com.xjtu.toolbox.notify

import com.xjtu.toolbox.platform.CommandResult
import com.xjtu.toolbox.platform.runCommand

/**
 * macOS 桌面通知：`osascript` 执行 AppleScript 的 `display notification`，不需要任何权限声明，也不引依赖。
 *
 * 标题与正文来自不可信数据，所以不拼进脚本：脚本是固定的，正文经 `argv` 传入，
 * 引号、反斜杠或以 `-` 开头的文本都只是数据（`--` 之后的参数一律不当选项）。
 * 每条命令最多等 [TIMEOUT_SECONDS] 秒，超时杀掉并算失败。
 *
 * 局限：通知由系统的「脚本编辑器」发出，图标与点击行为都是它的，点一下不会回到本应用（[DesktopNotice.launch] 用不上），
 * 也要求系统设置里没有关掉脚本编辑器的通知。比 AWT 托盘气泡可靠得多，所以排在它前面。
 *
 * 返回值的口径与其他通道相同（[DesktopNotifier.notify]：交给了系统）：`osascript` 退出 0 即通知中心已收下。
 * 用户关掉了脚本编辑器的通知时系统照收不显示，退出码上看不出区别——Windows 关掉应用通知、Linux 开勿扰也是如此。
 * 这一档做不到「确认已展示」，所以前提写在设置页的提醒说明里（`DesktopSettings` 的 `macNotificationHint`）。
 */
class MacNotifier(
    private val run: (List<String>) -> Boolean = ::execute,
    private val osName: () -> String = { System.getProperty("os.name").orEmpty() },
) : DesktopNotifier {

    @Volatile
    private var broken = false

    override val available: Boolean
        get() = !broken && osName().startsWith("Mac", ignoreCase = true)

    override fun notify(notice: DesktopNotice): Boolean {
        if (!available) return false
        val ok = run(command(notice))
        if (!ok) broken = true
        return ok
    }

    /** 要执行的命令（纯函数，便于单测）。 */
    fun command(notice: DesktopNotice): List<String> {
        val n = notice.sanitized()
        return listOf("osascript") + SCRIPT.flatMap { listOf("-e", it) } + listOf("--", n.text.ifBlank { n.title }, n.title)
    }

    companion object {
        const val TIMEOUT_SECONDS = 5L

        /** argv 第一项是正文、第二项是标题。 */
        private val SCRIPT = listOf(
            "on run argv",
            "display notification (item 1 of argv) with title (item 2 of argv)",
            "end run",
        )

        private fun execute(command: List<String>): Boolean = try {
            val result: CommandResult = runCommand(command, TIMEOUT_SECONDS)
            result.exitCode == 0
        } catch (_: Exception) {
            // 命令不存在、超时等：换下一档
            false
        }
    }
}
