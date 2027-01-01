package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.platform.ReplayDatabase
import com.xjtu.toolbox.platform.ReplayRow
import java.sql.DriverManager
import org.sqlite.SQLiteConfig

internal class SqliteReplay(path: String = ":memory:") : ReplayDatabase, AutoCloseable {
    private val connection = DriverManager.getConnection("jdbc:sqlite:$path", SQLiteConfig().apply {
        setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE)
        setBusyTimeout(5000)
    }.toProperties())
    var failCommit = false
    var writes = 0
    val queries = mutableListOf<String>()
    override fun begin() { connection.autoCommit = false }
    override fun commit() {
        check(!failCommit)
        connection.commit()
        connection.autoCommit = true
    }
    override fun rollback() { connection.rollback(); connection.autoCommit = true }
    override fun close() = connection.close()
    override fun execute(sql: String) {
        connection.createStatement().use { it.execute(sql) }
        writes++
    }
    override fun <T> query(sql: String, read: (ReplayRow) -> T) = connection.createStatement().use { stmt ->
        queries += sql
        stmt.executeQuery(sql).use { rs ->
            val row = object : ReplayRow {
                override fun long(column: Int) = rs.getLong(column + 1)
                override fun text(column: Int): String = rs.getString(column + 1)
            }
            buildList { while (rs.next()) add(read(row)) }
        }
    }
}
