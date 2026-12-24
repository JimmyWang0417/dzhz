package com.xjtu.toolbox.feedback

internal expect suspend fun feedbackRequest(url: String, body: String?): Pair<Int, String>
