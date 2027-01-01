package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.campusmap.CampusMaps
import com.xjtu.toolbox.campusmap.CampusRoads
import com.xjtu.toolbox.campusmap.PlaceKind
import com.xjtu.toolbox.home.SolarTerms
import com.xjtu.toolbox.html.dom.HtmlDom
import com.xjtu.toolbox.html.dom.HtmlElement
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.CAMPUS_TIME_ZONE_ID
import com.xjtu.toolbox.util.TermYears
import com.xjtu.toolbox.util.campusClockText
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatByteSize
import com.xjtu.toolbox.util.formatFixed
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.util.isDeviceOnCampusTime
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.weather.CampusWeatherStore
import com.xjtu.toolbox.weather.isRain
import com.xjtu.toolbox.weather.weatherDescription
import io.github.xjtudzhz.pinyin.Pinyin
import io.github.xjtudzhz.pinyin.PinyinSearch
import kotlin.math.abs
import kotlin.time.Clock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal const val WIDGET_STORE_PREFIX: String = "plugin_widget_"
private const val TERM_STATS_CACHE_STORE: String = "plugin_term_stats_cache"
private const val TERM_STATS_CACHE_KEY: String = "summary"
private const val WIDGET_SLOT_KEY: String = "card"
private const val MAX_WIDGET_TITLE_CHARS: Int = 48
private const val MAX_WIDGET_VALUE_CHARS: Int = 48
private const val MAX_WIDGET_SUBTITLE_CHARS: Int = 80
private const val MATCH_DAYS: Int = 7
private const val MATCH_PERIODS: Int = 11
private const val MAX_MATCH_PARTICIPANTS: Int = 32

private const val MAX_PINYIN_TEXT_CHARS: Int = 256
private const val MAX_PINYIN_QUERY_CHARS: Int = 128
private const val MAX_PINYIN_MATCH_TEXT_CHARS: Int = 1_024
private const val MAX_PINYIN_SEARCH_ITEMS: Int = 500
private const val MAX_PINYIN_FIELDS_PER_ITEM: Int = 16
private const val MAX_PINYIN_TOTAL_WORKLOAD_CHARS: Int = 32_768
private const val MAX_HTML_CHARS: Int = 1024 * 1024
private const val MAX_HTML_NESTING_DEPTH: Int = 128
private const val MAX_MARKDOWN_CHARS: Int = 512 * 1024
private const val MAX_PARSE_ITEMS: Int = 500
private const val MAX_FIXED_FORMAT_VALUE: Double = 1e15
private const val MAX_SAFE_SCALED_LONG: Double = 9e18

private val SAFE_HTML_ATTRS = listOf(
    "id", "class", "href", "src", "alt", "title", "name", "content", "type", "value", "role", "data-id",
)
private val CAMPUS_PLACE_KINDS = mapOf(
    "building" to PlaceKind.BUILDING,
    "canteen" to PlaceKind.CANTEEN,
    "library" to PlaceKind.LIBRARY,
    "dorm" to PlaceKind.DORM,
    "gate" to PlaceKind.GATE,
    "sport" to PlaceKind.SPORT,
    "shop" to PlaceKind.SHOP,
    "landmark" to PlaceKind.LANDMARK,
    "other" to PlaceKind.OTHER,
)
private val UNORDERED_LIST_PATTERN = Regex("^[-*+]\\s+")
private val ORDERED_LIST_PATTERN = Regex("^\\d+\\.\\s+")

private data class PortalLinkEntry(
    val id: String,
    val title: String,
    val category: String,
    val url: String,
)

private val CURATED_YWTB_PORTAL_LINKS: List<PortalLinkEntry> = listOf(
    PortalLinkEntry("ehall", "师生综合服务大厅", "service", "https://ehall.xjtu.edu.cn/"), // l10n-ignore
    PortalLinkEntry("jwxt", "教务管理系统", "academic", "https://jwxt.xjtu.edu.cn/"), // l10n-ignore
    PortalLinkEntry("lms", "思源学习空间", "learning", "https://lms.xjtu.edu.cn/"), // l10n-ignore
    PortalLinkEntry("library", "图书馆", "learning", "https://www.lib.xjtu.edu.cn/"), // l10n-ignore
    PortalLinkEntry("webvpn", "校外 WebVPN", "network", "https://webvpn.xjtu.edu.cn/"), // l10n-ignore
    PortalLinkEntry("card", "校园卡", "campus_life", "https://ncard.xjtu.edu.cn/"), // l10n-ignore
    PortalLinkEntry("ywtb", "一网通办", "service", "https://ywtb.xjtu.edu.cn/"), // l10n-ignore
    PortalLinkEntry("mail", "学生邮箱", "service", "https://stu.xjtu.edu.cn/"), // l10n-ignore
)

internal fun widgetStoreNameFor(pluginId: String): String {
    require(PLUGIN_ID_PATTERN.matches(pluginId)) { "Invalid pluginId: $pluginId" }
    val name = "$WIDGET_STORE_PREFIX${pluginId.replace('.', '-')}"
    require(name !in PluginSharedCapabilityHost.HOST_STORE_NAMES) { "Plugin widget store collides with host store" }
    return name
}

internal suspend fun PluginSharedCapabilityHost.handleDzpzRead(
    pluginId: String,
    method: String,
    rawArgsJson: String,
): String {
    val delegate = delegates.dzpzRead ?: return err("capability_unsupported")
    return delegate(pluginId, method, rawArgsJson)
}

internal suspend fun PluginSharedCapabilityHost.handleIclassfaceRead(
    pluginId: String,
    method: String,
    rawArgsJson: String,
): String {
    val delegate = delegates.iclassfaceRead ?: return err("capability_unsupported")
    return delegate(pluginId, method, rawArgsJson)
}

internal suspend fun PluginSharedCapabilityHost.handleInboxRead(
    pluginId: String,
    method: String,
    rawArgsJson: String,
): String {
    val delegate = delegates.inboxRead ?: return err("capability_unsupported")
    return delegate(pluginId, method, rawArgsJson)
}

internal suspend fun PluginSharedCapabilityHost.handleEbookShelf(
    pluginId: String,
    method: String,
    rawArgsJson: String,
): String {
    val delegate = delegates.ebookShelf ?: return err("capability_unsupported")
    return delegate(pluginId, method, rawArgsJson)
}

