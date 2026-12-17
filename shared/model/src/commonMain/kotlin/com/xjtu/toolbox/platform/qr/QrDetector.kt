package com.xjtu.toolbox.platform.qr

/** 三个定位图案与一个校正图案。 */
internal open class QrResultPoint(val x: Float, val y: Float) {

    override fun toString(): String = "($x,$y)"

    companion object {

        /** 把三个定位图案排成 A（顶上那个）、B（直角）、C（另一个）。 */
        fun orderBestPatterns(patterns: Array<QrResultPoint>) {
            // 先量三个点两两之间的距离
            val zeroOneDistance = distance(patterns[0], patterns[1])
            val oneTwoDistance = distance(patterns[1], patterns[2])
            val zeroTwoDistance = distance(patterns[0], patterns[2])
            val pointA: QrResultPoint
            val pointB: QrResultPoint
            val pointC: QrResultPoint
            // 离另外两个最近的那个是 B；A 与 C 先猜
            if (oneTwoDistance >= zeroOneDistance && oneTwoDistance >= zeroTwoDistance) {
                pointB = patterns[0]
                pointA = patterns[1]
                pointC = patterns[2]
            } else if (zeroTwoDistance >= oneTwoDistance && zeroTwoDistance >= zeroOneDistance) {
                pointB = patterns[1]
                pointA = patterns[0]
                pointC = patterns[2]
            } else {
                pointB = patterns[2]
                pointA = patterns[0]
                pointC = patterns[1]
            }
            // 用叉积判断 A 与 C 有没有弄反：问的是 BC × BA 的 z 分量是不是正的，
            // 那正是我们要的 A、B、C 排列。负的话就是反了，把 A 与 C 换一下。
            if (crossProductZ(pointA, pointB, pointC) < 0.0f) {
                val temp = pointA
                val a = pointC
                patterns[0] = a
                patterns[1] = pointB
                patterns[2] = temp
            } else {
                patterns[0] = pointA
                patterns[1] = pointB
                patterns[2] = pointC
            }
        }

        fun distance(pattern1: QrResultPoint, pattern2: QrResultPoint): Float =
            QrMath.distance(pattern1.x, pattern1.y, pattern2.x, pattern2.y)

        private fun crossProductZ(pointA: QrResultPoint, pointB: QrResultPoint, pointC: QrResultPoint): Float {
            val bX = pointB.x
            val bY = pointB.y
            return ((pointC.x - bX) * (pointA.y - bY)) - ((pointC.y - bY) * (pointA.x - bX))
        }
    }
}

/** 一个候选/确认的定位图案。见 [QrResultPoint] 的对照表。 */
internal class QrFinderPattern(
    posX: Float,
    posY: Float,
    val estimatedModuleSize: Float,
    val count: Int = 1,
) : QrResultPoint(posX, posY) {

    /** 位置与模块大小都差不多 ⇒ 是同一个定位图案（`count` 就是它被看到几次）。 */
    fun aboutEquals(moduleSize: Float, i: Float, j: Float): Boolean {
        if (kotlin.math.abs(i - y) <= moduleSize && kotlin.math.abs(j - x) <= moduleSize) {
            val moduleSizeDiff = kotlin.math.abs(moduleSize - estimatedModuleSize)
            return moduleSizeDiff <= 1.0f || moduleSizeDiff <= estimatedModuleSize
        }
        return false
    }

    /** 把这次的观察与已有那个合并（按 `count` 加权平均）。 */
    fun combineEstimate(i: Float, j: Float, newModuleSize: Float): QrFinderPattern {
        val combinedCount = count + 1
        val combinedX = (count * x + j) / combinedCount
        val combinedY = (count * y + i) / combinedCount
        val combinedModuleSize = (count * estimatedModuleSize + newModuleSize) / combinedCount
        return QrFinderPattern(combinedX, combinedY, combinedModuleSize, combinedCount)
    }
}

/** 三个定位图案，且已经排好序（下标 0/1/2 = 左下/左上/右上）。 */
internal class QrFinderPatternInfo(patternCenters: Array<QrResultPoint>) {

    val bottomLeft: QrResultPoint = patternCenters[0]
    val topLeft: QrResultPoint = patternCenters[1]
    val topRight: QrResultPoint = patternCenters[2]
}

