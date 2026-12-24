package com.xjtu.toolbox.bulletin

internal expect suspend fun readBulletin(request: BulletinFileRequest): BulletinFileBody?
