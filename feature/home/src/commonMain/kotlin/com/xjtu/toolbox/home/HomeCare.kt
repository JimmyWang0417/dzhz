package com.xjtu.toolbox.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.card.MealFacts
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.rememberCampusNow
import com.xjtu.toolbox.util.singletonState
import com.xjtu.toolbox.weather.CampusWeather
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/** 首页关心的那几句。先成立的先说，同时成立时排在前面的先说。 */
enum class CareKind(val key: String) {
    LATE_NIGHT("late_night"),
    BREAKFAST("breakfast"),
    DINNER("dinner"),
    COLDER("colder"),
    ;

    fun text(): String = with(HomeStrings.current) {
        when (this@CareKind) {
            LATE_NIGHT -> careLateNight
            BREAKFAST -> careBreakfast
            DINNER -> careDinner
            COLDER -> careColder
        }
    }
}

/** 判断要看的全部情况。不知道的给 null，对应的那几句就不说。 */
data class CareFacts(
    val now: LocalDateTime,
    val meals: MealFacts? = null,
    /** 今天课和日程占着的时段（分钟）；课表还没同步是 null。 */
    val busy: List<IntRange>? = null,
    /** 今天有钟点的考试、待办截止。 */
    val due: List<LocalDateTime> = emptyList(),
    /** 明早比今早低几度。 */
    val drop: Double? = null,
    /** 最近一次深夜还在用盒子的时刻。 */
    val lateNight: LocalDateTime? = null,
)

/** 该说哪一句，纯规则，不碰存储。 */
object HomeCareRules {
    private const val LEAST_CARD_DAYS = 5
    private const val RARELY = 0.3
    private const val COLDER_BY = 8.0
    private const val PER_WEEK = 3

    /** 出门吃个早饭至少要这么久。 */
    private const val BREAKFAST_TAKES = 30

    /** 流水取到多久以内才作数：可能刚刷过卡，还没查到。 */
    private const val CHECKED_WITHIN = 10

    /** 已经说着的放宽些：停在首页没有新流水时，不要说到一半收回去。 */
    private const val KEEP_WITHIN = 30
    private val NOON = 12 * 60

    private fun holds(kind: CareKind, facts: CareFacts, within: Int = CHECKED_WITHIN): Boolean = when (kind) {
        CareKind.LATE_NIGHT -> lateNight(facts)
        CareKind.BREAKFAST -> breakfast(facts, within)
        CareKind.DINNER -> dinner(facts, within)
        CareKind.COLDER -> facts.now.hour >= 18 && facts.drop != null && facts.drop >= COLDER_BY
    }

    /**
     * 此刻说哪一句。[shown] 是哪天说过哪一句：一天只说一种，今天说过的条件还成立就接着说；
     * 同一种七天里最多说三天。
     */
    fun pick(facts: CareFacts, shown: Map<LocalDate, CareKind>): CareKind? {
        val today = facts.now.date
        shown[today]?.let { return it.takeIf { kind -> holds(kind, facts, KEEP_WITHIN) } }
        val weekAgo = today.minus(6, DateTimeUnit.DAY)
        return CareKind.entries.firstOrNull { kind ->
            shown.count { (day, said) -> said == kind && day in weekAgo..today } < PER_WEEK && holds(kind, facts)
        }
    }

    private val LocalDateTime.minute1440 get() = hour * 60 + minute

    /** 早上起来看见的那句，不是熬着夜的时候说。 */
    private fun lateNight(facts: CareFacts): Boolean {
        val now = facts.now
        val late = facts.lateNight ?: return false
        if (late.date != now.date || now.hour !in 6..10 || now.minute1440 - late.minute1440 < 180) return false
        val busy = facts.busy ?: return false
        return busy.none { it.first < NOON } && facts.due.none { it.date == now.date && it.hour < 12 }
    }

    private fun breakfast(facts: CareFacts, within: Int): Boolean {
        val meals = facts.meals ?: return false
        val busy = facts.busy ?: return false
        val now = facts.now.minute1440
        if (meals.cardDays < LEAST_CARD_DAYS || meals.breakfastDays >= meals.cardDays * RARELY) return false
        if (meals.hadBreakfast || !meals.onCampus(facts.now.date) || !meals.fresh(facts.now, within) || now !in 6 * 60 until 10 * 60 + 30) return false
        // 今天的课已经开始了，就不是要出门的时候
        val first = busy.minOfOrNull { it.first } ?: return true
        return first - now >= BREAKFAST_TAKES
    }