internal suspend fun PluginSharedCapabilityHost.handleTermStats(
    pluginId: String,
    method: String,
    rawArgsJson: String,
): String {
    delegates.termStats?.let { return it(pluginId, method, rawArgsJson) }
    val raw = delegates.keyValueFactory(TERM_STATS_CACHE_STORE).getString(TERM_STATS_CACHE_KEY)
    val parsed = raw?.takeIf { it.isNotBlank() }?.let {
        runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull()
    }
    return buildJsonObject {
        put("ok", true)
        put("source", if (parsed == null) "cache_empty" else "cache")
        put("summary", parsed ?: JsonObject(emptyMap()))
    }.toString()
}

internal suspend fun PluginSharedCapabilityHost.handleYwtbPortal(
    method: String,
    methodLower: String,
    args: JsonObject,
    rawArgsJson: String,
): String {
    delegates.ywtbPortal?.let { return it(method, rawArgsJson) }
    val items = when (methodLower) {
        "list", "get", "catalog", "all" -> CURATED_YWTB_PORTAL_LINKS
        "search", "find" -> {
            val query = args["query"].pluginStringValue?.trim() ?: return err("invalid_arguments")
            if (query.isEmpty()) CURATED_YWTB_PORTAL_LINKS else filterPortalLinks(query)
        }
        else -> return err("unsupported_method")
    }
    return buildJsonObject {
        put("ok", true)
        put("source", "builtin")
        put("items", buildJsonArray {
            items.forEach { entry ->
                add(buildJsonObject {
                    put("id", entry.id)
                    put("title", entry.title)
                    put("category", entry.category)
                    put("url", entry.url)
                })
            }
        })
    }.toString()
}

private fun filterPortalLinks(query: String): List<PortalLinkEntry> =
    CURATED_YWTB_PORTAL_LINKS.filter { entry ->
        entry.id.contains(query, ignoreCase = true) ||
            entry.category.contains(query, ignoreCase = true) ||
            entry.url.contains(query, ignoreCase = true) ||
            PinyinSearch.bestMatch(listOf(entry.id, entry.title, entry.category), query) != null
    }

internal fun PluginSharedCapabilityHost.handleScheduleMatch(
    methodLower: String,
    args: JsonObject,
): String = when (methodLower) {
    "invertbusyslots", "invert" -> handleInvertBusySlots(args)
    "matchfreeslots", "match" -> handleMatchFreeSlots(args)
    else -> err("unsupported_method")
}

private fun PluginSharedCapabilityHost.handleInvertBusySlots(args: JsonObject): String {
    val grid = createBusyGrid()
    val count = when {
        "busy" in args -> {
            val busy = args["busy"] as? JsonArray ?: return err("invalid_arguments")
            if (!markBusyArray(grid, busy)) return err("invalid_arguments")
            1
        }
        "participants" in args -> parseParticipantsIntoGrid(grid, args["participants"], allowEmpty = true)
            ?: return err("invalid_arguments")
        else -> return err("invalid_arguments")
    }
    return buildFreeSlotsJson(grid, count)
}

private fun PluginSharedCapabilityHost.handleMatchFreeSlots(args: JsonObject): String {
    val grid = createBusyGrid()
    val count = parseParticipantsIntoGrid(grid, args["participants"], allowEmpty = false)
        ?: return err("invalid_arguments")
    return buildFreeSlotsJson(grid, count)
}

private fun createBusyGrid(): Array<BooleanArray> = Array(MATCH_DAYS) { BooleanArray(MATCH_PERIODS) }

private fun PluginSharedCapabilityHost.parseParticipantsIntoGrid(
    grid: Array<BooleanArray>,
    element: JsonElement?,
    allowEmpty: Boolean,
): Int? {
    val participants = element as? JsonArray ?: return null
    if (participants.size > MAX_MATCH_PARTICIPANTS) return null
    if (!allowEmpty && participants.isEmpty()) return null
    for (item in participants) {
        val obj = item as? JsonObject ?: return null
        val busyEl = obj["busy"] ?: continue
        if (busyEl is JsonNull) continue
        val busyArr = busyEl as? JsonArray ?: return null
        if (!markBusyArray(grid, busyArr)) return null
    }
    return participants.size
}

private fun PluginSharedCapabilityHost.markBusyArray(
    grid: Array<BooleanArray>,
    busy: JsonArray,
): Boolean {
    for (entry in busy) {
        if (!markBusyEntry(grid, entry)) return false
    }
    return true
}

private fun PluginSharedCapabilityHost.markBusyEntry(
    grid: Array<BooleanArray>,
    entry: JsonElement,
): Boolean = when (entry) {
    is JsonArray -> markBusyPair(grid, entry)
    is JsonObject -> markBusyObject(grid, entry)
    else -> false
}

private fun PluginSharedCapabilityHost.markBusyPair(
    grid: Array<BooleanArray>,
    pair: JsonArray,
): Boolean {
    if (pair.size != 2) return false
    val day = pair[0].strictIntOrNull() ?: return false
    val period = pair[1].strictIntOrNull() ?: return false
    if (day !in 1..MATCH_DAYS || period !in 1..MATCH_PERIODS) return false
    grid[day - 1][period - 1] = true
    return true
}

private fun PluginSharedCapabilityHost.markBusyObject(
    grid: Array<BooleanArray>,
    obj: JsonObject,
): Boolean {
    val day = obj["day"].strictIntOrNull() ?: return false
    if (day !in 1..MATCH_DAYS) return false
    val hasRange = "startPeriod" in obj || "endPeriod" in obj
    if (!hasRange) {
        val period = obj["period"].strictIntOrNull() ?: return false
        if (period !in 1..MATCH_PERIODS) return false
        grid[day - 1][period - 1] = true
        return true
    }
    val start = obj["startPeriod"].strictIntOrNull() ?: return false
    val end = obj["endPeriod"].strictIntOrNull() ?: return false
    if (start !in 1..MATCH_PERIODS || end !in 1..MATCH_PERIODS || start > end) return false
    for (p in start..end) grid[day - 1][p - 1] = true
    return true
}

