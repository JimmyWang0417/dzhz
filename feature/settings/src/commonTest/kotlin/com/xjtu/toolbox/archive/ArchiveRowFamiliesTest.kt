package com.xjtu.toolbox.archive

import com.xjtu.toolbox.archive.ArchiveRowFamilies.Family
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 三族行数组这一层（[ArchiveRowFamilies]）的两件纯事：搬运与合并。
 *
 * 钉住的口径：
 *  - **导出形状与 Android 同形**：列名逐字（每个夹具都按 Room 实体的列名与插入序自己写一遍）、
 *    值一个字不改、`id` 保持原值、排序只调 [ArchiveFileRows] 那三条口径；
 *  - **导入合并 = 本端已有的主键整行保留、只追加新主键**（「本端胜」在行这一级）。
 *
 * 夹具值全是编造的（没有真实站点、没有网络）。
 */
class ArchiveRowFamiliesTest {

    // ── 搬运：端内那段 JSON → 档案行数组的字节（只排序） ────────────────────────

    @Test
    fun `导出 custom_courses 列名逐字原样搬运 只按六键升序重排`() {
        // 七行故意乱序给出，期望顺序逐条对着 (accountId, termCode, dayOfWeek,
        // startSection, startMinuteOfDay, id) 升序：
        //  1) 别的账号在前（accountId 是第一个键，压过 termCode / dayOfWeek）；
        //  2) 同学号里更早的学期在前（压过 dayOfWeek：2025-2026-2 那条 dayOfWeek=7 仍排在 dayOfWeek=1 前）；
        //  3) 其余键全同 ⇒ 按 id 升序（id=7 在 id=9 前，且两个 id 都不被改写）；
        //  4) 再同 ⇒ 按 startMinuteOfDay（-1 在 0 前）；
        //  5) dayOfWeek 压过 startSection（day=1 / start=3 在 day=2 / start=1 前）；
        //  6) 最后 startSection（同一天里 start=1 在 start=4 前，尽管后者的 minute 更小）。
        val otherAccount = courseRow(1, "1000000000", "甲", day = 1, start = 3, end = 4, minute = -1, term = "2026-2027-1")
        val earlyTerm = courseRow(2, SUFFIX_ID, "乙", day = 7, start = 11, end = 12, minute = -1, term = "2025-2026-2")
        val local = courseRow(7, SUFFIX_ID, "丙", day = 1, start = 3, end = 4, minute = -1, term = "2026-2027-1")
        val tail = courseRow(9, SUFFIX_ID, "丁", day = 1, start = 3, end = 4, minute = -1, term = "2026-2027-1")
        val minute = courseRow(2, SUFFIX_ID, "戊", day = 1, start = 3, end = 4, minute = 0, term = "2026-2027-1")
        val laterDay = courseRow(3, SUFFIX_ID, "己", day = 2, start = 1, end = 2, minute = -1, term = "2026-2027-1")
        val laterDayLate = courseRow(4, SUFFIX_ID, "庚", day = 2, start = 4, end = 5, minute = -5, term = "2026-2027-1")

        val raw = arrayText(laterDayLate, local, laterDay, otherAccount, minute, earlyTerm, tail)
        val expected = arrayText(otherAccount, earlyTerm, local, tail, minute, laterDay, laterDayLate)

        assertEquals(expected, ArchiveRowFamilies.rowsForArchive(Family.CUSTOM_COURSES, raw))

        // 「原样搬运」= 行内的键名与值逐字：拿出去那一份解回来与端内那一份逐对象相同
        val out = AppJson.parseToJsonElement(ArchiveRowFamilies.rowsForArchive(Family.CUSTOM_COURSES, raw)!!) as JsonArray
        assertEquals(7, out.size)
        assertEquals(listOf(COLUMNS_CUSTOM), out.map { (it as JsonObject).keys.toList() }.distinct())
        assertEquals(
            setOf("甲", "乙", "丙", "丁", "戊", "己", "庚"),
            out.map { (it as JsonObject).str("courseName") }.toSet(),
        )
        assertEquals(setOf(1L, 2L, 3L, 4L, 7L, 9L), out.map { (it as JsonObject).long("id") }.toSet())
    }

