package com.xjtu.toolbox.platform

/** Code128 条形码的纯 Kotlin 编码器，与 zxing actual 编出逐模块相同的条纹阵列。 */
internal object Code128Codec {

    private const val CODE_START_A = 103
    private const val CODE_START_B = 104
    private const val CODE_START_C = 105
    private const val CODE_CODE_A = 101
    private const val CODE_CODE_B = 100
    private const val CODE_CODE_C = 99
    private const val CODE_STOP = 106

    /** 输入里用来表示控制字符的四个占位符（zxing 的 `ESCAPE_FNC_1`..`4`）。 */
    private const val ESCAPE_FNC_1 = '\u00f1'
    private const val ESCAPE_FNC_2 = '\u00f2'
    private const val ESCAPE_FNC_3 = '\u00f3'
    private const val ESCAPE_FNC_4 = '\u00f4'

    private const val CODE_FNC_1 = 102
    private const val CODE_FNC_2 = 97
    private const val CODE_FNC_3 = 96
    private const val CODE_FNC_4_A = 101
    private const val CODE_FNC_4_B = 100

    /** zxing 的 `Code128Reader.CODE_PATTERNS`：106 组 × 6 位 + 停止符 7 位，每位是条/空的模块数（'1'..'4'）。 */
    private val CODE_PATTERNS: Array<IntArray> = run {
        val packed =
            "212222222122222221121223121322131222122213122312132212221213" +
                "221312231212112232122132122231113222123122123221223211221132" +
                "221231213212223112312131311222321122321221312212322112322211" +
                "212123212321232121111323131123131321112313132113132311211313" +
                "231113231311112133112331132131113123113321133121313121211331" +
                "231131213113213311213131311123311321331121312113312311332111" +
                "314111221411431111111224111422121124121421141122141221112214" +
                "112412122114122411142112142211241211221114413111241112134111" +
                "111242121142121241114212124112124211411212421112421211212141" +
                "214121412121111143111341131141114113114311411113411311113141" +
                "1141313111414111312114122112142112322331112"
        Array(CODE_STOP + 1) { i ->
            val offset = i * 6
            val len = if (i < CODE_STOP) 6 else 7
            IntArray(len) { j -> packed[offset + j] - '0' }
        }
    }

    /** 把一段文本编成 Code128 的条纹阵列（宽度 = 模块数，高度 1；静默区已经含在里面）。 */
    fun encode(text: String): CodeMatrix? = runCatching { render(encodeModules(text)) }.getOrNull()

    /** zxing 的 `Code128Writer.encodeFast`：边挑码集边攒图案，返回一条 [BooleanArray] 模块串。 */
    private fun encodeModules(contents: String): BooleanArray {
        require(contents.isNotEmpty()) { "空内容" }
        for (c in contents) {
            // 四个 FNC 占位符是允许的，其余 ASCII 127 以上的字符这条缝编不了
            //（zxing 的原话：没有完整的 Latin-1 字符集支持，做不了移位与手工换集）。
            if (c !in ESCAPE_FNC_1..ESCAPE_FNC_4 && c.code > 127) {
                throw IllegalArgumentException("输入里有非 ASCII 字符：${c.code}")
            }
        }

        val length = contents.length
        val patterns = ArrayList<IntArray>()
        var checkSum = 0
        var checkWeight = 1
        var codeSet = 0
        var position = 0

        while (position < length) {
            val newCodeSet = chooseCode(contents, position, codeSet)

            val patternIndex: Int
            if (newCodeSet == codeSet) {
                when (contents[position]) {
                    ESCAPE_FNC_1 -> patternIndex = CODE_FNC_1
                    ESCAPE_FNC_2 -> patternIndex = CODE_FNC_2
                    ESCAPE_FNC_3 -> patternIndex = CODE_FNC_3
                    ESCAPE_FNC_4 -> patternIndex = if (codeSet == CODE_CODE_A) CODE_FNC_4_A else CODE_FNC_4_B
                    else -> when (codeSet) {
                        CODE_CODE_A -> {
                            var index = contents[position].code - ' '.code
                            // 空格以下的字符在图案表里排在 '_' 之后
                            if (index < 0) index += '`'.code
                            patternIndex = index
                        }
                        CODE_CODE_B -> patternIndex = contents[position].code - ' '.code
                        else -> {
                            // code C 一次编两个数字
                            require(position + 1 != length) { "数字编码的字符数不对（code C 要成对）" }
                            patternIndex = contents.substring(position, position + 2).toInt()
                            position++
                        }
                    }
                }
                position++
            } else {
                patternIndex = if (codeSet == 0) {
                    // 还没有码集：写起始符
                    when (newCodeSet) {
                        CODE_CODE_A -> CODE_START_A
                        CODE_CODE_B -> CODE_START_B
                        else -> CODE_START_C
                    }
                } else {
                    // 已经有码集：写切换符
                    newCodeSet
                }
                codeSet = newCodeSet
            }

            patterns.add(CODE_PATTERNS[patternIndex])

            checkSum += patternIndex * checkWeight
            if (position != 0) checkWeight++
        }
        return produceResult(patterns, checkSum)
    }

