package com.xjtu.toolbox.schedule
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.schedule.l10n.ScheduleStringsTable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlinx.datetime.toLocalDateTime
import com.xjtu.toolbox.util.CampusTimeZone

private const val TAG = "ScheduleDiff"

/** 快照与待提醒随账号走，换账号后不会拿别人的课表来比。 */
fun scheduleDiffStore(account: String? = AccountContext.activeAccountId): KeyValueStore =
    keyValueStore("schedule_diff" + AccountContext.scheduleSuffix(account))

/**
 * 课表变更检测：调课、停课、换教室。
 *
 * 学校改课表不会通知任何人，教务系统里直接就变了。用户下次打开 App 看到的是新的，
 * 但**没人告诉他哪里变了**——这正是最需要知道的一件事。
 *
 * 做法是把上一次拉到的课表按课程指纹存一份，下次拉到新的就比一遍。
 * 不额外发任何请求：日程页本来每次进来都要拉课表，这里只是顺手比对一下。
 *
 * 只在**网络拉到的新数据**上比，读缓存不比：缓存和快照本来就是同一份，
 * 比出来永远是"无变化"，白跑一趟。
 */
object ScheduleDiff {
    fun pendingForWidget(accountId: String?): String? {
        if (accountId.isNullOrEmpty()) return null
        val prefs = scheduleDiffStore(accountId)
        return prefs.withFreshSnapshot { pending(prefs) }
    }

    /**
     * 一节课的身份与内容分开：
     * - 身份 [key]：课程号 + 星期 + 起始节次。这是"哪一节课"。
     * - 内容 [fingerprint]：教室 + 周次位串 + 结束节次 + 教师。这是"这节课什么样"。
     *
     * 身份不含教室，否则换教室会被判成"删一节 + 加一节"，而不是"这节课换教室了"。
     */
    private fun keyOf(c: CourseItem) = "${c.courseCode}|${c.dayOfWeek}|${c.startSection}"

    private fun fingerprintOf(c: CourseItem) =
        "${c.location}|${c.weekBits}|${c.endSection}|${c.teacher}"

    /**
     * 同一身份下可能有多条：某几周临时换教室时，数据源会按教室拆成几条（周次互不重叠）。
     * 只有一条时与 [fingerprintOf] 完全相同，老快照不会因此误报。多条时把它们合成一份：
     * 教室按「教室[周次]」列全，周次取并集——临时换教室换到了哪一周也能比出来，而不是
     * 像 `associate` 那样只留下最后一条、把其余几条的变化悄悄吞掉。
     */
    internal fun groupFingerprint(group: List<CourseItem>): String {
        if (group.size == 1) return fingerprintOf(group.single())
        val sorted = group.sortedBy { it.getWeeks().firstOrNull() ?: Int.MAX_VALUE }
        val location = sorted.joinToString("、") { "${it.location}[${TermWeeks.formatRanges(it.getWeeks())}]" } // l10n-ignore
        val len = group.maxOf { it.weekBits.length }
        val bits = CharArray(len) { i -> if (group.any { it.weekBits.getOrNull(i) == '1' }) '1' else '0' }
        val ends = group.map { it.endSection }.distinct().sorted().joinToString(",")
        val teachers = group.map { it.teacher }.distinct().sorted().joinToString("、") // l10n-ignore
        return "$location|${bits.concatToString()}|$ends|$teachers"
    }

    @Serializable
    private data class Slot(val name: String, val fingerprint: String, val arrangement: String)

    @Serializable
    data class Change(
        val kind: Kind,
        val courseName: String,
        val detail: String,
        val before: String? = null,
        val after: String? = null,
    ) {
        enum class Kind { ADDED, REMOVED, MOVED }

        fun line(strings: ScheduleStringsTable = ScheduleStrings.current): String = when (kind) {
            Kind.ADDED -> strings.diffLineAdded(courseName, after ?: detail)
            Kind.REMOVED -> strings.diffLineRemoved(courseName, before ?: detail)
            Kind.MOVED -> strings.diffLineMoved(courseName, before ?: detail, after ?: detail)
        }
    }

