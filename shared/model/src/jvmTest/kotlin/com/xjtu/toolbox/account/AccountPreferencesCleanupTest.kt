package com.xjtu.toolbox.account

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountPreferencesCleanupTest {
    @Test fun clearsOnlyExactAccountKeysAndKeepsAmbiguousLegacyData() {
        val previous = keyValueStoreRootOverride
        keyValueStoreRootOverride = Files.createTempDirectory("account-cleanup-").toFile()
        try {
            val first = "student-1"
            val second = "student_1"
            val suffix = AccountContext.scheduleSuffix(first)
            val other = AccountContext.scheduleSuffix(second)
            val legacy = AccountContext.suffixFor(first)
            val friends = keyValueStore("friend_timetables")
            val stores = listOf("course_colors", "course_colors_seen", "weekly_report", "pidai_brief_runs")
            for (key in listOf(suffix, other, legacy)) {
                friends.putString("list$key", "[]")
                friends.putString("overlay$key", "friend")
                for (store in stores) keyValueStore(store + key).putString("value", "saved")
            }
            keyValueStore("weekly_report").putString("value", "global")
            AccountPreferences.clearSavedData(first, listOf(first, second))
            AccountPreferences.clearSharedKeys(first)
            assertNull(friends.getString("list$suffix"))
            assertNull(friends.getString("overlay$suffix"))
            for (store in stores) assertNull(keyValueStore(store + suffix).getString("value"))
            for (key in listOf(other, legacy)) {
                assertEquals("[]", friends.getString("list$key"))
                assertEquals("friend", friends.getString("overlay$key"))
                for (store in stores) assertEquals("saved", keyValueStore(store + key).getString("value"))
            }
            AccountPreferences.clearSavedData(second, emptyList())
            assertTrue(friends.keys().isEmpty())
            assertEquals("global", keyValueStore("weekly_report").getString("value"))
        } finally {
            keyValueStoreRootOverride = previous
        }
    }
}
