package com.xjtu.toolbox.campusmap

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 校区简图与地点：数据由 OpenStreetMap 生成（[GENERATED_CAMPUS_MAPS]，© OpenStreetMap contributors，ODbL 1.0），
 * 打包在 App 里，默认离线可用；地图页也支持可选的匿名联网瓦片底图填充周边区域。
 */
enum class PlaceKind(val label: String) {
    BUILDING("楼"), CANTEEN("食堂"), LIBRARY("图书馆"), DORM("宿舍"), GATE("校门"),
    SPORT("运动场"), SHOP("商店"), LANDMARK("景点"), OTHER("其他"),
}

class CampusPlace(
    val name: String,
    val kind: PlaceKind,
    val lat: Double,
    val lon: Double,
    /** 轮廓（Google polyline 编码，精度 1e-5）；空 = 只有一个点。 */
    val outline: String = "",
    /** 课表/空教室常用简称或楼翼别名。 */
    val aliases: List<String> = emptyList(),
    /** 补充说明（例如分区推定、待核提示）。 */
    val note: String = "",
)

class CampusMapData(
    val campus: String,
    val minLat: Double,
    val minLon: Double,
    val maxLat: Double,
    val maxLon: Double,
    /** 校区边界（可能有多圈）。 */
    val boundary: List<String>,
    val places: List<CampusPlace>,
    /** 校内全部可通行道路与步道（供 CampusRoads 寻路）。 */
    val paths: List<String>,
    /** 校内主干道（双线描边，与支路步道区分层次）。 */
    val mainPaths: List<String> = emptyList(),
    /** 校界外围城市支路/次干道（离线无瓦片时填充周边路网骨架）。 */
    val outerPaths: List<String> = emptyList(),
    /** 校界外围城市主干道（离线无瓦片时双线/加粗渲染，区分骨架层次）。 */
    val outerMainPaths: List<String> = emptyList(),
    /** 校界外围公园/绿地轮廓（离线无瓦片时淡色填充）。 */
    val outerParks: List<String> = emptyList(),
    /** 校界外围水体轮廓（离线无瓦片时淡色填充）。 */
    val outerWater: List<String> = emptyList(),
    /** 校界外围约 400m 内较大建筑轮廓（离线无瓦片时淡色占位）。 */
    val outerBuildings: List<String> = emptyList(),
    /** 校界外围主要道路名标注锚点。 */
    val outerRoadNames: List<CampusPlace> = emptyList(),
    /** 周边地铁站/出入口点位（离线无瓦片时绘制参考锚点）。 */
    val subwayStops: List<CampusPlace> = emptyList(),
    /** 暂未命名的建筑轮廓（只参与底图绘制，不混入搜索结果）。 */
    val unnamedBuildings: List<String> = emptyList(),
    /** 校内主要道路名标注锚点。 */
    val roadNames: List<CampusPlace> = emptyList(),
)

object CampusMaps {