    @Test
    fun `导出另两族的排序口径 下载队列按 createTime 降序 教材书架按 addedAt 降序`() {
        val older = downloadRow(9, createTime = 100)
        val first = downloadRow(2, createTime = 300)
        val second = downloadRow(5, createTime = 300)
        assertEquals(
            arrayText(first, second, older),
            ArchiveRowFamilies.rowsForArchive(Family.DOWNLOAD_TASKS, arrayText(older, second, first)),
            "createTime 降序在前、同 createTime 按 id 升序",
        )

        val s9 = shelfRow("S-9", addedAt = 500)
        val s1 = shelfRow("S-1", addedAt = 500)
        val s5 = shelfRow("S-5", addedAt = 100)
        assertEquals(
            arrayText(s1, s9, s5),
            ArchiveRowFamilies.rowsForArchive(Family.JIAOCAI_SHELF, arrayText(s9, s5, s1)),
            "addedAt 降序在前、同 addedAt 按 ssno 升序",
        )
    }

    @Test
    fun `导出 端上没有这一族 空表 解不开 都不写进档案`() {
        assertNull(ArchiveRowFamilies.rowsForArchive(Family.CUSTOM_COURSES, null), "端上没有这个键")
        assertNull(ArchiveRowFamilies.rowsForArchive(Family.CUSTOM_COURSES, ""), "空串")
        assertNull(ArchiveRowFamilies.rowsForArchive(Family.CUSTOM_COURSES, "[]"), "端内那份是空表")
        assertNull(ArchiveRowFamilies.rowsForArchive(Family.CUSTOM_COURSES, "{\"a\":1}"), "不是数组")
        assertNull(ArchiveRowFamilies.rowsForArchive(Family.CUSTOM_COURSES, "[{\"id\":1"), "截断")

        // 端内那一行只写了几个键 ⇒ 也原样搬（不补列、不改字段集合）
        assertEquals(
            "[{\"id\":3,\"courseName\":\"只有两个键\"}]",
            ArchiveRowFamilies.rowsForArchive(Family.CUSTOM_COURSES, "[{\"id\":3,\"courseName\":\"只有两个键\"}]"),
        )
    }

    // ── 合并：按业务身份逐行比对（不看本机自增 id） ────────────────────

    @Test
    fun `两台设备的第一条日程 id 都是 1 也不会互相覆盖：按业务身份比 新行换新 id`() {
        val mine = courseRow(1, SUFFIX_ID, "本机的课", day = 1, start = 1, end = 2, minute = -1, term = TERM)
        val theirs = courseRow(1, SUFFIX_ID, "另一台的课", day = 3, start = 5, end = 6, minute = -1, term = TERM)
        val plan = assertNotNull(ArchiveRowFamilies.planRows(Family.CUSTOM_COURSES, arrayText(mine), arrayText(theirs), mirror = false))

        assertEquals(listOf(theirs), plan.add, "id 相同但是另一门课 ⇒ 是新行")
        assertEquals(0, plan.unchanged)
        val merged = AppJson.parseToJsonElement(
            ArchiveRowFamilies.applyRows(Family.CUSTOM_COURSES, arrayText(mine), plan.add, plan.replace),
        ) as JsonArray
        assertEquals(2, merged.size, "两门课都在")
        assertEquals(listOf(1L, 2L), merged.map { (it as JsonObject).long("id") }, "本机那行 id 不动，新行拿下一个 id")
    }

    @Test
    fun `旧档案缺分钟与未指定分钟的日程使用相同业务键`() {
        val row = courseRow(1, SUFFIX_ID, "课", day = 1, start = 1, end = 1, minute = -1, term = TERM)
        val legacy = JsonObject(row - "startMinuteOfDay" - "endMinuteOfDay")
        val family = Family.CUSTOM_COURSES
        assertEquals(assertNotNull(ArchiveRowFamilies.businessKey(family, legacy)), ArchiveRowFamilies.businessKey(family, row))
    }

    @Test
    fun `旧节次键有歧义时不猜测预约 两侧精确记录仍按分钟匹配`() {
        val family = Family.CUSTOM_COURSES
        val old = courseRow(7, SUFFIX_ID, "预约", day = 1, start = 1, end = 1, minute = -1, term = TERM)
        fun precise(start: Int) = JsonObject(old + mapOf(
            "startMinuteOfDay" to JsonPrimitive(start), "endMinuteOfDay" to JsonPrimitive(start + 10),
        ))
        val a = precise(480)
        val b = precise(495)
        for (mirror in listOf(false, true)) {
            val multiple = ArchiveRowFamilies.planRows(family, arrayText(old), arrayText(b, a, a), mirror)!!
            assertEquals(listOf(b, a), multiple.add)
            assertTrue(multiple.replace.isEmpty())
            val reverse = ArchiveRowFamilies.planRows(family, arrayText(a, b), arrayText(old), mirror)!!
            assertEquals(listOf(old), reverse.add)
            assertTrue(reverse.replace.isEmpty())
            val mixed = ArchiveRowFamilies.planRows(family, arrayText(a), arrayText(old, a, b), mirror)!!
            assertEquals(listOf(old, b), mixed.add)
            assertEquals(1, mixed.unchanged)
            assertEquals(listOf(b), ArchiveRowFamilies.planRows(family, arrayText(a), arrayText(b), mirror)!!.add)
            for (unrelated in listOf(
                JsonObject(old + ("createdAt" to JsonPrimitive(987654321))),
                JsonObject(old + ("accountId" to JsonPrimitive("other"))),
                JsonObject(old + ("startMinuteOfDay" to JsonPrimitive(480))),
            )) {
                assertEquals(listOf(a), ArchiveRowFamilies.planRows(family, arrayText(unrelated), arrayText(a), mirror)!!.add)
            }
        }
    }

