package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.toOkHttpRequest
import com.xjtu.toolbox.auth.withSiteLogin
import com.xjtu.toolbox.auth.JsSession
import com.xjtu.toolbox.auth.JwxtSession
import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream.Companion.BUILDING_A
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream.Companion.BUILDING_E
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream.Companion.CDN_FILE_PREFIX
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream.Companion.DATE
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream.Companion.LIVE_CAMPUS
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream.Companion.NO_DATA_DATE
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream.Companion.ROOM_A101
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream.Companion.ROOM_A102
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream.Companion.ROOM_A103
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream.Companion.ROOM_BAD_JSON
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream.Companion.ROOM_BLANK_KEY
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream.Companion.ROOM_E303
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream.Companion.ROOM_E305
import com.xjtu.toolbox.emptyroom.EmptyRoomFakeUpstream.Companion.ROOM_NULL_KEY
import com.xjtu.toolbox.jwxt.JwxtFakeUpstream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** 空闲教室取数的字段级口径：三档（CDN / 直查教务 / 实时状态）对着 `:testkit` 的夹具逐字段读。 */
class EmptyRoomSourceJvmTest {

    @Test fun `CDN 缺失自动直连教务并返回真实节次`() = withSiteLogin(JwxtSession()) { site, fake ->
        val result = runBlocking {
            queryRoomTimetable(LIVE_CAMPUS, setOf(BUILDING_A), NO_DATA_DATE) { site.client }
        }
        assertTrue(result.direct)
        assertEquals(NO_DATA_DATE, fake.emptyRoom.lastCdnDate)
        assertEquals(12, fake.jwxt.emptyRoomQueryCalls.get())
        assertEquals(List(11) { 0 }, result.rooms.first { it.name == JwxtFakeUpstream.EMPTY_ROOM_A102 }.status)
    }

    @Test fun `CDN 可用不登录教务`() = withFakeCdn { fake ->
        val result = runBlocking {
            queryRoomTimetable(LIVE_CAMPUS, setOf(BUILDING_A), DATE) {
                error("不应登录教务")
            }
        }
        assertTrue(!result.direct)
        assertTrue(result.rooms.isNotEmpty())
        assertEquals(1, fake.emptyRoom.cdnCalls.get())
    }

    private fun cdnRooms(campus: String, buildings: Set<String>, date: String) =
        runBlocking { publicRoomSource().rooms(campus, buildings, date, direct = false, force = false) { _, _ -> } }

    /** CDN 那一档的假上游：**不需要任何会话**（这个接口是公开的预生成 JSON）。 */
    private fun withFakeCdn(block: (FakeCampusProxy) -> Unit) {
        val fake = FakeCampusProxy()
        FakeCampusProxy.installFakeUpstreams()
        fake.start()
        try {
            block(fake)
        } finally {
            fake.close()
        }
    }


    /** 一次问两个楼：结果是按教室名排好的一份，四个坑（`"null"` 键、空键、值为 null、缺 `status`）一个都不该出现。 */
    @Test
    fun `CDN：免登录就读得出教室列表与 11 节占用（空键、null、坏数据都滤掉）`() {
        withFakeCdn { fake ->
            val rooms = cdnRooms(LIVE_CAMPUS, setOf(BUILDING_A, BUILDING_E), DATE)

            // 两个字串比较是 UTF-16 码位序：数字 < 东(4E1C) < 主(4E3B) < 无(65E0)
            assertEquals(
                listOf("203", ROOM_E303, ROOM_E305, ROOM_A101, ROOM_A102, ROOM_A103, ROOM_BLANK_KEY),
                rooms.map { it.name },
            )
            val byName = rooms.associateBy { it.name }
            // 座位数：`size` 缺了就是 0（不是「拿不到就算了」——屏上那一格要显示「0 座」）
            assertEquals(24, byName.getValue("203").size)
            assertEquals(EmptyRoomFakeUpstream.SEATS_A101, byName.getValue(ROOM_A101).size)
            assertEquals(EmptyRoomFakeUpstream.SEATS_E303, byName.getValue(ROOM_E303).size)
            assertEquals(0, byName.getValue(ROOM_BLANK_KEY).size)
            // 11 节状态：数组照上游给的顺序、原样 0/1
            assertEquals(listOf(0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 1), byName.getValue("203").status)
            assertEquals(listOf(1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0), byName.getValue(ROOM_A101).status)
            assertEquals(List(11) { 0 }, byName.getValue(ROOM_A102).status)
            assertEquals(listOf(0, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0), byName.getValue(ROOM_E303).status)

            // 四个坑一个都不在
            assertTrue(ROOM_NULL_KEY !in byName, "键为 \"null\" 的那间该被滤掉")
            assertTrue("" !in byName, "空键的那间该被滤掉")
            assertTrue(ROOM_BAD_JSON !in byName, "缺 status 的那间该被 mapNotNull 丢掉")
            assertTrue("空值房" !in byName, "值为 JSON null 的那间该被滤掉")

            // 只打了一枪（源自己按天缓存整份 JSON）
            assertEquals(1, fake.emptyRoom.cdnCalls.get())
            assertEquals(DATE, fake.emptyRoom.lastCdnDate)
        }
    }