    private fun dinner(facts: CareFacts, within: Int): Boolean {
        val meals = facts.meals ?: return false
        val busy = facts.busy ?: return false
        val usual = meals.usualDinner ?: return false
        val now = facts.now.minute1440
        return !meals.hadDinner && meals.onCampus(facts.now.date) && meals.fresh(facts.now, within) && now in usual + 60..21 * 60 + 30 && busy.none { now in it }
    }

    /** 昨天和今天都没刷过卡，多半不在学校，吃没吃看不出来。 */
    private fun MealFacts.onCampus(today: LocalDate): Boolean = lastUsed?.let { it >= today.minus(1, DateTimeUnit.DAY) } == true

    /** 藏着的首页时间停在之前，流水可能比 [now] 还新，也算数。 */
    private fun MealFacts.fresh(now: LocalDateTime, within: Int): Boolean =
        checkedAt?.let { it.date == now.date && now.minute1440 - it.minute1440 <= within } == true
}

/** 明早八点比今早八点低几度；有一头不知道是 null。 */
fun CampusWeather.morningDrop(today: LocalDate): Double? {
    val before = morning?.takeIf { it.campusTime.date == today } ?: return null
    val tomorrow = today.plus(1, DateTimeUnit.DAY)
    val next = hourly.firstOrNull { it.campusTime.date == tomorrow && it.campusTime.hour == CampusWeather.MORNING_HOUR } ?: return null
    return before.temperature - next.temperature
}

/** 说过哪些、昨晚用到几点，按账号只存在本机，不进存档和同步。 */
object HomeCare {
    private const val STORE = "home_care"
    private const val SHOWN = "shown"
    private const val LATE = "late_night"
    private const val KEEP_DAYS = 7
    private var changes by singletonState { mutableIntStateOf(0) }

    /** 改过一次加一，界面据此重读。 */
    val revision: Int get() = changes

    private fun store(account: String?) = keyValueStore(STORE + AccountContext.suffixFor(account))

    fun shown(account: String?): Map<LocalDate, CareKind> = store(account).getString(SHOWN).orEmpty().split(';').mapNotNull { entry ->
        val day = runCatching { LocalDate.parse(entry.substringBefore('=')) }.getOrNull() ?: return@mapNotNull null
        CareKind.entries.firstOrNull { it.key == entry.substringAfter('=') }?.let { day to it }
    }.toMap()

    /** [kind] 真的显示出来了才记。 */
    fun said(account: String?, today: LocalDate, kind: CareKind) {
        val before = shown(account)
        if (before[today] == kind) return
        val since = today.minus(KEEP_DAYS, DateTimeUnit.DAY)
        store(account).putString(SHOWN, (before.filterKeys { it > since } + (today to kind)).entries.joinToString(";") { "${it.key}=${it.value.key}" })
        changes++
    }

    /** 凌晨一点到五点还在用，记下最近的时刻。 */
    fun usedAt(account: String?, now: LocalDateTime) {
        if (now.hour !in 1..4 || !SettingsStore().homeCare) return
        store(account).putString(LATE, now.toString())
        changes++
    }

    /** 记着的那次深夜，只在当天上午有用。 */
    fun lateNight(account: String?, now: LocalDateTime): LocalDateTime? =
        saved(account)?.takeIf { it.date == now.date && it <= now && now.hour < 12 }

    private fun saved(account: String?): LocalDateTime? =
        store(account).getString(LATE)?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }

    /** 过了当天上午就没用了，清掉。藏着的首页时间停在之前，记录比 [now] 晚的不能动。 */
    fun sweep(account: String?, now: LocalDateTime) {
        val at = saved(account) ?: return
        if (at.date < now.date || at.date == now.date && now.hour >= 12) forget(account)
    }

    /** 关掉开关时，记着的时刻一起清掉。 */
    fun forget(account: String?) = store(account).remove(LATE)
}

/** 挂在手机的外壳里：深夜还开着盒子就记一下，只为第二天早上那句话。桌面窗口开着不等于有人在用，不挂。 */
@Composable
fun NoteLateNight(account: String?) {
    val now = rememberCampusNow()
    LaunchedEffect(account, now.date, now.hour, now.minute / 10) {
        withContext(Dispatchers.Default) { HomeCare.usedAt(account, now) }
    }
}
