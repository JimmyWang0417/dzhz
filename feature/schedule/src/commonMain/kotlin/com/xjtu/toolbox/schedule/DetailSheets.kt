package com.xjtu.toolbox.schedule

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import com.xjtu.toolbox.ui.overlay.ElementAnchor

/**
 * 一张详情弹层：点开的是什么（[item]），从哪个元素点开（[anchor]；null = 不是点元素打开的，从底边滑上来）。
 * 课程、考试、系统日历日程、待办共用这一套。
 */
@Stable
internal class DetailSheet<T>(val item: T, val anchor: ElementAnchor?) {
    /** 交给 MorphSheet 的显示开关：变 false 时它演完收起，再从 [DetailSheets] 里移出。 */
    val show = mutableStateOf(true)
}

/**
 * 同一页上的同一类详情弹层。通常只有一张；一张正在收起（缩回自己的元素，不收触摸）时又点了另一个，
 * 新的一张从新点的元素长出来，旧的那张接着缩回它自己的元素，各自按自己的元素认，谁也不跳到别处。
 * 同一个元素在收起途中又被点一下：接着那一张往回长，不另起一张。
 */
@Stable
internal class DetailSheets<T> {
    val entries = mutableStateListOf<DetailSheet<T>>()

    fun open(item: T, anchor: ElementAnchor?) {
        val same = anchor?.let { a -> entries.lastOrNull { it.anchor === a && it.item == item } }
        // 别的都收起（打开着的那张挡着页面，正常情况下点到元素时它们已经在收了）
        entries.forEach { if (it !== same) it.show.value = false }
        if (same != null) {
            same.show.value = true
        } else {
            entries += DetailSheet(item, anchor)
        }
    }

    /** 让符合条件的那几张演完收起（比如待办被勾掉了）。 */
    fun close(predicate: (T) -> Boolean) {
        entries.forEach { if (predicate(it.item)) it.show.value = false }
    }

    fun remove(entry: DetailSheet<T>) {
        entries.remove(entry)
    }
}

/** 点开课程详情时带着的东西：哪门课、这一次是哪天（学期总览给不出，null）。 */
internal data class CourseOpen(val course: CourseItem, val occurrence: Occurrence?)
