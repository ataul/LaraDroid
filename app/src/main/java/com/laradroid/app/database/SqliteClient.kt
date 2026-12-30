package com.laradroid.app.database

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader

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
    override fun importSqlFile(file: File, onProgress: (Long, Long) -> Unit) {
        val total = file.length()
        val splitter = SqlStatementSplitter()
        try {
            db.beginTransaction()
            try {
                CountingInputStream(file.inputStream()).use { counting ->
                    InputStreamReader(counting, Charsets.UTF_8).use { reader ->
                        val buf = CharArray(64 * 1024)
                        var lastReport = 0L
                        while (true) {
                            val n = reader.read(buf)
                            if (n < 0) break
                            for (statement in splitter.feed(String(buf, 0, n))) {
                                execImportStatement(statement)
                            }
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 100) {
                                lastReport = now
                                onProgress(counting.count, total)
                            }
                        }
                        for (statement in splitter.finish()) {
                            execImportStatement(statement)
                        }
                        onProgress(counting.count, total)
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            throw if (e is DbException) e else DbException(e.message ?: "SQLite import failed")
        }
    }

    private fun execImportStatement(sql: String) {
        val keyword = SqlText.firstKeyword(sql)
        if (keyword == "BEGIN" || keyword == "COMMIT" || keyword == "END" || keyword == "ROLLBACK") {
            return
        }
        try {
            if (SqlText.isQueryStatement(sql)) {
                db.rawQuery(sql, null).use { it.moveToLast() }
            } else {
                db.execSQL(sql)
            }
        } catch (e: Exception) {
            throw DbException(e.message ?: "SQLite error")
        }
    }

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        var count: Long = 0L
            private set

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) count++
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) count += n
            return n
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
