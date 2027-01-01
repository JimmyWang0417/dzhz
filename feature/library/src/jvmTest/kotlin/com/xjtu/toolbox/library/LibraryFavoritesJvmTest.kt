package com.xjtu.toolbox.library

import com.xjtu.toolbox.platform.keyValueStore
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** 座位收藏的落盘口径在 JVM 上也成立。 */
class LibraryFavoritesJvmTest {

    private val raw = keyValueStore("library_favorites")

    @BeforeTest
    @AfterTest
    fun clear() = raw.clear()

    private fun inArea(area: String) = LibraryFavorites.inArea(LibraryFavorites.all(), area)

    @Test
    fun `收藏落在 library_favorites 的 favorite_seats 上，值是一组字符串`() {
        assertEquals(emptySet(), LibraryFavorites.all(), "清空后应没有任何收藏")

        LibraryFavorites.toggle("south2", "A01")
        assertEquals(setOf("south2|A01", "east3A|B12"), LibraryFavorites.toggle("east3A", "B12"))

        // 直接按「Android 那边那个键」读：证明存的就是它、类型就是集合
        assertEquals(setOf("south2|A01", "east3A|B12"), raw.getStringSet("favorite_seats"))
    }

    @Test
    fun `同一个座位号在别的区域不算收藏`() {
        LibraryFavorites.toggle("yanta1floor", "056")
        assertEquals(setOf("056"), inArea("yanta1floor"))
        assertEquals(emptySet(), inArea("yanta2floor001"))
        assertEquals(emptySet(), inArea("south2"))
    }

    @Test
    fun `再翻一次只取消这个区域的`() {
        LibraryFavorites.toggle("yanta1floor", "056")
        LibraryFavorites.toggle("south2", "056")
        LibraryFavorites.toggle("yanta1floor", "056")
        assertEquals(emptySet(), inArea("yanta1floor"))
        assertEquals(setOf("056"), inArea("south2"))
    }

    @Test
    fun `旧版只存座位号的收藏不丢，取消一次就删掉`() {
        raw.putStringSet("favorite_seats", setOf("056", "A01"))
        assertEquals(setOf("056", "A01"), inArea("south2"))

        LibraryFavorites.toggle("south2", "056")
        assertEquals(setOf("A01"), LibraryFavorites.all())
    }

    @Test
    fun `读出来的是副本，改动它不会破坏落盘的那一份`() {
        LibraryFavorites.toggle("south2", "A01")
        val copy = LibraryFavorites.all().toMutableSet()
        copy += "ZZZ"
        assertEquals(setOf("south2|A01"), LibraryFavorites.all(), "改副本不该影响存储")
    }

    @Test
    fun `迁移保留带区域和只有座号的收藏 默认未分类`() {
        raw.putStringSet("favorite_seats", setOf("west3B|038", "north4west|038", "056"))

        val saved = LibraryFavorites.read(false)
        assertEquals(setOf("west3B|038", "north4west|038", "056"), saved.keys)
        assertEquals(emptyList(), saved.arrangement.categories)
        assertEquals(emptyList(), saved.shortcuts)
        assertEquals(listOf(null, null, null), saved.seats.map(saved::category))
        assertEquals(setOf("038", "056"), inArea("west3B"))
    }

    @Test
    fun `重命名和删除分类保留收藏与快捷槽顺序`() {
        val third = FavoriteSeat("west3B|038")
        val fourth = FavoriteSeat("north4west|126")
        raw.putStringSet("favorite_seats", setOf(third.key, fourth.key))
        LibraryFavorites.update(false) {
            it.arrangement.copy(categories = listOf("带插座"), categoryBySeat = mapOf(third.key to "带插座"),
                shortcuts = listOf(fourth.key, third.key))
        }

        LibraryFavorites.update(false) { it.arrangement.saveCategory("带插座", "电脑位") }
        assertEquals("电脑位", LibraryFavorites.read(false).category(third))

        LibraryFavorites.update(false) { it.arrangement.deleteCategory("电脑位") }
        val afterDelete = LibraryFavorites.read(false)
        assertEquals(null, afterDelete.category(third))
        assertEquals(listOf(fourth, third), afterDelete.shortcuts)

        LibraryFavorites.remove(fourth, false)
        val afterRemove = LibraryFavorites.read(false)
        assertEquals(listOf(third), afterRemove.shortcuts)
        assertEquals(setOf(third.key), afterRemove.keys)
    }

    @Test
    fun `手动关联旧座号保留所选分类且不会关联同号的其他区域`() {
        val legacy = FavoriteSeat("038")
        val linked = FavoriteSeat("west3B|038")
        raw.putStringSet("favorite_seats", setOf(legacy.key))
        LibraryFavorites.update(false) {
            it.arrangement.copy(categories = listOf("带插座"), categoryBySeat = mapOf(legacy.key to "带插座"))
        }

        val location = FavoriteLocation("east", "xingqing3floor", "3B")
        LibraryFavorites.linkLegacy(legacy, "west3B", location, false)
        LibraryFavorites.linkLegacy(legacy, "north4west", location, false)

        val saved = LibraryFavorites.read(false)
        assertEquals(setOf(linked.key), saved.keys)
        assertEquals("带插座", saved.category(linked))
        assertEquals(location, saved.arrangement.locations[linked.key])
        assertEquals(emptySet(), inArea("north4west"))
    }
}
