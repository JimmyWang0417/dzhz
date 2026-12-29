package com.xjtu.toolbox.platform

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** 一次命令的结果。 */
internal class CommandResult(val exitCode: Int, val stdout: String, val stderr: String)

/**
 * 经 macOS 自带的 `/usr/bin/security` 命令行访问登录钥匙串里的主密钥（一条通用密码条目）。
 *
 * 选命令行而不是 JNA 调 `SecItemAdd` / `SecItemCopyMatching`，有三个理由：
 * 1. 条目的访问控制列表（ACL）把创建它的程序记为受信任。用 JNA 创建，这个程序就是 `java` / 本应用；应用没有签名，
 *    每次升级后身份都变，钥匙串会反复弹「是否允许访问」。用命令行创建，受信任的是系统自带且稳定的 `security`，升级不受影响。
 * 2. Security.framework 的接口要手工拼 CFDictionary 与一串 CF 常量，在没有 Mac 的开发机上无法验证；命令行的退出码与输出是纯文本，
 *    可以用假运行器把各种情况测到。
 * 3. 与 [LibsecretKeyring] 一样，每次调用都有超时，卡在解锁框上就杀掉进程，按暂时不可用处理。
 *
 * 代价：同一用户下的任何进程都能用 `security` 读到这个条目而不弹窗（Linux 的 Secret Service 同样如此），
 * 建条目的那一刻主密钥还会短暂出现在命令行参数里。这一层防的是「磁盘文件被拷走」，不是「本机已被同用户的恶意程序控制」。
 *
 * 条目属性（服务名、账户名）一经发版不能改：改了老凭据全解不开。
 */
internal class KeychainKeyring(
    private val run: (List<String>) -> CommandResult = { runCommand(it, TIMEOUT_SECONDS) },
    private val service: String = SERVICE,
    private val account: String = ACCOUNT,
) : MasterKeyring {

    override fun lookup(): KeyLookup {
        val result = try {
            run(listOf(SECURITY, "find-generic-password", "-s", service, "-a", account, "-w"))
        } catch (e: IOException) {
            return KeyLookup.NoService(SharedDataStrings.current.platformKeychainNoCommandDetail(e.message.orEmpty()))
        } catch (_: TimeoutException) {
            return KeyLookup.Unavailable(SharedDataStrings.current.platformKeyringTimeoutSeconds(TIMEOUT_SECONDS))
        }
        return when {
            result.exitCode == 0 -> KeyLookup.Found(result.stdout.trim())
            // 只有「条目不存在」这一种可以新建；锁着、用户拒绝、没有默认钥匙串等都可能是密钥还在。
            // 只认退出码、不认 stderr 文本：文本随系统语言与版本变，误判成「不存在」就会新建密钥、让旧密文永久解不开
            result.exitCode == ITEM_NOT_FOUND -> KeyLookup.Absent
            else -> KeyLookup.Unavailable(SharedDataStrings.current.platformKeychainExitCode(result.exitCode, result.stderr.trim().take(200)))
        }
    }

    /** 不带 `-U`：条目已存在时报重复而不是覆盖，两个进程同时首启也盖不掉对方的密钥。 */
    override fun store(value: String) {
        val result = try {
            run(listOf(SECURITY, "add-generic-password", "-s", service, "-a", account, "-l", LABEL, "-w", value))
        } catch (e: IOException) {
            throw SecretProtectionException(SharedDataStrings.current.platformKeychainNoCommand, e)
        } catch (e: TimeoutException) {
            throw SecretProtectionException(SharedDataStrings.current.platformKeyringTimeoutSeconds(TIMEOUT_SECONDS), e)
        }
        if (result.exitCode != 0) {
            throw SecretProtectionException(SharedDataStrings.current.platformKeychainRejected(result.exitCode, result.stderr.trim().take(200)))
        }
    }

    companion object {
        /** 保护器在信封里的标识，发版后不能改。 */
        const val PROTECTOR_ID = "keychain"

        /** 钥匙串条目的服务名与账户名，发版后不能改（与 Linux 的 `application=xjtu-dzhz`、`purpose=credentials-v1` 同口径）。 */
        const val SERVICE = "xjtu-dzhz"
        const val ACCOUNT = "credentials-v1"

        /** 钥匙串访问里显示的名字，不参与查找。 */
        const val LABEL = "岱宗盒子 凭据密钥" // l10n-ignore // l10n-ignore

        const val SECURITY = "/usr/bin/security"
        const val TIMEOUT_SECONDS = 20L

        /** errSecItemNotFound（-25300）取低 8 位。 */
        private const val ITEM_NOT_FOUND = 44
    }
}

/** 跑一条命令，最多等 [timeoutSeconds] 秒。启动不了抛 [IOException]，超时杀掉并抛 [TimeoutException]。 */
internal fun runCommand(command: List<String>, timeoutSeconds: Long): CommandResult {
    val process = ProcessBuilder(command).start()
    process.outputStream.close()
    val out = drain(process.inputStream)
    val err = drain(process.errorStream)
    try {
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw TimeoutException(SharedDataStrings.current.platformCommandTimeout(command.firstOrNull().orEmpty()))
        }
    } catch (_: InterruptedException) {
        process.destroyForcibly()
        Thread.currentThread().interrupt()
        throw TimeoutException(SharedDataStrings.current.commonWaitInterrupted)
    }
    return CommandResult(process.exitValue(), out.get(), err.get())
}

/** 另起线程读空输出，避免管道写满把子进程卡住。 */
private fun drain(stream: InputStream): Future<String> {
    val task = FutureTask { stream.readBytes().toString(Charsets.UTF_8) }
    Thread(task, "keychain-io").apply { isDaemon = true }.start()
    return task
}