/** 一个候选/确认的校正图案。见 [QrResultPoint] 的对照表。 */
internal class QrAlignmentPattern(
    posX: Float,
    posY: Float,
    val estimatedModuleSize: Float,
) : QrResultPoint(posX, posY) {

    fun aboutEquals(moduleSize: Float, i: Float, j: Float): Boolean {
        if (kotlin.math.abs(i - y) <= moduleSize && kotlin.math.abs(j - x) <= moduleSize) {
            val moduleSizeDiff = kotlin.math.abs(moduleSize - estimatedModuleSize)
            return moduleSizeDiff <= 1.0f || moduleSizeDiff <= estimatedModuleSize
        }
        return false
    }

    fun combineEstimate(i: Float, j: Float, newModuleSize: Float): QrAlignmentPattern {
        val combinedX = (x + j) / 2.0f
        val combinedY = (y + i) / 2.0f
        val combinedModuleSize = (estimatedModuleSize + newModuleSize) / 2.0f
        return QrAlignmentPattern(combinedX, combinedY, combinedModuleSize)
    }
}

/** 在一行一行的黑白游程里找那三个定位图案（1:1:3:1:1）—— zxing 3.5.4 的`FinderPatternFinder` 的移植。 */
internal class QrFinderPatternFinder(private val image: QrBitMatrix) {

    private val possibleCenters = mutableListOf<QrFinderPattern>()

    /** 缺一角时 find 会失败，剩下两角仍可用于桌贴定位块修复。 */
    fun candidates(): List<QrFinderPattern> {
        try {
            find(tryHarder = true)
        } catch (_: QrNotFoundException) {
            // Preserve the partial scan.
        }
        return possibleCenters
    }
    private var hasSkipped = false
    private val crossCheckStateCount = IntArray(5)

    // 扫描进度：当前行、行步长、是否已收工
    private var row = 0
    private var iSkip = 0
    private var done = false

    fun find(tryHarder: Boolean): QrFinderPatternInfo {
        val maxI = image.height
        iSkip = 3 * maxI / (4 * MAX_MODULES)
        if (iSkip < MIN_SKIP || tryHarder) iSkip = MIN_SKIP

        val stateCount = IntArray(5)
        row = iSkip - 1
        while (row < maxI && !done) {
            scanRow(stateCount)
            row += iSkip
        }
        val patternInfo = selectBestPatterns()
        QrResultPoint.orderBestPatterns(patternInfo)
        return QrFinderPatternInfo(patternInfo)
    }

    /** 读第 [row] 行的黑/白游程，凑出 1:1:3:1:1 就去验它是不是中心。 */
    private fun scanRow(stateCount: IntArray) {
        val maxJ = image.width
        doClearCounts(stateCount)
        var currentState = 0
        var j = 0
        while (j < maxJ) {
            if (image.get(j, row)) {
                // 黑像素
                if (currentState and 1 == 1) currentState++ // 刚才在数白
                stateCount[currentState]++
            } else if (currentState and 1 == 1) {
                // 白像素，刚才也在数白
                stateCount[currentState]++
            } else if (currentState != 4) {
                stateCount[++currentState]++
            } else if (foundPatternCross(stateCount) && handlePossibleCenter(stateCount, row, j)) {
                // 中了
                j = skipAfterConfirmed(stateCount, j, maxJ)
                // 清干净重新找
                currentState = 0
                doClearCounts(stateCount)
            } else {
                // 不是，游程往回挪两格
                doShiftCounts2(stateCount)
                currentState = 3
            }
            j++
        }
        if (foundPatternCross(stateCount) && handlePossibleCenter(stateCount, row, maxJ)) {
            iSkip = stateCount[0]
            if (hasSkipped) done = haveMultiplyConfirmedCenters()
        }
    }

    /** 刚确认了一个中心：改成隔行看，够条件就收工或往下跳行；返回这一行接着看的列。 */
    private fun skipAfterConfirmed(stateCount: IntArray, j: Int, maxJ: Int): Int {
        // 每行都看太贵，识别率也没好到哪去
        iSkip = 2
        if (hasSkipped) {
            done = haveMultiplyConfirmedCenters()
            return j
        }
        val rowSkip = findRowSkip()
        if (rowSkip <= stateCount[2]) return j
        row += rowSkip - stateCount[2] - iSkip
        return maxJ - 1
    }

    private fun doClearCounts(counts: IntArray) {
        counts.fill(0)
    }

    private fun doShiftCounts2(stateCount: IntArray) {
        stateCount[0] = stateCount[2]
        stateCount[1] = stateCount[3]
        stateCount[2] = stateCount[4]
        stateCount[3] = 1
        stateCount[4] = 0
    }

    private fun centerFromEnd(stateCount: IntArray, end: Int): Float =
        end - stateCount[4] - stateCount[3] - stateCount[2] / 2.0f

