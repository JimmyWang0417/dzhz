package com.xjtu.toolbox.fitness

/** Transcribed from the user's supplied college fitness standards image, 2026-12-01. */
val FITNESS_STANDARD_WEIGHTS = listOf(
    "体重指数（BMI）" to 15, "肺活量" to 15, "50 米跑" to 20, "坐位体前屈" to 10,
    "立定跳远" to 10, "引体向上（男）/ 1 分钟仰卧起坐（女）" to 10, "1000 米跑（男）/ 800 米跑（女）" to 20,
)

enum class FitnessStandardSex { MALE, FEMALE }
enum class FitnessStandardYear { JUNIOR, SENIOR }
data class FitnessBonusThreshold(val bonus: Int, val repetitions: Int, val runSeconds: Int)

fun fitnessBonusThresholds(sex: FitnessStandardSex, year: FitnessStandardYear): List<FitnessBonusThreshold> {
    val senior = year == FitnessStandardYear.SENIOR
    val repetitions = when (sex) {
        FitnessStandardSex.MALE -> (if (senior) 21..30 else 20..29).toList()
        FitnessStandardSex.FEMALE -> listOf(58, 60, 62, 63, 64, 65, 66, 67, 68, 69).map { it + if (senior) 1 else 0 }
    }
    val seconds = when (sex) {
        FitnessStandardSex.MALE -> listOf(193, 189, 185, 181, 177, 174, 171, 168, 165, 162).map { it - if (senior) 2 else 0 }
        FitnessStandardSex.FEMALE -> listOf(193, 188, 183, 178, 173, 168, 163, 158, 153, 148).map { it - if (senior) 2 else 0 }
    }
    return (1..10).map { FitnessBonusThreshold(it, repetitions[it - 1], seconds[it - 1]) }
}

fun fitnessExtraPoints(sex: FitnessStandardSex, year: FitnessStandardYear, repetitions: Int?, runSeconds: Int?): Pair<Int, Int> {
    val table = fitnessBonusThresholds(sex, year)
    return (repetitions?.let { value -> table.lastOrNull { value >= it.repetitions }?.bonus } ?: 0) to
        (runSeconds?.takeIf { it > 0 }?.let { value -> table.lastOrNull { value <= it.runSeconds }?.bonus } ?: 0)
}

fun fitnessStandardGrade(score: Double): String = when {
    !score.isFinite() || score < 0 || score > 120 -> "分数无效"
    score >= 90 -> "优秀"
    score >= 80 -> "良好"
    score >= 60 -> "及格"
    else -> "不及格"
}
