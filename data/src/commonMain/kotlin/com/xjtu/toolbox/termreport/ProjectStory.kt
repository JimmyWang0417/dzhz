package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

suspend fun loadProjectStory(refresh: Boolean = true): ProjectStory? = withContext(Dispatchers.IO) {
    resolveProjectStory(keyValueStore("project_story"), refresh) { url ->
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 4000
        conn.readTimeout = 4000
        try {
            if (conn.responseCode == 200) conn.inputStream.bufferedReader().readText() else null
        } finally {
            conn.disconnect()
        }
    }
}
