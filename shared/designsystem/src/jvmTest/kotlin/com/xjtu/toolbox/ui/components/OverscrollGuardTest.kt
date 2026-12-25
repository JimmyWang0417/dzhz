package com.xjtu.toolbox.ui.components

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** 列表回弹统一用公共层的 `overScrollVertical`，直接用 MIUIX 的就没有到边震动。 */
class OverscrollGuardTest {
    @Test fun pagesUseTheSharedOverscroll() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
        val direct = listOf("app/src", "core/src", "data/src", "desktop/src", "web/src", "feature", "shared").flatMap { File(root, it).walkTopDown()
            .onEnter { dir -> dir.name != "build" }.filter { file -> file.extension == "kt" } }
            .filter { "top.yukonga.miuix.kmp.utils.overScrollVertical" in it.readText() }
            .map { it.name }.filterNot { it in setOf("EdgeOverscroll.kt", "OverscrollGuardTest.kt") }
        assertEquals(emptyList(), direct, "改用 com.xjtu.toolbox.ui.components.overScrollVertical")
    }
}