private fun buildFreeSlotsJson(grid: Array<BooleanArray>, participantCount: Int): String {
    var freeCount = 0
    val freeSlots = buildJsonArray {
        for (d in 0 until MATCH_DAYS) {
            for (p in 0 until MATCH_PERIODS) {
                if (!grid[d][p]) {
                    freeCount++
                    add(buildJsonArray {
                        add(JsonPrimitive(d + 1))
                        add(JsonPrimitive(p + 1))
                    })
                }
            }
        }
    }
    val byDay = buildJsonArray {
        for (d in 0 until MATCH_DAYS) {
            add(buildJsonObject {
                put("day", d + 1)
                put("ranges", buildDayFreeRanges(grid[d]))
            })
        }
    }
    return buildJsonObject {
        put("ok", true)
        put("days", MATCH_DAYS)
        put("periods", MATCH_PERIODS)
        put("participantCount", participantCount)
        put("freeSlotCount", freeCount)
        put("freeSlots", freeSlots)
        put("byDay", byDay)
    }.toString()
}

private fun buildDayFreeRanges(busyDay: BooleanArray): JsonArray = buildJsonArray {
    var p = 0
    while (p < MATCH_PERIODS) {
        if (busyDay[p]) {
            p++
            continue
        }
        val start = p + 1
        while (p < MATCH_PERIODS && !busyDay[p]) p++
        add(buildJsonObject {
            put("startPeriod", start)
            put("endPeriod", p)
        })
    }
}

internal fun PluginSharedCapabilityHost.handleWidgetSlot(
    call: PluginCapabilityCall,
    methodLower: String,
    args: JsonObject,
): String {
    val store = delegates.keyValueFactory(widgetStoreNameFor(call.pluginId))
    return withActiveWidget(call) {
        when (methodLower) {
            "set", "write", "put", "publish" -> setWidgetSlot(store, args)
            "get", "read" -> getWidgetSlot(store)
            "clear", "remove", "delete" -> {
                store.clear()
                buildJsonObject {
                    put("ok", true)
                    put("cleared", true)
                }.toString()
            }
            else -> err("unsupported_method")
        }
    }
}

private fun PluginSharedCapabilityHost.setWidgetSlot(
    store: com.xjtu.toolbox.platform.KeyValueStore,
    args: JsonObject,
): String {
    val title = args["title"].pluginStringValue?.takeIf { it.isNotBlank() && it.length <= MAX_WIDGET_TITLE_CHARS }
        ?: return err("invalid_arguments")
    val value = args["value"].pluginStringValue?.takeIf { it.length <= MAX_WIDGET_VALUE_CHARS }
        ?: return err("invalid_arguments")
    val subtitle = args["subtitle"].pluginStringValue.orEmpty()
    if (subtitle.length > MAX_WIDGET_SUBTITLE_CHARS) return err("invalid_arguments")
    val endsAtMs = when (val el = args["endsAtMs"]) {
        null, is JsonNull -> null
        else -> el.strictLongOrNull() ?: return err("invalid_arguments")
    }
    val routePage = when (val el = args["routePage"]) {
        null, is JsonNull -> null
        else -> {
            val raw = el.pluginStringValue?.trim() ?: return err("invalid_arguments")
            if (raw.isEmpty()) null
            else if (!isSafeOpenableRoute(raw)) return err("route_not_allowed")
            else appRouteOf(raw)?.id?.takeIf(::isSafeOpenableRoute) ?: return err("route_not_allowed")
        }
    }
    val card = buildJsonObject {
        put("title", title)
        put("value", value)
        put("subtitle", subtitle)
        if (endsAtMs == null) put("endsAtMs", JsonNull) else put("endsAtMs", endsAtMs)
        putNullableString("routePage", routePage)
    }
    store.putString(WIDGET_SLOT_KEY, card.toString())
    return buildJsonObject {
        put("ok", true)
        put("widget", card)
    }.toString()
}

private fun getWidgetSlot(store: com.xjtu.toolbox.platform.KeyValueStore): String {
    val raw = store.getString(WIDGET_SLOT_KEY)
    val widget = raw?.takeIf { it.isNotBlank() }?.let {
        runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull()
    }
    return buildJsonObject {
        put("ok", true)
        put("widget", widget ?: JsonNull)
    }.toString()
}

// --- Moved pure core/time/text/map handlers to keep PluginSharedCapabilityHost.kt under 10 KB literals ---

internal fun PluginSharedCapabilityHost.handleCoreI18n(methodLower: String, args: JsonObject): String = when (methodLower) {
    "locale", "get", "info" -> buildJsonObject {
        put("ok", true)
        put("locale", AppLocale.current.tag)
        put("preference", AppLocale.preference.storageKey)
    }.toString()
    "formatbytesize", "bytesize" -> {
        val bytes = args["bytes"].strictLongOrNull() ?: return err("invalid_arguments")
        if (bytes < 0L) return err("invalid_arguments")
        buildJsonObject {
            put("ok", true)
            put("bytes", bytes)
            put("formatted", formatByteSize(bytes))
        }.toString()
    }
    "formatnumber", "number" -> {
        val value = args["value"].strictDoubleOrNull() ?: return err("invalid_arguments")
        val digits = (args["digits"].strictIntOrNull() ?: 2).coerceIn(0, 8)
        buildJsonObject {
            put("ok", true)
            put("formatted", formatNumberSafe(value, digits))
        }.toString()
    }
    else -> err("unsupported_method")
}

private fun formatNumberSafe(value: Double, digits: Int): String {
    if (!value.isFinite() || abs(value) > MAX_FIXED_FORMAT_VALUE) return value.toString()
    var factor = 1.0
    repeat(digits) { factor *= 10.0 }
    return if (abs(value) * factor > MAX_SAFE_SCALED_LONG) value.toString() else formatFixed(value, digits)
}

internal fun PluginSharedCapabilityHost.handleCoreCampusTime(methodLower: String, args: JsonObject): String =
    when (methodLower) {
        "now", "get", "info" -> campusTimeNowJson(args)
        "periods", "schedule", "classtimes" -> campusPeriodsJson(args)
        "term", "academicterm" -> campusAcademicTermJson(args)
        "solarterm" -> campusSolarTermJson(args)
        "sectionscale" -> campusSectionScaleJson(args)
        else -> err("unsupported_method")
    }