    /** 另一个校区：只给要的那几个楼（上游那份 JSON 里另一个校区也有数据）。 */
    @Test
    fun `CDN：换一个校区与楼就只拿那几间`() {
        withFakeCdn {
            val rooms = cdnRooms("创新港校区", setOf("1号巨构"), DATE)
            assertEquals(listOf("1-2050"), rooms.map { it.name })
            assertEquals(50, rooms.single().size)
        }
    }

    /** 两条错误分支要分得开：404 = 这天还没生成（`NoDataException`，屏上直接报错、不兜底缓存）， 校区不存在（也是 `NoDataException`，但文案不同）。 */
    @Test
    fun `CDN：404 与查不到的校区都抛 NoDataException（不是 RuntimeException）`() {
        withFakeCdn {
            val missing = assertFailsWith<NoDataException> {
                cdnRooms(LIVE_CAMPUS, setOf(BUILDING_A), NO_DATA_DATE)
            }
            assertEquals("明天的数据一般中午过后才生成，可以晚点再看", missing.message)

            val unknownCampus = assertFailsWith<NoDataException> {
                cdnRooms("曲江校区", setOf(BUILDING_A), DATE)
            }
            assertEquals("暂无 曲江校区 的数据", unknownCampus.message)
        }
    }

    /** 座位数（课表页的课程详情要显示「XX座」）：上游同一份 JSON 里既有全名键、也有纯房间号键，两条查找路径都要走通。 */
    @Test
    fun `座位数：全名与「楼名-房间号」两种写法都查得到，查不到返回 null 且不再多打上游`() {
        withFakeCdn { fake ->
            val source = publicRoomSource()
            fun seats(room: String) = runBlocking { source.seatCount(room) }
            assertEquals(EmptyRoomFakeUpstream.SEATS_A101, seats(ROOM_A101), "全名键（尝试 2）")
            assertEquals(24, seats("主楼A-203"), "拆成「楼名 + 房间号」（尝试 1）")
            assertEquals(EmptyRoomFakeUpstream.SEATS_E305, seats(ROOM_E305))
            assertNull(seats(ROOM_BLANK_KEY), "size 缺了这一格，不该编一个")
            assertNull(seats("主楼A-888"), "查不到就是 null")
            assertEquals(1, fake.emptyRoom.cdnCalls.get(), "四枪座位查询共用同一份当天快照")
            // 判据取自夹具的 hasDataOn（与 CDN 那头同一份），不在测试里再算一次「今天」
            val askedDate = fake.emptyRoom.lastCdnDate
            assertTrue(!askedDate.isNullOrBlank(), "座位数查询真打过 CDN：$askedDate")
            assertTrue(
                fake.emptyRoom.hasDataOn(askedDate!!),
                "查的必须是有数据的那一天（NO_DATA_DATE=$NO_DATA_DATE 不该落在今天）",
            )
        }
    }