    /**
     * OSM 未直接命名或属于同楼分区的地点/楼翼补点（WGS-84，坐标对照 #1450 与校方总图）。
     * 标注「待核」的候选项只放在 [CANDIDATE_ALIASES] 通道，不并入正式别名。
     */
    private val SUPPLEMENTS: Map<String, List<CampusPlace>> = mapOf(
        "兴庆校区" to listOf(
            CampusPlace("东一楼东翼", PlaceKind.BUILDING, 34.25182, 108.98289, aliases = listOf("东1东")),
            CampusPlace("东一楼西翼", PlaceKind.BUILDING, 34.25182, 108.98084, aliases = listOf("东1西")),
            CampusPlace("西二楼东翼", PlaceKind.BUILDING, 34.25094, 108.97714, aliases = listOf("西2东")),
            CampusPlace("西二楼西翼", PlaceKind.BUILDING, 34.25094, 108.97509, aliases = listOf("西2西")),
            CampusPlace("逸夫外文楼A座", PlaceKind.BUILDING, 34.24327, 108.97575, aliases = listOf("外文楼A"), note = "东侧（推定）"),
            CampusPlace("逸夫外文楼B座", PlaceKind.BUILDING, 34.24327, 108.97531, aliases = listOf("外文楼B"), note = "博物馆侧（推定）"),
            CampusPlace("工程坊A区", PlaceKind.BUILDING, 34.24767, 108.97660, note = "工程坊南侧"),
            CampusPlace("田家炳艺术楼", PlaceKind.BUILDING, 34.24832, 108.97702, aliases = listOf("田家炳"), note = "艺术庭院东侧"),
            CampusPlace("教二楼西侧（待核）", PlaceKind.BUILDING, 34.24878, 108.97760, note = "教2西同楼候选，待核"),
        ),
        "雁塔校区" to listOf(
            CampusPlace("财经教学主楼", PlaceKind.BUILDING, 34.21878, 108.93971, aliases = listOf("教学楼")),
            CampusPlace("财经东配楼", PlaceKind.BUILDING, 34.21852, 108.94016, aliases = listOf("东配楼")),
            CampusPlace("财经西配楼", PlaceKind.BUILDING, 34.21852, 108.93927, aliases = listOf("西配楼")),
            CampusPlace("公卫楼（微免楼待核）", PlaceKind.BUILDING, 34.21786, 108.93523, note = "校图微免楼，OSM 标公卫楼，待核"),
        ),
        "创新港校区" to listOf(
            CampusPlace("9号楼", PlaceKind.BUILDING, 34.25684, 108.65228, aliases = listOf("9号巨构"), note = "游泳馆与图书资料中心所在楼"),
            CampusPlace("泓生楼", PlaceKind.BUILDING, 34.25989, 108.65508, aliases = listOf("18号巨构")),
            CampusPlace("泓润楼", PlaceKind.BUILDING, 34.26119, 108.65656, aliases = listOf("19号巨构")),
            CampusPlace("泓仁楼", PlaceKind.BUILDING, 34.26254, 108.65446, aliases = listOf("21号巨构")),
            CampusPlace("涵英楼北运动场", PlaceKind.SPORT, 34.25906, 108.65033, aliases = listOf("主楼运动场")),
            CampusPlace("2号绿楔运动区（待核）", PlaceKind.SPORT, 34.26182, 108.65211, note = "朗园东侧网球场，课表场号待核"),
            CampusPlace("3号绿楔运动区（待核）", PlaceKind.SPORT, 34.25342, 108.64867, note = "西侧运动区篮球场附近，课表场号待核"),
        ),
        "苏州校区" to listOf(
            CampusPlace("西安交通大学研究生院(苏州)", PlaceKind.BUILDING, 31.26902, 120.74100, note = "林泉街 377 号"),
            CampusPlace("苏州研究生院（公共学院5号楼待核）", PlaceKind.BUILDING, 31.26902, 120.74100, note = "林泉街 377 号，门号待核"),
        ),
    )

