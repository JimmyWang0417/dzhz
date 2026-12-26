package com.xjtu.toolbox.schedule

internal data class TimetableSeriesPlan(
    val entries: Map<CalendarSyncKey, CalendarSyncFields>,
    val protectedKeys: Set<CalendarSyncKey>,
    val members: Map<CalendarSyncKey, List<CalendarSyncKey>>,
    val recoveredReminders: Map<String, List<Int>>,
)

/** 用首节原有的 UID 标识整个系列，后续周的 UID 仍保留，便于处理调课和单周同步。 */
private class TimetableSlots(accountId: String, private val sample: CalendarSyncKey) {
    private val slots = CalendarSyncIds.timetableSlots(accountId, sample.term)
    private val byUid = slots.entries.associate { it.value to it.key }

    init {
        check(sample.accountNamespace == CalendarSyncIds.knownNamespace(accountId) && byUid.size == slots.size) {
            "日历归属记录已变化，请重新预览"
        }
    }

    fun slot(key: CalendarSyncKey) = byUid[key.uid]

    // 用户改过的规则可能超出原学期，遇到这种情况只保护已知的同一时段。
    fun related(uid: String): List<CalendarSyncKey> {
        val identity = byUid[uid]?.split(':', limit = 4)?.getOrNull(3) ?: return listOf(sample.copy(uid = uid))
        return slots.filterKeys { it.endsWith(":$identity") }.values.map { sample.copy(uid = it) }
    }

    fun members(uid: String, recurrence: CalendarSyncRecurrence): List<CalendarSyncKey> =
        memberUids(slots, sample.term, byUid[uid], recurrence).map { sample.copy(uid = it) }
}

private fun memberUids(
    slots: Map<String, String>,
    term: String,
    slot: String?,
    recurrence: CalendarSyncRecurrence,
): List<String> {
    val parts = checkNotNull(slot) { "缺少重复日程的课次记录" }.split(':', limit = 4)
    val start = parts[2].toInt()
    return List(recurrence.count) { index ->
        val week = start + recurrence.intervalWeeks * index
        checkNotNull(slots["class:$term:$week:${parts[3]}"]) { "重复日程的课次记录不完整" }
    }
}

/** 旧版同步只认逐课次 UID。随首节一并存入其余周的记录，防止降级时重复插入。 */
internal fun snapshotsForOlderReaders(
    snapshots: Map<String, CalendarSyncFields>,
    slots: Map<String, String>,
    term: String,
): Map<String, CalendarSyncFields> {
    if (snapshots.values.none { it.recurrence != null }) return snapshots
    val byUid = slots.entries.associate { it.value to it.key }
    val result = snapshots.toMutableMap()
    for ((uid, fields) in snapshots) {
        val rule = fields.recurrence ?: continue
        memberUids(slots, term, byUid[uid], rule).forEachIndexed { index, child ->
            if (child !in result) {
                val shift = index * rule.intervalWeeks * 604_800_000L
                result[child] = fields.copy(
                    startMs = fields.startMs + shift, endMs = fields.endMs + shift,
                    recurrence = null, seriesAnchorUid = uid,
                )
            }
        }
    }
    return result
}

internal fun prepareTimetableSeries(
    accountId: String,
    desired: Map<CalendarSyncKey, CalendarSyncFields>,
    existing: Map<CalendarSyncKey, List<CalendarSyncSnapshot>>,
    managed: Map<String, CalendarSyncFields>,
    protectedKeys: Set<CalendarSyncKey>,
    reminders: CalendarReminderPolicy?,
): TimetableSeriesPlan? {
    val sample = desired.keys.first()
    if (desired.keys.any { it.source != CalendarSyncKey.TIMETABLE || it.term != sample.term ||
            it.accountNamespace != sample.accountNamespace }) return null
    val slots = TimetableSlots(accountId, sample)
    // 平台写入成功后进程可能在保存快照前退出。只认领完全匹配本次计划、无例外且归属明确的系列。
    val recovered = slots.recoverSeries(desired, existing, managed, protectedKeys)
    val trusted = managed + recovered
    val blocked = slots.protectedLessons(sample, existing, trusted, protectedKeys)
    val entries = slots.combineLessons(desired, existing, trusted, blocked)
    val members = entries.mapNotNull { (key, fields) ->
        fields.recurrence?.let { key to slots.members(key.uid, it).drop(1) }
    }.toMap()
    val verified = existing.mapNotNull { (key, rows) ->
        val actual = rows.singleOrNull()?.reminders ?: return@mapNotNull null
        if (key !in blocked && key.uid in recovered && actual == reminders?.desired) key.uid to actual else null
    }.toMap()
    return TimetableSeriesPlan(entries, blocked, members, verified)
}