    /** zxing 的 `Code128Writer.produceResult`：补校验位与停止符，再摊成模块串。 */
    private fun produceResult(patterns: MutableList<IntArray>, checkSum: Int): BooleanArray {
        val sum = checkSum % 103
        patterns.add(CODE_PATTERNS[sum])
        patterns.add(CODE_PATTERNS[CODE_STOP])

        var codeWidth = 0
        for (pattern in patterns) for (width in pattern) codeWidth += width

        val result = BooleanArray(codeWidth)
        var pos = 0
        for (pattern in patterns) {
            // 每张图案都从黑开始、逐段翻色（zxing 的 `appendPattern`，startColor=true）
            var color = true
            for (len in pattern) {
                for (j in 0 until len) result[pos++] = color
                color = !color
            }
        }
        return result
    }

    private enum class CType { UNCODABLE, ONE_DIGIT, TWO_DIGITS, FNC_1 }

    /** zxing 的 `Code128Writer.findCType`：从 [start] 往后看两个字符属于哪一档。 */
    private fun findCType(value: String, start: Int): CType {
        val last = value.length
        if (start >= last) return CType.UNCODABLE
        var c = value[start]
        if (c == ESCAPE_FNC_1) return CType.FNC_1
        if (c < '0' || c > '9') return CType.UNCODABLE
        if (start + 1 >= last) return CType.ONE_DIGIT
        c = value[start + 1]
        if (c < '0' || c > '9') return CType.ONE_DIGIT
        return CType.TWO_DIGITS
    }

    /** zxing 的 `Code128Writer.chooseCode`：这一格该用哪个码集（A / B / C）。 */
    private fun chooseCode(value: String, start: Int, oldCode: Int): Int {
        var lookahead = findCType(value, start)
        if (lookahead == CType.ONE_DIGIT) {
            return if (oldCode == CODE_CODE_A) CODE_CODE_A else CODE_CODE_B
        }
        if (lookahead == CType.UNCODABLE) {
            if (start < value.length) {
                val c = value[start]
                if (c < ' ' ||
                    (oldCode == CODE_CODE_A && (c < '`' || (c >= ESCAPE_FNC_1 && c <= ESCAPE_FNC_4)))
                ) {
                    // A 集还能接下去（ASCII 0..95 与 FNC1..FNC4）
                    return CODE_CODE_A
                }
            }
            return CODE_CODE_B
        }
        if (oldCode == CODE_CODE_A && lookahead == CType.FNC_1) return CODE_CODE_A
        if (oldCode == CODE_CODE_C) return CODE_CODE_C
        if (oldCode == CODE_CODE_B) {
            if (lookahead == CType.FNC_1) return CODE_CODE_B
            // 连着两个数字：看后面是什么再决定换不换集
            lookahead = findCType(value, start + 2)
            if (lookahead == CType.UNCODABLE || lookahead == CType.ONE_DIGIT) return CODE_CODE_B
            if (lookahead == CType.FNC_1) {
                lookahead = findCType(value, start + 3)
                return if (lookahead == CType.TWO_DIGITS) CODE_CODE_C else CODE_CODE_B
            }
            // 到这里至少有 4 个连续数字：看是「现在就换」还是「下一轮再换」
            var index = start + 4
            while (findCType(value, index).also { lookahead = it } == CType.TWO_DIGITS) index += 2
            if (lookahead == CType.ONE_DIGIT) return CODE_CODE_B // 奇数个数字：晚一步换
            return CODE_CODE_C // 偶数个数字：现在就换
        }
        // 这里 oldCode == 0：选起始码集
        if (lookahead == CType.FNC_1) lookahead = findCType(value, start + 1)
        return if (lookahead == CType.TWO_DIGITS) CODE_CODE_C else CODE_CODE_B
    }

    /** zxing 的 `renderResult(code, width=0, height=1, sidesMargin=10)`：每侧 5 个模块的静默区，高度 1。 */
    private fun render(modules: BooleanArray): CodeMatrix {
        val sidesMargin = 10
        val inputWidth = modules.size
        val fullWidth = inputWidth + sidesMargin
        val outputWidth = maxOf(0, fullWidth)
        val outputHeight = maxOf(1, 1)

        val multiple = outputWidth / fullWidth
        val leftPadding = (outputWidth - inputWidth * multiple) / 2

        val bits = BooleanArray(outputWidth * outputHeight)
        for (inputX in 0 until inputWidth) {
            if (!modules[inputX]) continue
            val start = leftPadding + inputX * multiple
            for (x in start until start + multiple) {
                for (y in 0 until outputHeight) bits[y * outputWidth + x] = true
            }
        }
        return CodeMatrix(outputWidth, outputHeight, bits)
    }
}
