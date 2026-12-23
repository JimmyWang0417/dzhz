package com.xjtu.toolbox.home

import androidx.compose.foundation.ScrollState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.auth.AccountType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HomeBoardGeometryWideTest {

    private fun group(id: String, rows: Float): HomeGroup = HomeGroup(
        id = id,
        title = id,
        tiles = listOf(HomeTile(id = "$id/t0", routeId = "r_$id", x = 0f, y = 0f, w = 2f, h = rows)),
    )

    @Test
    fun `two-column board splits groups into stable left and right columns with accurate hit and cell mapping`() {
        val groups = listOf(
            group("quick", 1f),
            group("class", 4f),
            group("study", 3f),
            group("life", 5f),
            group("tool", 2f),
        )
        val boardWidth = 924f
        val colGap = 24f
        val tileGap = 8f
        val header = 42f
        val groupGap = 20f
        val firstGap = 20f

        val g = buildBoardGeometry(
            groups = groups,
            left = 0f,
            top = 0f,
            width = boardWidth,
            gapPx = tileGap,
            headerPx = header,
            groupGapPx = groupGap,
            firstGapPx = firstGap,
            columns = 2,
            colGapPx = colGap,
        )

        val expectedColWidth = (boardWidth - colGap) / 2f
        val expectedUnit = (expectedColWidth + tileGap) / HomeGridMath.COLUMNS
        assertEquals(expectedUnit, g.colUnit, 0.01f)
        assertEquals(expectedUnit, g.rowUnit, 0.01f)

        val quick = assertNotNull(g.slot("quick"))
        val cls = assertNotNull(g.slot("class"))
        val study = assertNotNull(g.slot("study"))
        assertEquals(0, quick.column)
        assertEquals(0f, quick.left, 0.01f)
        assertEquals(firstGap, quick.top, 0.01f)

        assertEquals(1, cls.column)
        assertEquals(expectedColWidth + colGap, cls.left, 0.01f)
        assertEquals(firstGap, cls.top, 0.01f)

        // The second row runs right to left, independent of group heights.
        assertEquals(1, study.column)
        assertEquals(cls.top + cls.height + groupGap, study.top, 0.01f)

        // Hit testing on right column tile works accurately
        val clsTile = cls.tiles.first()
        val clsOrigin = assertNotNull(g.tileOrigin("class", clsTile))
        assertEquals(cls.left, clsOrigin.x, 0.01f)
        assertEquals(cls.gridTop, clsOrigin.y, 0.01f)

        val center = Offset(clsOrigin.x + g.colUnit, clsOrigin.y + g.rowUnit)
        assertEquals(HomeHit.Tile(clsTile.id, "class"), g.hit(center, handlePx = 20f, removePx = 16f))
        assertEquals("class", g.groupAt(center, halfGap = groupGap / 2f))

        val cell = assertNotNull(g.cellAt("class", clsOrigin))
        assertEquals(0f, cell.x, 0.01f)
        assertEquals(0f, cell.y, 0.01f)

        // Total height is max across the two columns, much shorter than stacking all 5 vertically
        val singleCol = buildBoardGeometry(
            groups = groups,
            left = 0f,
            top = 0f,
            width = expectedColWidth,
            gapPx = tileGap,
            headerPx = header,
            groupGapPx = groupGap,
            firstGapPx = firstGap,
            columns = 1,
        )
        assertTrue(g.totalHeight(groupGap, firstGap) < singleCol.totalHeight(groupGap, firstGap))
    }

    private fun wideBoard(groups: List<HomeGroup>, extraRows: Map<String, Float> = emptyMap()) = buildBoardGeometry(
        groups = groups, left = 0f, top = 0f, width = 788f, gapPx = 8f, extraRows = extraRows,
        headerPx = 42f, groupGapPx = 20f, firstGapPx = 20f, columns = 2, colGapPx = 24f,
    )

    @Test
    fun everySameColumnReorderMatchesPreviewAfterDrop() {
        for (type in AccountType.entries) {
            val layout = HomeLayoutDefaults.of(type)
            val before = wideBoard(layout.groups.filter { it.tiles.isNotEmpty() })
            for (column in 0 until before.columns) {
                val slots = before.columnSlots(column)
                val ids = slots.map { it.groupId }
                val heights = slots.map { it.height + 20f }
                for (from in ids.indices) for (to in ids.indices) {
                    if (from == to) continue
                    val preview = ids.toMutableList().apply { add(to, removeAt(from)) }
                    val shifts = HomeGridMath.reorderShifts(heights, from, to)
                    val moved = layout.moveGroupWithin(ids[from], ids, to)
                    val after = wideBoard(moved.groups.filter { it.tiles.isNotEmpty() })
                    assertEquals(preview, after.columnSlots(column).map { it.groupId }, "$type: $from -> $to")
                    for (slot in before.slots) {
                        val actual = assertNotNull(after.slot(slot.groupId))
                        assertEquals(slot.column, actual.column)
                        if (slot.groupId != ids[from]) {
                            val shift = shifts[ids.indexOf(slot.groupId)] ?: 0f
                            assertEquals(slot.top + shift, actual.top, 0.01f, slot.groupId)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun resizingAndExtendingRowsCannotMoveOtherGroupsAcrossColumns() {
        val groups = listOf(group("a", 1f), group("b", 2f), group("c", 1f), group("d", 1f))
        val taller = HomeLayout(groups).resizeTile("a/t0", 2f, 4f)
        val before = wideBoard(groups)
        val after = wideBoard(taller.groups)
        val extended = wideBoard(groups, extraRows = mapOf("a" to 3f))
        assertEquals(before.slots.map { it.column }, after.slots.map { it.column })
        assertEquals(after.slots.map { it.top }, extended.slots.map { it.top })
        assertEquals(before.slot("c")!!.top, after.slot("c")!!.top)
        assertTrue(after.slot("d")!!.top > before.slot("d")!!.top)
    }

    @Test
    fun headerCompensationCountsOnlyBlankGroupsAboveTheAnchorInItsColumn() {
        val groups = listOf(
            HomeGroup("left"), HomeGroup("right"), HomeGroup("right2"),
            HomeGroup("named", title = "教务"), HomeGroup("anchor"), HomeGroup("below"),
        )
        val anchor = ScrollAnchor(ScrollState(0), HomeDragSession(), EditMotion(false))
        val wide = Density(1f).boardMetrics(2)
        anchor.groupTops["anchor"] = -2f
        anchor.groupTops["right2"] = -80f
        assertEquals(wide.headerPx, anchor.headerGrowthAboveAnchor(groups, wide))
        assertEquals(3 * wide.headerPx, anchor.headerGrowthAboveAnchor(groups, Density(1f).boardMetrics()))
        anchor.groupTops["right"] = 1f
        assertEquals(0f, anchor.headerGrowthAboveAnchor(groups, wide))
        anchor.groupTops["below"] = 0f
        assertEquals(2 * wide.headerPx, anchor.headerGrowthAboveAnchor(groups, wide))
    }
}