    /** 确定与课表/空教室对应的正式别名（挂到生成对象上，方便搜索面板检索）。 */
    private val EXTRA_ALIASES: Map<String, Map<String, List<String>>> = mapOf(
        "兴庆校区" to mapOf(
            "主楼A座" to listOf("主楼A"), "主楼B座" to listOf("主楼B"), "主楼C座" to listOf("主楼C"),
            "主楼D座" to listOf("主楼D"), "主楼E座" to listOf("主楼E"),
            "中心一楼" to listOf("中1"), "中心二楼" to listOf("中2"), "中心三楼" to listOf("中3"),
            "东一楼" to listOf("东1"), "东二楼" to listOf("东2"), "东三楼" to listOf("东3"),
            "西二楼" to listOf("西2"),
            "教一楼" to listOf("教1楼", "教一"), "教二楼" to listOf("教2楼", "教二"),
            "逸夫工程馆" to listOf("工程馆"),
            "管理学院" to listOf("文管", "文管大楼"),
            "计算机教学实验中心" to listOf("计教中心"),
            "钱学森图书馆" to listOf("图书馆", "钱图"),
            "外国语学院" to listOf("外文楼"),
        ),
        "雁塔校区" to mapOf(
            "药学院教学楼" to listOf("药学楼"),
            "科教楼" to listOf("一附院科教楼"),
        ),
        "创新港校区" to mapOf(
            "敏行楼" to listOf("1号巨构"), "力行楼" to listOf("2号巨构"),
            "躬行楼" to listOf("3号巨构"), "泓理楼" to listOf("4号巨构"),
            "涵英楼" to listOf("5号巨构"), "泓德楼" to listOf("20号巨构"),
            "创新港图书资料中心" to listOf("图书馆", "创新港图书馆"),
            "高等工程教育博物馆" to listOf("工程博物馆", "工程博物馆-创新港"),
        ),
    )

    val all: List<CampusMapData> by lazy {
        GENERATED_CAMPUS_MAPS.map { m ->
            val extraAliases = EXTRA_ALIASES[m.campus].orEmpty()
            val basePlaces = m.places.map { p ->
                val a = extraAliases[p.name]
                if (a == null) p else CampusPlace(p.name, p.kind, p.lat, p.lon, p.outline, (p.aliases + a).distinct(), p.note)
            }
            val extra = SUPPLEMENTS[m.campus].orEmpty()
            CampusMapData(
                campus = m.campus,
                minLat = m.minLat,
                minLon = m.minLon,
                maxLat = m.maxLat,
                maxLon = m.maxLon,
                boundary = m.boundary,
                places = basePlaces + extra,
                paths = m.paths,
                mainPaths = m.mainPaths,
                outerPaths = m.outerPaths,
                outerMainPaths = m.outerMainPaths,
                outerParks = m.outerParks,
                outerWater = m.outerWater,
                outerBuildings = m.outerBuildings,
                outerRoadNames = m.outerRoadNames,
                subwayStops = m.subwayStops,
                unnamedBuildings = m.unnamedBuildings,
                roadNames = m.roadNames,
            )
        }
    }

    const val ATTRIBUTION = "地图数据 © OpenStreetMap 贡献者（ODbL）"

    fun of(campus: String): CampusMapData? = all.firstOrNull { campus.contains(it.campus.removeSuffix("校区")) }

    /**
     * 课表、空教室里的楼名 → 正式地图地点名。仅收确认无歧义的对应关系。
     */
    private val ALIASES = mapOf(
        "主楼A" to "主楼A座", "主楼B" to "主楼B座", "主楼C" to "主楼C座", "主楼D" to "主楼D座", "主楼E" to "主楼E座",
        "中1" to "中心一楼", "中2" to "中心二楼", "中3" to "中心三楼",
        "东1东" to "东一楼东翼", "东1西" to "东一楼西翼", "东1" to "东一楼",
        "东2" to "东二楼", "东3" to "东三楼",
        "西2东" to "西二楼东翼", "西2西" to "西二楼西翼", "西2" to "西二楼",
        "教1楼" to "教一楼", "教2楼" to "教二楼", "教一" to "教一楼", "教二" to "教二楼",
        "工程馆" to "逸夫工程馆", "工程坊A区" to "工程坊A区",
        "文管" to "管理学院", "文管大楼" to "管理学院",
        "计教中心" to "计算机教学实验中心", "田家炳" to "田家炳艺术楼",
        "图书馆" to "钱学森图书馆", "钱图" to "钱学森图书馆",
        "外文楼A" to "逸夫外文楼A座", "外文楼B" to "逸夫外文楼B座", "外文楼" to "外国语学院",
        "创新港图书馆" to "创新港图书资料中心",
    )

