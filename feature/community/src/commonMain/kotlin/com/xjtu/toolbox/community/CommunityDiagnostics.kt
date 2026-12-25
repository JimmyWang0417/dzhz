package com.xjtu.toolbox.community

import com.xjtu.toolbox.feedback.FeedbackDeviceDiagnostics

/** Explicit public-post opt-in, independent of the ticket form and the Android log supplier. */
val LocalCommunityDeviceDiagnostics =
    androidx.compose.runtime.staticCompositionLocalOf<FeedbackDeviceDiagnostics?> { null }

/** One selection in one category. Never store the device snapshot in the draft. */
class CommunityDeviceAttachment internal constructor(
    private val categoryId: String,
    source: FeedbackDeviceDiagnostics,
) {
    internal val preview by lazy { source.preview(categoryId in DiscussionSection.FEEDBACK.categoryIds) }

    internal fun forPublication(category: String, body: String): String {
        if (category != categoryId || hasDiagnostics(body)) return body
        return preview?.let { withDiagnostics(body, it) } ?: body
    }
}