    /** 真登录链（[withSiteLogin]）。 */
    @Test
    fun `直查教务：逐节问出 11 节状态，两条噪声行被滤掉`() {
        withSiteLogin(JwxtSession()) { site, fake ->
            val query = directRooms(site.client)
            val progress = mutableListOf<Pair<Int, Int>>()

            val rooms = runBlocking { query.day(LIVE_CAMPUS, BUILDING_A, DATE) { done, total -> progress += done to total } }

            assertEquals(
                listOf(
                    JwxtFakeUpstream.EMPTY_ROOM_A101,
                    JwxtFakeUpstream.EMPTY_ROOM_A102,
                    JwxtFakeUpstream.EMPTY_ROOM_A103,
                ),
                rooms.map { it.name },
                "两条噪声行不该出现在结果里",
            )
            val byName = rooms.associateBy { it.name }
            assertEquals(
                listOf(1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0),
                byName.getValue(JwxtFakeUpstream.EMPTY_ROOM_A101).status,
            )
            assertEquals(List(11) { 0 }, byName.getValue(JwxtFakeUpstream.EMPTY_ROOM_A102).status)
            assertEquals(List(11) { 1 }, byName.getValue(JwxtFakeUpstream.EMPTY_ROOM_A103).status)
            assertEquals(JwxtFakeUpstream.EMPTY_ROOM_A101_SEATS, byName.getValue(JwxtFakeUpstream.EMPTY_ROOM_A101).size)

            // 进度回调：1..11 各一次，总节数恒为 11
            assertEquals((1..11).map { it to 11 }, progress)

            // 12 枪：全楼名录一次 + 逐节 11 次；已经是学生 ⇒ 一次角色切换都不发
            assertEquals(12, fake.jwxt.emptyRoomQueryCalls.get())
            assertEquals(0, fake.jwxt.changeRoleCalls.get(), "当前身份就是学生，不该换角色")
            assertTrue(fake.jwxt.currentUserCalls.get() >= 1, "查之前要确认一次当前身份")

            // 请求形状（最后一枪是第 11 节）
            val form = fake.jwxt.lastEmptyRoomForm.orEmpty()
            listOf("XXXQDM=1", "JXLDM=A", "KXRQ=$DATE", "KSJC=11", "JSJC=11", "pageSize=500", "pageNumber=1")
                .forEach { assertTrue(form.contains(it), "cxkxjs.do 的请求里少了 $it：$form") }
        }
    }

    /** 单次查询那一层的逐字段口径。 */
    @Test
    fun `直查教务：单次查询逐字段对得上（缺的键留 null）`() {
        withSiteLogin(JwxtSession()) { site, fake ->
            val request = DirectRoomQuery.roomRequest("1", "A", DATE, 0, 0).toOkHttpRequest()
            val rows = DirectRoomQuery.parseRooms(site.client.newCall(request).execute().use { it.body.string() })

            assertEquals(3, rows.size)
            val first = rows.first()
            assertEquals(JwxtFakeUpstream.EMPTY_ROOM_A101, first.name)
            assertEquals(BUILDING_A, first.buildingName)
            assertEquals(JwxtFakeUpstream.EMPTY_ROOM_TYPE, first.type)
            assertEquals(JwxtFakeUpstream.EMPTY_ROOM_A101_SEATS, first.capacity)
            assertEquals(JwxtFakeUpstream.EMPTY_ROOM_A101_SEATS, first.examCapacity)
            assertEquals(JwxtFakeUpstream.EMPTY_ROOM_CAMPUS_NAME, first.campusName)

            assertNull(rows.last().type, "那一行没给 JASLXDM_DISPLAY ⇒ null")
            assertEquals(0, fake.jwxt.changeRoleCalls.get(), "当前身份就是学生，不该换角色")
        }
    }



    /** 真登录链（[withSiteLogin]）。 */
    @Test
    fun `实时状态：真登录链之后读得出夹具样本（store 为 null 时不吃新鲜度缓存）`() {
        withSiteLogin(JsSession()) { site, fake ->
            val api = LiveRoomApi(site)
            val snapshot = runBlocking { api.fetchCampus(LIVE_CAMPUS) }

            assertEquals(listOf(BUILDING_A, BUILDING_E), snapshot.buildings)
            assertEquals(
                listOf(ROOM_A101, ROOM_A102, ROOM_E303, ROOM_E305),
                snapshot.rooms.map { it.name },
            )
            assertEquals(2, snapshot.freeCount)
            assertEquals(1, snapshot.inUseCount)
            assertEquals(1, snapshot.inClassCount)

            val inClass = snapshot.rooms.first { it.name == ROOM_A101 }
            assertTrue(inClass.isInClass)
            assertEquals(EmptyRoomFakeUpstream.LIVE_COURSE, inClass.course)
            assertEquals(EmptyRoomFakeUpstream.LIVE_TEACHER, inClass.teacher)
            assertEquals(EmptyRoomFakeUpstream.LIVE_IN_CLASS_PEOPLE, inClass.people)
            assertEquals(EmptyRoomFakeUpstream.SEATS_A101, inClass.seats)

            val inUse = snapshot.rooms.first { it.name == ROOM_E305 }
            assertTrue(inUse.isInUse)
            assertEquals(EmptyRoomFakeUpstream.LIVE_IN_USE_PEOPLE, inUse.people)
            assertNull(inUse.course)

            // 登录链：CAS 那一跳 + 换令牌各一次；请求里带着那两个头（夹具认头，缺了就 401）
            assertEquals(1, fake.emptyRoom.ticketLandings.get())
            assertEquals(1, fake.emptyRoom.tokenCalls.get())
            assertEquals(1, fake.emptyRoom.liveCalls.get())
            assertEquals(
                EmptyRoomFakeUpstream.TOKEN,
                site.localToken["token_auth"],
                "换来的令牌要落进站点快照（`JsSession.TOKEN_KEY` 就是它）",
            )
            assertTrue(
                fake.emptyRoom.lastLiveQuery.orEmpty().contains("campusName=$LIVE_CAMPUS"),
                "实时状态那一枪要带上平台认识的校区名：${fake.emptyRoom.lastLiveQuery}",
            )

            runBlocking { api.fetchCampus(LIVE_CAMPUS) }
            assertEquals(2, fake.emptyRoom.liveCalls.get())
        }
    }


