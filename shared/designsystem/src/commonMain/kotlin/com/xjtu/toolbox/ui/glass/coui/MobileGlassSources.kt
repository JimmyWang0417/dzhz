package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.runtime.mutableStateListOf

/** Paint registered page bodies in registration order. Only an empty list needs the whole shell. */
internal class MobileGlassSources<T : Any>(
    private val shell: T,
    private val retain: (T) -> Unit = {},
    private val release: (T) -> Unit = {},
) {
    private val pages = mutableStateListOf<T>()
    val bodies: List<T> get() = pages
    val needsShell: Boolean get() = pages.isEmpty()

    fun add(page: T) {
        if (page === shell || page in pages) return
        retain(page)
        pages.add(page)
    }

    fun remove(page: T) {
        if (pages.remove(page)) release(page)
    }
}
