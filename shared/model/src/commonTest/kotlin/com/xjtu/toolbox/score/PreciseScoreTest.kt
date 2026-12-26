package com.xjtu.toolbox.score

import com.xjtu.toolbox.jwapp.CjcxScore
import com.xjtu.toolbox.jwapp.ScoreItem
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.jwapp.withPreciseScores
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PreciseScoreTest {
    private fun precise(score: Double, gpa: Double) = CjcxScore(
        courseName = "大学物理", termCode = "T", zcj = score, xfjd = gpa, xf = 4.0, djcjlxdm = "", djcjmc = null,
        pscj = null, pscjxs = null, qmcj = null, qmcjxs = null, kch = "PHYS1", jxbid = "", passFlag = true, examProp = "", kclbdm = "",
    )

    private fun values(vararg coarse: String, precise: List<CjcxScore>) =
        listOf(TermScore("T", "", coarse.map { ScoreItem(courseName = "大学物理", score = it, courseCode = "PHYS1") }))
            .withPreciseScores(precise).single().scoreList.map { it.scoreValue }

    @Test
    fun firstTakeAndResitNeverShareOnePreciseScore() {
        assertEquals(listOf<Double?>(88.5), values("B+", precise = listOf(precise(88.5, 3.7))))
        assertNull(values("及格", precise = listOf(precise(45.0, 0.0), precise(63.0, 1.3))).single(), "两条精确分分不清是谁的")
        assertEquals(listOf<Double?>(null, null), values("不及格", "及格", precise = listOf(precise(63.0, 1.3))), "一条精确分不能给两行")
    }

    @Test
    fun sameNameWithDifferentCodesStillMatchesByCode() {
        val rows = listOf(ScoreItem(courseName = "大学物理", score = "良", courseCode = "A"), ScoreItem(courseName = "大学物理", score = "中", courseCode = "B"))
        val precise = listOf(precise(86.0, 3.7).copy(courseName = "大学物理一", kch = "A"), precise(76.0, 2.7).copy(courseName = "大学物理二", kch = "B"))
        assertEquals(listOf<Double?>(86.0, 76.0), listOf(TermScore("T", "", rows)).withPreciseScores(precise).single().scoreList.map { it.scoreValue })
    }

    @Test
    fun passedIsReadFromTheGradeItself() {
        assertTrue(ScoreCalculator.isPassed(ScoreItem(score = "通过")))
        assertTrue(ScoreCalculator.isPassed(ScoreItem(score = "良")))
        assertFalse(ScoreCalculator.isPassed(ScoreItem(score = "不通过")))
        assertFalse(ScoreCalculator.isPassed(ScoreItem(score = "不及格")))
    }
}
