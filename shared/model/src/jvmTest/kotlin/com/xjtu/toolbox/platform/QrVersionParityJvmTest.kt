package com.xjtu.toolbox.platform

import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.decoder.Version
import com.xjtu.toolbox.platform.qr.QrErrorCorrectionLevel
import com.xjtu.toolbox.platform.qr.QrVersion
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * 校验 commonMain 里的紧凑 [QrVersion] 版本表与 runtime BCH(18,6) 版本信息解码，
 * 和 zxing 3.5.4 的 `Version` 在全部 1..40 版 × 4 档纠错等级上逐字段一致。
 */
class QrVersionParityJvmTest {

    @Test
    fun `版本 1 到 40 的所有字段与 zxing 完全一致`() {
        assertEquals(40, QrVersion.all.size)
        val levels = listOf(
            QrErrorCorrectionLevel.L to ErrorCorrectionLevel.L,
            QrErrorCorrectionLevel.M to ErrorCorrectionLevel.M,
            QrErrorCorrectionLevel.Q to ErrorCorrectionLevel.Q,
            QrErrorCorrectionLevel.H to ErrorCorrectionLevel.H,
        )
        for (v in 1..40) {
            val pure = QrVersion.getVersionForNumber(v)
            val zxing = Version.getVersionForNumber(v)
            assertEquals(pure, QrVersion.all[v - 1], "v$v QrVersion.all index")
            assertEquals(zxing.getVersionNumber(), pure.versionNumber, "v$v versionNumber")
            assertEquals(zxing.getDimensionForVersion(), pure.dimensionForVersion, "v$v dimensionForVersion")
            assertEquals(zxing.getTotalCodewords(), pure.totalCodewords, "v$v totalCodewords")
            assertContentEquals(
                zxing.getAlignmentPatternCenters(),
                pure.alignmentPatternCenters,
                "v$v alignmentPatternCenters",
            )
            for ((pureLevel, zxingLevel) in levels) {
                val pureEc = pure.ecBlocksForLevel(pureLevel)
                val zxingEc = zxing.getECBlocksForLevel(zxingLevel)
                val tag = "v$v-$pureLevel"
                assertEquals(zxingEc.getECCodewordsPerBlock(), pureEc.ecCodewordsPerBlock, "$tag ecCodewordsPerBlock")
                assertEquals(zxingEc.getNumBlocks(), pureEc.numBlocks, "$tag numBlocks")
                assertEquals(zxingEc.getTotalECCodewords(), pureEc.totalEcCodewords, "$tag totalEcCodewords")
                assertEquals(
                    zxing.getTotalCodewords() - zxingEc.getTotalECCodewords(),
                    pure.numDataCodewords(pureLevel),
                    "$tag numDataCodewords",
                )
                val zxingBlocks = zxingEc.getECBlocks()
                assertEquals(zxingBlocks.size, pureEc.ecBlocks.size, "$tag ecBlocks.size")
                for (i in zxingBlocks.indices) {
                    assertEquals(zxingBlocks[i].getCount(), pureEc.ecBlocks[i].count, "$tag ecBlocks[$i].count")
                    assertEquals(
                        zxingBlocks[i].getDataCodewords(),
                        pureEc.ecBlocks[i].dataCodewords,
                        "$tag ecBlocks[$i].dataCodewords",
                    )
                }
            }
        }
    }

    @Test
    fun `版本 7 到 40 的 BCH(18,6) 版本信息解码（精确与 1 位翻转）与 zxing 一致`() {
        val zxingDecode = Version::class.java
            .getDeclaredMethod("decodeVersionInformation", Int::class.javaPrimitiveType)
            .apply { isAccessible = true }

        assertEquals(34, VERSION_DECODE_INFO.size)
        for (i in VERSION_DECODE_INFO.indices) {
            val expectedVersion = i + 7
            val exactCode = VERSION_DECODE_INFO[i]

            val pureExact = assertNotNull(QrVersion.decodeVersionInformation(exactCode), "exact v$expectedVersion")
            val zxingExact = zxingDecode.invoke(null, exactCode) as Version
            assertEquals(expectedVersion, pureExact.versionNumber, "exact v$expectedVersion")
            assertEquals(zxingExact.getVersionNumber(), pureExact.versionNumber, "exact parity v$expectedVersion")

            for (bit in 0 until 18) {
                val flipped = exactCode xor (1 shl bit)
                val pureFlipped = assertNotNull(
                    QrVersion.decodeVersionInformation(flipped),
                    "v$expectedVersion flipped bit $bit",
                )
                val zxingFlipped = zxingDecode.invoke(null, flipped) as Version
                assertEquals(expectedVersion, pureFlipped.versionNumber, "v$expectedVersion flipped bit $bit")
                assertEquals(
                    zxingFlipped.getVersionNumber(),
                    pureFlipped.versionNumber,
                    "parity v$expectedVersion flipped bit $bit",
                )
            }
        }
    }

    private companion object {
        val VERSION_DECODE_INFO = intArrayOf(
            0x07C94, 0x085BC, 0x09A99, 0x0A4D3, 0x0BBF6,
            0x0C762, 0x0D847, 0x0E60D, 0x0F928, 0x10B78,
            0x1145D, 0x12A17, 0x13532, 0x149A6, 0x15683,
            0x168C9, 0x177EC, 0x18EC4, 0x191E1, 0x1AFAB,
            0x1B08E, 0x1CC1A, 0x1D33F, 0x1ED75, 0x1F250,
            0x209D5, 0x216F0, 0x228BA, 0x2379F, 0x24B0B,
            0x2542E, 0x26A64, 0x27541, 0x28C69,
        )
    }
}
