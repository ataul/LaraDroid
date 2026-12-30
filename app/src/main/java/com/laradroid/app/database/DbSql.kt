package com.laradroid.app.database

/** SQL that the database tool builds for tables, rows and schema changes. */
object DbQueries {
    fun listTables(engine: DbEngine): String = when (engine) {
        DbEngine.SQLITE ->
            "SELECT name, type FROM sqlite_master WHERE type IN ('table','view') " +
                "AND name NOT LIKE 'sqlite_%' ORDER BY type, name"
        DbEngine.MARIADB ->
            "SELECT TABLE_NAME AS name, TABLE_TYPE AS type FROM information_schema.TABLES " +
                "WHERE TABLE_SCHEMA = DATABASE() ORDER BY TABLE_NAME"
        DbEngine.POSTGRESQL ->
            "SELECT table_name AS name, table_type AS type FROM information_schema.tables " +
                "WHERE table_schema = current_schema() ORDER BY table_name"
    }

    fun columns(engine: DbEngine, table: String): String = when (engine) {
        DbEngine.SQLITE -> "PRAGMA table_info(${SqlText.quoteIdentifier(table, engine)})"
        DbEngine.MARIADB ->
            "SELECT COLUMN_NAME AS name, COLUMN_TYPE AS type, IS_NULLABLE AS nullable, " +
                "COLUMN_DEFAULT AS default_value, COLUMN_KEY AS key_type, EXTRA AS extra " +
                "FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() " +
                "AND TABLE_NAME = ${SqlText.literal(table, engine)} ORDER BY ORDINAL_POSITION"
        DbEngine.POSTGRESQL -> {
            val regclass = SqlText.literal(
                SqlText.quoteIdentifier(table, engine),
                engine
            )
            "SELECT a.attname AS name, format_type(a.atttypid, a.atttypmod) AS type, " +
                "NOT a.attnotnull AS nullable, pg_get_expr(d.adbin, d.adrelid) AS default_value, " +
                "EXISTS (SELECT 1 FROM pg_index i WHERE i.indrelid = a.attrelid AND i.indisprimary " +
                "AND a.attnum = ANY(i.indkey)) AS primary_key " +
                "FROM pg_attribute a LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum " +
                "WHERE a.attrelid = $regclass::regclass AND a.attnum > 0 AND NOT a.attisdropped " +
                "ORDER BY a.attnum"
        }
    }

    fun selectPage(
        engine: DbEngine,
        table: String,
        columns: List<ColumnInfo>,
        page: Int,
        pageSize: Int,
        filter: String = ""
    ): String {
        val pk = columns.filter { it.primaryKey }
        val order = if (pk.isEmpty()) "" else " ORDER BY " +
            pk.joinToString(", ") { SqlText.quoteIdentifier(it.name, engine) }
        val offset = page.coerceAtLeast(0) * pageSize
        val where = filterWhere(engine, columns, filter)
        return "SELECT * FROM ${tableRef(engine, table)}$where$order LIMIT $pageSize OFFSET $offset"
    }

    fun count(
        engine: DbEngine,
        table: String,
        columns: List<ColumnInfo> = emptyList(),
        filter: String = ""
    ): String {
        val where = filterWhere(engine, columns, filter)
        return "SELECT COUNT(*) AS total FROM ${tableRef(engine, table)}$where"
    }

    /** Builds a case-insensitive text match on every column. Blank filter gives no WHERE clause. */
    private fun filterWhere(engine: DbEngine, columns: List<ColumnInfo>, filter: String): String {
        val query = filter.trim()
        if (query.isEmpty() || columns.isEmpty()) return ""
        val pattern = SqlText.literal("%${escapeLike(query)}%", engine)
        val escape = SqlText.literal("\\", engine)
        val parts = columns.joinToString(" OR ") { col ->
            val id = SqlText.quoteIdentifier(col.name, engine)
            val text = when (engine) {
                DbEngine.MARIADB -> "CAST($id AS CHAR)"
                else -> "CAST($id AS TEXT)"
            }
            "LOWER($text) LIKE LOWER($pattern) ESCAPE $escape"
        }
        return " WHERE ($parts)"
    }

    private fun escapeLike(value: String): String = buildString {
        for (ch in value) {
            if (ch == '\\' || ch == '%' || ch == '_') append('\\')
            append(ch)
        }
    }

    fun insert(engine: DbEngine, table: String, values: List<Pair<String, CellValue>>): String {
        val used = values.filter { it.second !is CellValue.Default }
        val ref = tableRef(engine, table)
        if (used.isEmpty()) {
            return if (engine == DbEngine.MARIADB) "INSERT INTO $ref () VALUES ()"
            else "INSERT INTO $ref DEFAULT VALUES"
        }
        val names = used.joinToString(", ") { SqlText.quoteIdentifier(it.first, engine) }
        val literals = used.joinToString(", ") { cellSql(it.second, engine) }
        return "INSERT INTO $ref ($names) VALUES ($literals)"
    }

