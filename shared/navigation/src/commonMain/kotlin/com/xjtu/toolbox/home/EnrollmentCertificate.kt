package com.xjtu.toolbox.home

import com.xjtu.toolbox.navigation.l10n.NavigationStrings
import com.xjtu.toolbox.dzpz.DzpzDocuments

enum class EnrollmentCertificate(private val workflowId: Int) {
    CHINESE(30),
    BILINGUAL(31);

    val label: String
        get() = when (this) {
            CHINESE -> NavigationStrings.current.certChinese
            BILINGUAL -> NavigationStrings.current.certBilingual
        }

    companion object {
        const val HOME = "${DzpzDocuments.BASE_URL}/"
        fun matches(url: String) = url == HOME || entries.any { it.url == url }
    }

    val url: String get() = "${DzpzDocuments.BASE_URL}${DzpzDocuments.FORM_PAGE}#/main/workflow/req?iscreate=1&workflowid=$workflowId&isagent=0&beagenter=0"
}