    /** 只在某个校区成立的正式别名，压过 [ALIASES]。 */
    private val CAMPUS_ALIASES = mapOf(
        "雁塔校区" to mapOf(
            "教学楼" to "财经教学主楼",
            "东配楼" to "财经东配楼",
            "西配楼" to "财经西配楼",
            "药学楼" to "药学院教学楼",
            "一附院科教楼" to "科教楼",
        ),
        "创新港校区" to mapOf(
            "1号巨构" to "敏行楼", "2号巨构" to "力行楼", "3号巨构" to "躬行楼", "4号巨构" to "泓理楼",
            "5号巨构" to "涵英楼", "9号巨构" to "9号楼",
            "18号巨构" to "泓生楼", "19号巨构" to "泓润楼", "20号巨构" to "泓德楼", "21号巨构" to "泓仁楼",
            "图书馆" to "创新港图书资料中心",
            "主楼运动场" to "涵英楼北运动场",
            "工程博物馆" to "高等工程教育博物馆", "工程博物馆-创新港" to "高等工程教育博物馆",
        ),
    )

    /**
     * 待核候选项（不混入正式别名；只有精确命中且无正式地点匹配时才返回带「待核」标注的候选点）。
     */
    private val CANDIDATE_ALIASES = mapOf(
        "兴庆校区" to mapOf("教2西" to "教二楼西侧（待核）"),
        "雁塔校区" to mapOf("微免楼" to "公卫楼（微免楼待核）"),
        "创新港校区" to mapOf(
            "2号绿楔" to "2号绿楔运动区（待核）",
            "3号绿楔" to "3号绿楔运动区（待核）",
        ),
        "苏州校区" to mapOf("公共学院5号楼" to "苏州研究生院（公共学院5号楼待核）"),
    )

    /** 明确不在任何校内底图范围内的校外教学点（避免误落回本部教学楼）。 */
    private val UNMAPPED_QUERIES = setOf("二院教学楼", "二附院", "二附院教学楼", "第二附属医院")

    /** 拆分了楼翼的建筑（如东一楼东翼/西翼）仍归属同一母楼，便于整栋查询教室。 */
    private val WING_PARENTS: Map<String, String> = mapOf(
        "东一楼东翼" to "东一楼",
        "东一楼西翼" to "东一楼",
        "西二楼东翼" to "西二楼",
        "西二楼西翼" to "西二楼",
    )

    /** 返回该地点所属的母楼名；未拆分楼翼的地点返回自身名称。 */
    fun parentBuildingOf(place: CampusPlace): String = WING_PARENTS[place.name] ?: place.name

    /** 不做逆向子串包含的泛称词。 */
    private val GENERIC_WORDS = setOf("教学楼", "图书馆", "实验楼", "办公楼", "综合楼")

    /**
     * 在 [campus]（传入时严格限定在该校区内，不串校区）里找一个地点：
     * 先按完整地名精确匹配（防止带连字符的正式名被截断），再按去教室号后的楼名执行：
     * 0) 精确名 / 正式别名 / 正式 aliases；1) 待核候选别名；2) 词尾/空格后段匹配；3) 安全子串匹配。
     */
    fun find(query: String, campus: String? = null): Pair<CampusMapData, CampusPlace>? {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return null
        val maps = resolveCampusForQuery(trimmed, campus).ifEmpty { return null }
        val withoutCampus = campusOf(trimmed)?.let { trimmed.removePrefix(it).trim() }?.ifBlank { null } ?: trimmed
        findMatchInCampus(maps, listOf(withoutCampus)) { p, v, target ->
            p.name == target || v in p.aliases || target in p.aliases
        }?.let { return it }

        val q = buildingOf(trimmed)
        if (q.isEmpty() || q in UNMAPPED_QUERIES || q.startsWith("二院") || q.startsWith("二附院")) return null

        // 「苑」与「院」互兼容查询变体（创新港南区公寓常见异写）
        val variants = buildList {
            add(q)
            if ('院' in q) add(q.replace('院', '苑'))
            if ('苑' in q) add(q.replace('苑', '院'))
        }.distinct()

        // Pass 0: 正式别名 / 精确名 / 地点自带 aliases
        findMatchInCampus(maps, variants) { p, v, target ->
            p.name == target || v in p.aliases || target in p.aliases
        }?.let { return it }
        // Pass 1: 待核候选项（不并入正式别名）
        for (m in maps) {
            val candTarget = CANDIDATE_ALIASES[m.campus]?.get(q) ?: continue
            m.places.firstOrNull { it.name == candTarget }?.let { return m to it }
        }
        // Pass 2: 词尾/后段匹配（排除泛称词防误配）
        findMatchInCampus(maps, variants, minLength = 2) { p, _, target ->
            p.name.endsWith(target) || p.name.substringAfterLast(' ') == target
        }?.let { return it }
        // Pass 3: 安全包含匹配（仅查地点名包含查询词，避免短词误吸）
        return findMatchInCampus(maps, variants, minLength = 2) { p, _, target ->
            p.name.contains(target)
        }
    }