private fun PluginSharedCapabilityHost.campusTimeNowJson(args: JsonObject): String {
    val epochMs = args["epochMs"]?.takeUnless { it is JsonNull }?.let {
        it.strictLongOrNull() ?: return err("invalid_arguments")
    } ?: Clock.System.now().toEpochMilliseconds()
    val dt = campusDateTimeOf(epochMs)
    val date = dt.date
    val month = date.month.ordinal + 1
    val minuteOfDay = dt.hour * 60 + dt.minute
    val timeText = "${formatTwoDigits(dt.hour)}:${formatTwoDigits(dt.minute)}:${formatTwoDigits(dt.second)}"
    val termCode = XjtuTime.expectedTermCode(date)
    val solarTerm = SolarTerms.of(date)
    return buildJsonObject {
        put("ok", true)
        put("timeZoneId", CAMPUS_TIME_ZONE_ID)
        put("epochMs", epochMs)
        put("isoDate", date.toString())
        put("isoTime", timeText)
        put("isoDateTime", "${date}T$timeText+08:00")
        put("clockText", campusClockText(epochMs))
        put("minuteOfDay", minuteOfDay)
        put("minuteOfDayText", minuteOfDayText(minuteOfDay))
        put("weekdayIso", date.dayOfWeek.ordinal + 1)
        put("year", date.year)
        put("month", month)
        put("day", date.day)
        put("hour", dt.hour)
        put("minute", dt.minute)
        put("second", dt.second)
        put("isSummerTime", XjtuTime.isSummerTime(month))
        put("academicYear", XjtuTime.currentAcademicYear(date))
        putNullableString("expectedTermCode", termCode)
        putNullableString("solarTerm", solarTerm)
        put("isDeviceOnCampusTime", isDeviceOnCampusTime())
    }.toString()
}

private fun PluginSharedCapabilityHost.campusPeriodsJson(args: JsonObject): String {
    val summer = args["summer"].pluginBoolValue ?: XjtuTime.isSummerTime()
    return buildJsonObject {
        put("ok", true)
        put("isSummerTime", summer)
        put("periods", buildJsonArray {
            for ((section, t) in XjtuTime.getAllTimes(summer)) {
                add(buildJsonObject {
                    put("section", section)
                    put("start", t.start.toString())
                    put("end", t.end.toString())
                    put("attendanceStart", t.attendanceStart.toString())
                    put("attendanceEnd", t.attendanceEnd.toString())
                })
            }
        })
    }.toString()
}

private fun PluginSharedCapabilityHost.campusAcademicTermJson(args: JsonObject): String {
    val label = args["label"].pluginStringValue
    if (label != null) {
        return buildJsonObject {
            put("ok", true)
            put("label", label)
            val startYear = TermYears.academicStartYear(label)
            if (startYear == null) put("academicYear", JsonNull) else put("academicYear", startYear)
            put("displayTerm", XjtuTime.displayTerm(label))
        }.toString()
    }
    val date = parseOptionalLocalDate(args["date"]) ?: return err("invalid_arguments")
    val termCode = XjtuTime.expectedTermCode(date)
    return buildJsonObject {
        put("ok", true)
        put("date", date.toString())
        put("academicYear", XjtuTime.currentAcademicYear(date))
        putNullableString("expectedTermCode", termCode)
        putNullableString("displayTerm", termCode?.let(XjtuTime::displayTerm))
    }.toString()
}

private fun PluginSharedCapabilityHost.campusSolarTermJson(args: JsonObject): String {
    val date = parseOptionalLocalDate(args["date"]) ?: return err("invalid_arguments")
    return buildJsonObject {
        put("ok", true)
        put("date", date.toString())
        putNullableString("solarTerm", SolarTerms.of(date))
    }.toString()
}

private fun PluginSharedCapabilityHost.campusSectionScaleJson(args: JsonObject): String {
    val minuteOfDay = args["minuteOfDay"].strictIntOrNull() ?: return err("invalid_arguments")
    val summer = args["summer"].pluginBoolValue ?: XjtuTime.isSummerTime()
    return buildJsonObject {
        put("ok", true)
        put("minuteOfDay", minuteOfDay)
        put("isSummerTime", summer)
        put("scale", XjtuTime.sectionScaleOf(minuteOfDay, summer).toDouble())
    }.toString()
}

internal fun PluginSharedCapabilityHost.handleCoreThemeSkin(): String {
    delegates.themeSkin?.let { return it() }
    val isDark = delegates.isDarkTheme()
    val primary = delegates.primaryColor()
    return buildJsonObject {
        put("ok", true)
        put("skinId", "default")
        put("isDark", isDark)
        put("primaryColor", primary)
        put("primaryHex", formatArgbHex(primary))
        put("backgroundHex", if (isDark) "#FF121212" else "#FFFFFFFF")
        put("surfaceHex", if (isDark) "#FF1E1E1E" else "#FFF7F7F7")
        put("onSurfaceHex", if (isDark) "#FFEAEAEA" else "#FF1C1C1C")
    }.toString()
}

internal fun PluginSharedCapabilityHost.handlePinyinSearch(methodLower: String, args: JsonObject): String =
    when (methodLower) {
        "match", "matches" -> pinyinMatchJson(args)
        "search", "rank", "searchranked" -> pinyinSearchJson(args)
        "readings" -> pinyinReadingsJson(args)
        else -> err("unsupported_method")
    }

private fun PluginSharedCapabilityHost.pinyinMatchJson(args: JsonObject): String {
    val text = args["text"].pluginStringValue ?: return err("invalid_arguments")
    val query = args["query"].pluginStringValue ?: return err("invalid_arguments")
    if (query.length > MAX_PINYIN_QUERY_CHARS || text.length > MAX_PINYIN_MATCH_TEXT_CHARS) {
        return err("input_too_large")
    }
    val fuzzy = args["fuzzy"].pluginBoolValue ?: true
    val kind = PinyinSearch.match(text, query, fuzzy)
    return buildJsonObject {
        put("ok", true)
        put("matched", kind != null)
        putNullableString("kind", kind?.name?.lowercase())
    }.toString()
}