    fun update(
        engine: DbEngine,
        table: String,
        columns: List<ColumnInfo>,
        originalRow: List<String?>,
        values: List<Pair<String, CellValue>>
    ): String {
        val used = values.filter { it.second !is CellValue.Default }
        if (used.isEmpty()) throw DbException("Nothing to update.")
        val sets = used.joinToString(", ") {
            "${SqlText.quoteIdentifier(it.first, engine)} = ${cellSql(it.second, engine)}"
        }
        val where = wherePrimaryKey(engine, columns, originalRow)
        return "UPDATE ${tableRef(engine, table)} SET $sets WHERE $where"
    }

    fun delete(engine: DbEngine, table: String, columns: List<ColumnInfo>, originalRow: List<String?>): String {
        val where = wherePrimaryKey(engine, columns, originalRow)
        return "DELETE FROM ${tableRef(engine, table)} WHERE $where"
    }

    private fun wherePrimaryKey(engine: DbEngine, columns: List<ColumnInfo>, originalRow: List<String?>): String {
        val pk = columns.withIndex().filter { it.value.primaryKey }
        if (pk.isEmpty()) {
            throw DbException("This table has no primary key. Change rows in the SQL tab.")
        }
        return pk.joinToString(" AND ") { indexed ->
            val value = originalRow.getOrNull(indexed.index)
            val name = SqlText.quoteIdentifier(indexed.value.name, engine)
            if (value == null) "$name IS NULL" else "$name = ${SqlText.literal(value, engine)}"
        }
    }

    private fun cellSql(cell: CellValue, engine: DbEngine): String = when (cell) {
        CellValue.Null -> "NULL"
        CellValue.Default -> "DEFAULT"
        is CellValue.Text -> SqlText.literal(cell.value, engine)
    }

    fun dropTable(engine: DbEngine, table: String, isView: Boolean): String {
        val kind = if (isView) "VIEW" else "TABLE"
        return "DROP $kind IF EXISTS ${SqlText.quoteIdentifier(table, engine)}"
    }

    private fun tableRef(engine: DbEngine, table: String): String = SqlText.quoteIdentifier(table, engine)
}

/** Column type choices for each database engine. */
object DbTypes {
    fun forEngine(engine: DbEngine): List<String> = when (engine) {
        DbEngine.SQLITE -> listOf("TEXT", "INTEGER", "REAL", "BLOB", "NUMERIC")
        DbEngine.MARIADB -> listOf(
            "INT", "BIGINT", "VARCHAR(255)", "TEXT", "DECIMAL(10,2)", "DOUBLE",
            "BOOLEAN", "DATE", "DATETIME", "TIMESTAMP", "BLOB"
        )
        DbEngine.POSTGRESQL -> listOf(
            "INTEGER", "BIGINT", "VARCHAR(255)", "TEXT", "NUMERIC(10,2)", "DOUBLE PRECISION",
            "BOOLEAN", "DATE", "TIMESTAMP", "BYTEA"
        )
    }
}

data class NewColumn(
    val name: String,
    val type: String,
    val nullable: Boolean = true,
    val primaryKey: Boolean = false
)

/** Builds CREATE TABLE and ALTER TABLE statements for schema editing. */
object DbSchema {
    fun createTable(engine: DbEngine, table: String, columns: List<NewColumn>): String {
        if (table.isBlank()) throw DbException("Table name is required.")
        if (columns.isEmpty()) throw DbException("Add at least one column.")
        val names = columns.map { it.name.trim() }
        if (names.any { it.isEmpty() }) throw DbException("Every column needs a name.")
        if (names.distinct().size != names.size) throw DbException("Column names must be unique.")
        columns.forEach {
            if (it.type.isBlank()) throw DbException("Column type is required for ${it.name}.")
        }
        val pk = columns.filter { it.primaryKey }
        val inlinePk = pk.size == 1
        val defs = columns.map { col ->
            val sb = StringBuilder()
            sb.append(SqlText.quoteIdentifier(col.name.trim(), engine))
            sb.append(" ").append(col.type.trim())
            when (engine) {
                DbEngine.SQLITE -> {
                    if (!col.nullable) sb.append(" NOT NULL")
                    if (inlinePk && col.primaryKey) {
                        sb.append(" PRIMARY KEY")
                        if (col.type.trim().equals("INTEGER", ignoreCase = true)) sb.append(" AUTOINCREMENT")
                    }
                }
                DbEngine.MARIADB -> {
                    sb.append(if (col.nullable) " NULL" else " NOT NULL")
                    if (inlinePk && col.primaryKey) {
                        sb.append(" PRIMARY KEY")
                        val intLike = listOf("INT", "INTEGER", "BIGINT", "SMALLINT", "TINYINT", "MEDIUMINT")
                        if (col.type.trim().uppercase() in intLike) sb.append(" AUTO_INCREMENT")
                    }
                }
                DbEngine.POSTGRESQL -> {
                    if (!col.nullable) sb.append(" NOT NULL")
                    if (inlinePk && col.primaryKey) sb.append(" PRIMARY KEY")
                }
            }
            sb.toString()
        }.toMutableList()
        if (pk.size > 1) {
            val cols = pk.joinToString(", ") { SqlText.quoteIdentifier(it.name.trim(), engine) }
            defs.add("PRIMARY KEY ($cols)")
        }
        return "CREATE TABLE ${SqlText.quoteIdentifier(table.trim(), engine)} (\n  " +
            defs.joinToString(",\n  ") + "\n)"
    }