    private fun resolveCampusForQuery(query: String, campus: String?): List<CampusMapData> {
        val explicitCampus = campus ?: campusOf(query)
        return if (explicitCampus != null) listOfNotNull(of(explicitCampus)) else all
    }

    private fun findAliasTarget(campus: String, variant: String): String {
        val campusTarget = CAMPUS_ALIASES[campus]?.get(variant)
        if (campusTarget != null) return campusTarget
        if (campus == "曲江校区" && variant == "西一楼") return "西一楼"
        return ALIASES[variant] ?: variant
    }

    private fun findMatchInCampus(
        maps: List<CampusMapData>,
        variants: List<String>,
        minLength: Int = 1,
        predicate: (CampusPlace, String, String) -> Boolean,
    ): Pair<CampusMapData, CampusPlace>? {
        for (m in maps) {
            for (v in variants) {
                if (v.length < minLength || minLength > 1 && v in GENERIC_WORDS) continue
                val target = findAliasTarget(m.campus, v)
                val hit = m.places.firstOrNull { predicate(it, v, target) }
                if (hit != null) return m to hit
            }
        }
        return null
    }

    /** 模型用来指「用户此刻位置」的说法。 */
    val HERE_WORDS = setOf("我的位置", "当前位置", "我这儿", "这里", "here")

    /** 起点：所在校区、坐标点，[label] 是给模型看的说法。 */
    class Origin(val map: CampusMapData, val place: CampusPlace, val label: String)

    /** 此刻坐标作起点；不在任何校区附近返回 null。 */
    fun originAt(lat: Double, lon: Double): Origin? {
        val (map, _) = locate(lat, lon) ?: return null
        return Origin(map, CampusPlace("你的位置", PlaceKind.OTHER, lat, lon), "你的位置（${map.campus}）")
    }

    /** 地名、楼名或教室（主楼A-403）作起点。 */
    fun originOf(query: String, campus: String? = null): Origin? =
        find(query, campus)?.let { (m, p) -> Origin(m, p, "${p.name}（${m.campus}）") }

    /** 「主楼A-403」「兴庆校区 主楼 A305」→ 楼名；本来就是楼名的原样返回。 */
    fun buildingOf(location: String): String {
        val place = location.trim()
        val inCampus = campusOf(place)?.let { place.removePrefix(it).trim() }?.ifBlank { null } ?: place
        // 保留「工程博物馆-创新港」这类已知带连字符的专名
        if (inCampus in CAMPUS_ALIASES.values.flatMap { it.keys }) return inCampus
        return inCampus.substringBefore('-').substringBefore('－').trim().replace(SPACED_ROOM, "$1").ifBlank { place }
    }

    /** 开头写着的校区。 */
    private fun campusOf(location: String): String? = GENERATED_CAMPUS_MAPS.firstOrNull { location.trim().startsWith(it.campus) }?.campus

