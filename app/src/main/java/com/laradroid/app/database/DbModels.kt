package com.laradroid.app.database

import java.io.Closeable
import java.io.File

data class TableInfo(val name: String, val type: String)

data class ColumnInfo(
    val name: String,
    val type: String,
    val nullable: Boolean,
    val defaultValue: String?,
    val primaryKey: Boolean,
    val extra: String = ""
)

data class QueryResult(
    val columns: List<String>,
    val rows: List<List<String?>>,
    val message: String,
    val isQuery: Boolean,
    val truncated: Boolean = false
)

data class StatementOutcome(
    val sql: String,
    val result: QueryResult? = null,
    val error: String? = null
)

sealed class CellValue {
    object Null : CellValue()
    object Default : CellValue()
    data class Text(val value: String) : CellValue()
}

interface DbClient : Closeable {
    val engine: DbEngine
    val target: String

    fun listTables(): List<TableInfo>
    fun columns(table: String): List<ColumnInfo>
    fun run(sql: String): QueryResult

    /** Streams a SQL file into the database. [onProgress] gets bytes sent/read and the file size. */
    fun importSqlFile(file: File, onProgress: (Long, Long) -> Unit = { _, _ -> })

    /** Runs every statement in [sql], stops at the first error and returns the outcomes. */
    fun executeAll(sql: String): List<StatementOutcome> {
        val statements = SqlText.splitStatements(sql)
        if (statements.isEmpty()) throw DbException("No SQL statement to run.")
        val outcomes = ArrayList<StatementOutcome>(statements.size)
        for (statement in statements) {
            try {
                outcomes.add(StatementOutcome(statement, run(statement), null))
            } catch (e: Exception) {
                outcomes.add(StatementOutcome(statement, null, e.message ?: "Error"))
                break
            }
        }
        return outcomes
    }
}