    /** 这一段游程像不像 1:1:3:1:1（容 50% 的偏差）。 */
    private fun foundPatternCross(stateCount: IntArray): Boolean {
        var totalModuleSize = 0
        for (i in 0 until 5) {
            val count = stateCount[i]
            if (count == 0) return false
            totalModuleSize += count
        }
        if (totalModuleSize < 7) return false
        val moduleSize = totalModuleSize / 7.0f
        val maxVariance = moduleSize / 2.0f
        return kotlin.math.abs(moduleSize - stateCount[0]) < maxVariance &&
                kotlin.math.abs(moduleSize - stateCount[1]) < maxVariance &&
                kotlin.math.abs(3.0f * moduleSize - stateCount[2]) < 3 * maxVariance &&
                kotlin.math.abs(moduleSize - stateCount[3]) < maxVariance &&
                kotlin.math.abs(moduleSize - stateCount[4]) < maxVariance
    }

    /** 对角方向的那一版（容 75% 的偏差 —— 透视之下对角线本来就更容易歪）。 */
    private fun foundPatternDiagonal(stateCount: IntArray): Boolean {
        var totalModuleSize = 0
        for (i in 0 until 5) {
            val count = stateCount[i]
            if (count == 0) return false
            totalModuleSize += count
        }
        if (totalModuleSize < 7) return false
        val moduleSize = totalModuleSize / 7.0f
        val maxVariance = moduleSize / 1.333f
        return kotlin.math.abs(moduleSize - stateCount[0]) < maxVariance &&
                kotlin.math.abs(moduleSize - stateCount[1]) < maxVariance &&
                kotlin.math.abs(3.0f * moduleSize - stateCount[2]) < 3 * maxVariance &&
                kotlin.math.abs(moduleSize - stateCount[3]) < maxVariance &&
                kotlin.math.abs(moduleSize - stateCount[4]) < maxVariance
    }

    private fun getCrossCheckStateCount(): IntArray {
        doClearCounts(crossCheckStateCount)
        return crossCheckStateCount
    }

    /** 从候选中心往左上/右下各走一趟，看那三段是不是也成 1:1:3:1:1。 */
    private fun crossCheckDiagonal(centerI: Int, centerJ: Int): Boolean {
        val stateCount = getCrossCheckStateCount()
        // 从中心往左上数：中间那块黑、白的那一圈、外圈的黑
        var o = countRun(0, -1, stateCount, 2) { diagonalIs(true, centerI, centerJ, it) }
        if (stateCount[2] == 0) return false
        o = countRun(o, -1, stateCount, 1) { diagonalIs(false, centerI, centerJ, it) }
        if (stateCount[1] == 0) return false
        countRun(o, -1, stateCount, 0) { diagonalIs(true, centerI, centerJ, it) }
        if (stateCount[0] == 0) return false
        // 再从中心往右下数
        o = countRun(1, 1, stateCount, 2) { diagonalIs(true, centerI, centerJ, it) }
        o = countRun(o, 1, stateCount, 3) { diagonalIs(false, centerI, centerJ, it) }
        if (stateCount[3] == 0) return false
        countRun(o, 1, stateCount, 4) { diagonalIs(true, centerI, centerJ, it) }
        if (stateCount[4] == 0) return false
        return foundPatternDiagonal(stateCount)
    }

    /** 对角线上离中心 [offset] 的那个像素在画面里、且黑白与 [black] 一致。 */
    private fun diagonalIs(black: Boolean, centerI: Int, centerJ: Int, offset: Int): Boolean {
        val i = centerI + offset
        val j = centerJ + offset
        return i >= 0 && j >= 0 && i < image.height && j < image.width && image.get(j, i) == black
    }

    /** 竖直方向交叉验证；`maxCount` 是「每一段最多数多少个像素」。 */
    private fun crossCheckVertical(startI: Int, centerJ: Int, maxCount: Int, originalStateCountTotal: Int): Float =
        crossCheckLine(startI, image.height, maxCount, originalStateCountTotal, 2) { image.get(centerJ, it) }

    /** 水平方向交叉验证。 */
    private fun crossCheckHorizontal(startJ: Int, centerI: Int, maxCount: Int, originalStateCountTotal: Int): Float =
        crossCheckLine(startJ, image.width, maxCount, originalStateCountTotal, 1) { image.get(it, centerI) }

