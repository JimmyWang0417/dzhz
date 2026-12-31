package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.auth.SiteChannel
import kotlinx.io.files.Path
import java.io.File

/** 页图缓存放在 [cacheRoot] 下。 */
private fun textbookDisk(cacheRoot: File) =
    Jiaocai1PageDisk({ Path(cacheRoot.path, "jiaocai1") }) { File(it.toString()).lastModified() }

fun AppJiaocai1Source(site: SiteChannel, cacheRoot: File) = AppJiaocai1Source(site, textbookDisk(cacheRoot))

fun Jiaocai1PageLoader(site: SiteChannel, cacheRoot: File) = Jiaocai1PageLoader(site, textbookDisk(cacheRoot))
