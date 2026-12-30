package com.laradroid.app.ui

import com.laradroid.app.database.CellValue
import com.laradroid.app.database.ColumnInfo
import com.laradroid.app.database.DbClient
import com.laradroid.app.database.DbConfig
import com.laradroid.app.database.DbEngine
import com.laradroid.app.database.DbException
import com.laradroid.app.database.DbQueries
import com.laradroid.app.database.DbSchema
import com.laradroid.app.database.DatabaseClients
import com.laradroid.app.database.EnvDatabaseConfig
import com.laradroid.app.database.QueryResult
import com.laradroid.app.database.NewColumn
import com.laradroid.app.database.StatementOutcome
import com.laradroid.app.database.TableInfo
import com.laradroid.app.model.RuntimeType
import com.laradroid.app.runtime.DbServices
import com.laradroid.app.runtime.RuntimeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.net.Uri
import java.io.File
import java.io.InputStream

const val DB_PAGE_SIZE = 100

data class SqlImportState(
    val fileName: String,
    val bytes: Long = 0,
    val totalBytes: Long = 0
) {
    val percent: Int?
        get() = if (totalBytes > 0) ((bytes * 100 / totalBytes).coerceIn(0, 99)).toInt() else null
}

data class DbUiState(
    val connecting: Boolean = true,
    val busy: String? = null,
    val error: String? = null,
    val notice: String? = null,
    val fatal: String? = null,
    val config: DbConfig? = null,
    val tables: List<TableInfo> = emptyList(),
    val openTable: String? = null,
    val tableTab: Int = 0,
    val columns: List<ColumnInfo> = emptyList(),
    val data: QueryResult? = null,
    val page: Int = 0,
    val totalRows: Long? = null,
    val sqlText: String = "",
    val sqlResults: List<StatementOutcome> = emptyList(),
    val sqlRunning: Boolean = false,
    val sqlImport: SqlImportState? = null,
    val selectedTables: Set<String> = emptySet(),
    val selectedRows: Set<Int> = emptySet(),
    val rowFilter: String = ""
)