    /**
     * 沿一条线从 [start] 往两头数出五段游程，像 1:1:3:1:1 就返回中心位置，否则 NaN。
     * [black] 给出线上某个位置黑不黑，线长 [length]；五段总长与原来那一行的差超过它的 [slack]/5 也不算。
     */
    private inline fun crossCheckLine(
        start: Int, length: Int, maxCount: Int, originalStateCountTotal: Int, slack: Int, black: (Int) -> Boolean,
    ): Float {
        val stateCount = getCrossCheckStateCount()
        // 从中心往回数
        var p = countRun(start, -1, stateCount, 2) { it >= 0 && black(it) }
        if (p < 0) return Float.NaN
        p = countRun(p, -1, stateCount, 1, maxCount + 1) { it >= 0 && !black(it) }
        // 这一段已经太多模块、或者跑出画面了
        if (p < 0 || stateCount[1] > maxCount) return Float.NaN
        countRun(p, -1, stateCount, 0, maxCount + 1) { it >= 0 && black(it) }
        if (stateCount[0] > maxCount) return Float.NaN
        // 再从中心往前数
        p = countRun(start + 1, 1, stateCount, 2) { it < length && black(it) }
        if (p == length) return Float.NaN
        p = countRun(p, 1, stateCount, 3, maxCount) { it < length && !black(it) }
        if (p == length || stateCount[3] >= maxCount) return Float.NaN
        p = countRun(p, 1, stateCount, 4, maxCount) { it < length && black(it) }
        if (stateCount[4] >= maxCount) return Float.NaN
        val stateCountTotal = stateCount[0] + stateCount[1] + stateCount[2] + stateCount[3] + stateCount[4]
        if (5 * kotlin.math.abs(stateCountTotal - originalStateCountTotal) >= slack * originalStateCountTotal) {
            return Float.NaN
        }
        return if (foundPatternCross(stateCount)) centerFromEnd(stateCount, p) else Float.NaN
    }

    /** 一行里看到一段 1:1:3:1:1 ⇒ 上下左右各验一次；三个方向都过就把它记下来（同一个位置再看到就把 `count` 加一）。 */
    private fun handlePossibleCenter(stateCount: IntArray, i: Int, j: Int): Boolean {
        val stateCountTotal = stateCount[0] + stateCount[1] + stateCount[2] + stateCount[3] + stateCount[4]
        var centerJ = centerFromEnd(stateCount, j)
        val centerI = crossCheckVertical(i, centerJ.toInt(), stateCount[2], stateCountTotal)
        if (!centerI.isNaN()) {
            // 再横着验一遍
            centerJ = crossCheckHorizontal(centerJ.toInt(), centerI.toInt(), stateCount[2], stateCountTotal)
            if (!centerJ.isNaN() && crossCheckDiagonal(centerI.toInt(), centerJ.toInt())) {
                val estimatedModuleSize = stateCountTotal / 7.0f
                var found = false
                for (index in possibleCenters.indices) {
                    val center = possibleCenters[index]
                    // 找位置与模块大小都差不多的那个
                    if (center.aboutEquals(estimatedModuleSize, centerI, centerJ)) {
                        possibleCenters[index] = center.combineEstimate(centerI, centerJ, estimatedModuleSize)
                        found = true
                        break
                    }
                }
                if (!found) {
                    possibleCenters.add(QrFinderPattern(centerJ, centerI, estimatedModuleSize))
                }
                return true
            }
        }
        return false
    }

    /** 已经确认过两个中心之后，往下最多能跳多少行还不至于漏掉第三个：最坏情形就是那两个中心在 x/y 上的差之差。 */
    private fun findRowSkip(): Int {
        val max = possibleCenters.size
        if (max <= 1) return 0
        var firstConfirmedCenter: QrFinderPattern? = null
        for (center in possibleCenters) {
            if (center.count >= CENTER_QUORUM) {
                if (firstConfirmedCenter == null) {
                    firstConfirmedCenter = center
                } else {
                    // 已经有两个确认的中心了
                    hasSkipped = true
                    return (
                        kotlin.math.abs(firstConfirmedCenter.x - center.x) -
                            kotlin.math.abs(firstConfirmedCenter.y - center.y)
                        ).toInt() / 2
                }
            }
        }
        return 0
    }

    private fun haveMultiplyConfirmedCenters(): Boolean {
        var confirmedCount = 0
        var totalModuleSize = 0.0f
        val max = possibleCenters.size
        for (pattern in possibleCenters) {
            if (pattern.count >= CENTER_QUORUM) {
                confirmedCount++
                totalModuleSize += pattern.estimatedModuleSize
            }
        }
        if (confirmedCount < 3) return false
        // 好了，至少有三个确认的中心；但其中可能有一个是误报，那还得接着找。
        // 判据是「估出来的模块大小差得太散」：我们拍一个「偏离平均值的总和超过总估计值 5%」就算太散。
        val average = totalModuleSize / max
        var totalDeviation = 0.0f
        for (pattern in possibleCenters) {
            totalDeviation += kotlin.math.abs(pattern.estimatedModuleSize - average)
        }
        return totalDeviation <= 0.05f * totalModuleSize
    }

    private fun squaredDistance(a: QrResultPoint, b: QrResultPoint): Double {
        val x = (a.x - b.x).toDouble()
        val y = (a.y - b.y).toDouble()
        return x * x + y * y
    }