    @Test
    fun `镜像落地时重新检查旧键 前后不一致不能覆盖并发补入的时间`() {
        val family = Family.CUSTOM_COURSES
        val old = courseRow(7, SUFFIX_ID, "预约", day = 1, start = 1, end = 1, minute = -1, term = TERM)
        val update = JsonObject(old + ("note" to JsonPrimitive("档案中的修改")))
        val precise = JsonObject(old + mapOf(
            "startMinuteOfDay" to JsonPrimitive(480), "endMinuteOfDay" to JsonPrimitive(490),
        ))
        val plan = ArchiveRowFamilies.planRows(family, arrayText(old), arrayText(update), mirror = true)!!
        assertFailsWith<IllegalStateException> {
            ArchiveRowFamilies.applyRows(family, arrayText(precise), plan.add, plan.replace)
        }
        assertFailsWith<IllegalStateException> {
            ArchiveRowFamilies.courseReplacements(listOf(old, old), listOf(precise))
        }
        assertEquals(arrayText(old), ArchiveRowFamilies.applyRows(
            family, arrayText(old), emptyList(), listOf(precise), matchLegacyCourses = false,
        ))
    }

    @Test
    fun `同一门课只是本机 id 不同：默认档不动 镜像档内容一样也不动 内容不同才替换`() {
        val mine = courseRow(7, SUFFIX_ID, "同一门课", day = 1, start = 1, end = 2, minute = -1, term = TERM)
        val same = courseRow(3, SUFFIX_ID, "同一门课", day = 1, start = 1, end = 2, minute = -1, term = TERM)
        assertEquals(1, ArchiveRowFamilies.planRows(Family.CUSTOM_COURSES, arrayText(mine), arrayText(same), mirror = false)!!.unchanged)
        assertEquals(1, ArchiveRowFamilies.planRows(Family.CUSTOM_COURSES, arrayText(mine), arrayText(same), mirror = true)!!.unchanged)

        val edited = JsonObject(same + ("location" to JsonPrimitive("东-202")))
        val mirror = ArchiveRowFamilies.planRows(Family.CUSTOM_COURSES, arrayText(mine), arrayText(edited), mirror = true)!!
        assertEquals(listOf(edited), mirror.replace)
        val applied = AppJson.parseToJsonElement(
            ArchiveRowFamilies.applyRows(Family.CUSTOM_COURSES, arrayText(mine), mirror.add, mirror.replace),
        ) as JsonArray
        val row = applied.single() as JsonObject
        assertEquals("东-202", row.str("location"), "按档案改写")
        assertEquals(7L, row.long("id"), "保留本机主键")
    }

    @Test
    fun `缺身份列或必填列的行跳过 档案自己重复的行只算一次 档案解不开返回 null`() {
        val complete = courseRow(6, SUFFIX_ID, "完整的一行", day = 1, start = 1, end = 2, minute = -1, term = TERM)
        val archive = arrayTextOf(
            """{"id":5,"accountId":"$SUFFIX_ID","courseName":"缺列"}""",
            complete.toString(),
            complete.toString(),
        )
        val plan = assertNotNull(ArchiveRowFamilies.planRows(Family.CUSTOM_COURSES, null, archive, mirror = false))
        assertEquals(1, plan.add.size)
        assertEquals(1, plan.skipped)
        assertNull(ArchiveRowFamilies.planRows(Family.CUSTOM_COURSES, null, "不是 JSON", mirror = false))
    }

