package com.xjtu.toolbox.profile

import com.xjtu.toolbox.campusmap.PlaceKind
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.cache.SavedPagesHost
import com.xjtu.toolbox.campusmap.CampusMaps
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.util.singletonState
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/**
 * 常用校区：天气、小岱、空闲教室首次打开时用同一个，按账号分开存在本机。
 * 先看用户设的，再看本学期的课大多在哪，再看个人档案（可能过时），都没有就是兴庆。
 * 图书馆的校区存在学校系统里，不归这里管。
 */
object UsualCampus {
    const val DEFAULT = "兴庆校区"
    val all = listOf(DEFAULT, "雁塔校区", "曲江校区", "创新港校区", "苏州校区")

    /** 怎么定出来的。 */
    enum class Basis(val key: String) { CHOSEN("setting"), COURSES("courses"), PROFILE("profile"), DEFAULT("default") }

    data class Choice(val campus: String, val basis: Basis)

    /** 个人档案里的校区，只读本机缓存；有档案的端启动时接上。 */
    @Volatile
    var profileCampus: (account: String?) -> String? = { null }

    private const val KEY = "usual_campus"

    /** 课表要解一遍 JSON，从课表推出来的留一会儿。 */
    private const val KEEP_MS = 10 * 60_000L

    private class Memo(val account: String?, val at: Long, val choice: Choice)

    private val lock = Any()

    @Volatile
    private var memo: Memo? = null

    /** 课表、设置换过几次。算到一半换了，算出来的就是旧的，不能留。 */
    @Volatile
    private var generation = 0
    private var changes by singletonState { mutableIntStateOf(0) }

    /** 改过一次加一，界面据此重读。 */
    val revision: Int get() = changes

    private fun store(account: String?) = keyValueStore(PERSONAL_STORE + AccountContext.suffixFor(account))

    /** 用户设的；没设是 null。 */
    fun chosen(account: String?): String? = changes.let { store(account).getString(KEY)?.takeIf { it in all } }

    /** 存储被存档、同步改过，让界面重读。 */
    fun reload() {
        synchronizedBlock(lock) {
            generation++
            memo = null
        }
        changes++
    }

    /** [campus] 为 null 是改回自动。 */
    fun choose(account: String?, campus: String?) {
        require(campus == null || campus in all)
        store(account).putString(KEY, campus)
        reload()
    }

    /** 读本机的课表和档案，不联网。第一次要解课表，别在组合里反复调。 */
    fun of(account: String? = AccountContext.activeAccountId, cache: ScheduleCacheStore? = SavedPagesHost.open?.invoke(account)): Choice {
        chosen(account)?.let { return Choice(it, Basis.CHOSEN) }
        val now = Clock.System.now().toEpochMilliseconds()
        memo?.takeIf { it.account == account && now - it.at in 0 until KEEP_MS }?.let { return it.choice }
        val started = generation
        val locations = runCatching {
            cache?.let { ScheduleCache.readCurrentTerm(it) }?.let { ScheduleCache.readCourses(cache, it, rememberCourseNames = false) }
        }.getOrNull().orEmpty().map { it.location }
        return infer(locations, runCatching { profileCampus(account) }.getOrNull())
            // 课表还没取到时先用档案或默认的，不留着：刚登录时课表随后就到
            .also {
                if (it.basis == Basis.COURSES) synchronizedBlock(lock) { if (generation == started) memo = Memo(account, now, it) }
            }
    }

    internal fun infer(courseLocations: List<String>, profile: String?): Choice =
        mostIn(courseLocations)?.let { Choice(it, Basis.COURSES) }
            ?: profile?.let(::named)?.let { Choice(it, Basis.PROFILE) }
            ?: Choice(DEFAULT, Basis.DEFAULT)

    /** 课最多的校区；认不出地点，或者并列第一，都不算。 */
    private fun mostIn(locations: List<String>): String? {
        val counts = locations.mapNotNull(::campusOf).groupingBy { it }.eachCount()
        val most = counts.values.maxOrNull() ?: return null
        return counts.filterValues { it == most }.keys.singleOrNull()
    }

    /**
     * 上课地点在哪个校区。创新港的楼在课表里写作「1-2050」，地图上叫「1号巨构」。
     * 没写明校区的「图书馆」「足球场」这类各校区都有，「西二楼」兴庆和曲江各有一座，都不猜；课表里的简写「西2」只指兴庆。
     */
    fun campusOf(location: String): String? {
        if (location.isBlank()) return null
        val building = CampusMaps.buildingOf(location)
        val query = if (building.isNotEmpty() && building.all { it.isDigit() }) "${building}号巨构" else location
        val (map, place) = CampusMaps.find(query) ?: return null
        val shared = place.kind == PlaceKind.SPORT || place.kind == PlaceKind.LIBRARY ||
            building == place.name && CampusMaps.all.count { map -> map.places.any { it.name == building } } > 1
        return map.campus.takeIf { !shared || location.trim().startsWith(it) }
    }

    /** 「创新港」「兴庆校区（主校区）」这类写法认成 [all] 里的一个。 */
    fun named(text: String): String? = all.firstOrNull { it.removeSuffix("校区") in text }
}
