package com.xjtu.toolbox.home

import com.xjtu.toolbox.dzpz.DzpzDocuments

enum class EnrollmentCertificate(val label: String, private val workflowId: Int) {
    CHINESE("中文", 30),
    BILINGUAL("中英文", 31);

    companion object {
        const val HOME = "${DzpzDocuments.BASE_URL}/"
        fun matches(url: String) = url == HOME || entries.any { it.url == url }
    }

    val url: String get() = "${DzpzDocuments.BASE_URL}${DzpzDocuments.FORM_PAGE}#/main/workflow/req?iscreate=1&workflowid=$workflowId&isagent=0&beagenter=0"
}
