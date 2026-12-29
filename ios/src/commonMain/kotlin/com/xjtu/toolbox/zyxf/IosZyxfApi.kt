package com.xjtu.toolbox.zyxf

import com.xjtu.toolbox.zyxf.ZyxfApi.Entry
import com.xjtu.toolbox.zyxf.ZyxfApi.SearchResult
import com.xjtu.toolbox.zyxf.ZyxfApi.Sort
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO as platformIO
import com.xjtu.toolbox.ios.l10n.IosStrings

// 学辅页（:data 里能移植的那几个文件）按名字找取数和下载的入口。安卓、桌面的实现是 OkHttp 的，
// 在 ZyxfJvm.kt 与 ZyxfDownloader.kt；这里是 iOS 走 Ktor 的同名版本。
// 与那几个文件放在同一个源集，它们才看得见。

/** 学辅页的 ViewModel 直接写 `Dispatchers.IO`，没有导入；Kotlin/Native 上它是扩展属性，在同一个包里补一个才找得到。 */
internal val Dispatchers.IO: CoroutineDispatcher get() = Dispatchers.platformIO

/** 不带 Cookie、不跟跳转的公共连接，打开学辅页之前由 iOS 那边放进来。 */
internal var zyxfTransfer: ZyxfTransfer? = null

/** 下载落点：把编号为 fileId 的资料存到本机并登记；存不成返回 null 或抛异常。 */
fun interface ZyxfSaver {
    suspend fun save(fileId: Int): ZyxfSaved?
}

/** [ref] 是再次打开、分享要用的本地地址。 */
class ZyxfSaved(val ref: String)

private fun transfer(): ZyxfTransfer = checkNotNull(zyxfTransfer) { IosStrings.current.zyxfTransferNotReady }

internal suspend fun ZyxfApi.search(keyword: String): SearchResult = transfer().fetch(searchQuery(keyword))

internal suspend fun ZyxfApi.listFolder(folderId: Int = 0, sort: Sort = Sort.MANUAL, desc: Boolean = false): List<Entry> =
    transfer().fetch(folderQuery(folderId, sort, desc))

internal suspend fun ZyxfApi.download(saver: ZyxfSaver, fileId: Int): ZyxfSaved? = saver.save(fileId)