    /** 从候选里挑出最像「三个模块大小接近、又最接近等腰直角三角形」的那三个。 */
    private fun selectBestPatterns(): Array<QrResultPoint> {
        val startSize = possibleCenters.size
        if (startSize < 3) throw QrNotFoundException() // 定位图案不够
        possibleCenters.removeAll { it.count < CENTER_QUORUM }
        possibleCenters.sortBy { it.estimatedModuleSize }
        var distortion = Double.MAX_VALUE
        val bestPatterns = arrayOfNulls<QrResultPoint>(3)
        for (i in 0 until possibleCenters.size - 2) {
            val fpi = possibleCenters[i]
            val minModuleSize = fpi.estimatedModuleSize
            for (j in i + 1 until possibleCenters.size - 1) {
                val fpj = possibleCenters[j]
                val squares0 = squaredDistance(fpi, fpj)
                for (k in j + 1 until possibleCenters.size) {
                    val fpk = possibleCenters[k]
                    val maxModuleSize = fpk.estimatedModuleSize
                    if (maxModuleSize > minModuleSize * 1.4f) continue // 模块大小差太多
                    val d = rightIsoscelesDistortion(squares0, squaredDistance(fpj, fpk), squaredDistance(fpi, fpk))
                    if (d < distortion) {
                        distortion = d
                        bestPatterns[0] = fpi
                        bestPatterns[1] = fpj
                        bestPatterns[2] = fpk
                    }
                }
            }
        }
        if (distortion == Double.MAX_VALUE) throw QrNotFoundException()
        @Suppress("UNCHECKED_CAST")
        return bestPatterns as Array<QrResultPoint>
    }

    /** 三条边长的平方排成 a ≤ b ≤ c，|c − 2b| + |c − 2a| 越大越不像等腰直角三角形（zxing 的经验式）。 */
    private fun rightIsoscelesDistortion(x: Double, y: Double, z: Double): Double {
        val a = minOf(x, y, z)
        val b = maxOf(minOf(x, y), minOf(maxOf(x, y), z))
        val c = maxOf(x, y, z)
        return kotlin.math.abs(c - 2 * b) + kotlin.math.abs(c - 2 * a)
    }

    companion object {

        private const val CENTER_QUORUM = 2

        /** 一个模块 1 像素 × 中心 3 个模块宽 */
        private const val MIN_SKIP = 3

        /** 手机端支持到 20 版 */
        private const val MAX_MODULES = 97
    }
}