private fun PluginSharedCapabilityHost.pinyinSearchJson(args: JsonObject): String {
    val query = args["query"].pluginStringValue ?: return err("invalid_arguments")
    val items = args["items"] as? JsonArray ?: return err("invalid_arguments")
    if (query.length > MAX_PINYIN_QUERY_CHARS || items.size > MAX_PINYIN_SEARCH_ITEMS) {
        return err("input_too_large")
    }
    val fuzzy = args["fuzzy"].pluginBoolValue ?: true
    if (query.isBlank()) {
        return buildJsonObject {
            put("ok", true)
            put("results", buildJsonArray {})
        }.toString()
    }
    var workloadChars = 0
    val ranked = mutableListOf<Triple<Int, PinyinSearch.Kind, JsonElement>>()
    for ((idx, elem) in items.withIndex()) {
        val fields = extractPinyinFields(elem) ?: return err("invalid_arguments")
        if (fields.size > MAX_PINYIN_FIELDS_PER_ITEM || fields.any { it.length > MAX_PINYIN_MATCH_TEXT_CHARS }) {
            return err("input_too_large")
        }
        workloadChars += fields.sumOf { it.length }
        if (workloadChars > MAX_PINYIN_TOTAL_WORKLOAD_CHARS) return err("input_too_large")
        val kind = PinyinSearch.bestMatch(fields, query, fuzzy) ?: continue
        ranked += Triple(idx, kind, elem)
    }
    ranked.sortBy { it.second }
    return buildJsonObject {
        put("ok", true)
        put("results", buildJsonArray {
            for ((idx, kind, elem) in ranked) {
                add(buildJsonObject {
                    put("index", idx)
                    put("kind", kind.name.lowercase())
                    put("item", elem)
                })
            }
        })
    }.toString()
}

private fun extractPinyinFields(elem: JsonElement): List<String>? = when (elem) {
    is JsonPrimitive -> if (elem.isString) listOf(elem.content) else null
    is JsonObject -> buildList {
        (elem["fields"] as? JsonArray)?.forEach { f -> f.pluginStringValue?.let(::add) }
        listOf("text", "title", "name").forEach { key -> elem[key].pluginStringValue?.let(::add) }
    }
    else -> null
}

private fun PluginSharedCapabilityHost.pinyinReadingsJson(args: JsonObject): String {
    val text = args["text"].pluginStringValue ?: args["char"].pluginStringValue ?: return err("invalid_arguments")
    if (text.length > MAX_PINYIN_TEXT_CHARS) return err("invalid_arguments")
    return buildJsonObject {
        put("ok", true)
        put("readings", buildJsonArray {
            for (ch in text) {
                add(buildJsonObject {
                    put("char", ch.toString())
                    put("isHan", Pinyin.isHan(ch))
                    put("readings", buildJsonArray {
                        Pinyin.readingsOf(ch).forEach { add(JsonPrimitive(it)) }
                    })
                })
            }
        })
    }.toString()
}

private fun exceedsHtmlNestingDepth(root: HtmlElement): Boolean {
    val stack = ArrayDeque<Pair<HtmlElement, Int>>()
    stack.addLast(root to 0)
    while (stack.isNotEmpty()) {
        val (el, depth) = stack.removeLast()
        if (depth > MAX_HTML_NESTING_DEPTH) return true
        for (child in el.childNodes()) {
            if (child is HtmlElement) stack.addLast(child to depth + 1)
        }
    }
    return false
}

internal fun PluginSharedCapabilityHost.handleHtmlParse(methodLower: String, args: JsonObject): String {
    val html = args["html"].pluginStringValue ?: return err("invalid_arguments")
    if (html.length > MAX_HTML_CHARS) return err("input_too_large")
    return when (methodLower) {
        "extracttext", "text" -> {
            val body = HtmlDom.parseBody(html)
            if (exceedsHtmlNestingDepth(body)) return err("input_too_large")
            buildJsonObject {
                put("ok", true)
                put("text", body.text())
                put("wholeText", body.wholeText())
            }.toString()
        }
        "links" -> htmlLinksJson(html, args)
        "query", "select" -> htmlQueryJson(html, args)
        else -> err("unsupported_method")
    }
}

private fun PluginSharedCapabilityHost.htmlLinksJson(html: String, args: JsonObject): String {
    val limit = (args["limit"].strictIntOrNull() ?: 200).coerceIn(1, MAX_PARSE_ITEMS)
    val body = HtmlDom.parseBody(html)
    if (exceedsHtmlNestingDepth(body)) return err("input_too_large")
    val links = body.elements().filter { it.tag == "a" && it.hasAttr("href") }.take(limit).toList()
    return buildJsonObject {
        put("ok", true)
        put("links", buildJsonArray {
            links.forEach { a ->
                add(buildJsonObject {
                    put("href", a.attr("href"))
                    put("text", a.text())
                })
            }
        })
    }.toString()
}

private fun PluginSharedCapabilityHost.htmlQueryJson(html: String, args: JsonObject): String {
    val selector = args["selector"].pluginStringValue?.trim()?.takeIf { it.isNotEmpty() }
        ?: return err("invalid_arguments")
    val limit = (args["limit"].strictIntOrNull() ?: 100).coerceIn(1, MAX_PARSE_ITEMS)
    val parsedSelector = parseSimpleSelector(selector) ?: return err("invalid_arguments")
    val root = HtmlDom.parseDocument(html)
    if (exceedsHtmlNestingDepth(root)) return err("input_too_large")
    val matched = root.elements().filter { matchesSimpleSelector(it, parsedSelector) }.take(limit).toList()
    return buildJsonObject {
        put("ok", true)
        put("elements", buildJsonArray {
            matched.forEach { el ->
                add(buildJsonObject {
                    put("tag", el.tag)
                    put("text", el.text())
                    put("attrs", buildJsonObject {
                        for (attrName in SAFE_HTML_ATTRS) {
                            if (el.hasAttr(attrName)) put(attrName, el.attr(attrName))
                        }
                    })
                })
            }
        })
    }.toString()
}

internal fun PluginSharedCapabilityHost.handleMarkdown(methodLower: String, args: JsonObject): String {
    val markdown = args["markdown"].pluginStringValue ?: args["text"].pluginStringValue
        ?: return err("invalid_arguments")
    if (markdown.length > MAX_MARKDOWN_CHARS) return err("input_too_large")
    val maxLength = args["maxLength"]?.takeUnless { it is JsonNull }?.let {
        (it.strictIntOrNull() ?: return err("invalid_arguments")).coerceIn(1, MAX_MARKDOWN_CHARS)
    }
    return when (methodLower) {
        "plaintext", "strip", "summary" -> buildJsonObject {
            put("ok", true)
            put("text", cappedPlainText(markdown, maxLength))
        }.toString()
        "headings" -> buildJsonObject {
            put("ok", true)
            put("headings", buildMarkdownHeadingsJson(markdown))
        }.toString()
        "links" -> buildJsonObject {
            put("ok", true)
            put("links", buildMarkdownLinksJson(markdown))
        }.toString()
        "analyze", "parse" -> buildJsonObject {
            put("ok", true)
            put("text", cappedPlainText(markdown, maxLength))
            put("headings", buildMarkdownHeadingsJson(markdown))
            put("links", buildMarkdownLinksJson(markdown))
        }.toString()
        else -> err("unsupported_method")
    }
}

