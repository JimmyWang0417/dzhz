package com.xjtu.toolbox.platform.qr

/** 版本表与纠错等级/模式—— zxing 3.5.4 `com.google.zxing.qrcode.decoder` 的 `Version`（含`ECBlocks` / `ECB`）/ `ErrorCorrectionLevel` / `Mode` 的移植。 */
internal class QrVersion(
    val versionNumber: Int,
    val alignmentPatternCenters: IntArray,
    vararg val ecBlocks: QrEcBlocks,
) {

    /** 与 zxing 一样从 [ecBlocks] 的第一级算出来（四级的总码字数相同）。 */
    val totalCodewords: Int = run {
        var total = 0
        val ecCodewords = ecBlocks[0].ecCodewordsPerBlock
        for (ecBlock in ecBlocks[0].ecBlocks) {
            total += ecBlock.count * (ecBlock.dataCodewords + ecCodewords)
        }
        total
    }

    val dimensionForVersion: Int get() = 17 + 4 * versionNumber

    fun ecBlocksForLevel(ecLevel: QrErrorCorrectionLevel): QrEcBlocks = ecBlocks[ecLevel.ordinal]

    /** 数据码字数 = 总码字数 − 纠错码字数。 */
    fun numDataCodewords(ecLevel: QrErrorCorrectionLevel): Int =
        totalCodewords - ecBlocksForLevel(ecLevel).totalEcCodewords

    /** 功能图案（定位/校正/时序/格式/版本信息占掉的那些格子）—— `BitMatrixParser` 读数据时跳过它们。 */
    fun buildFunctionPattern(): QrBitMatrix {
        val dimension = dimensionForVersion
        val bitMatrix = QrBitMatrix(dimension, dimension)
        // 左上定位图案 + 分隔带 + 格式信息
        bitMatrix.setRegion(0, 0, 9, 9)
        // 右上定位图案 + 分隔带 + 格式信息
        bitMatrix.setRegion(dimension - 8, 0, 8, 9)
        // 左下定位图案 + 分隔带 + 格式信息
        bitMatrix.setRegion(0, dimension - 8, 9, 8)
        // 校正图案
        val max = alignmentPatternCenters.size
        for (x in 0 until max) {
            val i = alignmentPatternCenters[x] - 2
            for (y in 0 until max) {
                if ((x != 0 || (y != 0 && y != max - 1)) && (x != max - 1 || y != 0)) {
                    bitMatrix.setRegion(alignmentPatternCenters[y] - 2, i, 5, 5)
                }
                // 三个定位图案附近没有校正图案
            }
        }
        // 竖直时序图案
        bitMatrix.setRegion(6, 9, 1, dimension - 17)
        // 水平时序图案
        bitMatrix.setRegion(9, 6, dimension - 17, 1)
        if (versionNumber > 6) {
            // 版本信息：右上
            bitMatrix.setRegion(dimension - 11, 0, 3, 6)
            // 版本信息：左下
            bitMatrix.setRegion(0, dimension - 11, 6, 3)
        }
        return bitMatrix
    }

    companion object {

        /** 版本 7..40 的版本信息码（BCH(18,6)，多项式 `0x1f25`）。 */
        private fun versionDecodeInfo(version: Int): Int {
            val shifted = version shl 12
            var d = shifted
            for (b in 5 downTo 0) {
                val bit = d ushr b + 12
                if (bit and 1 != 0) {
                    val mask = 0x1f25 shl b
                    d = d xor mask
                }
            }
            return shifted or d
        }

        /**
         * 版本 1..40 的紧凑定义：`校正图案中心|L|M|Q|H`。
         * 每档纠错参数为 `每块纠错字数,块数1,数据字数1[,块数2]`（第二组数据字数恒为 `数据字数1 + 1`）。
         */
        private val VERSIONS: Array<QrVersion> = arrayOf(
            "|7,1,19|10,1,16|13,1,13|17,1,9", // v1
            "6,18|10,1,34|16,1,28|22,1,22|28,1,16", // v2
            "6,22|15,1,55|26,1,44|18,2,17|22,2,13", // v3
            "6,26|20,1,80|18,2,32|26,2,24|16,4,9", // v4
            "6,30|26,1,108|24,2,43|18,2,15,2|22,2,11,2", // v5
            "6,34|18,2,68|16,4,27|24,4,19|28,4,15", // v6
            "6,22,38|20,2,78|18,4,31|18,2,14,4|26,4,13,1", // v7
            "6,24,42|24,2,97|22,2,38,2|22,4,18,2|26,4,14,2", // v8
            "6,26,46|30,2,116|22,3,36,2|20,4,16,4|24,4,12,4", // v9
            "6,28,50|18,2,68,2|26,4,43,1|24,6,19,2|28,6,15,2", // v10
            "6,30,54|20,4,81|30,1,50,4|28,4,22,4|24,3,12,8", // v11
            "6,32,58|24,2,92,2|22,6,36,2|26,4,20,6|28,7,14,4", // v12
            "6,34,62|26,4,107|22,8,37,1|24,8,20,4|22,12,11,4", // v13
            "6,26,46,66|30,3,115,1|24,4,40,5|20,11,16,5|24,11,12,5", // v14
            "6,26,48,70|22,5,87,1|24,5,41,5|30,5,24,7|24,11,12,7", // v15
            "6,26,50,74|24,5,98,1|28,7,45,3|24,15,19,2|30,3,15,13", // v16
            "6,30,54,78|28,1,107,5|28,10,46,1|28,1,22,15|28,2,14,17", // v17
            "6,30,56,82|30,5,120,1|26,9,43,4|28,17,22,1|28,2,14,19", // v18
            "6,30,58,86|28,3,113,4|26,3,44,11|26,17,21,4|26,9,13,16", // v19
            "6,34,62,90|28,3,107,5|26,3,41,13|30,15,24,5|28,15,15,10", // v20
            "6,28,50,72,94|28,4,116,4|26,17,42|28,17,22,6|30,19,16,6", // v21
            "6,26,50,74,98|28,2,111,7|28,17,46|30,7,24,16|24,34,13", // v22
            "6,30,54,78,102|30,4,121,5|28,4,47,14|30,11,24,14|30,16,15,14", // v23
            "6,28,54,80,106|30,6,117,4|28,6,45,14|30,11,24,16|30,30,16,2", // v24
            "6,32,58,84,110|26,8,106,4|28,8,47,13|30,7,24,22|30,22,15,13", // v25
            "6,30,58,86,114|28,10,114,2|28,19,46,4|28,28,22,6|30,33,16,4", // v26
            "6,34,62,90,118|30,8,122,4|28,22,45,3|30,8,23,26|30,12,15,28", // v27
            "6,26,50,74,98,122|30,3,117,10|28,3,45,23|30,4,24,31|30,11,15,31", // v28
            "6,30,54,78,102,126|30,7,116,7|28,21,45,7|30,1,23,37|30,19,15,26", // v29
            "6,26,52,78,104,130|30,5,115,10|28,19,47,10|30,15,24,25|30,23,15,25", // v30
            "6,30,56,82,108,134|30,13,115,3|28,2,46,29|30,42,24,1|30,23,15,28", // v31
            "6,34,60,86,112,138|30,17,115|28,10,46,23|30,10,24,35|30,19,15,35", // v32
            "6,30,58,86,114,142|30,17,115,1|28,14,46,21|30,29,24,19|30,11,15,46", // v33
            "6,34,62,90,118,146|30,13,115,6|28,14,46,23|30,44,24,7|30,59,16,1", // v34
            "6,30,54,78,102,126,150|30,12,121,7|28,12,47,26|30,39,24,14|30,22,15,41", // v35
            "6,24,50,76,102,128,154|30,6,121,14|28,6,47,34|30,46,24,10|30,2,15,64", // v36
            "6,28,54,80,106,132,158|30,17,122,4|28,29,46,14|30,49,24,10|30,24,15,46", // v37
            "6,32,58,84,110,136,162|30,4,122,18|28,13,46,32|30,48,24,14|30,42,15,32", // v38
            "6,26,54,82,110,138,166|30,20,117,4|28,40,47,7|30,43,24,22|30,10,15,67", // v39
            "6,30,58,86,114,142,170|30,19,118,6|28,18,47,31|30,34,24,34|30,20,15,61", // v40
        ).let { rows ->
            Array(rows.size) { index ->
                val parts = rows[index].split('|')
                val centers = if (parts[0].isEmpty()) {
                    IntArray(0)
                } else {
                    parts[0].split(',').map { it.toInt() }.toIntArray()
                }
                val ecBlocks = Array(4) { level ->
                    val nums = parts[level + 1].split(',').map { it.toInt() }
                    if (nums.size == 3) {
                        QrEcBlocks(nums[0], QrEcb(nums[1], nums[2]))
                    } else {
                        QrEcBlocks(nums[0], QrEcb(nums[1], nums[2]), QrEcb(nums[3], nums[2] + 1))
                    }
                }
                QrVersion(index + 1, centers, *ecBlocks)
            }
        }

        val all: List<QrVersion> = VERSIONS.asList()

        fun getVersionForNumber(versionNumber: Int): QrVersion {
            require(versionNumber in 1..40)
            return VERSIONS[versionNumber - 1]
        }

        /** 从「一边有多少个模块」反推一个**临时**版本（格式/版本信息读出来之前先用它算维度）。 */
        fun getProvisionalVersionForDimension(dimension: Int): QrVersion {
            if (dimension % 4 != 1) throw QrFormatException()
            return try {
                getVersionForNumber((dimension - 17) / 4)
            } catch (_: IllegalArgumentException) {
                throw QrFormatException()
            }
        }

        /** 版本信息那 18 位 → 版本；容 3 位错（两个版本信息码之间的汉明距离至少是 8）。 */
        fun decodeVersionInformation(versionBits: Int): QrVersion? {
            var bestDifference = Int.MAX_VALUE
            var bestVersion = 0
            for (version in 7..40) {
                val targetVersion = versionDecodeInfo(version)
                // 正好相等就收工
                if (targetVersion == versionBits) return getVersionForNumber(version)
                val bitsDifference = QrFormatInformation.numBitsDiffering(versionBits, targetVersion)
                if (bitsDifference < bestDifference) {
                    bestVersion = version
                    bestDifference = bitsDifference
                }
            }
            if (bestDifference <= 3) return getVersionForNumber(bestVersion)
            // 没有足够接近的就说不知道
            return null
        }
    }
}

