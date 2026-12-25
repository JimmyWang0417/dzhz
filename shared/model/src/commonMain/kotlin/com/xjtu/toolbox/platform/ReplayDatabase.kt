package com.xjtu.toolbox.platform

interface ReplayRow {
    fun long(column: Int): Long
    fun text(column: Int): String
}

interface ReplayDatabase {
    // Store-level RDB queries on older systems may use a separate reader connection.
    val readsOwnWrites: Boolean get() = true
    fun execute(sql: String)
    fun <T> query(sql: String, read: (ReplayRow) -> T): List<T>
    fun begin()
    fun commit()
    fun rollback()
}
