package com.xjtu.toolbox.browser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BrowserDirectoryTest {
    @Test fun onlyDirectSchoolLinksFromTheDirectoryAreDelegated() {
        val page = "https://xjtu-links.com/"
        val school = "https://jwxt.xjtu.edu.cn/home"
        assertEquals(school, directoryCampusLink(page, school))
        assertNull(directoryCampusLink("https://xjtu-links.com.example.org/", school))
        assertNull(directoryCampusLink("http://xjtu-links.com/", school))
        for (target in listOf(
            "http://jwxt.xjtu.edu.cn/home", "https://a..xjtu.edu.cn/", "https://u@jwxt.xjtu.edu.cn/",
            "https://jwxt.xjtu.edu.cn:8888/", "https://jwxt.xjtu.edu.cn.example.org/",
            "https://jwxt.xjtu.edu.cn@outside.org/", "https://login.xjtu.edu.cn/cas/login",
            "$school?ticket=hidden", "$school#token=hidden", "$school?%74oken=hidden",
        )) assertNull(directoryCampusLink(page, target))
    }
}