private fun cappedPlainText(markdown: String, maxLength: Int?): String =
    markdownToPlainText(markdown).let { if (maxLength != null && it.length > maxLength) it.take(maxLength) else it }

internal suspend fun PluginSharedCapabilityHost.handleCampusMap(
    method: String,
    methodLower: String,
    args: JsonObject,
    rawArgsJson: String,
): String {
    val explicitTool = args["tool"].pluginStringValue?.trim() ?: args["name"].pluginStringValue?.trim()
    if (explicitTool != null && explicitTool != "campus_map") return err("tool_not_allowed")
    delegates.campusMap?.let { return it(method, rawArgsJson) }
    val effectiveArgs = args["args"] as? JsonObject ?: args
    return when (methodLower) {
        "campuses", "listcampuses", "list" -> campusListJson()
        "find", "lookup" -> campusFindJson(effectiveArgs)
        "route", "walk" -> computeCampusRouteJson(effectiveArgs)
        "nearest", "near" -> computeCampusNearestJson(effectiveArgs)
        "call", "execute", "invoke", "campus_map" -> dispatchCampusMapCall(effectiveArgs)
        else -> err("unsupported_method")
    }
}

private fun campusListJson(): String = buildJsonObject {
    put("ok", true)
    put("attribution", CampusMaps.ATTRIBUTION)
    put("campuses", buildJsonArray {
        CampusMaps.all.forEach { m ->
            add(buildJsonObject {
                put("campus", m.campus)
                put("placeCount", m.places.size)
                put("minLat", m.minLat)
                put("minLon", m.minLon)
                put("maxLat", m.maxLat)
                put("maxLon", m.maxLon)
            })
        }
    })
}.toString()

private fun PluginSharedCapabilityHost.campusFindJson(effectiveArgs: JsonObject): String {
    val query = firstNonBlankArg(effectiveArgs, "query", "place", "from") ?: return err("invalid_arguments")
    val campus = effectiveArgs["campus"].pluginStringValue?.trim()?.takeIf { it.isNotEmpty() }
    val hit = CampusMaps.find(query, campus)
    return buildJsonObject {
        put("ok", true)
        put("attribution", CampusMaps.ATTRIBUTION)
        put("found", hit != null)
        if (hit != null) {
            val (map, place) = hit
            put("place", buildJsonObject {
                put("campus", map.campus)
                put("name", place.name)
                put("kind", place.kind.name.lowercase())
                put("label", place.kind.label)
                put("lat", place.lat)
                put("lon", place.lon)
            })
        } else {
            put("place", JsonNull)
        }
    }.toString()
}

private fun PluginSharedCapabilityHost.dispatchCampusMapCall(effectiveArgs: JsonObject): String = when {
    effectiveArgs["to"].pluginStringValue?.isNotBlank() == true -> computeCampusRouteJson(effectiveArgs)
    effectiveArgs["near"].pluginStringValue?.isNotBlank() == true ||
        effectiveArgs["kind"].pluginStringValue?.isNotBlank() == true -> computeCampusNearestJson(effectiveArgs)
    else -> {
        val query = firstNonBlankArg(effectiveArgs, "from", "query", "place") ?: return err("invalid_arguments")
        val campus = effectiveArgs["campus"].pluginStringValue?.trim()?.takeIf { it.isNotEmpty() }
        val hit = CampusMaps.find(query, campus) ?: return err("place_not_found")
        buildJsonObject {
            put("ok", true)
            put("attribution", CampusMaps.ATTRIBUTION)
            put("campus", hit.first.campus)
            put("name", hit.second.name)
            put("kind", hit.second.kind.name.lowercase())
            put("lat", hit.second.lat)
            put("lon", hit.second.lon)
        }.toString()
    }
}

private fun firstNonBlankArg(args: JsonObject, vararg keys: String): String? =
    keys.firstNotNullOfOrNull { key -> args[key].pluginStringValue?.trim()?.takeIf { it.isNotEmpty() } }

private fun PluginSharedCapabilityHost.computeCampusRouteJson(args: JsonObject): String {
    val fromQ = firstNonBlankArg(args, "from") ?: return err("invalid_arguments")
    val toQ = firstNonBlankArg(args, "to") ?: return err("invalid_arguments")
    val campus = firstNonBlankArg(args, "campus")
    val (map, from) = CampusMaps.find(fromQ, campus) ?: return err("place_not_found")
    val to = CampusMaps.find(toQ, map.campus)?.second ?: return err("place_not_found")
    val roadRoute = CampusRoads.route(map, from, to)
    val distanceMeters = roadRoute?.meters ?: CampusMaps.distanceMeters(from, to).toInt()
    val walkMinutes = roadRoute?.minutes ?: CampusMaps.walkMinutes(from, to)
    return buildJsonObject {
        put("ok", true)
        put("attribution", CampusMaps.ATTRIBUTION)
        put("campus", map.campus)
        put("from", from.name)
        put("to", to.name)
        put("distanceMeters", distanceMeters)
        put("walkMinutes", walkMinutes)
        put("bearing", CampusMaps.bearing(from, to))
        put("onRoad", roadRoute != null)
        put("points", buildJsonArray {
            roadRoute?.points?.forEach { (lat, lon) ->
                add(buildJsonArray {
                    add(JsonPrimitive(lat))
                    add(JsonPrimitive(lon))
                })
            }
        })
    }.toString()
}