/** 在校正图案该在的地方附近找 1:1:1 的中心。 */
internal class QrAlignmentPatternFinder(
    private val image: QrBitMatrix,
    private val startX: Int,
    private val startY: Int,
    private val width: Int,
    private val height: Int,
    private val moduleSize: Float,
) {

    private val possibleCenters = mutableListOf<QrAlignmentPattern>()
    private val crossCheckStateCount = IntArray(3)

    fun find(): QrAlignmentPattern {
        val maxJ = startX + width
        val middleI = startY + (height / 2)
        // 我们在找黑/白/黑 的 1:1:1；这里数的是已经看到几段
        val stateCount = IntArray(3)
        for (iGen in 0 until height) {
            // 从中间往外搜
            val i = middleI + if (iGen and 0x01 == 0) (iGen + 1) / 2 else -((iGen + 1) / 2)
            scanRow(i, maxJ, stateCount)?.let { return it }
        }
        // 嗯，没看到有哪个被确认过两次。真要是猜过，就把第一个交出去。
        if (possibleCenters.isNotEmpty()) return possibleCenters[0]
        throw QrNotFoundException()
    }

    /** 扫第 [i] 行，碰到被确认过两次的中心就交出来。 */
    private fun scanRow(i: Int, maxJ: Int, stateCount: IntArray): QrAlignmentPattern? {
        stateCount.fill(0)
        var j = startX
        // 先把开头那些白像素烧掉：要是从一段白中间开始，那个长度没有意义 ——
        // 我们不知道它是不是往左还接着
        while (j < maxJ && !image.get(j, i)) j++
        var currentState = 0
        while (j < maxJ) {
            if (!image.get(j, i)) {
                // 白像素
                if (currentState == 1) currentState++
                stateCount[currentState]++
            } else if (currentState == 1) {
                // 刚才在数黑
                stateCount[1]++
            } else if (currentState == 2) {
                // 刚才在数白，中了？
                if (foundPatternCross(stateCount)) handlePossibleCenter(stateCount, i, j)?.let { return it }
                stateCount[0] = stateCount[2]
                stateCount[1] = 1
                stateCount[2] = 0
                currentState = 1
            } else {
                stateCount[++currentState]++
            }
            j++
        }
        return if (foundPatternCross(stateCount)) handlePossibleCenter(stateCount, i, maxJ) else null
    }

    private fun centerFromEnd(stateCount: IntArray, end: Int): Float =
        end - stateCount[2] - stateCount[1] / 2.0f

    private fun foundPatternCross(stateCount: IntArray): Boolean {
        val maxVariance = moduleSize / 2.0f
        for (i in 0 until 3) {
            if (kotlin.math.abs(moduleSize - stateCount[i]) >= maxVariance) return false
        }
        return true
    }

    private fun crossCheckVertical(startI: Int, centerJ: Int, maxCount: Int, originalStateCountTotal: Int): Float {
        val maxI = image.height
        val stateCount = crossCheckStateCount
        stateCount.fill(0)
        val cap = maxCount + 1
        // 从中心往上数
        var i = countRun(startI, -1, stateCount, 1, cap) { it >= 0 && image.get(centerJ, it) }
        // 这一段已经太多模块、或者跑出画面了
        if (i < 0 || stateCount[1] > maxCount) return Float.NaN
        countRun(i, -1, stateCount, 0, cap) { it >= 0 && !image.get(centerJ, it) }
        if (stateCount[0] > maxCount) return Float.NaN
        // 再从中心往下数
        i = countRun(startI + 1, 1, stateCount, 1, cap) { it < maxI && image.get(centerJ, it) }
        if (i == maxI || stateCount[1] > maxCount) return Float.NaN
        i = countRun(i, 1, stateCount, 2, cap) { it < maxI && !image.get(centerJ, it) }
        if (stateCount[2] > maxCount) return Float.NaN
        val stateCountTotal = stateCount[0] + stateCount[1] + stateCount[2]
        if (5 * kotlin.math.abs(stateCountTotal - originalStateCountTotal) >= 2 * originalStateCountTotal) {
            return Float.NaN
        }
        return if (foundPatternCross(stateCount)) centerFromEnd(stateCount, i) else Float.NaN
    }

    private fun handlePossibleCenter(stateCount: IntArray, i: Int, j: Int): QrAlignmentPattern? {
        val stateCountTotal = stateCount[0] + stateCount[1] + stateCount[2]
        val centerJ = centerFromEnd(stateCount, j)
        val centerI = crossCheckVertical(i, centerJ.toInt(), 2 * stateCount[1], stateCountTotal)
        if (!centerI.isNaN()) {
            val estimatedModuleSize = (stateCount[0] + stateCount[1] + stateCount[2]) / 3.0f
            for (center in possibleCenters) {
                // 找位置与模块大小都差不多的那个
                if (center.aboutEquals(estimatedModuleSize, centerI, centerJ)) {
                    return center.combineEstimate(centerI, centerJ, estimatedModuleSize)
                }
            }
            // 没见过，记下来
            val point = QrAlignmentPattern(centerJ, centerI, estimatedModuleSize)
            possibleCenters.add(point)
        }
        return null
    }
}

/** 定位 → 网格采样 —— zxing 3.5.4 的 `Detector` 的移植。 */
internal class QrDetector(private val image: QrBitMatrix) {

    fun detect(tryHarder: Boolean): QrDetectorResult {
        val finder = QrFinderPatternFinder(image)
        val info = finder.find(tryHarder)
        return processFinderPatternInfo(info)
    }

    private fun processFinderPatternInfo(info: QrFinderPatternInfo): QrDetectorResult {
        val topLeft = info.topLeft
        val topRight = info.topRight
        val bottomLeft = info.bottomLeft
        val moduleSize = calculateModuleSize(topLeft, topRight, bottomLeft)
        if (moduleSize < 1.0f) throw QrNotFoundException()
        val dimension = computeDimension(topLeft, topRight, bottomLeft, moduleSize)
        val provisionalVersion = QrVersion.getProvisionalVersionForDimension(dimension)
        val modulesBetweenFpCenters = provisionalVersion.dimensionForVersion - 7
        var alignmentPattern: QrAlignmentPattern? = null
        // 1 版以上都有校正图案
        if (provisionalVersion.alignmentPatternCenters.isNotEmpty()) {
            // 先估一下「右下那个定位图案」会在哪
            val bottomRightX = topRight.x - topLeft.x + bottomLeft.x
            val bottomRightY = topRight.y - topLeft.y + bottomLeft.y
            // 校正图案比那个位置往左上近 3 个模块
            val correctionToTopLeft = 1.0f - 3.0f / modulesBetweenFpCenters
            val estAlignmentX = (topLeft.x + correctionToTopLeft * (bottomRightX - topLeft.x)).toInt()
            val estAlignmentY = (topLeft.y + correctionToTopLeft * (bottomRightY - topLeft.y)).toInt()
            // 半径一路翻倍试，挺随意的，就是别太早放弃
            var i = 4
            while (i <= 16) {
                try {
                    alignmentPattern = findAlignmentInRegion(moduleSize, estAlignmentX, estAlignmentY, i.toFloat())
                    break
                } catch (_: QrNotFoundException) {
                    // 试下一轮
                }
                i = i shl 1
            }
            // 真找不到校正图案……那就没有它照样试试
        }
        val transform = createTransform(topLeft, topRight, bottomLeft, alignmentPattern, dimension)
        val bits = QrGridSampler.sampleGrid(image, dimension, dimension, transform)
        return QrDetectorResult(bits)
    }

