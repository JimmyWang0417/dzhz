package com.xjtu.toolbox.search

import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.campusmap.CampusMapData
import com.xjtu.toolbox.campusmap.CampusMaps
import com.xjtu.toolbox.campusmap.CampusPlace
import com.xjtu.toolbox.campusmap.campusPlaceNote
import com.xjtu.toolbox.home.DirectoryHit
import com.xjtu.toolbox.home.SearchDirectory
import com.xjtu.toolbox.home.searchNamed
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.withXianAreaCode
import com.xjtu.toolbox.yellowpage.YellowPageApi
import com.xjtu.toolbox.yellowpage.YellowPageData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 一处最多给首页搜索几条，多的去功能页里搜。 */
private const val MOST = 3

/** 首页搜索能直接查到的目录：校园地图的地点，黄页存在本机的电话。[cache] 是当前账号的缓存，null 是不查黄页。 */
fun campusDirectories(cache: ScheduleCacheStore?): List<SearchDirectory> =
    listOfNotNull(CampusPlaceDirectory, cache?.let(::YellowPageDirectory))

internal object CampusPlaceDirectory : SearchDirectory {
    override val owner = AppRoute.CampusMap()
    override val title get() = CampusStrings.current.searchPlacesTitle

    override suspend fun find(subject: String): List<DirectoryHit> = withContext(Dispatchers.Default) {
        places(subject).map { (map, place) ->
            DirectoryHit(place.name, campusPlaceNote(map, place, CampusStrings.current), route = AppRoute.CampusMap(addressOf(map, place)))
        }
    }

    /** 说了校区的先在那个校区找；没说的全部校区都找，名字完全一样的排前面。 */
    internal fun places(subject: String): List<Pair<CampusMapData, CampusPlace>> {
        val said = CampusMaps.all.firstOrNull { subject.startsWith(shortOf(it)) }
        val rest = said?.let { subject.removePrefix(it.campus).removePrefix(shortOf(it)).trim() }.orEmpty()
        return (if (said != null && rest.length >= 2) places(rest, said) else emptyList()).ifEmpty { places(subject, null) }
    }

    private fun places(name: String, campus: CampusMapData?): List<Pair<CampusMapData, CampusPlace>> {
        // 课表里的楼名、楼翼和教室号（主楼A-403）由地图自己认，字母是大写的
        val direct = (CampusMaps.find(name.uppercase(), campus?.campus) ?: CampusMaps.find(name, campus?.campus))
            // 只是名字里带着这几个字的不提前，「主楼」不该先给别处的某某主楼
            ?.takeUnless { (_, place) -> name in place.name && name != place.name }
        val named = (campus?.let(::listOf) ?: CampusMaps.all).flatMap { map -> map.places.map { map to it } }
            .searchNamed(name) { (_, place) -> namesOf(place) }
            .sortedByDescending { (_, place) -> name in namesOf(place) }
        return (listOfNotNull(direct) + named).distinctBy { it.second }
            // 同校区重名的，地图上只打得开第一个
            .filter { (map, place) -> CampusMaps.find(addressOf(map, place))?.second === place }
            .take(MOST)
    }

    /** 各校区有同名的楼，带上校区才打得准。 */
    private fun addressOf(map: CampusMapData, place: CampusPlace) = "${map.campus} ${place.name}"

    private fun shortOf(map: CampusMapData) = map.campus.removeSuffix("校区") // l10n-ignore

    private fun namesOf(place: CampusPlace) = listOf(place.name, place.name.replace(" ", "")) + place.aliases
}

/** 只读 [cache] 里存过的黄页，没打开过黄页就没有结果。 */
internal class YellowPageDirectory(private val cache: ScheduleCacheStore) : SearchDirectory {
    override val owner = AppRoute.YellowPage
    override val title get() = CampusStrings.current.searchPhonesTitle

    /** 原文没变就不重新解析，每次输入都会查。 */
    private var parsed: Pair<String, YellowPageData>? = null

    private fun saved(): YellowPageData? {
        val raw = cache.readJsonStale(YellowPageApi.CACHE_KEY) ?: return null
        parsed?.takeIf { it.first == raw }?.let { return it.second }
        return runCatching { AppJson.decodeFromString<YellowPageData>(raw) }.getOrNull()?.also { parsed = raw to it }
    }

    override suspend fun find(subject: String): List<DirectoryHit> = withContext(Dispatchers.Default) {
        val data = saved() ?: return@withContext emptyList()
        val units = data.categories.associate { it.id to it.name }
        data.departments.mapNotNull { department ->
            // 有的写的是说明文字，拨不出去
            val phone = department.phoneItems.firstOrNull { department.dialNumber(it).isNotEmpty() } ?: return@mapNotNull null
            val unit = units[department.categoryId].orEmpty()
            val number = phone.withXianAreaCode()
            DirectoryHit(
                department.name, if (unit.isEmpty() || unit in department.name) number else "$unit · $number",
                link = "tel:" + department.dialNumber(phone),
            ) to listOf(department.name, unit + department.name)
        }.searchNamed(subject) { (_, names) -> names }.take(MOST).map { it.first }
    }
}
