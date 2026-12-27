package com.xjtu.toolbox.home

import io.github.dzhz.ui.board.BoardTile
import io.github.dzhz.ui.board.BoardGroup
import io.github.dzhz.ui.board.BoardLayout
import io.github.dzhz.ui.board.BoardCodec
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals

/** 每个看得到的功能在首页至少一张卡：删光过的读出来会补回（[HomeLayoutStore.load]）。 */
class HomeLayoutStoreTest {

    private class FakeStore : KeyValueStore {
        val map = mutableMapOf<String, Any>()
        override fun getString(key: String): String? = map[key] as? String
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
        override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
        override fun putBoolean(key: String, value: Boolean) {
            map[key] = value
        }
        override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
        override fun putInt(key: String, value: Int) {
            map[key] = value
        }
        override fun getStringSet(key: String): Set<String>? = null
        override fun putStringSet(key: String, value: Set<String>) = Unit
        override fun remove(key: String) {
            map.remove(key)
        }
        override fun contains(key: String): Boolean = map.containsKey(key)
        override fun clear() = map.clear()
    }

    private val degree = AppRoute.DegreeProgress.id
    private val transcript = AppRoute.Transcript.id

    /** 老版本存下的布局：只摆了课表，学业进度被删过，成绩单当时还不在首页目录里。 */
    private fun oldCustomizedStore(): FakeStore = FakeStore().apply {
        val layout = BoardLayout(
            listOf(
                BoardGroup(id = HomeLayoutDefaults.QUICK_GROUP, title = "常用功能"),
                BoardGroup(
                    id = ServiceCategory.CLASS.name,
                    title = ServiceCategory.CLASS.title,
                    tiles = listOf(BoardTile("CLASS/schedule#0", AppRoute.Schedule.id, 0f, 0f, 2f, 1f)),
                ),
            ),
        )
        map[KEY_LAYOUT] = BoardCodec.encode(layout)
        // 当时目录里的功能都见过（成绩单那时 showOnHome = false，不在里面）
        map[KEY_SEEN] = (AppServices.home.map { it.route.id } - transcript).joinToString(",")
    }

    private fun BoardLayout.count(routeId: String) = groups.sumOf { g -> g.tiles.count { it.faceKey == routeId } }

    @Test
    fun `改过首页、删光过某些功能的人，读出来每个看得到的功能都至少一张卡`() {
        val layout = HomeLayoutStore(oldCustomizedStore()).load(AccountType.UNDERGRADUATE)
        AppServices.homeFor(AccountType.UNDERGRADUATE).forEach { assertEquals(true, layout.count(it.route.id) >= 1, it.title) }
        assertEquals(1, layout.count(degree))
        assertEquals(1, layout.count(transcript))
    }

    @Test
    fun `删光了再读还会补回，已有的不重复加`() {
        val kv = oldCustomizedStore()
        val store = HomeLayoutStore(kv)
        val first = store.load(AccountType.UNDERGRADUATE)
        val removed = BoardLayout(first.groups.map { g -> g.copy(tiles = g.tiles.filter { it.faceKey != degree }) })
        store.save(removed)
        val second = store.load(AccountType.UNDERGRADUATE)
        assertEquals(1, second.count(degree))
        assertEquals(1, second.count(AppRoute.Schedule.id))
    }

    @Test
    fun `研究生看不到本科专属的功能，不补`() {
        val grad = HomeLayoutStore(oldCustomizedStore()).load(AccountType.POSTGRADUATE)
        assertEquals(0, grad.count(degree))
    }

    @Test
    fun `默认布局按 openableRouteIds 过滤后再排位，不留空洞`() {
        val desktopToolRoutes = setOf(
            AppRoute.WebVpnConverter.id,
            AppServices.XJTU_LINKS.id,
            AppRoute.Agent.id,
            AppRoute.Community.id,
        )
        val layout = HomeLayoutDefaults.of(AccountType.UNDERGRADUATE, openableRouteIds = desktopToolRoutes)
        val tool = layout.group(ServiceCategory.TOOL.name)!!
        val agent = tool.tiles.first { it.faceKey == AppRoute.Agent.id }
        // OfficialServices 与 SchoolLinks 不在可打开清单里，小岱直接紧贴着排进第 0 行右半，不留空洞
        assertEquals(0f, agent.y)
        assertEquals(2f, agent.x)
    }