    /** 空格隔开的教室号，留下前面的座号：「主楼 A305」→「主楼A」。 */
    private val SPACED_ROOM = Regex("\\s+([A-Za-z]?)\\d{3,}$")

    /** 两点的直线距离（米）。 */
    fun distanceMeters(a: CampusPlace, b: CampusPlace): Double {
        val dLat = (a.lat - b.lat) * 111_320.0
        val dLon = (a.lon - b.lon) * 111_320.0 * cos((a.lat + b.lat) / 2 * PI / 180)
        return sqrt(dLat * dLat + dLon * dLon)
    }

    /** 步行分钟：直线 × 1.3（校内路网的绕行）÷ 每分钟 75 米，至少 1 分钟。 */
    fun walkMinutes(a: CampusPlace, b: CampusPlace): Int =
        (distanceMeters(a, b) * WALK_DETOUR / WALK_METERS_PER_MIN).roundToInt().coerceAtLeast(1)

    /** [from] 附近最近的 [kind] 地点，按步行分钟排。 */
    fun nearest(from: CampusPlace, map: CampusMapData, kind: PlaceKind, count: Int = 3): List<Pair<CampusPlace, Int>> =
        map.places.filter { it.kind == kind && it !== from }
            .map { it to walkMinutes(from, it) }
            .sortedBy { it.second }
            .take(count)

    /**
     * 坐标（WGS-84，手机 GPS 原样给的就是）落在哪个校区、离哪栋楼最近。
     * 不在任何校区附近（外扩约 300 米）返回 null。
     */
    fun locate(lat: Double, lon: Double): Pair<CampusMapData, Pair<CampusPlace, Int>>? {
        val here = CampusPlace("当前位置", PlaceKind.OTHER, lat, lon)
        val pad = 0.003
        val map = all.firstOrNull { m ->
            lat in (m.minLat - pad)..(m.maxLat + pad) && lon in (m.minLon - pad)..(m.maxLon + pad)
        } ?: return null
        val nearest = map.places
            .filter { it.kind in setOf(PlaceKind.BUILDING, PlaceKind.LIBRARY, PlaceKind.CANTEEN, PlaceKind.DORM, PlaceKind.GATE) }
            .minByOrNull { distanceMeters(here, it) } ?: return null
        return map to (nearest to distanceMeters(here, nearest).toInt())
    }

    /** 方位：从 [a] 看 [b] 在哪个方向（「东北」）。 */
    fun bearing(a: CampusPlace, b: CampusPlace): String {
        val dy = b.lat - a.lat
        val dx = (b.lon - a.lon) * cos(a.lat * PI / 180)
        val angle = kotlin.math.atan2(dy, dx) * 180 / PI
        return when {
            angle >= 157.5 || angle < -157.5 -> "西"
            angle >= 112.5 -> "西北"
            angle >= 67.5 -> "北"
            angle >= 22.5 -> "东北"
            angle >= -22.5 -> "东"
            angle >= -67.5 -> "东南"
            angle >= -112.5 -> "南"
            else -> "西南"
        }
    }

    private const val WALK_DETOUR = 1.3
    private const val WALK_METERS_PER_MIN = 75.0
}

/** 解 Google polyline（精度 1e-5）成 (lat, lon) 列表。 */
fun decodePolyline(encoded: String): List<Pair<Double, Double>> {
    val out = ArrayList<Pair<Double, Double>>()
    var i = 0
    var lat = 0
    var lon = 0
    fun next(): Int {
        var shift = 0
        var result = 0
        while (i < encoded.length) {
            val b = encoded[i++].code - 63
            result = result or ((b and 0x1f) shl shift)
            shift += 5
            if (b < 0x20) break
        }
        return if (result and 1 != 0) (result shr 1).inv() else result shr 1
    }
    while (i < encoded.length) {
        lat += next()
        lon += next()
        out += lat / 1e5 to lon / 1e5
    }
    return out
}
