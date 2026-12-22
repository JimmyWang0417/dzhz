package com.xjtu.toolbox.fitness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsRunWebTest {
    private val tokens = FitnessWire.REQUIRED_LAUNCH_FIELDS.associateWith { "test-$it" } + mapOf(
        "user_type" to "2", "token" to "a +&=?#%校", "nonce" to "123", "login_type" to "4",
        "referer_url" to "https://example.invalid/private", "unexpected" to "private",
    )

    @Test fun onlyLaunchFieldsEnterTheSchoolHash() {
        val entry = SportsRunWeb.entry(tokens)
        assertEquals(FitnessWire.H5_HOME_URL.substringBefore('#'), entry.substringBefore('#'))
        assertTrue(entry.substringAfter('#').startsWith("/pages/run/index?"))
        assertFalse(entry.contains("private"))
        assertFalse(SportsRunWeb.isRunningRoute(entry))
        val launch = FitnessWire.extractLaunch(entry)
        assertEquals(tokens["token"], launch.session["token"])
        assertEquals(tokens["nonce"], launch.session["nonce"])
        assertEquals(tokens["login_type"], launch.loginType)
    }

    @Test fun incompleteSessionsCannotOpenAnotherAccountsCachedPage() {
        FitnessWire.REQUIRED_LAUNCH_FIELDS.forEach { field ->
            assertThrows(IllegalStateException::class.java) { SportsRunWeb.entry(tokens - field) }
            assertThrows(IllegalStateException::class.java) { SportsRunWeb.entry(tokens + (field to " ")) }
        }
    }

    @Test fun onlyTheExactSchoolRouteTriggersLeaveProtection() {
        val origin = SportsRunWeb.ORIGIN
        val route = "/#/pages/run/runing?id=1"
        assertTrue(SportsRunWeb.isRunningRoute("$origin:443$route"))
        for (badOrigin in listOf("$origin.evil", "$origin:8443", "$origin@evil", "$origin\\@evil",
            "https://evil@${SportsRunWeb.HOST}", "http://${SportsRunWeb.HOST}", "https://login.xjtu.edu.cn")) {
            assertFalse(SportsRunWeb.allows(badOrigin))
            assertFalse(SportsRunWeb.isRunningRoute(badOrigin + route))
        }
        for (other in listOf("index?from=runing", "runing-history", "runing/result")) {
            assertFalse(SportsRunWeb.isRunningRoute("$origin/#/pages/run/$other"))
        }
    }
}