    fun addColumn(
        engine: DbEngine,
        table: String,
        name: String,
        type: String,
        nullable: Boolean,
        defaultExpr: String?
    ): String {
        if (name.isBlank()) throw DbException("Column name is required.")
        if (type.isBlank()) throw DbException("Column type is required.")
        val sql = StringBuilder()
        sql.append("ALTER TABLE ").append(SqlText.quoteIdentifier(table, engine))
        sql.append(" ADD COLUMN ").append(SqlText.quoteIdentifier(name, engine)).append(" ").append(type)
        if (!nullable) sql.append(" NOT NULL")
        if (defaultExpr != null) sql.append(" DEFAULT ").append(defaultExpr)
        return sql.toString()
    }

    fun dropColumn(engine: DbEngine, table: String, column: String): String =
        "ALTER TABLE ${SqlText.quoteIdentifier(table, engine)} DROP COLUMN ${SqlText.quoteIdentifier(column, engine)}"

    fun renameColumn(engine: DbEngine, table: String, oldName: String, newName: String): String {
        if (newName.isBlank()) throw DbException("New column name is required.")
        if (newName == oldName) throw DbException("The new name is the same as the old name.")
        return "ALTER TABLE ${SqlText.quoteIdentifier(table, engine)} RENAME COLUMN " +
            "${SqlText.quoteIdentifier(oldName, engine)} TO ${SqlText.quoteIdentifier(newName, engine)}"
    }

    fun changeColumn(
        engine: DbEngine,
        table: String,
        column: ColumnInfo,
        newType: String,
        nullable: Boolean,
        defaultExpr: String?
    ): String {
        if (newType.isBlank()) throw DbException("Column type is required.")
        val ref = SqlText.quoteIdentifier(table, engine)
        val col = SqlText.quoteIdentifier(column.name, engine)
        return when (engine) {
            DbEngine.SQLITE -> throw DbException(
                "SQLite cannot change a column's type or default here. " +
                    "Use the SQL tab to create a new table and copy the data."
            )
            DbEngine.MARIADB -> {
                val sql = StringBuilder("ALTER TABLE $ref MODIFY COLUMN $col $newType ")
                sql.append(if (nullable) "NULL" else "NOT NULL")
                if (defaultExpr != null) sql.append(" DEFAULT ").append(defaultExpr)
                sql.toString()
            }
            DbEngine.POSTGRESQL -> {
                val actions = ArrayList<String>()
                if (newType != column.type) actions.add("ALTER COLUMN $col TYPE $newType")
                if (nullable != column.nullable) {
                    actions.add("ALTER COLUMN $col " + if (nullable) "DROP NOT NULL" else "SET NOT NULL")
                }
                if (defaultExpr != column.defaultValue) {
                    actions.add("ALTER COLUMN $col " + if (defaultExpr != null) "SET DEFAULT $defaultExpr" else "DROP DEFAULT")
                }
                if (actions.isEmpty()) throw DbException("No changes to save.")
                "ALTER TABLE $ref " + actions.joinToString(", ")
            }
        }
    }
}

fun isAutoIncrement(engine: DbEngine, column: ColumnInfo, all: List<ColumnInfo>): Boolean = when (engine) {
    DbEngine.MARIADB -> column.extra.contains("auto_increment", ignoreCase = true)
    DbEngine.POSTGRESQL -> column.defaultValue?.startsWith("nextval(") == true
    DbEngine.SQLITE ->
        column.primaryKey && all.count { it.primaryKey } == 1 && column.type.uppercase().contains("INT")
}