private fun PluginSharedCapabilityHost.computeCampusNearestJson(args: JsonObject): String {
    val fromQ = firstNonBlankArg(args, "from") ?: return err("invalid_arguments")
    val kindKey = firstNonBlankArg(args, "near", "kind")?.lowercase() ?: return err("invalid_arguments")
    val kind = CAMPUS_PLACE_KINDS[kindKey] ?: return err("invalid_arguments")
    val campus = firstNonBlankArg(args, "campus")
    val count = (args["count"].strictIntOrNull() ?: 3).coerceIn(1, 20)
    val (map, from) = CampusMaps.find(fromQ, campus) ?: return err("place_not_found")
    val nearest = CampusMaps.nearest(from, map, kind, count)
    return buildJsonObject {
        put("ok", true)
        put("attribution", CampusMaps.ATTRIBUTION)
        put("campus", map.campus)
        put("from", from.name)
        put("kind", kindKey)
        put("results", buildJsonArray {
            nearest.forEach { (place, minutes) ->
                add(buildJsonObject {
                    put("name", place.name)
                    put("kind", place.kind.name.lowercase())
                    put("lat", place.lat)
                    put("lon", place.lon)
                    put("walkMinutes", minutes)
                    put("bearing", CampusMaps.bearing(from, place))
                })
            }
        })
    }.toString()
}

internal suspend fun PluginSharedCapabilityHost.handleCampusWeather(
    methodLower: String,
    args: JsonObject,
    rawArgsJson: String,
): String {
    val explicitTool = firstNonBlankArg(args, "tool", "name")
    if (explicitTool != null && explicitTool != "get_campus_weather") return err("tool_not_allowed")
    if (methodLower !in PluginSharedCapabilityHost.DEFAULT_TOOL_QUERY_METHODS &&
        methodLower !in PluginSharedCapabilityHost.GENERIC_CALL_METHODS &&
        methodLower != "get_campus_weather"
    ) {
        return err("unsupported_method")
    }
    delegates.campusWeather?.let { return it(rawArgsJson) }
    val cached = CampusWeatherStore.cached()
    return buildJsonObject {
        put("ok", true)
        put("available", cached != null)
        if (cached == null) {
            put("weather", JsonNull)
        } else {
            put("weather", buildJsonObject {
                put("fetchedAt", cached.fetchedAt)
                putNullableBoolean("hasSnowCover", cached.hasSnowCover)
                put("current", buildJsonObject {
                    put("time", cached.current.time)
                    put("code", cached.current.code)
                    put("temperature", cached.current.temperature)
                    put("isRain", cached.current.isRain)
                    putNullableString("description", weatherDescription(cached.current.code))
                })
                put("hourlyCount", cached.hourly.size)
            })
        }
    }.toString()
}

private data class SimpleHtmlSelector(
    val tag: String?,
    val id: String?,
    val classes: List<String>,
)

private fun readSelectorSegment(s: String, start: Int): Pair<String, Int> {
    var i = start
    while (i < s.length && s[i] != '#' && s[i] != '.') i++
    return s.substring(start, i) to i
}

private fun parseSimpleSelector(raw: String): SimpleHtmlSelector? {
    val s = raw.trim()
    if (s.isEmpty() || s.any { it.isWhitespace() || it in ",>+~[]" }) return null
    val state = SelectorBuilderState()
    var i = 0
    while (i < s.length) {
        val ch = s[i]
        val (part, nextIdx) = readSelectorSegment(s, if (ch == '#' || ch == '.') i + 1 else i)
        if (!state.append(ch, part)) return null
        i = nextIdx
    }
    return state.build()
}

private class SelectorBuilderState {
    private var tag: String? = null
    private var id: String? = null
    private val classes = mutableListOf<String>()

    fun append(prefix: Char, part: String): Boolean {
        if (part.isEmpty()) return false
        return when (prefix) {
            '#' -> if (id != null) false else true.also { id = part }
            '.' -> true.also { classes += part }
            else -> if (tag != null || id != null || classes.isNotEmpty()) false else true.also { tag = part.lowercase() }
        }
    }

    fun build(): SimpleHtmlSelector? =
        SimpleHtmlSelector(tag, id, classes).takeIf { tag != null || id != null || classes.isNotEmpty() }
}

private fun matchesSimpleSelector(el: HtmlElement, selector: SimpleHtmlSelector): Boolean {
    if (selector.tag != null && selector.tag != "*" && el.tag != selector.tag) return false
    if (selector.id != null && el.attr("id") != selector.id) return false
    return selector.classes.all { el.hasClass(it) }
}

private data class CodeFence(val char: Char, val length: Int)

private fun parseOpeningFence(trimmed: String): CodeFence? {
    if (trimmed.length < 3) return null
    val ch = trimmed[0]
    if (ch != '`' && ch != '~') return null
    var len = 0
    while (len < trimmed.length && trimmed[len] == ch) len++
    if (len < 3) return null
    // CommonMark forbids backticks in the info string of a backtick-fenced code block.
    if (ch == '`' && trimmed.indexOf('`', startIndex = len) >= 0) return null
    return CodeFence(ch, len)
}

private fun isClosingFence(trimmed: String, openFence: CodeFence): Boolean {
    if (trimmed.length < openFence.length || trimmed[0] != openFence.char) return false
    var len = 0
    while (len < trimmed.length && trimmed[len] == openFence.char) len++
    // `trimmed` has trailing whitespace removed, so no trailing non-whitespace info text is allowed.
    return len >= openFence.length && len == trimmed.length
}

private fun parseAtxHeading(trimmed: String): Pair<Int, String>? {
    var level = 0
    while (level < trimmed.length && trimmed[level] == '#') level++
    if (level !in 1..6) return null
    if (level < trimmed.length && trimmed[level] != ' ' && trimmed[level] != '\t') return null
    val body = trimmed.substring(level).trim()
    val cleaned = stripClosingAtxHashes(body)
    return level to cleaned
}

private fun stripClosingAtxHashes(body: String): String {
    var end = body.length
    while (end > 0 && body[end - 1] == '#') end--
    if (end == body.length) return body
    if (end == 0) return ""
    return if (body[end - 1] == ' ' || body[end - 1] == '\t') body.substring(0, end).trim() else body
}

private data class ParsedInlineLink(
    val label: String,
    val url: String,
    val isImage: Boolean,
    val endIndex: Int,
)

private class InlineLinkScanner(private val line: String) {
    private var closeBracketIdx = -2
    private var closeParenIdx = -2

