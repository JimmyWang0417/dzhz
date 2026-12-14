package com.xjtu.toolbox.fitness

import kotlin.test.*

class FitnessStandardsTest {
    @Test fun suppliedWeightsSumTo100AndTotalCanInclude20BonusPoints() {
        assertEquals(listOf(15, 15, 20, 10, 10, 10, 20), FITNESS_STANDARD_WEIGHTS.map { it.second })
        assertEquals(100, FITNESS_STANDARD_WEIGHTS.sumOf { it.second })
        assertEquals("优秀", fitnessStandardGrade(120.0))
    }

    @Test fun thresholdBoundariesMatchBothSexesAndYearGroups() {
        assertEquals(FitnessBonusThreshold(10, 29, 162), fitnessBonusThresholds(FitnessStandardSex.MALE, FitnessStandardYear.JUNIOR).last())
        assertEquals(FitnessBonusThreshold(10, 30, 160), fitnessBonusThresholds(FitnessStandardSex.MALE, FitnessStandardYear.SENIOR).last())
        assertEquals(FitnessBonusThreshold(1, 58, 193), fitnessBonusThresholds(FitnessStandardSex.FEMALE, FitnessStandardYear.JUNIOR).first())
        assertEquals(FitnessBonusThreshold(10, 70, 146), fitnessBonusThresholds(FitnessStandardSex.FEMALE, FitnessStandardYear.SENIOR).last())
        assertEquals(1 to 1, fitnessExtraPoints(FitnessStandardSex.MALE, FitnessStandardYear.JUNIOR, 20, 193))
        assertEquals(0 to 0, fitnessExtraPoints(FitnessStandardSex.MALE, FitnessStandardYear.JUNIOR, 19, 194))
        assertEquals(10 to 10, fitnessExtraPoints(FitnessStandardSex.FEMALE, FitnessStandardYear.SENIOR, 72, 140))
        assertEquals(0 to 0, fitnessExtraPoints(FitnessStandardSex.FEMALE, FitnessStandardYear.SENIOR, null, 0))
    }

    @Test fun gradeBoundariesAreInclusiveAndInvalidNumbersDoNotGetAGrade() {
        assertEquals("优秀", fitnessStandardGrade(90.0))
        assertEquals("良好", fitnessStandardGrade(80.0))
        assertEquals("及格", fitnessStandardGrade(60.0))
        assertEquals("不及格", fitnessStandardGrade(59.9))
        assertEquals("分数无效", fitnessStandardGrade(Double.NaN))
        assertEquals("分数无效", fitnessStandardGrade(120.1))
    }
}