/** Holds the database connection and all actions for one site's database dialog. */
class DatabaseSession(
    private val rt: RuntimeManager,
    private val db: DbServices,
    private val siteDir: File? = null,
    private val scope: CoroutineScope,
    private val fixedConfig: DbConfig? = null
) {
    private val _state = MutableStateFlow(DbUiState())
    val state: StateFlow<DbUiState> = _state.asStateFlow()

    private var client: DbClient? = null
    private var searchJob: Job? = null

    fun connect() {
        closeClient()
        _state.value = DbUiState()
        scope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val config = fixedConfig ?: EnvDatabaseConfig.fromSite(
                        siteDir ?: throw DbException("No site folder for this database.")
                    )
                    ensureServerRunning(config)
                    _state.update { it.copy(busy = null) }
                    val opened = DatabaseClients.open(rt, config)
                    try {
                        val tables = opened.listTables()
                        Triple(config, opened, tables)
                    } catch (e: Exception) {
                        runCatching { opened.close() }
                        throw e
                    }
                }
                client = loaded.second
                rt.log.append("database", "Connected to ${loaded.first.engine.label}: ${loaded.first.target}")
                _state.update {
                    it.copy(
                        connecting = false,
                        fatal = null,
                        config = loaded.first,
                        tables = loaded.third
                    )
                }
            } catch (e: Exception) {
                val message = friendly(e)
                rt.log.append("database", "FAILED to connect: $message")
                _state.update { it.copy(connecting = false, busy = null, fatal = message) }
            }
        }
    }

    /** Starts the bundled server for a local default-port connection when it is not running. */
    private suspend fun ensureServerRunning(config: DbConfig) {
        val type = when (config.engine) {
            DbEngine.MARIADB -> RuntimeType.MARIADB
            DbEngine.POSTGRESQL -> RuntimeType.POSTGRESQL
            DbEngine.SQLITE -> return
        }
        val host = config.host.trim().lowercase()
        val localHost = host == "127.0.0.1" || host == "localhost" || host == "::1"
        val defaultPort = if (type == RuntimeType.MARIADB) 3306 else 5432
        if (!localHost || config.port != defaultPort) return
        _state.update { it.copy(busy = "Checking ${type.label}…") }
        db.start(type) { msg -> _state.update { it.copy(busy = msg) } }
    }

    fun reconnect() = connect()

    fun close() {
        closeClient()
    }

    private fun closeClient() {
        val current = client
        client = null
        if (current != null) runCatching { current.close() }
    }

    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    fun clearNotice() {
        _state.update { it.copy(notice = null) }
    }

    fun refreshTables() {
        val c = client ?: return
        scope.launch {
            _state.update { it.copy(busy = "Loading tables…", error = null) }
            try {
                val tables = withContext(Dispatchers.IO) { c.listTables() }
                _state.update { it.copy(tables = tables) }
            } catch (e: Exception) {
                _state.update { it.copy(error = friendly(e)) }
            } finally {
                _state.update { it.copy(busy = null) }
            }
        }
    }

    fun toggleTableSelection(name: String) {
        _state.update { s ->
            val next = if (name in s.selectedTables) s.selectedTables - name else s.selectedTables + name
            s.copy(selectedTables = next)
        }
    }

    fun clearTableSelection() {
        _state.update { it.copy(selectedTables = emptySet()) }
    }

    fun selectAllTables() {
        _state.update { s -> s.copy(selectedTables = s.tables.map { it.name }.toSet()) }
    }

    fun toggleRowSelection(index: Int) {
        _state.update { s ->
            val next = if (index in s.selectedRows) s.selectedRows - index else s.selectedRows + index
            s.copy(selectedRows = next)
        }
    }

    fun clearRowSelection() {
        _state.update { it.copy(selectedRows = emptySet()) }
    }

    fun selectAllRows(count: Int) {
        _state.update { it.copy(selectedRows = (0 until count).toSet()) }
    }

    /** Deletes the given rows one by one, then reloads the open table. */
    fun deleteSelectedRows(
        table: String,
        columns: List<ColumnInfo>,
        rows: List<List<String?>>,
        onFinished: ((Boolean) -> Unit)? = null
    ) {
        val c = client ?: return
        val engine = _state.value.config?.engine ?: return
        if (rows.isEmpty()) return
        val statements = try {
            rows.map { DbQueries.delete(engine, table, columns, it) }
        } catch (e: Exception) {
            _state.update { it.copy(error = friendly(e)) }
            onFinished?.invoke(false)
            return
        }
        val page = _state.value.page
        val filter = _state.value.rowFilter
        scope.launch {
            _state.update { it.copy(busy = "Deleting rows…", error = null, notice = null) }
            try {
                val result = withContext(Dispatchers.IO) {
                    statements.forEach { c.run(it) }
                    var nextPage = page
                    var loaded = loadTableData(c, table, nextPage, filter)
                    if (nextPage > 0 && loaded.second.rows.isEmpty()) {
                        nextPage -= 1
                        loaded = loadTableData(c, table, nextPage, filter)
                    }
                    nextPage to loaded
                }
                val (nextPage, loaded) = result
                _state.update { s ->
                    s.copy(
                        page = nextPage,
                        columns = loaded.first,
                        data = loaded.second,
                        totalRows = loaded.third,
                        selectedRows = emptySet(),
                        notice = "Deleted ${rows.size} row(s)."
                    )
                }
                onFinished?.invoke(true)
            } catch (e: Exception) {
                val message = friendly(e)
                rt.log.append("database", "Delete rows FAILED: $message")
                _state.update { it.copy(error = message) }
                onFinished?.invoke(false)
            } finally {
                _state.update { it.copy(busy = null) }
            }
        }
    }

    /** Drops every selected table or view, then reloads the table list. */
    fun dropSelectedTables() {
        val c = client ?: return
        val s = _state.value
        val engine = s.config?.engine ?: return
        val targets = s.tables.filter { it.name in s.selectedTables }
        if (targets.isEmpty()) return
        scope.launch {
            _state.update { it.copy(busy = "Dropping tables…", error = null, notice = null) }
            try {
                val result = withContext(Dispatchers.IO) {
                    val failures = ArrayList<String>()
                    for (table in targets) {
                        val sql = DbQueries.dropTable(
                            engine,
                            table.name,
                            table.type.contains("VIEW", ignoreCase = true)
                        )
                        try {
                            c.run(sql)
                        } catch (e: Exception) {
                            failures.add("${table.name}: ${friendly(e)}")
                        }
                    }
                    val tables = runCatching { c.listTables() }.getOrNull()
                    tables to failures
                }
                val (tables, failures) = result
                val droppedCount = targets.size - failures.size
                _state.update { st ->
                    st.copy(
                        tables = tables ?: st.tables.filter { it.name !in st.selectedTables },
                        selectedTables = emptySet(),
                        error = if (failures.isEmpty()) null else failures.joinToString("\n"),
                        notice = if (droppedCount > 0) {
                            "Dropped $droppedCount table(s)."
                        } else null
                    )
                }
                if (droppedCount > 0) rt.log.append("database", "Dropped $droppedCount table(s)")
            } catch (e: Exception) {
                val message = friendly(e)
                rt.log.append("database", "Drop tables FAILED: $message")
                _state.update { it.copy(error = message) }
            } finally {
                _state.update { it.copy(busy = null) }
            }
        }
    }

    fun openTable(name: String) {
        _state.update {
            it.copy(
                selectedTables = emptySet(),
                selectedRows = emptySet(),
                rowFilter = "",
                openTable = name,
                tableTab = 0,
                page = 0,
                columns = emptyList(),
                data = null,
                totalRows = null,
                notice = null
            )
        }
        loadTable(name, 0)
    }

    fun closeTable() {
        _state.update {
            it.copy(
                openTable = null,
                columns = emptyList(),
                data = null,
                totalRows = null,
                page = 0,
                selectedRows = emptySet(),
                rowFilter = ""
            )
        }
    }

    fun setTableTab(index: Int) {
        _state.update { it.copy(tableTab = index) }
    }

    fun reloadTable() {
        val s = _state.value
        val table = s.openTable ?: return
        loadTable(table, s.page)
    }

    fun prevPage() {
        val s = _state.value
        val table = s.openTable ?: return
        if (s.page <= 0) return
        loadTable(table, s.page - 1)
    }

    fun nextPage() {
        val s = _state.value
        val table = s.openTable ?: return
        loadTable(table, s.page + 1)
    }

    /** Sets the row search text and reloads the first page after a short delay. */
    fun setRowFilter(text: String) {
        _state.update { it.copy(rowFilter = text, selectedRows = emptySet()) }
        val table = _state.value.openTable ?: return
        searchJob?.cancel()
        searchJob = scope.launch {
            delay(250)
            loadTable(table, 0)
        }
    }

    fun clearRowFilter() = setRowFilter("")

    private fun loadTable(table: String, page: Int) {
        val c = client ?: return
        val filter = _state.value.rowFilter
        scope.launch {
            _state.update { it.copy(busy = "Loading table…", error = null) }
            try {
                val loaded = withContext(Dispatchers.IO) { loadTableData(c, table, page, filter) }
                _state.update { s ->
                    if (s.openTable != table || s.rowFilter != filter) s
                    else s.copy(
                        columns = loaded.first,
                        data = loaded.second,
                        totalRows = loaded.third,
                        page = page,
                        selectedRows = emptySet()
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(error = friendly(e)) }
            } finally {
                _state.update { it.copy(busy = null) }
            }
        }
    }

    private fun loadTableData(
        c: DbClient,
        table: String,
        page: Int,
        filter: String = ""
    ): Triple<List<ColumnInfo>, QueryResult, Long?> {
        val columns = c.columns(table)
        val data = c.run(DbQueries.selectPage(c.engine, table, columns, page, DB_PAGE_SIZE, filter))
        val countRows = c.run(DbQueries.count(c.engine, table, columns, filter)).rows
        val total = countRows.firstOrNull()?.firstOrNull()?.toLongOrNull()
        return Triple(columns, data, total)
    }

    fun setSqlText(text: String) {
        _state.update { it.copy(sqlText = text) }
    }

    fun clearSql() {
        _state.update { it.copy(sqlText = "", sqlResults = emptyList()) }
    }

    fun clearSqlResults() {
        _state.update { it.copy(sqlResults = emptyList()) }
    }

    fun runSql() {
        val c = client ?: return
        val sql = _state.value.sqlText
        if (sql.isBlank()) {
            _state.update { it.copy(notice = "Type SQL first.") }
            return
        }
        scope.launch {
            _state.update { it.copy(sqlRunning = true, error = null) }
            try {
                val outcomes = withContext(Dispatchers.IO) { c.executeAll(sql) }
                _state.update { it.copy(sqlResults = outcomes, notice = null) }
                val openTable = _state.value.openTable
                if (openTable != null) {
                    val filter = _state.value.rowFilter
                    val loaded = withContext(Dispatchers.IO) {
                        runCatching { loadTableData(c, openTable, _state.value.page, filter) }.getOrNull()
                    }
                    if (loaded != null) {
                        _state.update {
                            it.copy(
                                columns = loaded.first,
                                data = loaded.second,
                                totalRows = loaded.third,
                                selectedRows = emptySet()
                            )
                        }
                    }
                }
                val tables = withContext(Dispatchers.IO) { runCatching { c.listTables() }.getOrNull() }
                if (tables != null) _state.update { it.copy(tables = tables) }
            } catch (e: Exception) {
                _state.update { it.copy(error = friendly(e)) }
            } finally {
                _state.update { it.copy(sqlRunning = false) }
            }
        }
    }

    /** Runs a write statement, refreshes the open table and calls [onFinished] with the success flag. */
    private fun mutate(
        sql: String,
        notice: String,
        onFinished: ((Boolean) -> Unit)? = null
    ) {
        val c = client ?: return
        val table = _state.value.openTable
        val page = _state.value.page
        val filter = _state.value.rowFilter
        scope.launch {
            _state.update { it.copy(busy = "Saving…", error = null, notice = null) }
            try {
                val refreshed = withContext(Dispatchers.IO) {
                    c.run(sql)
                    if (table != null) loadTableData(c, table, page, filter) else null
                }
                _state.update { s ->
                    if (refreshed != null) {
                        s.copy(
                            columns = refreshed.first,
                            data = refreshed.second,
                            totalRows = refreshed.third,
                            selectedRows = emptySet(),
                            notice = notice
                        )
                    } else {
                        s.copy(notice = notice)
                    }
                }
                onFinished?.invoke(true)
            } catch (e: Exception) {
                val message = friendly(e)
                rt.log.append("database", "FAILED: $message")
                _state.update { it.copy(error = message) }
                onFinished?.invoke(false)
            } finally {
                _state.update { it.copy(busy = null) }
            }
        }
    }

    private fun buildSql(action: () -> String, onFinished: ((Boolean) -> Unit)?): String? = try {
        action()
    } catch (e: Exception) {
        _state.update { it.copy(error = friendly(e)) }
        onFinished?.invoke(false)
        null
    }

    fun createTable(
        name: String,
        columns: List<NewColumn>,
        onFinished: ((Boolean) -> Unit)? = null
    ) {
        val c = client ?: return
        val engine = _state.value.config?.engine ?: return
        val sql = buildSql({ DbSchema.createTable(engine, name, columns) }, onFinished) ?: return
        scope.launch {
            _state.update { it.copy(busy = "Creating table…", error = null, notice = null) }
            try {
                val tables = withContext(Dispatchers.IO) {
                    c.run(sql)
                    c.listTables()
                }
                rt.log.append("database", "Created table ${name.trim()}")
                _state.update { it.copy(tables = tables, notice = "Table ${name.trim()} created.") }
                onFinished?.invoke(true)
            } catch (e: Exception) {
                val message = friendly(e)
                rt.log.append("database", "Create table FAILED: $message")
                _state.update { it.copy(error = message) }
                onFinished?.invoke(false)
            } finally {
                _state.update { it.copy(busy = null) }
            }
        }
    }

    fun addColumn(
        table: String,
        name: String,
        type: String,
        nullable: Boolean,
        defaultExpr: String?,
        onFinished: ((Boolean) -> Unit)? = null
    ) {
        val engine = _state.value.config?.engine ?: return
        val sql = buildSql({ DbSchema.addColumn(engine, table, name, type, nullable, defaultExpr) }, onFinished)
            ?: return
        mutate(sql, "Column added.", onFinished)
    }

    fun dropColumn(table: String, name: String, onFinished: ((Boolean) -> Unit)? = null) {
        val engine = _state.value.config?.engine ?: return
        val sql = buildSql({ DbSchema.dropColumn(engine, table, name) }, onFinished) ?: return
        mutate(sql, "Column dropped.", onFinished)
    }

    fun renameColumn(table: String, oldName: String, newName: String, onFinished: ((Boolean) -> Unit)? = null) {
        val engine = _state.value.config?.engine ?: return
        val sql = buildSql({ DbSchema.renameColumn(engine, table, oldName, newName) }, onFinished) ?: return
        mutate(sql, "Column renamed.", onFinished)
    }

    fun changeColumn(
        table: String,
        column: ColumnInfo,
        newType: String,
        nullable: Boolean,
        defaultExpr: String?,
        onFinished: ((Boolean) -> Unit)? = null
    ) {
        val engine = _state.value.config?.engine ?: return
        val sql = buildSql(
            { DbSchema.changeColumn(engine, table, column, newType, nullable, defaultExpr) },
            onFinished
        ) ?: return
        mutate(sql, "Column changed.", onFinished)
    }

    fun insertRow(
        table: String,
        values: List<Pair<String, CellValue>>,
        onFinished: ((Boolean) -> Unit)? = null
    ) {
        val engine = _state.value.config?.engine ?: return
        val sql = buildSql({ DbQueries.insert(engine, table, values) }, onFinished) ?: return
        mutate(sql, "Row inserted.", onFinished)
    }

    fun updateRow(
        table: String,
        columns: List<ColumnInfo>,
        originalRow: List<String?>,
        values: List<Pair<String, CellValue>>,
        onFinished: ((Boolean) -> Unit)? = null
    ) {
        val engine = _state.value.config?.engine ?: return
        val sql = buildSql({ DbQueries.update(engine, table, columns, originalRow, values) }, onFinished)
            ?: return
        mutate(sql, "Row updated.", onFinished)
    }

    fun deleteRow(
        table: String,
        columns: List<ColumnInfo>,
        row: List<String?>,
        onFinished: ((Boolean) -> Unit)? = null
    ) {
        val engine = _state.value.config?.engine ?: return
        val sql = buildSql({ DbQueries.delete(engine, table, columns, row) }, onFinished) ?: return
        mutate(sql, "Row deleted.", onFinished)
    }

    /**
     * Copies the selected SQL file to app temp storage and streams it into the database
     * on a background thread. Large files are sent in chunks, so the UI stays responsive.
     */
    fun importSql(uri: Uri, displayName: String, openInput: (Uri) -> InputStream?) {
        val c = client ?: return
        if (_state.value.sqlImport != null) return
        scope.launch {
            val temp = File(rt.tmp, "import-${System.currentTimeMillis()}.sql")
            rt.tmp.mkdirs()
            try {
                _state.update { it.copy(sqlImport = SqlImportState(displayName), error = null, notice = null) }
                val tables = withContext(Dispatchers.IO) {
                    val input = openInput(uri) ?: throw DbException("Could not open the selected file.")
                    input.use { src ->
                        temp.outputStream().use { dst -> src.copyTo(dst, 64 * 1024) }
                    }
                    val total = temp.length()
                    if (total == 0L) throw DbException("The selected SQL file is empty.")
                    _state.update { it.copy(sqlImport = SqlImportState(displayName, 0, total)) }
                    var lastReport = 0L
                    c.importSqlFile(temp) { read, size ->
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 120 || read >= size) {
                            lastReport = now
                            _state.update { s ->
                                s.copy(sqlImport = SqlImportState(displayName, read, size))
                            }
                        }
                    }
                    runCatching { c.listTables() }.getOrNull()
                }
                rt.log.append("database", "Imported SQL file: $displayName")
                _state.update { s ->
                    s.copy(
                        sqlImport = null,
                        tables = tables ?: s.tables,
                        notice = "Imported $displayName."
                    )
                }
            } catch (e: Exception) {
                val message = friendly(e)
                rt.log.append("database", "SQL import FAILED: $message")
                _state.update { it.copy(sqlImport = null, error = message) }
            } finally {
                runCatching { temp.delete() }
            }
        }
    }

    private fun friendly(e: Exception): String {
        val message = (e.message ?: e.toString()).trim()
        return message.ifEmpty { e.javaClass.simpleName }
    }
}
