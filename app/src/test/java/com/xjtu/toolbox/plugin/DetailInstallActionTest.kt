package com.xjtu.toolbox.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailInstallActionTest {
    @Test
    fun disablesActionUntilInstalledListAndSourceResolutionFinish() {
        assertEquals(
            DetailInstallActionState(enabled = false, resolving = true),
            resolveDetailInstallAction(
                installedLoaded = false,
                sourceResolved = false,
                uninstalling = false,
                incompatible = false,
            ),
        )
        assertEquals(
            DetailInstallActionState(enabled = false, resolving = true),
            resolveDetailInstallAction(
                installedLoaded = true,
                sourceResolved = false,
                uninstalling = false,
                incompatible = false,
            ),
        )
        assertEquals(
            DetailInstallActionState(enabled = false, resolving = true),
            resolveDetailInstallAction(
                installedLoaded = false,
                sourceResolved = true,
                uninstalling = false,
                incompatible = false,
            ),
        )
    }

    @Test
    fun enablesActionOnlyWhenLoadedResolvedAndEligible() {
        val ready = resolveDetailInstallAction(
            installedLoaded = true,
            sourceResolved = true,
            uninstalling = false,
            incompatible = false,
        )
        assertTrue(ready.enabled)
        assertFalse(ready.resolving)

        assertFalse(
            resolveDetailInstallAction(
                installedLoaded = true,
                sourceResolved = true,
                uninstalling = true,
                incompatible = false,
            ).enabled,
        )
        assertFalse(
            resolveDetailInstallAction(
                installedLoaded = true,
                sourceResolved = true,
                uninstalling = false,
                incompatible = true,
            ).enabled,
        )
    }
}