    @Serializable
    data class Record(val time: Long, val term: String, val source: String, val changes: List<Change>) {
        /** 收纳按校园日期和明细去重，系统通知与气泡使用摘要。 */
        fun matches(key: String): Boolean {
            val inbox = key.startsWith("schedule:")
            val day = kotlin.time.Instant.fromEpochMilliseconds(time).toLocalDateTime(CampusTimeZone).date
            if (inbox && !key.startsWith("schedule:$day:")) return false
            // 点旧消息时，界面语言可能已经切换。
            return ResolvedLanguage.entries.any { language ->
                val strings = ScheduleStrings.of(language)
                if (inbox) {
                    val body = changes.joinToString("\n") { it.line(strings) }
                    key == "schedule:$day:${body.hashCode()}"
                } else {
                    ScheduleDiff.summarize(changes, strings)?.hashCode()?.toString() == key
                }
            }
        }
    }

    private val lock = Any()
    // 放在 snap* 集合键之外，备份时按完整 JSON 字符串处理。
    // 一次写入同时推进比对基线和历史，写入失败后重试不会重复追加。
    private const val STATE = "change_log_v1"
    private const val KEEP_MS = 30L * 24 * 60 * 60 * 1000

    @Serializable
    private data class State(
        val snapshots: Map<String, Map<String, Slot>> = emptyMap(),
        val records: List<Record> = emptyList(),
    )

    private fun read(prefs: KeyValueStore): State {
        val raw = prefs.getString(STATE) ?: return State()
        return runCatching { Json.decodeFromString<State>(raw) }.getOrNull() ?: State()
    }

    fun history(prefs: KeyValueStore, now: Long = Clock.System.now().toEpochMilliseconds()): List<Record> =
        synchronizedBlock(lock) {
            prefs.withFreshSnapshot {
                val state = read(prefs)
                val kept = state.records.filter { it.time >= now - KEEP_MS }
                if (kept.size != state.records.size) prefs.putString(STATE, Json.encodeToString(state.copy(records = kept)))
                kept
            }
        }

    private fun describe(course: CourseItem, strings: ScheduleStringsTable, language: ResolvedLanguage): String = with(course) {
        val weeks = TermWeeks.formatRanges(getWeeks())
        val day = localizedWeekdayShort(dayOfWeek, language)
        val time = if (endSection > startSection) strings.diffDaySectionRange(day, startSection, endSection)
        else strings.diffDaySection(day, startSection)
        listOfNotNull(
            weeks.takeIf { it.isNotBlank() }?.let { strings.diffWeekRange(it) },
            time,
            location.takeIf { it.isNotBlank() },
            teacher.takeIf { it.isNotBlank() },
        ).joinToString(" ")
    }

    /** 旧指纹没有课名。升级后首次比较沿用原来的指纹，停课只能回退到课号。 */
    private fun legacy(
        prefs: KeyValueStore, suffix: String, strings: ScheduleStringsTable, language: ResolvedLanguage,
    ): Map<String, Slot>? =
        prefs.getStringSet("$SNAPSHOT_PREFIX$suffix")?.mapNotNull { entry ->
            val key = entry.substringBefore("=>")
            if (key.isBlank() || key == entry) return@mapNotNull null
            val fp = entry.substringAfter("=>")
            val parts = fp.split('|', limit = 4)
            val time = key.split('|')
            val code = time.first().ifBlank { strings.diffUnnamedCourse }
            val day = time.getOrNull(1)?.toIntOrNull()
            val start = time.getOrNull(2)?.toIntOrNull()
            val end = parts.getOrNull(2).orEmpty()
            val arrangement = if (day == null || start == null) describeKey(key, strings, language) else {
                val course = CourseItem(
                    dayOfWeek = day, startSection = start, endSection = end.toIntOrNull() ?: start,
                    location = parts.first(), weekBits = parts.getOrNull(1).orEmpty(), teacher = parts.getOrNull(3).orEmpty(),
                )
                describe(course, strings, language) + if (',' in end) strings.diffLegacyEndSections(end) else ""
            }
            key to Slot(code, fp, arrangement)
        }?.toMap()

