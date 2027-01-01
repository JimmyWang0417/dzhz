package com.xjtu.toolbox.bus

import io.github.xjtudzhz.pinyin.matchesSearch
import kotlinx.datetime.LocalDate

/** 校车（`xjbus.xjtu.edu.cn`）的数据模型。上游响应里的乘客名单有意不建模，见 `BusApi`。 */
@kotlinx.serialization.Serializable
data class BusStop(
    val name: String,
    /** 上游多数站点没有时间，只有发车站和个别站点有。 */
    val time: String? = null,
    /** 上车点说明，如「阳光小区西门路对面」。 */
    val remark: String = "",
)

@kotlinx.serialization.Serializable
data class BusRun(
    val lineName: String,
    /** 发车时间 `HH:mm`。 */
    val time: String,
    /** 「创新港班车」「兴庆班车」。 */
    val category: String,
    val seats: Int,
    val usedSeats: Int,
    val plate: String,
    val from: String,
    val to: String,
    val stops: List<BusStop>,
) {
    val seatsLeft: Int get() = (seats - usedSeats).coerceAtLeast(0)
    val isFull: Boolean get() = seats > 0 && seatsLeft == 0
    /** 余量不到两成：提醒早点去排队。 */
    val isTight: Boolean get() = seats > 0 && seatsLeft * 5 < seats
}

/** 校车取数端口。 */
interface BusSource {
    suspend fun runs(date: LocalDate): List<BusRun>
}

object BusRules {
    /** 学生坐校车不用预约，页面和小岱都要这么说，别让人去找预约入口。 */
    const val BOARDING_TIP = "学生无需预约，留意余量，早点去排队"

    /** 校区名不是站名：兴庆校区的站叫思源中心、思源南广场，雁塔校区的叫医学行政楼。 */
    private val ALIASES = mapOf("兴庆" to listOf("思源"), "雁塔" to listOf("医学"))
    private val ROUTE_SEPARATOR = Regex("""\s*(?:到|至|→|->|-|\s)\s*""")

    private fun terms(query: String): List<String> {
        val whole = query.trim()
        val q = whole.removeSuffix("校区").removeSuffix("xiaoqu").trimEnd().ifEmpty { whole }
        return listOf(q) + ALIASES.entries.filter { q.startsWith(it.key) || it.key.matchesSearch(q) }.flatMap { it.value }
    }

    private fun stopMatches(stop: BusStop, query: String) = terms(query).any { stop.name.matchesSearch(it) }

    /** 这班车是否先经过 [from] 再到 [to]；只给一头时只看这一头。方向反了不算。 */
    fun runsBetween(run: BusRun, from: String?, to: String?): Boolean {
        val start = from?.takeIf { it.isNotBlank() }
        val end = to?.takeIf { it.isNotBlank() }
        val first = if (start == null) -1 else run.stops.indexOfFirst { stopMatches(it, start) }.also { if (it < 0) return false }
        val last = if (end == null) Int.MAX_VALUE else run.stops.indexOfLast { stopMatches(it, end) }.also { if (it < 0) return false }
        return first < last
    }

    /**
     * 搜索框：整句先当一个词匹配线路名、车牌或站点；对不上再看能不能拆成起终点，
     * 「创新港 思源」「创新港到思源」按方向找。先整句再拆，按音节打空格的拼音（`si yuan`）才不会被拆开。
     */
    fun search(runs: List<BusRun>, query: String): List<BusRun> {
        val q = query.trim()
        if (q.isEmpty()) return runs
        val single = runs.filter { run ->
            run.lineName.matchesSearch(q) || run.plate.contains(q, ignoreCase = true) ||
                run.stops.any { stopMatches(it, q) }
        }
        val parts = q.split(ROUTE_SEPARATOR).filter { it.isNotBlank() }
        return if (single.isEmpty() && parts.size == 2) runs.filter { runsBetween(it, parts[0], parts[1]) } else single
    }

    /** 「1号线(三村西门-创新港)」→「1号线」：起终点卡片上另有一行，不用再说一遍。 */
    fun shortLineName(name: String): String =
        name.substringBefore('(').substringBefore('（').trim().ifEmpty { name }

    /** 线路名里写了直通、直达的。 */
    fun isDirect(run: BusRun): Boolean = run.lineName.contains("直通") || run.lineName.contains("直达")

    fun periodOf(time: String): String {
        val hour = time.substringBefore(':').toIntOrNull() ?: 0
        return when {
            hour < 12 -> "上午"
            hour < 18 -> "下午"
            else -> "晚上"
        }
    }

    /** 是不是同一趟：线路、起点、发车时刻都一样。车牌每天可能不同，不算。 */
    fun sameDeparture(a: BusRun, b: BusRun): Boolean = a.time == b.time && a.lineName == b.lineName && a.from == b.from

    /** 同一段路在 [run] 前后相近的几班，按时刻排；同一时刻发两辆的只留一辆。 */
    fun nearby(runs: List<BusRun>, run: BusRun, each: Int = 2): List<BusRun> {
        val same = runs.filter { it.from == run.from && it.to == run.to }.distinctBy { it.time to it.lineName }.sortedBy { it.time }
        return same.filter { it.time < run.time }.takeLast(each) + same.filter { it.time > run.time }.take(each)
    }

    /** 同一分钟算还没走：人可能正在上车。 */
    fun hasDeparted(run: BusRun, nowHhmm: String): Boolean = run.time < nowHhmm
}
