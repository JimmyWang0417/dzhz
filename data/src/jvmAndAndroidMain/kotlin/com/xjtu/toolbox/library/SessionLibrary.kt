package com.xjtu.toolbox.library

import com.xjtu.toolbox.auth.SiteSession
import java.io.File

/** 平面图是公开的，存在 [root] 下，七天内不重新下载。 */
fun libraryPlanCache(root: File) = LibraryPlanCache(cacheRoot = { root.path }, modifiedMillis = { File(it).lastModified() })

/** 安卓、桌面直连图书馆：能预约、换座、签到、切校区。 */
fun AppLibrarySource(site: SiteSession, cacheRoot: File): LibrarySource =
    AppLibrarySource(LibraryApi(AppLibrarySession(site)).service, libraryPlanCache(cacheRoot))
