package com.xjtu.toolbox.util

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** RFC 6234 / NIST SHA-256 标准向量测试。 */
class Sha256Test {
    @Test
    fun emptyInputMatchesNistVector() {
        val expected = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        assertEquals(expected, Sha256.hex(""))
        assertEquals(expected, Sha256.hex(ByteArray(0)))
        assertEquals(32, Sha256.digest(ByteArray(0)).size)
    }

    @Test
    fun abcMatchesNistVector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Sha256.hex("abc"),
        )
    }

    @Test
    fun multiBlockAndPaddingBoundaryVectorsMatch() {
        // 56 字节：跨入第二个 64B 分组
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            Sha256.hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"),
        )
        // 112 字节：完整双块输入
        assertEquals(
            "cf5b16a778af8380036ce59e7b0492370b249b11e8f07a51afac45037afee9d1",
            Sha256.hex(
                "abcdefghbcdefghicdefghijdefghijkefghijklfghijklmghijklmnhijklmnoijklmnopjklmnopqklmnopqrlmnopqrsmnopqrstnopqrstu",
            ),
        )
        // 恰好 64 字节二进制输入
        val exact64 = ByteArray(64) { it.toByte() }
        assertEquals(
            "fdeab9acf3710362bd2658cdc9a29e8f9c757fcf9811603a8c447cd1d9151108",
            Sha256.hex(exact64),
        )
        // 130 字节伪随机高字节输入（覆盖无符号字节扩展与 3 块填充）
        val multi = ByteArray(130) { ((it * 37 + 13) and 0xff).toByte() }
        assertEquals(
            "9f294547b19a84582eaf7794bf0ab0da6bd890561397e98f666c62ca71c39128",
            Sha256.hex(multi),
        )
        assertContentEquals(multi, ByteArray(130) { ((it * 37 + 13) and 0xff).toByte() })
    }
}