    /** 首次只建基线。前台刷新和后台检查共用同一次快照比较，避免重复记录。 */
    fun diffAndStore(
        prefs: KeyValueStore,
        termCode: String,
        courses: List<CourseItem>,
        servedSourceKey: String,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): List<Change> {
        if (termCode.isBlank() || courses.isEmpty()) return emptyList()
        val language = AppLocale.current
        val strings = ScheduleStrings.of(language)
        val slots = courses.groupBy(::keyOf).mapValues { (_, group) ->
            val c = group.first()
            Slot(
                c.courseName.ifBlank { c.courseCode.ifBlank { strings.diffUnnamedCourse } },
                groupFingerprint(group),
                group.sortedBy { it.getWeeks().firstOrNull() ?: Int.MAX_VALUE }
                    .joinToString(strings.diffCommaSep) { describe(it, strings, language) },
            )
        }
        // 教务和考勤返回的教室、周次格式不同，切换来源时不能互相比对。
        val suffix = "${termCode}_$servedSourceKey"
        return synchronizedBlock(lock) {
            prefs.withFreshSnapshot {
                val state = read(prefs)
                // 旧版写过的快照只迁移一次。若用户退回旧版又更新，以旧版最近一次比对为准。
                val legacy = legacy(prefs, suffix, strings, language)
                val old = legacy ?: state.snapshots[suffix]
                val changes = if (old == null) emptyList() else compare(old, slots, strings, language)
                val recent = state.records.filter { it.time >= now - KEEP_MS }
                val records = if (changes.isEmpty()) recent else
                    listOf(Record(now, termCode, servedSourceKey, changes)) + recent
                if (legacy != null || old != slots || records.size != state.records.size) {
                    val next = State(state.snapshots + (suffix to slots), records)
                    prefs.putString(STATE, Json.encodeToString(next))
                    if (legacy != null) prefs.remove("$SNAPSHOT_PREFIX$suffix")
                }
                if (changes.isNotEmpty()) Log.d(TAG, "$termCode detected ${changes.size} schedule changes")
                changes
            }
        }
    }

    private fun compare(
        old: Map<String, Slot>, slots: Map<String, Slot>, strings: ScheduleStringsTable, language: ResolvedLanguage,
    ): List<Change> = buildList {
        val removed = (old.keys - slots.keys).toMutableSet()
        val added = slots.keys - old.keys
        // 同一门课仅有一进一出才合并为调课，多组同时变动不猜配对。
        val lost = removed.groupBy { it.substringBefore('|') }
        val gained = added.groupBy { it.substringBefore('|') }
        for ((key, slot) in slots) {
            val code = key.substringBefore('|')
            val prev = old[key]
            val movedFrom = lost[code]?.singleOrNull()?.takeIf {
                code.isNotBlank() && gained[code]?.singleOrNull() == key && old.getValue(it).name == slot.name
            }
            when {
                prev != null -> if (prev.fingerprint != slot.fingerprint) {
                    add(Change(Change.Kind.MOVED, slot.name, describeDelta(prev.fingerprint, slot.fingerprint, strings),
                        prev.arrangement, slot.arrangement))
                }
                movedFrom != null -> {
                    removed.remove(movedFrom)
                    add(Change(Change.Kind.MOVED, slot.name,
                        "${describeKey(movedFrom, strings, language)} → ${describeKey(key, strings, language)}",
                        old.getValue(movedFrom).arrangement, slot.arrangement))
                }
                else -> add(Change(Change.Kind.ADDED, slot.name, describeKey(key, strings, language), after = slot.arrangement))
            }
        }
        for (key in removed) {
            val slot = old.getValue(key)
            add(Change(Change.Kind.REMOVED, slot.name, describeKey(key, strings, language), before = slot.arrangement))
        }
    }

    /** 检出的变更暂存一条给屁岱气泡用；冒过就清掉，不重复念。 */
    fun setPending(prefs: KeyValueStore, text: String?) = synchronizedBlock(pendingLock) {
        prefs.withFreshSnapshot {
            if (text != null) prefs.putLong(PENDING_REVISION, prefs.getLong(PENDING_REVISION, 0L) + 1L)
            prefs.putString("pending", text)
        }
    }

    private val pendingLock = Any()
    private const val PENDING_REVISION = "pending_revision"

    data class PendingChange(val text: String, val revision: Long)

    private fun readPending(prefs: KeyValueStore): PendingChange? =
        pending(prefs)?.let { PendingChange(it, prefs.getLong(PENDING_REVISION, 0L)) }

    fun pendingChange(prefs: KeyValueStore): PendingChange? = synchronizedBlock(pendingLock) {
        prefs.withFreshSnapshot { readPending(prefs) }
    }

