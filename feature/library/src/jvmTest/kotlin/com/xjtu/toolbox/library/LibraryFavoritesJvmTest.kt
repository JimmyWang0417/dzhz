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
}
