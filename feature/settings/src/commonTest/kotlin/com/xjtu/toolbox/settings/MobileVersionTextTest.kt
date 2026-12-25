package com.xjtu.toolbox.settings

import kotlin.test.Test
import kotlin.test.assertEquals

class MobileVersionTextTest {
    @Test fun versionCopyIncludesBuildCodeAndRespectsBuildVariant() {
        assertEquals("v1.0 (7)", mobileVersionText("1.0", 7, false))
        assertEquals("v1.0-dev.local (7)", mobileVersionText("1.0-dev.local", 7, false))
        assertEquals("v1.0-dev.2 (8)（预览版）", mobileVersionText("1.0-dev.2", 8, true))
        assertEquals("v1.0-beta.1 (9)（预览版）", mobileVersionText("1.0-beta.1", 9, true))
    }
}