    /** 旧气泡展示时可能刚好又调了一次课，即使文字相同也要保留新的一条。 */
    fun consumePending(prefs: KeyValueStore, expected: PendingChange) = synchronizedBlock(pendingLock) {
        prefs.withFreshSnapshot {
            if (readPending(prefs) == expected) prefs.putString("pending", null)
        }
    }

    fun pending(prefs: KeyValueStore): String? =
        prefs.getString("pending")?.takeIf { it.isNotBlank() }

    /** 把一串变更压成一句人话。多于一条只报最要紧的那条加个计数，气泡塞不下更多。 */
    fun summarize(changes: List<Change>, strings: ScheduleStringsTable = ScheduleStrings.current): String? {
        if (changes.isEmpty()) return null
        // 停课最要紧（白跑一趟），其次换教室/调时间，最后新增。
        val first = changes.minByOrNull {
            when (it.kind) {
                Change.Kind.REMOVED -> 0
                Change.Kind.MOVED -> 1
                Change.Kind.ADDED -> 2
            }
        }!!
        val head = when (first.kind) {
            Change.Kind.REMOVED -> strings.diffSummaryNamedRemoved(first.courseName, first.detail)
            Change.Kind.MOVED -> strings.diffSummaryMoved(first.courseName, first.detail)
            Change.Kind.ADDED -> strings.diffSummaryAdded(first.courseName, first.detail)
        }
        return if (changes.size > 1) strings.diffSummaryMulti(head, changes.size) else head
    }

    private const val SNAPSHOT_PREFIX = "snap3_"
    private val ROOM_WEEKS = Regex("""^(.*)\[([0-9,\-]+)]$""")

    private fun describeKey(k: String, strings: ScheduleStringsTable, language: ResolvedLanguage): String {
        val p = k.split('|')
        val day = p.getOrNull(1)?.toIntOrNull() ?: return strings.diffTimeUnknown
        val weekday = localizedWeekdayShort(day, language)
        val sec = p.getOrNull(2)?.toIntOrNull() ?: return strings.diffDayOnly(weekday)
        return strings.diffDaySection(weekday, sec)
    }

    /** 只说变了哪一项，别把整串指纹丢给用户。 */
    private fun describeDelta(oldFp: String, newFp: String, strings: ScheduleStringsTable): String {
        val a = oldFp.split('|')
        val b = newFp.split('|')
        val parts = buildList {
            if (a.getOrNull(0) != b.getOrNull(0)) add(describeRooms(a.getOrNull(0).orEmpty(), b.getOrNull(0).orEmpty(), strings))
            if (a.getOrNull(1) != b.getOrNull(1)) add(strings.diffWeeksChanged)
            if (a.getOrNull(2) != b.getOrNull(2)) add(strings.diffEndSectionChanged)
            if (a.getOrNull(3) != b.getOrNull(3)) {
                add(strings.diffTeacherChanged(a.getOrNull(3).orEmpty().ifBlank { "?" }, b.getOrNull(3).orEmpty().ifBlank { "?" }))
            }
        }
        return parts.joinToString(strings.diffListSep).ifBlank { strings.diffChangedGeneric }
    }

    /**
     * 教室那一段的变化。拆成几条的课，教室写成 `主楼A-101[1-4]、主楼B-202[5]`；
     * 整串甩给用户看不懂，只报新出现的那几段："第5周改在主楼B-202"。
     */
    private fun describeRooms(old: String, new: String, strings: ScheduleStringsTable): String {
        fun parts(s: String) = s.split("、").filter { it.isNotBlank() } // l10n-ignore
        val oldParts = parts(old).toSet()
        val added = parts(new).filter { it !in oldParts }
        if ('[' !in old && '[' !in new) return strings.diffRoomChanged(old.ifBlank { "?" }, new.ifBlank { "?" })
        val described = added.map { part ->
            ROOM_WEEKS.find(part)?.destructured
                ?.let { (room, weeks) -> strings.diffRoomMovedWeek(weeks.replace(",", strings.weeksListSep), room.ifBlank { "?" }) }
                ?: strings.diffRoomChangedTo(part)
        }
        return described.joinToString(strings.diffCommaSep).ifBlank { strings.diffRoomAdjusted }
    }
}