/** 一个版本在某一个纠错等级下的块划分。 */
internal class QrEcBlocks(val ecCodewordsPerBlock: Int, vararg val ecBlocks: QrEcb) {

    val numBlocks: Int get() = ecBlocks.sumOf { it.count }

    val totalEcCodewords: Int get() = ecCodewordsPerBlock * numBlocks
}

/** 一组「若干个同样大小的块」。 */
internal class QrEcb(val count: Int, val dataCodewords: Int)

/** 纠错等级。 */
internal enum class QrErrorCorrectionLevel(val bits: Int) {
    L(0x01),
    M(0x00),
    Q(0x03),
    H(0x02);

    companion object {

        private val FOR_BITS = arrayOf(M, L, H, Q)

        fun forBits(bits: Int): QrErrorCorrectionLevel {
            require(bits in FOR_BITS.indices)
            return FOR_BITS[bits]
        }
    }
}

/** 分段模式（`Mode`）。 */
internal enum class QrMode(private val characterCountBitsForVersions: IntArray, val bits: Int) {
    /** 其实不算一种模式 */
    TERMINATOR(intArrayOf(0, 0, 0), 0x00),
    NUMERIC(intArrayOf(10, 12, 14), 0x01),
    ALPHANUMERIC(intArrayOf(9, 11, 13), 0x02),
    /** 本实现不支持 */
    STRUCTURED_APPEND(intArrayOf(0, 0, 0), 0x03),
    BYTE(intArrayOf(8, 16, 16), 0x04),
    /** 字符数那三档对它不适用 */
    ECI(intArrayOf(0, 0, 0), 0x07),
    KANJI(intArrayOf(8, 10, 12), 0x08),
    FNC1_FIRST_POSITION(intArrayOf(0, 0, 0), 0x05),
    FNC1_SECOND_POSITION(intArrayOf(0, 0, 0), 0x09),
    /** GBT 18284-2000 里定义的，国外未必支持 */
    HANZI(intArrayOf(8, 10, 12), 0x0D),
    ;

    fun characterCountBits(version: QrVersion): Int {
        val number = version.versionNumber
        val offset = when {
            number <= 9 -> 0
            number <= 26 -> 1
            else -> 2
        }
        return characterCountBitsForVersions[offset]
    }

    companion object {

        fun forBits(bits: Int): QrMode = when (bits) {
            0x0 -> TERMINATOR
            0x1 -> NUMERIC
            0x2 -> ALPHANUMERIC
            0x3 -> STRUCTURED_APPEND
            0x4 -> BYTE
            0x5 -> FNC1_FIRST_POSITION
            0x7 -> ECI
            0x8 -> KANJI
            0x9 -> FNC1_SECOND_POSITION
            // 0xD 见 GBT 18284-2000
            0xD -> HANZI
            else -> throw IllegalArgumentException("认不出的模式：$bits")
        }
    }
}