    @Test
    fun `keepingHiddenRoutes preserves hidden tiles in surviving group at original slot or first free slot`() {
        val hiddenFree = BoardTile("g1/android_free#1", "android_free", 2f, 0f, 2f, 1f)
        val hiddenBlocked = BoardTile("g1/android_blocked#2", "android_blocked", 0f, 0f, 2f, 2f)
        val visible = BoardTile("g1/shared#0", "shared", 0f, 0f, 2f, 1f)
        val stored = BoardLayout(listOf(BoardGroup("g1", "分组一", "#112233", listOf(visible, hiddenFree, hiddenBlocked))))
        val edited = BoardLayout(listOf(BoardGroup("g1", "分组一", "#112233", listOf(visible))))

        val merged = edited.keepingHiddenRoutes(stored, shown = setOf("shared"))
        val tiles = merged.group("g1")!!.tiles
        assertEquals(3, tiles.size)
        val keptFree = tiles.first { it.id == hiddenFree.id }
        assertEquals(2f, keptFree.x)
        assertEquals(0f, keptFree.y)
        assertEquals(2f, keptFree.w)
        assertEquals(1f, keptFree.h)
        val keptBlocked = tiles.first { it.id == hiddenBlocked.id }
        assertEquals(2f, keptBlocked.w)
        assertEquals(2f, keptBlocked.h)
        assertEquals(true, merged.isConsistent())
    }

    @Test
    fun `keepingHiddenRoutes rescues deleted group shell containing hidden tiles`() {
        val shared = BoardTile("a/shared#0", "shared", 0f, 0f, 2f, 1f)
        val androidOnly = BoardTile("only/android_tile#1", "android_only", 0f, 0f, 2f, 1f)
        val tail = BoardTile("c/tail#2", "tail", 0f, 0f, 2f, 1f)
        val stored = BoardLayout(
            listOf(
                BoardGroup("a", "A", "", listOf(shared)),
                BoardGroup("only", "Android 专属", "#FF5500", listOf(androidOnly)),
                BoardGroup("gone_visible", "已删组", "", listOf(BoardTile("gv/tail#3", "tail", 0f, 0f, 2f, 1f))),
                BoardGroup("c", "C", "", listOf(tail)),
            ),
        )
        val editedOnDesktop = BoardLayout(
            listOf(
                BoardGroup("a", "A", "", listOf(shared)),
                BoardGroup("c", "C", "", listOf(tail)),
            ),
        )

        val merged = editedOnDesktop.keepingHiddenRoutes(stored, shown = setOf("shared", "tail"))
        assertEquals(listOf("a", "only", "c"), merged.groups.map { it.id })
        val rescued = merged.group("only")!!
        assertEquals("Android 专属", rescued.title)
        assertEquals("#FF5500", rescued.colorHex)
        assertEquals(listOf(androidOnly), rescued.tiles)
    }

    @Test
    fun `removeGroupKeepingLast migrated hidden tile is not duplicated by keepingHiddenRoutes`() {
        val visibleQuick = BoardTile("quick/shared#0", "shared", 0f, 0f, 2f, 1f)
        val visibleCustom = BoardTile("custom/other#0", "other", 0f, 0f, 2f, 1f)
        val hiddenOnly = BoardTile("custom/hidden_route#0", "hidden_route", 2f, 0f, 2f, 1f)
        val stored = BoardLayout(
            listOf(
                BoardGroup("quick", "常用", "", listOf(visibleQuick)),
                BoardGroup("custom", "自定义", "", listOf(visibleCustom, hiddenOnly)),
            ),
        )

        val edited = stored.removeGroupKeepingLast("custom", "quick")
        val saved = edited.keepingHiddenRoutes(stored, shown = setOf("shared", "other"))

        assertEquals(null, saved.group("custom"))
        assertEquals(1, saved.count("hidden_route"))
        assertEquals(true, saved.isConsistent())
    }

    private companion object {
        const val KEY_LAYOUT = "home_cards_layout"
        const val KEY_SEEN = "home_seen_routes"
    }
}
