package com.laradroid.app.database

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File

/** SQLite client that uses the SQLite library built into Android. */
class SqliteClient(path: String) : DbClient {
    private val db: SQLiteDatabase

    override val engine: DbEngine = DbEngine.SQLITE
    override val target: String = path

    init {
        if (!File(path).isFile) throw DbException("SQLite database file not found: $path")
        db = try {
            SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE)
        } catch (e: Exception) {
            throw DbException("Could not open SQLite database: ${e.message ?: e}")
        }
    }

    @Synchronized
    override fun run(sql: String): QueryResult {
        return try {
            if (SqlText.isQueryStatement(sql)) {
                db.rawQuery(sql, null).use { cursor ->
                    val columns = cursor.columnNames.toList()
                    val rows = ArrayList<List<String?>>()
                    var truncated = false
                    while (cursor.moveToNext()) {
                        if (rows.size >= MAX_ROWS) {
                            truncated = true
                            break
                        }
                        rows.add(columns.indices.map { index -> cell(cursor, index) })
                    }
                    QueryResult(columns, rows, "OK", isQuery = true, truncated = truncated)
                }
            } else {
                val statement = db.compileStatement(sql)
                val affected = statement.executeUpdateDelete()
                val message = if (affected > 0) "$affected row(s) affected." else "Statement executed."
                QueryResult(emptyList(), emptyList(), message, isQuery = false)
            }
        } catch (e: Exception) {
            throw DbException(e.message ?: "SQLite error")
        }
    }

    private fun cell(cursor: Cursor, index: Int): String? = when (cursor.getType(index)) {
        Cursor.FIELD_TYPE_NULL -> null
        Cursor.FIELD_TYPE_BLOB -> {
            val bytes = cursor.getBlob(index)
            "<BLOB ${bytes?.size ?: 0} bytes>"
        }
        else -> cursor.getString(index)
    }

    @Synchronized
    override fun listTables(): List<TableInfo> {
        val result = run(DbQueries.listTables(engine))
        return result.rows.mapNotNull { row ->
            val name = row.getOrNull(0) ?: return@mapNotNull null
            TableInfo(name, row.getOrNull(1) ?: "table")
        }
    }

    @Synchronized
    override fun columns(table: String): List<ColumnInfo> {
        val result = run(DbQueries.columns(engine, table))
        return result.rows.mapNotNull { row ->
            val name = row.getOrNull(1) ?: return@mapNotNull null
            ColumnInfo(
                name = name,
                type = row.getOrNull(2).orEmpty(),
                nullable = row.getOrNull(3) == "0",
                defaultValue = row.getOrNull(4),
                primaryKey = (row.getOrNull(5)?.toIntOrNull() ?: 0) > 0
            )
        }
    }

    @Synchronized
    override fun close() {
        runCatching { db.close() }
    }

    companion object {
        private const val MAX_ROWS = 2000
    }
}