    @Test
    fun `再导一次不会重复：书架按 ssno 下载按去签名的地址`() {
        val shelf = arrayText(shelfRow("S-2", addedAt = 200), shelfRow("S-1", addedAt = 100))
        val first = ArchiveRowFamilies.planRows(Family.JIAOCAI_SHELF, null, shelf, mirror = false)!!
        val landed = ArchiveRowFamilies.applyRows(Family.JIAOCAI_SHELF, null, first.add, first.replace)
        assertEquals(0, ArchiveRowFamilies.planRows(Family.JIAOCAI_SHELF, landed, shelf, mirror = false)!!.add.size)

        val task = """[{"id":9,"videoUrl":"https://v.example.invalid/a.mp4?sign=old"}]"""
        val again = """[{"id":2,"videoUrl":"https://v.example.invalid/a.mp4?sign=new"}]"""
        assertEquals(0, ArchiveRowFamilies.planRows(Family.DOWNLOAD_TASKS, task, again, mirror = false)!!.add.size, "签名不同还是同一个视频")
    }

    @Test
    fun `of 只认这三条相对路径`() {
        assertEquals(Family.CUSTOM_COURSES, ArchiveRowFamilies.of("courses/custom_courses.json"))
        assertEquals(Family.DOWNLOAD_TASKS, ArchiveRowFamilies.of("media/download_tasks.json"))
        assertEquals(Family.JIAOCAI_SHELF, ArchiveRowFamilies.of("jiaocai/jiaocai1_shelf.json"))
        assertNull(ArchiveRowFamilies.of("agent_sessions/index.json"), "agent_sessions 那一族不归这里管")
        assertNull(ArchiveRowFamilies.of("courses/other.json"))
        assertNull(ArchiveRowFamilies.of("custom_courses.json"))
        assertEquals(
            ArchiveRowFamilies.Family.entries.size,
            ArchiveRowFamilies.Family.entries.map { it.relPath }.toSet().size,
        )
    }

    // ── 夹具（列名与插入序逐字照 Room 那三张实体的 toArchiveJson） ──────────────

    private fun courseRow(
        id: Long,
        accountId: String,
        name: String,
        day: Int,
        start: Int,
        end: Int,
        minute: Int,
        term: String,
    ): JsonObject = buildJsonObject {
        put("id", id)
        put("accountId", accountId)
        put("courseName", name)
        put("teacher", "")
        put("location", "西-101")
        put("weekBits", "01111111111111111100")
        put("dayOfWeek", day)
        put("startSection", start)
        put("endSection", end)
        put("startMinuteOfDay", minute)
        put("endMinuteOfDay", -1)
        put("termCode", term)
        put("note", "")
        put("createdAt", FIXED_NOW)
    }

    private fun downloadRow(id: Long, createTime: Long): JsonObject = buildJsonObject {
        put("id", id)
        put("activityId", 1)
        put("courseName", "编造的课")
        put("activityTitle", "第 $id 讲")
        put("cameraType", "teacher")
        put("videoUrl", "https://example.invalid/$id.m3u8")
        put("audioSource", "")
        put("filePath", "/tmp/download/$id.ts")
        put("fileSize", 1024L)
        put("downloadedSize", 1024L)
        put("status", "completed")
        put("createTime", createTime)
        put("completeTime", createTime + 5)
        put("errorMessage", JsonNull)
        put("downloadSpeed", 0L)
    }

    private fun shelfRow(ssno: String, addedAt: Long): JsonObject = buildJsonObject {
        put("ssno", ssno)
        put("title", "编造的教材")
        put("author", "编造的作者")
        put("coverUrl", "https://example.invalid/$ssno.png")
        put("totalPages", 100)
        put("lastReadIndex", 0)
        put("lastReadAt", 0L)
        put("addedAt", addedAt)
    }

    private fun arrayText(vararg rows: JsonElement): String = JsonArray(rows.toList()).toString()

    /** 同上的「原样文本」版：要给出**缺列 / 缺主键**那种手工行时用。 */
    private fun arrayTextOf(vararg rowTexts: String): String =
        JsonArray(rowTexts.map { AppJson.parseToJsonElement(it) }).toString()

    private fun JsonObject.str(key: String): String = (this[key] as? JsonPrimitive)?.content ?: ""

    private fun JsonObject.long(key: String): Long =
        (this[key] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L

    private companion object {
        /** 夹具账号（与 `ArchiveFixture` 同一串数字，但这里不引它：这层只认列名）。 */
        const val SUFFIX_ID = "2253415556"

        const val TERM = "2026-2027-1"

        const val FIXED_NOW = 1_760_000_000_000L

        /** `custom_courses` 的 14 列（顺序即插入序）。 */
        val COLUMNS_CUSTOM = listOf(
            "id", "accountId", "courseName", "teacher", "location", "weekBits", "dayOfWeek",
            "startSection", "endSection", "startMinuteOfDay", "endMinuteOfDay", "termCode", "note", "createdAt",
        )
    }
}
