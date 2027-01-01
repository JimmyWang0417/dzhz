package com.xjtu.toolbox.ui

import io.github.dzhz.ui.platform.UiStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PrivateThingsTest {
    @AfterTest
    fun restore() {
        PrivateThings.onHidesAmountsChanged = {}
        PrivateThings.hidesAmounts = false
    }

    @Test
    fun reloadTakesTheStoredValueOverTheOneToggledInThisRun() {
        PrivateThings.hidesAmounts = true
        PrivateThings.hidesAmounts = false
        var refreshes = 0
        PrivateThings.onHidesAmountsChanged = { refreshes++ }
        // 导入、同步不经 PrivateThings，直接改存储
        UiStore.open("privacy_veil_prefs").putBoolean("amounts", true)

        PrivateThings.reload()

        assertTrue(PrivateThings.hidesAmounts)
        assertEquals(1, refreshes)
    }
}