    /** 桌面端传的就是 `(sessionManager, store = null)`。 */
    @Test
    fun `端口：store 为 null 时两处磁盘兜底都是 null，三档能力照报`() {
        val source = AppEmptyRoomSource(sessionManager = null)

        assertEquals(listOf(RoomSource.LIVE, RoomSource.CDN, RoomSource.DIRECT), source.availableSources)
        assertEquals(2, source.availableDates().size, "今天 + 明天")
        assertNull(source.readStaleLive(LIVE_CAMPUS))
        assertNull(source.readStaleRooms(LIVE_CAMPUS, setOf(BUILDING_A), DATE, direct = false))
        assertNull(source.readStaleRooms(LIVE_CAMPUS, setOf(BUILDING_A), DATE, direct = true))

        val e = assertFailsWith<RuntimeException> {
            runBlocking { source.liveSnapshot(LIVE_CAMPUS, force = false) }
        }
        assertEquals("实时状态暂不可用，可以换成课表数据", e.message)
    }

    private class MemoryStore : EmptyRoomStore {
        val json = mutableMapOf<String, String>()
        val rooms = mutableMapOf<String, List<RoomInfo>>()
        override fun readJson(key: String, maxAgeDays: Int) = json[key]
        override fun writeJson(key: String, json: String) { this.json[key] = json }
        override fun readJsonAnyAge(key: String) = json[key]
        override fun savedAt(key: String) = if (key in json || key in rooms) 1L else 0L
        override fun readRoomList(key: String, maxAgeDays: Int) = rooms[key]
        override fun readRoomListStale(key: String) = rooms[key]
        override fun writeRoomList(key: String, rooms: List<RoomInfo>) { this.rooms[key] = rooms }
        override fun readCodeMap(key: String, maxAgeDays: Int): Map<String, String>? = null
        override fun writeCodeMap(key: String, data: Map<String, String>) = Unit
    }

    @Test
    fun `断网兜底读得到上次存下的教室，强制刷新的结果也存下`() {
        val store = MemoryStore()
        val source = AppEmptyRoomSource(null, store)
        withFakeCdn { fake ->
            val fetched = runBlocking { source.rooms(LIVE_CAMPUS, setOf(BUILDING_A), DATE, direct = false, force = false) { _, _ -> } }
            val stale = kotlin.test.assertNotNull(source.readStaleRooms(LIVE_CAMPUS, setOf(BUILDING_A), DATE, direct = false))
            assertEquals(fetched, stale.first)

            // 磁盘上换成旧表，再强制刷新：重新下载并盖掉旧的
            store.json.keys.toList().forEach { store.json[it] = "{}" }
            val calls = fake.emptyRoom.cdnCalls.get()
            runBlocking { source.rooms(LIVE_CAMPUS, setOf(BUILDING_A), DATE, direct = false, force = true) { _, _ -> } }
            assertEquals(calls + 1, fake.emptyRoom.cdnCalls.get())
            assertTrue(store.json.values.any { ROOM_A101 in it })

            // 刷新拿到的表里没有这个校区：报错，存着的那份不被盖掉
            store.json.keys.toList().forEach { store.json[it] = "旧表" }
            assertFailsWith<NoDataException> {
                runBlocking { source.rooms("没有的校区", setOf(BUILDING_A), DATE, direct = false, force = true) { _, _ -> } }
            }
            assertTrue(store.json.values.all { it == "旧表" })
        }
        store.rooms["direct_day_${LIVE_CAMPUS}_${BUILDING_A}_$DATE"] = listOf(RoomInfo("主楼A-101", 90, List(11) { 0 }))
        assertEquals(listOf("主楼A-101"), source.readStaleRooms(LIVE_CAMPUS, setOf(BUILDING_A), DATE, direct = true)?.first?.map { it.name })
    }
}