    private fun createTransform(
        topLeft: QrResultPoint,
        topRight: QrResultPoint,
        bottomLeft: QrResultPoint,
        alignmentPattern: QrAlignmentPattern?,
        dimension: Int,
    ): QrPerspectiveTransform {
        val dimMinusThree = dimension - 3.5f
        val bottomRightX: Float
        val bottomRightY: Float
        val sourceBottomRightX: Float
        val sourceBottomRightY: Float
        if (alignmentPattern != null) {
            bottomRightX = alignmentPattern.x
            bottomRightY = alignmentPattern.y
            sourceBottomRightX = dimMinusThree - 3.0f
            sourceBottomRightY = sourceBottomRightX
        } else {
            // 没有校正图案，就把右下那个点编出来
            bottomRightX = topRight.x - topLeft.x + bottomLeft.x
            bottomRightY = topRight.y - topLeft.y + bottomLeft.y
            sourceBottomRightX = dimMinusThree
            sourceBottomRightY = dimMinusThree
        }
        return QrPerspectiveTransform.quadrilateralToQuadrilateral(
            3.5f, 3.5f,
            dimMinusThree, 3.5f,
            sourceBottomRightX, sourceBottomRightY,
            3.5f, dimMinusThree,
            topLeft.x, topLeft.y,
            topRight.x, topRight.y,
            bottomRightX, bottomRightY,
            bottomLeft.x, bottomLeft.y,
        )
    }

    private fun computeDimension(
        topLeft: QrResultPoint,
        topRight: QrResultPoint,
        bottomLeft: QrResultPoint,
        moduleSize: Float,
    ): Int {
        val tltrCentersDimension = QrMath.round(QrResultPoint.distance(topLeft, topRight) / moduleSize)
        val tlblCentersDimension = QrMath.round(QrResultPoint.distance(topLeft, bottomLeft) / moduleSize)
        var dimension = ((tltrCentersDimension + tlblCentersDimension) / 2) + 7
        when (dimension and 0x03) { // 取模 4
            0 -> dimension++
            // 1 的话什么都不用做
            2 -> dimension--
            3 -> dimension -= 2
        }
        return dimension
    }

    /** 两边各估一次再取平均。 */
    private fun calculateModuleSize(
        topLeft: QrResultPoint,
        topRight: QrResultPoint,
        bottomLeft: QrResultPoint,
    ): Float = (
        calculateModuleSizeOneWay(topLeft, topRight) +
            calculateModuleSizeOneWay(topLeft, bottomLeft)
        ) / 2.0f

    private fun calculateModuleSizeOneWay(pattern: QrResultPoint, otherPattern: QrResultPoint): Float {
        val moduleSizeEst1 = sizeOfBlackWhiteBlackRunBothWays(
            pattern.x.toInt(), pattern.y.toInt(),
            otherPattern.x.toInt(), otherPattern.y.toInt(),
        )
        val moduleSizeEst2 = sizeOfBlackWhiteBlackRunBothWays(
            otherPattern.x.toInt(), otherPattern.y.toInt(),
            pattern.x.toInt(), pattern.y.toInt(),
        )
        if (moduleSizeEst1.isNaN()) return moduleSizeEst2 / 7.0f
        if (moduleSizeEst2.isNaN()) return moduleSizeEst1 / 7.0f
        // 取平均，再除以 7：数的是 3 个黑模块宽，两边各有 1 白 1 黑 ⇒ 和除以 14
        return (moduleSizeEst1 + moduleSizeEst2) / 14.0f
    }

    private fun sizeOfBlackWhiteBlackRunBothWays(fromX: Int, fromY: Int, toX: Int, toY: Int): Float {
        var result = sizeOfBlackWhiteBlackRun(fromX, fromY, toX, toY)
        // 再往回数一遍 —— 当然别跑出画面
        var scale = 1.0f
        var otherToX = fromX - (toX - fromX)
        if (otherToX < 0) {
            scale = fromX / (fromX - otherToX).toFloat()
            otherToX = 0
        } else if (otherToX >= image.width) {
            scale = (image.width - 1 - fromX) / (otherToX - fromX).toFloat()
            otherToX = image.width - 1
        }
        var otherToY = (fromY - (toY - fromY) * scale).toInt()
        scale = 1.0f
        if (otherToY < 0) {
            scale = fromY / (fromY - otherToY).toFloat()
            otherToY = 0
        } else if (otherToY >= image.height) {
            scale = (image.height - 1 - fromY) / (otherToY - fromY).toFloat()
            otherToY = image.height - 1
        }
        otherToX = (fromX + (otherToX - fromX) * scale).toInt()
        result += sizeOfBlackWhiteBlackRun(fromX, fromY, otherToX, otherToY)
        // 中间的像素这样被算了两遍，减 1
        return result - 1.0f
    }

