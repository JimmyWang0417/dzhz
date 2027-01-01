@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.xjtu.toolbox.campusmap

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CampusMapSearchTest {
    @Test
    fun `搜索框和结果都在顶栏里，不和地图一起被模糊；超出顶栏的结果也点得到`() = SwingUtilities.invokeAndWait {
        val strings = CampusStrings.current
        val prefs = keyValueStore("campus_map")
        // 不弹首次使用的底图提示
        CampusMapUnderlayPrefs.saveChoice(prefs, false)
        val owner = object : NavigationEventDispatcherOwner {
            override val navigationEventDispatcher = NavigationEventDispatcher()
        }
        val scene = ImageComposeScene(412, 915, Density(1f)) {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
                XJTUToolBoxTheme(darkModeOverride = "light") { CampusMapScreen(initialPlace = "", onBack = {}) }
            }
        }
        var time = 0L
        fun frames(count: Int = 30) = repeat(count) {
            Snapshot.sendApplyNotifications()
            time += 16_000_000L
            scene.render(time).close()
        }
        fun tree(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::tree)
        fun nodes() = scene.semanticsOwners.flatMap { tree(it.unmergedRootSemanticsNode) }
        fun find(text: String) = nodes().firstOrNull { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } }
        fun SemanticsNode.above() = generateSequence<LayoutInfo>(layoutInfo) { it.parentInfo }
        try {
            frames()
            val field = nodes().single { it.config.getOrNull(SemanticsActions.SetText) != null }
            // 标题和搜索框共同所在的最小一块就是顶栏
            val title = assertNotNull(find(strings.mapTitle)).above().toList()
            val bar = field.above().first { it in title }
            assertFalse(bar in assertNotNull(find(strings.mapAttributionOffline)).above(), "地图不该和搜索框在同一块里")

            val word = "楼"
            field.config[SemanticsActions.SetText].action!!(AnnotatedString(word))
            frames()
            val third = searchCampusPlaces(word, CampusMaps.all.first())[2].second.name
            val row = assertNotNull(find(third), "搜索结果里应有「$third」")
            assertTrue(bar in row.above())
            assertTrue(row.positionInRoot.y > bar.coordinates.size.height, "这一条应当已经排到顶栏下沿以外")

            val at = row.boundsInRoot.center
            scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = time / 1_000_000, type = PointerType.Touch)
            frames(2)
            scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = time / 1_000_000, type = PointerType.Touch)
            frames()
            assertNotNull(find(strings.mapGoHere), "点了结果应打开这个地点")
        } finally {
            scene.close()
            prefs.clear()
        }
    }
}
