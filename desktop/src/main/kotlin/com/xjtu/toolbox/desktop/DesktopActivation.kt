package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.platform.InstanceLock
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.dataRootDir
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** 第二个进程要交给正在运行的那个实例的一件事。 */
sealed interface ActivationCommand {
    /** 安装器在覆盖安装 / 卸载前请应用自己退出。 */
    data object Quit : ActivationCommand

    /** 点系统通知、或命令行带 `xjtu://…` 打开某个页面。 */
    data class Open(val route: AppRoute) : ActivationCommand
}

/**
 * 单实例之间的「激活通道」。
 *
 * 同一个数据根只能有一个写者（见 `InstanceLock`）。点通知、安装器 `--quit`、协议拉起都可能启动
 * 第二个进程：它抢不到锁，既不能开第二个窗口，也不能直接改运行中那个进程的内存。这里用数据根下的
 * `commands/` 目录传递：写入方落一个 `cmd-<持有者 pid>-<持有者启动时刻>-*.txt`，持有写锁的实例
 * 每 [POLL_MS] 毫秒扫一遍，执行后删掉；写入方看到文件消失就算送达。
 *
 * 文件名里带**锁持有者**的身份，解决了两个问题：启动时不用「清空目录」（那会把刚提交的命令也删掉，
 * 发送方还以为是送达了）；上一个进程崩溃留下的命令也不会被新实例执行（身份对不上，直接删）。
 *
 * 命令按不可信输入处理：[Open] 的 URI 由 [XjtuDeepLink] 白名单解析，解析不出来的一律丢掉；
 * 只认已知的两种命令，其余内容直接删除。
 */
internal object DesktopActivation {

    private const val DIR = "commands"
    private const val POLL_MS = 300L

    /**
     * 等回执的上限。写者每 [POLL_MS] 扫一次，正常一两百毫秒就取走；给 2 秒是留给刚启动、机器又很忙的
     * 那一小会儿。等太久会让「没有实例在跑」的普通启动白白卡住（那条走 `peek` 为空、立刻返回）。
     */
    private const val ACK_TIMEOUT_MS = 2_000L
    private const val PREFIX = "cmd-"
    private const val TMP_PREFIX = "tmp-"

    private const val QUIT = "quit"
    private const val OPEN = "open "

    /** 命令目录（数据根下）。统一走 canonical 路径，和 `InstanceLock` 的锁文件同一套。 */
    fun dir(root: File = dataRootDir()): File {
        val base = runCatching { root.canonicalFile }.getOrDefault(root)
        return File(base, DIR)
    }

    /**
     * 从命令行参数里挑出要做的那件事：`--quit` 优先，其次第一个 `xjtu://` 深链。
     * 认不出来（含非法深链）返回 `null`，调用方按普通启动处理。
     */
    fun parse(args: Array<String>): ActivationCommand? {
        if (args.any { it.equals("--quit", ignoreCase = true) }) return ActivationCommand.Quit
        val uri = args.firstOrNull { it.startsWith("xjtu://", ignoreCase = true) } ?: return null
        val target = XjtuDeepLink.parse(uri) ?: return null
        return ActivationCommand.Open(target.route)
    }