    /** Bresenham 的一个温和变体（见 zxing 里那条维基链接），量「黑-白-黑」那一段的长度。 */
    private fun sizeOfBlackWhiteBlackRun(fromXIn: Int, fromYIn: Int, toXIn: Int, toYIn: Int): Float {
        var fromX = fromXIn
        var fromY = fromYIn
        var toX = toXIn
        var toY = toYIn
        val steep = kotlin.math.abs(toY - fromY) > kotlin.math.abs(toX - fromX)
        if (steep) {
            var temp = fromX
            fromX = fromY
            fromY = temp
            temp = toX
            toX = toY
            toY = temp
        }
        val dx = kotlin.math.abs(toX - fromX)
        val dy = kotlin.math.abs(toY - fromY)
        var error = -dx / 2
        val xstep = if (fromX < toX) 1 else -1
        val ystep = if (fromY < toY) 1 else -1
        // 已在黑像素里，正找白 —— 第一次还是第二次
        var state = 0
        // 一直跑到 x == toX，但不越过
        val xLimit = toX + xstep
        var x = fromX
        var y = fromY
        while (x != xLimit) {
            val realX = if (steep) y else x
            val realY = if (steep) x else y
            // 当前像素是不是意味着我们从白走到黑（或反过来）？
            // state 0、2 时找黑，state 1 时找白；颜色不对就进下一个状态，已经在 state 2 就结束
            if (state == 1 == image.get(realX, realY)) {
                if (state == 2) return QrMath.distance(x, y, fromX, fromY)
                state++
            }
            error += dy
            if (error > 0) {
                if (y == toY) break
                y += ystep
                error -= dx
            }
            x += xstep
        }
        // 找到了「黑白黑」；就当画面外那个像素是白的，于是最后这一点 (toX+xstep,toY) 就是正确的终点。
        // 这是个很小的近似：也许 (toX+xstep,toY+ystep) 才对。不管它。
        if (state == 2) return QrMath.distance(toX + xstep, toY, fromX, fromY)
        // 连「黑白黑」都没找到，那真是估不出来了
        return Float.NaN
    }

    private fun findAlignmentInRegion(
        overallEstModuleSize: Float,
        estAlignmentX: Int,
        estAlignmentY: Int,
        allowanceFactor: Float,
    ): QrAlignmentPattern {
        // 在校正图案该在的地方附近找（它是 3 个模块大）
        val allowance = (allowanceFactor * overallEstModuleSize).toInt()
        val alignmentAreaLeftX = maxOf(0, estAlignmentX - allowance)
        val alignmentAreaRightX = minOf(image.width - 1, estAlignmentX + allowance)
        if (alignmentAreaRightX - alignmentAreaLeftX < overallEstModuleSize * 3) throw QrNotFoundException()
        val alignmentAreaTopY = maxOf(0, estAlignmentY - allowance)
        val alignmentAreaBottomY = minOf(image.height - 1, estAlignmentY + allowance)
        if (alignmentAreaBottomY - alignmentAreaTopY < overallEstModuleSize * 3) throw QrNotFoundException()
        val alignmentFinder = QrAlignmentPatternFinder(
            image,
            alignmentAreaLeftX,
            alignmentAreaTopY,
            alignmentAreaRightX - alignmentAreaLeftX,
            alignmentAreaBottomY - alignmentAreaTopY,
            overallEstModuleSize,
        )
        return alignmentFinder.find()
    }
}

/** 一次定位的结果（zxing 的 `DetectorResult` 只留 `bits`，见 [QrDetector] 的对照表）。 */
internal class QrDetectorResult(val bits: QrBitMatrix)

/**
 * 从 [from] 起按 [step] 一格格走，[more] 还成立且这一段没数到 [cap] 就记进 [counts]\[[slot]]；返回停下的位置。
 */
private inline fun countRun(from: Int, step: Int, counts: IntArray, slot: Int, cap: Int = Int.MAX_VALUE, more: (Int) -> Boolean): Int {
    var p = from
    while (more(p) && counts[slot] < cap) {
        counts[slot]++
        p += step
    }
    return p
}
