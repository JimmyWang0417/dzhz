package com.xjtu.toolbox.library

import android.content.Context
import java.io.File

object PlanImageDiskCache {
    internal fun storage(context: Context) = LibraryPlanCache({ context.cacheDir.path }, { File(it).lastModified() })

    suspend fun get(context: Context, name: String, download: suspend (String) -> ByteArray?): ByteArray? =
        storage(context).get(name, download)
}
