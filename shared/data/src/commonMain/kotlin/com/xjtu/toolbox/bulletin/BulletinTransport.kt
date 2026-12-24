package com.xjtu.toolbox.bulletin

/** 各平台公告文件读取通道（JVM 走 OkHttp，Ktor/iOS 走公共客户端）。 */
internal expect suspend fun readBulletin(request: BulletinFileRequest): BulletinFileBody?