    /**
     * 写入方：交给正在运行的实例。真的被接走（文件被删掉）才返回 `true`；
     * 没有实例在跑、或 [timeoutMs] 内没人处理都返回 `false`，由调用方决定接下来怎么办。
     */
    fun submit(command: ActivationCommand, root: File = dataRootDir(), timeoutMs: Long = ACK_TIMEOUT_MS): Boolean {
        // 锁文件在 acquire 时用的是 canonical 路径（`/tmp` 之类可能是符号链接），这里跟着统一
        val base = runCatching { root.canonicalFile }.getOrDefault(root)
        val owner = InstanceLock.peek(base) ?: return false
        val dir = dir(base)
        return runCatching {
            dir.mkdirs()
            val name = PREFIX + ownerTag(owner) + "-" + System.currentTimeMillis() + "-" + UUID.randomUUID() + ".txt"
            val file = File(dir, name)
            // 先写临时名再原子改名：扫目录的一方只会看到写完整的命令
            val tmp = File(dir, TMP_PREFIX + name)
            tmp.writeText(encode(command))
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                // 某些文件系统（容器 / 网络盘）不支持原子改名，退化成普通改名
                Files.move(tmp.toPath(), file.toPath())
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                if (!file.exists()) return true
                Thread.sleep(50)
            }
            // 没人处理：把自己写的这条带走，别留给下一个实例
            file.delete()
            false
        }.onFailure { Log.w(TAG, "写激活命令失败：${it.javaClass.simpleName} ${it.message}") }.getOrDefault(false) // l10n-ignore
    }

    /**
     * 服务方：持有写锁的实例在后台扫命令目录。协程随 [scope] 结束。
     *
     * 只执行**写着自己身份**的命令；别人的（上一个实例残留的、写给别的角色的）直接删掉。
     * 同一条命令只会被执行一次：**先删文件再执行**，执行到一半崩溃也不会在下次启动补跑。
     */
    fun serve(
        scope: CoroutineScope,
        lock: InstanceLock,
        onQuit: () -> Unit,
        onOpen: (AppRoute) -> Unit,
    ): Job = scope.launch(Dispatchers.IO) {
        val dir = dir(lock.file.parentFile)
        dir.mkdirs()
        val tag = ownerTag(lock)
        while (isActive) {
            runCatching { drain(dir, tag, onQuit, onOpen) }
                .onFailure { Log.w(TAG, "处理激活命令失败：${it.javaClass.simpleName} ${it.message}") } // l10n-ignore
            delay(POLL_MS)
        }
    }

    private fun drain(dir: File, tag: String, onQuit: () -> Unit, onOpen: (AppRoute) -> Unit) {
        val files = dir.listFiles { f -> f.isFile && (f.name.startsWith(PREFIX) || f.name.startsWith(TMP_PREFIX)) }
            ?.sortedBy { it.name }
            .orEmpty()
        for (file in files) {
            if (file.name.startsWith(TMP_PREFIX)) {
                // 写入方可能正写到一半或正要改名：只清理明显是崩溃残留的临时文件
                if (System.currentTimeMillis() - file.lastModified() > 10_000) file.delete()
                continue
            }
            if (!file.name.startsWith("$PREFIX$tag-")) {
                // 别人的命令：写者已经死了或换了角色，不能在这里执行
                file.delete()
                continue
            }
            val text = runCatching { file.readText() }.getOrNull()
            file.delete()
            when (val command = decode(text)) {
                ActivationCommand.Quit -> onQuit()
                is ActivationCommand.Open -> onOpen(command.route)
                null -> Log.w(TAG, "丢掉一条认不出的激活命令") // l10n-ignore
            }
        }
    }

    private fun ownerTag(lock: InstanceLock) = "${lock.ownerPid}-${lock.ownerSinceMs}"

    private fun encode(command: ActivationCommand): String = when (command) {
        ActivationCommand.Quit -> QUIT
        is ActivationCommand.Open ->
            // 用 linkFor 生成，能把 route 原样还原；生成不出来的路由说明这一档不该从通知点进来
            OPEN + (XjtuDeepLink.linkFor(command.route) ?: throw IllegalArgumentException("路由没有深链")) // l10n-ignore
    }

    private fun decode(text: String?): ActivationCommand? {
        val raw = text.orEmpty().trim()
        return when {
            raw == QUIT -> ActivationCommand.Quit
            raw.startsWith(OPEN) ->
                XjtuDeepLink.parse(raw.removePrefix(OPEN).trim())?.let { ActivationCommand.Open(it.route) }
            else -> null
        }
    }

    private const val TAG = "DesktopActivation"
}
