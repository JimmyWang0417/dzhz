package com.xjtu.toolbox.sports

import com.xjtu.toolbox.fitness.FitnessScore
import com.xjtu.toolbox.fitness.FitnessYear
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.fitnessHomeStat
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** 体测页、日程学期和成绩回写都属于打开页面时的账号会话。 */
class MobileFitnessPage(
    account: String,
    epoch: Long,
    cache: ScheduleCacheStore,
    teaching: suspend () -> JwxtScheduleSource,
    private val current: () -> Boolean,
    private val navigate: (AppRoute) -> Unit,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val publish: (HomeStat) -> Unit,
) {
    val accountKey = "${account}_$epoch"
    val calendar = SportsScheduleCalendar(cache, teaching, current, dispatcher)

    fun openWeb(url: String) {
        if (current()) navigate(AppRoute.Browser(url))
    }

    fun scoreLoaded(year: FitnessYear, score: FitnessScore) {
        if (current()) publish(fitnessHomeStat(year.name, score))
    }
}