    fun tryParseAt(index: Int): ParsedInlineLink? {
        val isImage = line[index] == '!' && index + 1 < line.length && line[index + 1] == '['
        if (!isImage && line[index] != '[') return null
        val labelStart = if (isImage) index + 2 else index + 1
        val labelEnd = findCloseBracket(labelStart)
        if (labelEnd < 0 || labelEnd + 1 >= line.length || line[labelEnd + 1] != '(') return null
        val urlEnd = findCloseParen(labelEnd + 2)
        if (urlEnd < 0) return null
        val label = line.substring(labelStart, labelEnd).trim()
        val url = line.substring(labelEnd + 2, urlEnd).trim().substringBefore(' ')
        return ParsedInlineLink(label, url, isImage, urlEnd + 1)
    }

    private fun findCloseBracket(from: Int): Int {
        if (closeBracketIdx == -1 || closeBracketIdx >= from) return closeBracketIdx
        closeBracketIdx = line.indexOf(']', from)
        return closeBracketIdx
    }

    private fun findCloseParen(from: Int): Int {
        if (closeParenIdx == -1 || closeParenIdx >= from) return closeParenIdx
        closeParenIdx = line.indexOf(')', from)
        return closeParenIdx
    }
}

private fun extractInlineLinksFromLine(line: String): List<ParsedInlineLink> {
    val out = mutableListOf<ParsedInlineLink>()
    val scanner = InlineLinkScanner(line)
    var i = 0
    while (i < line.length && out.size < MAX_PARSE_ITEMS) {
        val link = scanner.tryParseAt(i)
        if (link == null) {
            i++
            continue
        }
        if (link.url.isNotEmpty()) out += link
        i = link.endIndex
    }
    return out
}

private fun isStandaloneUnderscore(line: String, index: Int): Boolean {
    if (line[index] != '_') return false
    return index == 0 || line[index - 1].isWhitespace() || index == line.lastIndex || line[index + 1].isWhitespace()
}

private fun stripInlineMarkdown(line: String, allowLinks: Boolean = true): String {
    val sb = StringBuilder(line.length)
    val scanner = if (allowLinks) InlineLinkScanner(line) else null
    var i = 0
    while (i < line.length) {
        val link = scanner?.tryParseAt(i)
        if (link != null) {
            sb.append(stripInlineMarkdown(link.label, allowLinks = false))
            i = link.endIndex
            continue
        }
        when {
            line.startsWith("**", i) || line.startsWith("__", i) || line.startsWith("~~", i) -> i += 2
            line[i] == '`' || line[i] == '*' || isStandaloneUnderscore(line, i) -> i++
            else -> sb.append(line[i++])
        }
    }
    return sb.toString()
}

private fun markdownToPlainText(markdown: String): String {
    val out = mutableListOf<String>()
    var openFence: CodeFence? = null
    for (rawLine in markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
        val trimmed = rawLine.trim()
        val currentFence = openFence
        if (currentFence == null) {
            val opening = parseOpeningFence(trimmed)
            if (opening != null) {
                openFence = opening
            } else {
                appendPlainMarkdownLine(out, trimmed)
            }
        } else if (isClosingFence(trimmed, currentFence)) {
            openFence = null
        } else {
            out += rawLine
        }
    }
    while (out.isNotEmpty() && out.last().isEmpty()) out.removeAt(out.lastIndex)
    return out.joinToString("\n")
}

private fun isHorizontalRuleLine(line: String): Boolean {
    val marker = line.firstOrNull() ?: return false
    if (marker != '-' && marker != '*' && marker != '_') return false
    var markers = 0
    for (ch in line) {
        when (ch) {
            marker -> markers++
            ' ', '\t', '\u000B', '\u000C' -> {}
            else -> return false
        }
    }
    return markers >= 3 && line.last() == marker
}

private fun appendPlainMarkdownLine(out: MutableList<String>, trimmed: String) {
    if (trimmed.isEmpty()) {
        if (out.isNotEmpty() && out.last().isNotEmpty()) out += ""
        return
    }
    if (isHorizontalRuleLine(trimmed)) return
    val stripped = stripInlineMarkdown(stripBlockPrefix(trimmed)).trim()
    if (stripped.isNotEmpty()) out += stripped
}

private fun stripBlockPrefix(trimmed: String): String {
    parseAtxHeading(trimmed)?.let { return it.second }
    return when {
        trimmed.startsWith(">") -> trimmed.removePrefix(">").trimStart()
        UNORDERED_LIST_PATTERN.containsMatchIn(trimmed) -> trimmed.replaceFirst(UNORDERED_LIST_PATTERN, "")
        ORDERED_LIST_PATTERN.containsMatchIn(trimmed) -> trimmed.replaceFirst(ORDERED_LIST_PATTERN, "")
        else -> trimmed
    }
}

private fun buildMarkdownHeadingsJson(markdown: String): JsonArray = buildJsonArray {
    var openFence: CodeFence? = null
    var count = 0
    val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    for ((index, rawLine) in lines.withIndex()) {
        val trimmed = rawLine.trim()
        val currentFence = openFence
        if (currentFence == null) {
            val opening = parseOpeningFence(trimmed)
            if (opening != null) {
                openFence = opening
                continue
            }
        } else {
            if (isClosingFence(trimmed, currentFence)) openFence = null
            continue
        }
        val heading = parseAtxHeading(trimmed) ?: continue
        add(buildJsonObject {
            put("level", heading.first)
            put("text", stripInlineMarkdown(heading.second))
            put("line", index + 1)
        })
        if (++count >= MAX_PARSE_ITEMS) break
    }
}

private fun buildMarkdownLinksJson(markdown: String): JsonArray = buildJsonArray {
    var openFence: CodeFence? = null
    var count = 0
    for (rawLine in markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
        val trimmed = rawLine.trim()
        val currentFence = openFence
        if (currentFence == null) {
            val opening = parseOpeningFence(trimmed)
            if (opening != null) {
                openFence = opening
                continue
            }
        } else {
            if (isClosingFence(trimmed, currentFence)) openFence = null
            continue
        }
        for (link in extractInlineLinksFromLine(rawLine)) {
            add(buildJsonObject {
                put("text", link.label)
                put("url", link.url)
                put("isImage", link.isImage)
            })
            if (++count >= MAX_PARSE_ITEMS) return@buildJsonArray
        }
    }
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putNullableString(key: String, value: String?) {
    if (value == null) put(key, JsonNull) else put(key, value)
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putNullableBoolean(key: String, value: Boolean?) {
    if (value == null) put(key, JsonNull) else put(key, value)
}
