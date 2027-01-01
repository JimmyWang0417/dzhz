package com.xjtu.toolbox.yellowpage

import kotlin.test.Test
import kotlin.test.assertEquals

class DepartmentOrderTest {
    @Test fun numericNamesFollowTheEntireZGroup() {
        val departments = listOf("110", "总务处", "Zebra", "A", "123").map { YellowPageDepartment(name = it) }
        val ordered = departments.sortedWith(departmentOrder)
        assertEquals(listOf("A", "Z", "Z", "#", "#"), ordered.map { departmentInitial(it.name) })
    }
}