private fun TimetableSlots.recoverSeries(
    desired: Map<CalendarSyncKey, CalendarSyncFields>,
    existing: Map<CalendarSyncKey, List<CalendarSyncSnapshot>>,
    managed: Map<String, CalendarSyncFields>,
    protectedKeys: Set<CalendarSyncKey>,
): Map<String, CalendarSyncFields> {
    val candidates = existing.mapNotNull { (key, rows) ->
        val actual = rows.singleOrNull()?.fields ?: return@mapNotNull null
        val saved = managed[key.uid]
        if (actual.recurrence == null || key in protectedKeys || saved == actual) return@mapNotNull null
        if (saved != null && saved.recurrence == null) return@mapNotNull null
        key.uid to actual
    }.toMap()
    if (candidates.isEmpty()) return emptyMap()
    val expected = combineLessons(desired, existing, managed + candidates, protectedKeys).mapKeys { it.key.uid }
    return candidates.filter { (uid, actual) -> expected[uid] == actual }
}

private fun TimetableSlots.protectedLessons(
    sample: CalendarSyncKey,
    existing: Map<CalendarSyncKey, List<CalendarSyncSnapshot>>,
    managed: Map<String, CalendarSyncFields>,
    protectedKeys: Set<CalendarSyncKey>,
): Set<CalendarSyncKey> {
    val blocked = protectedKeys.toMutableSet()
    // 系列被删除、拆分或手动改过时，不能以其它周的 UID 重新插入它的课次。
    for ((uid, previous) in managed) {
        val rule = previous.recurrence ?: continue
        val key = sample.copy(uid = uid)
        if (key in protectedKeys || existing[key]?.singleOrNull()?.fields != previous) {
            blocked += members(uid, rule)
        }
    }
    for ((key, rows) in existing) {
        val actual = rows.singleOrNull()?.fields ?: continue
        if (actual.recurrence != null && actual != managed[key.uid]) blocked += related(key.uid)
    }
    for (key in protectedKeys) {
        if (managed[key.uid]?.recurrence == null) blocked += related(key.uid)
    }

    return blocked
}

private fun TimetableSlots.combineLessons(
    desired: Map<CalendarSyncKey, CalendarSyncFields>,
    existing: Map<CalendarSyncKey, List<CalendarSyncSnapshot>>,
    managed: Map<String, CalendarSyncFields>,
    blocked: Set<CalendarSyncKey>,
): Map<CalendarSyncKey, CalendarSyncFields> {
    // 旧版已写过的单次日程保留各自的身份、提醒和用户删除记录。
    val candidates = mutableMapOf<String, CalendarSyncKey>()
    for ((key, fields) in desired) {
        if (key in blocked || fields.recurrence != null) continue
        if ((key in existing || key.uid in managed) && managed[key.uid]?.recurrence == null) continue
        slot(key)?.let { candidates[it] = key }
    }
    val entries = desired.toMutableMap()
    // 不吞并已有系列的首节，避免删除用户单独设置过提醒的日程。
    val anchors = candidates.filterValues { it in existing }.keys
    val groups = recurringTimetableSlots(candidates.map { (slot, key) -> slot to desired.getValue(key) }, anchors)
    for (group in groups) {
        val keys = group.map(candidates::getValue)
        val first = desired.getValue(keys.first())
        val interval = ((desired.getValue(keys[1]).startMs - first.startMs) / 604_800_000L).toInt()
        entries[keys.first()] = first.copy(recurrence = CalendarSyncRecurrence(interval, keys.size))
        keys.drop(1).forEach(entries::remove)
    }
    return entries
}

/** 单周入口只能看到首节的系统标记，写之前也要检查是否命中了系列的后续周。 */
suspend fun SystemCalendarWriter.requireIndependentLessons(
    accountId: String,
    destination: CalendarSyncDestination?,
    keys: Collection<CalendarSyncKey>,
) {
    val sample = keys.firstOrNull() ?: return
    if (!supportsRecurrence || sample.source != CalendarSyncKey.TIMETABLE || destination?.isAppOwned != true) return
    val calendarId = destination.calendarId ?: return
    val slots = TimetableSlots(accountId, sample)
    val managed = CalendarSyncStateStore.readManagedSnapshots(accountId, sample.term, calendarId)
    val read = readTermDetailed(sample.accountNamespace, sample.term, sample.source, destination)
    val selected = keys.toSet()
    fun checkSeries(uid: String, fields: CalendarSyncFields) {
        val recurrence = fields.recurrence ?: return
        check(slots.members(uid, recurrence).none { it in selected }) { "本周课程已包含在重复日程中，请使用整学期同步" }
    }
    managed.forEach { (uid, fields) -> checkSeries(uid, fields) }
    val unknown = read.protectedKeys + read.snapshots.filter { (key, rows) ->
        rows.any { it.fields.recurrence != null && it.fields != managed[key.uid] }
    }.keys
    check(unknown.none { key -> slots.related(key.uid).any { it in selected } }) {
        "系统日历中存在手动修改的日程，请使用整学期同步"
    }
}
