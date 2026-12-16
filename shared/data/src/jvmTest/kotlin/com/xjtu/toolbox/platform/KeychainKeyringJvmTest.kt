package com.xjtu.toolbox.platform

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.TimeoutException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** macOS 钥匙串保护：`security` 命令的拼法与退出码、信封 id、与键值存储的配合。命令用假运行器，真钥匙串只在 CI 的 macOS 上跑。 */
class KeychainKeyringJvmTest {

    private lateinit var root: File

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("xjtu-keychain-test").toFile()
        dataRootOverride = root
    }

    @AfterTest
    fun tearDown() {
        dataRootOverride = null
        root.deleteRecursively()
    }

    private class Recorder(private val answer: (List<String>) -> CommandResult) {
        val commands = mutableListOf<List<String>>()
        val run: (List<String>) -> CommandResult = { commands += it; answer(it) }
    }

    private fun result(exit: Int, out: String = "", err: String = "") = CommandResult(exit, out, err)

    private val key = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 5 })

    // ── 发版后不可更改的部分 ──

    @Test
    fun `条目属性与信封 id 是发版后不可更改的常量`() {
        assertEquals("keychain", KeychainKeyring.PROTECTOR_ID)
        assertEquals("xjtu-dzhz", KeychainKeyring.SERVICE)
        assertEquals("credentials-v1", KeychainKeyring.ACCOUNT)
        assertEquals("/usr/bin/security", KeychainKeyring.SECURITY)
        // 与 Linux 的 id 不同：信封靠它区分是哪个钥匙环保护的
        assertTrue(KeychainKeyring.PROTECTOR_ID != SecretServiceProtector.ID)
    }

    @Test
    fun `查询与新建的命令拼法`() {
        val recorder = Recorder { result(44) }
        val keyring = KeychainKeyring(recorder.run)
        keyring.lookup()
        keyring.runCatching { store(key) }
        assertEquals(
            listOf(
                listOf("/usr/bin/security", "find-generic-password", "-s", "xjtu-dzhz", "-a", "credentials-v1", "-w"),
                listOf(
                    "/usr/bin/security", "add-generic-password", "-s", "xjtu-dzhz", "-a", "credentials-v1",
                    "-l", "岱宗盒子 凭据密钥", "-w", key,
                ),
            ),
            recorder.commands,
        )
        assertTrue("-U" !in recorder.commands[1], "不能用 -U：已有条目时必须报重复，不能覆盖")
    }

    // ── 查询结果的分类 ──

    @Test
    fun `退出 0 是找到，去掉输出末尾的换行`() {
        assertEquals(KeyLookup.Found(key), KeychainKeyring({ result(0, "$key\n") }).lookup())
    }

    @Test
    fun `只有条目不存在才算 Absent`() {
        val notFound = "security: SecKeychainSearchCopyNext: The specified item could not be found in the keychain."
        assertEquals(KeyLookup.Absent, KeychainKeyring({ result(44, err = notFound) }).lookup())
        assertEquals(KeyLookup.Absent, KeychainKeyring({ result(44) }).lookup())
        // 只看退出码：退出码不是 44 时，stderr 里像「不存在」的文本也不能触发新建
        assertTrue(KeychainKeyring({ result(1, err = notFound) }).lookup() is KeyLookup.Unavailable)
    }

    @Test
    fun `锁着、拒绝访问、没有默认钥匙串都是暂时不可用，不能新建`() {
        listOf(
            result(36, err = "User interaction is not allowed."),
            result(51, err = "The user name or passphrase you entered is not correct."),
            result(128, err = "User canceled the operation."),
            result(37, err = "A default keychain could not be found."),
            result(1),
        ).forEach { answer ->
            val lookup = KeychainKeyring({ answer }).lookup()
            assertTrue(lookup is KeyLookup.Unavailable, "${answer.exitCode} → $lookup")
        }
    }

    @Test
    fun `没有 security 命令是没有服务，超时是暂时不可用`() {
        assertTrue(KeychainKeyring({ throw IOException("No such file") }).lookup() is KeyLookup.NoService)
        assertTrue(KeychainKeyring({ throw TimeoutException() }).lookup() is KeyLookup.Unavailable)
    }

    @Test
    fun `新建失败（含重复）抛保护异常`() {
        assertFailsWith<SecretProtectionException> { KeychainKeyring({ result(45, err = "already exists") }).store(key) }
        assertFailsWith<SecretProtectionException> { KeychainKeyring({ throw IOException("x") }).store(key) }
        assertFailsWith<SecretProtectionException> { KeychainKeyring({ throw TimeoutException() }).store(key) }
    }

    // ── 与保护器、键值存储配合 ──

    private fun protector(keyring: MasterKeyring) = SecretServiceProtector(
        keyring, { root }, id = KeychainKeyring.PROTECTOR_ID, lockName = ".keychain.lock", keyringName = "钥匙串",
    )

    /** 内存里的假钥匙串：按 security 的拼法应答。 */
    private class FakeSecurity {
        var stored: String? = null
        val run: (List<String>) -> CommandResult = { command ->
            when (command[1]) {
                "find-generic-password" -> stored?.let { CommandResult(0, it + "\n", "") } ?: CommandResult(44, "", "could not be found in the keychain")
                else -> if (stored != null) CommandResult(45, "", "duplicate") else {
                    stored = command[command.indexOf("-w") + 1]
                    CommandResult(0, "", "")
                }
            }
        }
    }

    @Test
    fun `首次使用新建密钥，往返一致，信封写 keychain`() {
        val security = FakeSecurity()
        val store = ProtectedKeyValueStore(jvmFileKeyValueStore(File(root, "s.properties")), protector(KeychainKeyring(security.run)))
        store.putString("token", "hunter2-密码")
        assertNotNull(security.stored)
        val onDisk = jvmFileKeyValueStore(File(root, "s.properties")).getString("token")!!
        assertTrue(onDisk.startsWith("xjtu-sealed:1:keychain:"), onDisk)
        assertTrue("hunter2" !in onDisk)

        // 换一个进程（新保护器）从同一个钥匙串取回
        val again = ProtectedKeyValueStore(jvmFileKeyValueStore(File(root, "s.properties")), protector(KeychainKeyring(security.run)))
        assertEquals("hunter2-密码", again.getString("token"))
    }

    @Test
    fun `钥匙串锁着时不新建，也不用明文覆盖已有密文`() {
        val security = FakeSecurity()
        ProtectedKeyValueStore(jvmFileKeyValueStore(File(root, "s.properties")), protector(KeychainKeyring(security.run)))
            .putString("token", "old")
        val sealed = jvmFileKeyValueStore(File(root, "s.properties")).getString("token")

        val locked = KeychainKeyring({ result(36, err = "User interaction is not allowed.") })
        val lockedProtector = assertNotNull(protector(locked).orNull(), "盘上有 keychain 密文时不能退回明文")
        val store = ProtectedKeyValueStore(jvmFileKeyValueStore(File(root, "s.properties")), lockedProtector)
        assertFailsWith<SecretProtectionException> { store.getString("token") }
        assertFailsWith<SecretProtectionException> { store.putString("token", "fresh") }
        assertEquals(sealed, jvmFileKeyValueStore(File(root, "s.properties")).getString("token"))

        // 没有保护器（取不到时的另一条路）也拒绝降级
        val plain = ProtectedKeyValueStore(jvmFileKeyValueStore(File(root, "s.properties")), null)
        assertFailsWith<SecretProtectionException> { plain.putString("token", "fresh") }
    }

    @Test
    fun `没有 security 命令且盘上没有密文：orNull 为空，按明文加 0600`() {
        assertNull(protector(KeychainKeyring({ throw IOException("x") })).orNull())
    }

    @Test
    fun `平台分派：数据目录被改指时 macOS 不碰真实钥匙串`() {
        assertNull(secretProtectorForPlatform("Mac OS X"))
    }

    // ── 真实钥匙串：只在 CI 的 macOS 上跑（XJTU_KEYCHAIN_LIVE=1）──

    @Test
    fun `真实钥匙串往返`() {
        if (System.getenv("XJTU_KEYCHAIN_LIVE") == null) return
        // 用随机服务名，不碰真实条目
        val service = "xjtu-dzhz-test-" + UUID.randomUUID()
        val keyring = KeychainKeyring(service = service)
        try {
            assertEquals(KeyLookup.Absent, keyring.lookup())
            val sealed = assertNotNull(protector(keyring).orNull()).protect("live".encodeToByteArray())
            assertTrue(keyring.lookup() is KeyLookup.Found)
            assertFailsWith<SecretProtectionException> { keyring.store(key) }
            assertContentEquals("live".encodeToByteArray(), protector(KeychainKeyring(service = service)).unprotect(sealed))
        } finally {
            runCommand(listOf(KeychainKeyring.SECURITY, "delete-generic-password", "-s", service, "-a", KeychainKeyring.ACCOUNT), 20)
        }
    }
}
