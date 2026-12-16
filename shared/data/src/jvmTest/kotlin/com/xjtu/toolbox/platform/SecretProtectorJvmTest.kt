package com.xjtu.toolbox.platform

import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** 保护器缝本身的两件事：平台分派（Windows 给 DPAPI，Linux / macOS 看本机钥匙环，其余平台什么都不给）与 真 DPAPI 的行为。 */
class SecretProtectorJvmTest {

    private fun isWindows() = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    @Test
    fun `平台分派：Windows 给 DPAPI，其余未知平台什么都不给`() {
        assertSame(DpapiSecretProtector, secretProtectorForPlatform("Windows 10"))
        assertSame(DpapiSecretProtector, secretProtectorForPlatform("Windows 11"))
        assertSame(DpapiSecretProtector, secretProtectorForPlatform("Windows Server 2022"))
        assertEquals("dpapi", DpapiSecretProtector.id)

        // Linux 给不给看本机有没有 Secret Service（SecretServiceProtectorJvmTest），macOS 看钥匙串（KeychainKeyringJvmTest）
        listOf("FreeBSD", "").forEach { os ->
            assertEquals(null, secretProtectorForPlatform(os), "「$os」上不该有保护器")
        }
    }

    @Test
    fun `数据目录被改指时 Linux 不碰真实钥匙环`() {
        dataRootOverride = File("redirected")
        try {
            assertEquals(null, secretProtectorForPlatform("Linux"))
            assertEquals(isWindows(), secretProtectorForPlatform() != null)
        } finally {
            dataRootOverride = null
        }
    }

    @Test
    fun `DPAPI：往返、密文不是明文、篡改解不开（只在 Windows 上真跑）`() {
        if (!isWindows()) return

        val plain = "hunter2-密码-🔐".encodeToByteArray()
        val sealed = DpapiSecretProtector.protect(plain)

        assertFalse(sealed.contentEquals(plain), "DPAPI 必须真的改变字节")
        assertContentEquals(plain, DpapiSecretProtector.unprotect(sealed), "本机本用户要能原样解回来")

        // 篡改任意一个字节 ⇒ 解不开（DPAPI 自己带完整性），且必须是本缝的异常类型
        val tampered = sealed.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        val failure = assertFailsWith<SecretProtectionException> { DpapiSecretProtector.unprotect(tampered) }
        assertTrue(failure.message!!.contains("CryptUnprotectData"), "失败信息要指出是哪一步：${failure.message}")
    }

    @Test
    fun `DPAPI：每次保护都带新盐（两次密文不同，但都解回同一份明文）`() {
        if (!isWindows()) return

        val plain = "hunter2".encodeToByteArray()
        val first = DpapiSecretProtector.protect(plain)
        val second = DpapiSecretProtector.protect(plain)

        assertContentEquals(plain, DpapiSecretProtector.unprotect(first))
        assertContentEquals(plain, DpapiSecretProtector.unprotect(second))
        // DPAPI 每次都会换盐 ⇒ 两次密文不同（这不是缺陷，是它自带随机性）
        assertFalse(first.contentEquals(second))
    }
}
