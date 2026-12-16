// LmsApi still owns both its pure JSON parsers and a JVM-only OkHttp session.
// Until those parsers move to shared/model, compile their declarations verbatim
// for HarmonyOS. Fail on missing anchors instead of silently shipping stale code.
val lmsApi = rootDir.parentFile.resolve("shared/data/src/commonMain/kotlin/com/xjtu/toolbox/lms/LmsApi.kt")
val lmsOutput = layout.buildDirectory.dir("generated/lmsParsers")

tasks.register("lmsParsers") {
    inputs.file(lmsApi)
    outputs.dir(lmsOutput)
    doLast {
        val source = lmsApi.readText().replace("\r\n", "\n")
        fun anchor(text: String): Int {
            val index = source.indexOf(text)
            check(index >= 0 && index == source.lastIndexOf(text)) {
                "Check HarmonyOS parser extraction after LmsApi.kt changed at $text"
            }
            return index
        }

        val parsers = buildString {
            appendLine("package com.xjtu.toolbox.lms")
            appendLine("import com.xjtu.toolbox.platform.Log")
            appendLine("import com.xjtu.toolbox.util.*")
            appendLine("import kotlinx.serialization.json.*")
            appendLine("private const val TAG = \"LmsApi\"")
            appendLine("private const val baseUrl = LMS_SITE_URL")
            // Top-level JSON helpers, mergeBrief, upload metadata and bulletins.
            appendLine(source.substring(anchor("private fun JsonElement?.safeArray("), anchor("class LmsApi(")))
            // These member functions only read their parameters and the LMS base URL.
            for (name in listOf("extractCourseSummary", "extractActivityBrief", "extractSubmissionList", "extractNotification")) {
                val start = anchor("    private fun $name(")
                val end = source.indexOf("\n    }\n", start)
                check(end > start) { "Cannot locate the end of $name in LmsApi.kt" }
                appendLine(source.substring(start, end + 6).trimIndent().replaceFirst("private fun", "internal fun"))
            }
            appendLine(source.substring(anchor("internal fun extractForumTopic(")))
        }.replace("LmsLogin.BASE_URL", "LMS_SITE_URL")
        check(!parsers.contains("okhttp3") && !parsers.contains("java.") && !parsers.contains("SiteSession"))
        val output = lmsOutput.get().file("PhoneLmsParsers.kt").asFile
        output.parentFile.mkdirs()
        output.writeText(parsers)
    }
}
