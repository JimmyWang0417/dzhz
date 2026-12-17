package com.xjtu.toolbox.bulletin

import com.xjtu.toolbox.feedback.feedbackRequest

internal suspend fun readBulletin(request: BulletinFileRequest): BulletinFileBody? {
    val (status, text) = feedbackRequest(request.url, null, request.headers)
    return request.readResponse(status) { text }
}
