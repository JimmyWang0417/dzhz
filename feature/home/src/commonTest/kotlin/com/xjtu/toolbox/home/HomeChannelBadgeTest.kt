package com.xjtu.toolbox.home

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HomeChannelBadgeTest {
    @Test fun stableBuildsHaveNoBadgeAndAndroidDebugDefaultsToDev() {
        assertNull(homeChannel("6.6.6"))
        assertEquals("Dev", homeChannel("6.6.6", debug = true))
        assertEquals("6.6.6" to null, splitChannelVersion("6.6.6"))
    }

    @Test fun previewChannelsRetainTheirLabelAndBuildNumber() {
        assertEquals("Beta", homeChannel("6.6.6-beta.12"))
        assertEquals("Beta", homeChannel("6.6.6-beta.12", debug = true))
        assertEquals("6.6.6" to "12", splitChannelVersion("6.6.6-beta.12"))
        assertEquals("Dev", homeChannel("6.6.6-dev.19"))
        assertEquals("6.6.6" to "19", splitChannelVersion("6.6.6-dev.19"))
        assertEquals("Dev", homeChannel("6.6.6-dev.local"))
        assertEquals("6.6.6" to "本地", splitChannelVersion("6.6.6-dev.local"))
    }
}
