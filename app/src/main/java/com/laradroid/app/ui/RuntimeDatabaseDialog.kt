package com.laradroid.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laradroid.app.database.DatabaseClients
import com.laradroid.app.database.DbAdminSql
import com.laradroid.app.database.DbClient
import com.laradroid.app.database.DbEngine
import com.laradroid.app.database.SqlText
import com.laradroid.app.model.RuntimeType
import com.laradroid.app.runtime.DbServices
import com.laradroid.app.runtime.RuntimeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DbAccount(val name: String, val host: String = "")

data class RuntimeDbUiState(
    val connecting: Boolean = true,
    val busy: String? = null,
    val error: String? = null,
    val notice: String? = null,
    val fatal: String? = null,
    val databases: List<String> = emptyList(),
    val users: List<DbAccount> = emptyList()
)

/** Server-level management for the bundled MariaDB or PostgreSQL runtime. */
class RuntimeDatabaseSession(
    val type: RuntimeType,
    private val rt: RuntimeManager,
    private val db: DbServices,
    private val scope: CoroutineScope
) {
    private val _state = MutableStateFlow(RuntimeDbUiState())
    val state: StateFlow<RuntimeDbUiState> = _state.asStateFlow()

    private var client: DbClient? = null

    val engine: DbEngine = when (type) {
        RuntimeType.MARIADB -> DbEngine.MARIADB
        RuntimeType.POSTGRESQL -> DbEngine.POSTGRESQL
        else -> throw IllegalArgumentException("${type.label} is not a database service.")
    }

    fun connect() {
        closeClient()
        _state.value = RuntimeDbUiState()
        scope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    db.start(type) { msg -> _state.update { it.copy(busy = msg) } }
                    _state.update { it.copy(busy = "Connecting…") }
                    val opened = DatabaseClients.open(rt, db.adminConfig(type))
                    try {
                        val dbs = loadDatabases(opened)
                        val users = loadUsers(opened)
                        Triple(opened, dbs, users)
                    } catch (e: Exception) {
                        runCatching { opened.close() }
                        throw e
                    }
                }
                client = loaded.first
                rt.log.append("database", "Opened ${type.label} manager")
                _state.update {
                    it.copy(
                        connecting = false,
                        busy = null,
                        fatal = null,
                        databases = loaded.second,
                        users = loaded.third
                    )
                }
            } catch (e: Exception) {
                val message = friendly(e)
                rt.log.append("database", "${type.label} manager FAILED: $message")
                _state.update { it.copy(connecting = false, busy = null, fatal = message) }
            }
        }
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

    private fun loadDatabases(c: DbClient): List<String> {
        val result = c.run(DbAdminSql.listDatabases(engine))
        return result.rows
            .mapNotNull { it.firstOrNull() }
            .filterNot { DbAdminSql.isSystemDatabase(engine, it) }
    }

    private fun loadUsers(c: DbClient): List<DbAccount> {
        val result = c.run(DbAdminSql.listUsers(engine))
        return result.rows.mapNotNull { row ->
            val name = row.getOrNull(0) ?: return@mapNotNull null
            val host = if (engine == DbEngine.MARIADB) row.getOrNull(1).orEmpty() else ""
            DbAccount(name, host)
        }
    }

    private fun perform(
        busy: String,
        notice: String,
        onFinished: ((Boolean) -> Unit)? = null,
        action: (DbClient) -> Unit
    ) {
        val c = client ?: return
        scope.launch {
            _state.update { it.copy(busy = busy, error = null, notice = null) }
            try {
                val (dbs, users) = withContext(Dispatchers.IO) {
                    action(c)
                    loadDatabases(c) to loadUsers(c)
                }
                rt.log.append("database", notice)
                _state.update { it.copy(databases = dbs, users = users, notice = notice) }
                onFinished?.invoke(true)
            } catch (e: Exception) {
                val message = friendly(e)
                rt.log.append("database", "$busy FAILED: $message")
                _state.update { it.copy(error = message) }
                onFinished?.invoke(false)
            } finally {
                _state.update { it.copy(busy = null) }
            }
        }
    }

    private fun <T> build(onFinished: ((Boolean) -> Unit)?, action: () -> T): T? = try {
        action()
    } catch (e: Exception) {
        _state.update { it.copy(error = friendly(e)) }
        onFinished?.invoke(false)
        null
    }

    fun createDatabase(name: String, onFinished: ((Boolean) -> Unit)? = null) {
        val dbName = build(onFinished) { DbAdminSql.validateName(engine, name) } ?: return
        val sql = build(onFinished) { DbAdminSql.createDatabase(engine, dbName) } ?: return
        perform("Creating database…", "Database $dbName created.", onFinished) { c -> c.run(sql) }
    }

    fun dropDatabase(name: String, onFinished: ((Boolean) -> Unit)? = null) {
        val sql = build(onFinished) { DbAdminSql.dropDatabase(engine, name) } ?: return
        perform("Deleting database…", "Database $name deleted.", onFinished) { c -> c.run(sql) }
    }

    fun renameDatabase(oldName: String, newName: String, onFinished: ((Boolean) -> Unit)? = null) {
        val target = build(onFinished) { DbAdminSql.validateName(engine, newName) } ?: return
        if (target == oldName) {
            _state.update { it.copy(notice = "The name is the same.") }
            onFinished?.invoke(true)
            return
        }
        val direct = build(onFinished) { DbAdminSql.renameDatabase(engine, oldName, target) }
        perform("Renaming database…", "Database renamed to $target.", onFinished) { c ->
            if (direct != null) c.run(direct) else renameMariaDatabase(c, oldName, target)
        }
    }

    /** MariaDB has no RENAME DATABASE, so the tables and views move to the new database. */
    private fun renameMariaDatabase(c: DbClient, oldName: String, newName: String) {
        val qOld = SqlText.quoteIdentifier(oldName, engine)
        val qNew = SqlText.quoteIdentifier(newName, engine)
        val litOld = SqlText.literal(oldName, engine)
        c.run(DbAdminSql.createDatabase(engine, newName))
        val tables = c.run(
            "SELECT TABLE_NAME AS name, TABLE_TYPE AS type FROM information_schema.TABLES " +
                "WHERE TABLE_SCHEMA = $litOld ORDER BY TABLE_NAME"
        )
        val views = ArrayList<String>()
        for (row in tables.rows) {
            val name = row.getOrNull(0) ?: continue
            val type = row.getOrNull(1).orEmpty()
            if (type.contains("VIEW", ignoreCase = true)) {
                views.add(name)
            } else {
                val table = SqlText.quoteIdentifier(name, engine)
                c.run("RENAME TABLE $qOld.$table TO $qNew.$table")
            }
        }
        for (viewName in views) {
            val litView = SqlText.literal(viewName, engine)
            val def = c.run(
                "SELECT VIEW_DEFINITION AS def FROM information_schema.VIEWS " +
                    "WHERE TABLE_SCHEMA = $litOld AND TABLE_NAME = $litView"
            ).rows.firstOrNull()?.firstOrNull()
            val table = SqlText.quoteIdentifier(viewName, engine)
            if (!def.isNullOrBlank()) {
                val fixed = def.replace("$qOld.", "$qNew.")
                runCatching { c.run("CREATE VIEW $qNew.$table AS $fixed") }
            }
            runCatching { c.run("DROP VIEW $qOld.$table") }
        }
        c.run(DbAdminSql.dropDatabase(engine, oldName))
    }

    fun createUser(
        name: String,
        host: String,
        password: String,
        grantDatabase: String?,
        onFinished: ((Boolean) -> Unit)? = null
    ) {
        val userName = build(onFinished) { DbAdminSql.validateName(engine, name) } ?: return
        val userHost = build(onFinished) { DbAdminSql.validateHost(engine, host) } ?: return
        val statements = build(onFinished) {
            DbAdminSql.createUser(engine, userName, userHost, password, grantDatabase)
        } ?: return
        perform("Creating user…", "User $userName created.", onFinished) { c ->
            statements.forEach { c.run(it) }
            grantSchema(grantDatabase, userName, userHost)
        }
    }

    fun changePassword(
        user: DbAccount,
        password: String,
        grantDatabase: String?,
        onFinished: ((Boolean) -> Unit)? = null
    ) {
        val statements = build(onFinished) {
            DbAdminSql.setPassword(engine, user.name, user.host, password, grantDatabase)
        } ?: return
        perform("Updating user…", "User ${user.name} updated.", onFinished) { c ->
            statements.forEach { c.run(it) }
            grantSchema(grantDatabase, user.name, user.host)
        }
    }

    fun dropUser(user: DbAccount, onFinished: ((Boolean) -> Unit)? = null) {
        val sql = build(onFinished) { DbAdminSql.dropUser(engine, user.name, user.host) } ?: return
        perform("Deleting user…", "User ${user.name} deleted.", onFinished) { c -> c.run(sql) }
    }

    private fun grantSchema(database: String?, name: String, host: String) {
        if (database == null) return
        val statements = DbAdminSql.grantSchema(engine, database, name, host)
        if (statements.isEmpty()) return
        val target = DatabaseClients.open(rt, db.adminConfig(type, database))
        try {
            statements.forEach { target.run(it) }
        } finally {
            runCatching { target.close() }
        }
    }

    private fun friendly(e: Exception): String {
        val message = (e.message ?: e.toString()).trim()
        return message.ifEmpty { e.javaClass.simpleName }
    }
}

/** Database manager for a MariaDB or PostgreSQL runtime: databases, users, tables and rows. */
@Composable
fun RuntimeDatabaseDialog(
    type: RuntimeType,
    rt: RuntimeManager,
    db: DbServices,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val session = remember(type, rt, db) { RuntimeDatabaseSession(type, rt, db, scope) }
    val state by session.state.collectAsStateWithLifecycle()
    var openDatabase by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(session) { session.connect() }
    DisposableEffect(session) {
        onDispose { session.close() }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val opened = openDatabase
            if (opened != null) {
                val dbSession = remember(opened, type) {
                    DatabaseSession(rt, db, null, scope, db.adminConfig(type, opened))
                }
                DatabaseManagerContent(
                    session = dbSession,
                    title = "Database · $opened",
                    onDismiss = { openDatabase = null },
                    onClose = onDismiss
                )
            } else {
                RuntimeDbServerContent(
                    type = type,
                    session = session,
                    state = state,
                    onOpenDatabase = { openDatabase = it },
                    onDismiss = onDismiss
                )
            }
        }
    }
}

@Composable
private fun RuntimeDbServerContent(
    type: RuntimeType,
    session: RuntimeDatabaseSession,
    state: RuntimeDbUiState,
    onOpenDatabase: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var tab by remember { mutableStateOf(0) }
    var newDb by remember { mutableStateOf(false) }
    var renameDb by remember { mutableStateOf<String?>(null) }
    var deleteDb by remember { mutableStateOf<String?>(null) }
    var newUser by remember { mutableStateOf(false) }
    var editUser by remember { mutableStateOf<DbAccount?>(null) }
    var deleteUser by remember { mutableStateOf<DbAccount?>(null) }
    val actionsEnabled = state.busy == null

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDismiss) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                "Databases · ${type.label}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = "Close")
            }
        }

        val busyLabel = state.busy
        if (busyLabel != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                busyLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }

        state.notice?.let { msg ->
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        msg,
                        modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    TextButton(onClick = { session.clearNotice() }) { Text("OK") }
                }
            }
        }

        HorizontalDivider()
        Spacer(Modifier.height(6.dp))

        val fatalMessage = state.fatal
        when {
            state.connecting -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(10.dp))
                        Text("Connecting to the database…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            fatalMessage != null -> FatalView(fatalMessage, onRetry = { session.reconnect() })
            else -> {
                TabRow(selectedTabIndex = tab) {
                    Tab(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        text = { Text("Databases (${state.databases.size})") }
                    )
                    Tab(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        text = { Text("Users (${state.users.size})") }
                    )
                }
                if (tab == 0) {
                    DbServerDatabasesTab(
                        state = state,
                        actionsEnabled = actionsEnabled,
                        onNew = { newDb = true },
                        onRefresh = { session.reconnect() },
                        onOpen = onOpenDatabase,
                        onRename = { renameDb = it },
                        onDelete = { deleteDb = it }
                    )
                } else {
                    DbServerUsersTab(
                        engine = session.engine,
                        state = state,
                        actionsEnabled = actionsEnabled,
                        onNew = { newUser = true },
                        onRefresh = { session.reconnect() },
                        onEdit = { editUser = it },
                        onDelete = { deleteUser = it }
                    )
                }
            }
        }
    }

    if (newDb) {
        DatabaseNameDialog(
            title = "New database",
            confirmLabel = "Create",
            onConfirm = { name ->
                newDb = false
                session.createDatabase(name)
            },
            onDismiss = { newDb = false }
        )
    }

    renameDb?.let { old ->
        DatabaseNameDialog(
            title = "Rename database",
            confirmLabel = "Rename",
            initial = old,
            onConfirm = { name ->
                renameDb = null
                session.renameDatabase(old, name)
            },
            onDismiss = { renameDb = null }
        )
    }

    deleteDb?.let { name ->
        AlertDialog(
            onDismissRequest = { deleteDb = null },
            title = { Text("Delete database $name?") },
            text = {
                Text(
                    "This permanently deletes the database and all its tables and rows. It cannot be undone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        deleteDb = null
                        session.dropDatabase(name)
                    },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteDb = null }) { Text("Cancel") }
            }
        )
    }

    if (newUser) {
        UserDialog(
            engine = session.engine,
            editing = null,
            databases = state.databases,
            onConfirm = { name, host, password, grant ->
                newUser = false
                session.createUser(name, host, password, grant)
            },
            onDismiss = { newUser = false }
        )
    }

    editUser?.let { user ->
        UserDialog(
            engine = session.engine,
            editing = user,
            databases = state.databases,
            onConfirm = { _, _, password, grant ->
                editUser = null
                session.changePassword(user, password, grant)
            },
            onDismiss = { editUser = null }
        )
    }

    deleteUser?.let { user ->
        val label = if (session.engine == DbEngine.MARIADB && user.host.isNotEmpty()) {
            "${user.name}@${user.host}"
        } else user.name
        AlertDialog(
            onDismissRequest = { deleteUser = null },
            title = { Text("Delete user $label?") },
            text = {
                Text(
                    "This removes the user account. Tables and data stay in the database.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        deleteUser = null
                        session.dropUser(user)
                    },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteUser = null }) { Text("Cancel") }
            }
        )
    }

    state.error?.let { text ->
        AlertDialog(
            onDismissRequest = { session.dismissError() },
            title = { Text("Database error") },
            text = {
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.height(300.dp).verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                Button(onClick = { session.dismissError() }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun DbServerDatabasesTab(
    state: RuntimeDbUiState,
    actionsEnabled: Boolean,
    onNew: () -> Unit,
    onRefresh: () -> Unit,
    onOpen: (String) -> Unit,
    onRename: (String) -> Unit,
    onDelete: (String) -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onNew, enabled = actionsEnabled) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("New database")
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onRefresh, enabled = actionsEnabled) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Refresh")
            }
        }
        Text(
            "Tap a database to browse tables and rows, edit columns, run SQL or import a file.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (state.databases.isEmpty()) {
            Text(
                "There are no user databases yet. Tap New database to create one.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        }
        state.databases.forEach { database ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth().clickable(enabled = actionsEnabled) { onOpen(database) }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        database,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { onRename(database) }, enabled = actionsEnabled) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = "Rename database",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = { onDelete(database) }, enabled = actionsEnabled) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Delete database",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun DbServerUsersTab(
    engine: DbEngine,
    state: RuntimeDbUiState,
    actionsEnabled: Boolean,
    onNew: () -> Unit,
    onRefresh: () -> Unit,
    onEdit: (DbAccount) -> Unit,
    onDelete: (DbAccount) -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onNew, enabled = actionsEnabled) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("New user")
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onRefresh, enabled = actionsEnabled) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Refresh")
            }
        }
        Text(
            "Create database users for your sites. Tap the edit button to change a password or grant a database.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (state.users.isEmpty()) {
            Text(
                "There are no extra users yet. Tap New user to create one.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        }
        state.users.forEach { user ->
            val label = if (engine == DbEngine.MARIADB && user.host.isNotEmpty()) {
                "${user.name}@${user.host}"
            } else user.name
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { onEdit(user) }, enabled = actionsEnabled) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = "Edit user",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = { onDelete(user) }, enabled = actionsEnabled) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Delete user",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun DatabaseNameDialog(
    title: String,
    confirmLabel: String,
    initial: String = "",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Database name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.trim()) },
                enabled = name.isNotBlank()
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun UserDialog(
    engine: DbEngine,
    editing: DbAccount?,
    databases: List<String>,
    onConfirm: (name: String, host: String, password: String, grantDatabase: String?) -> Unit,
    onDismiss: () -> Unit
) {
    val isMaria = engine == DbEngine.MARIADB
    val isEdit = editing != null
    var name by remember { mutableStateOf(editing?.name.orEmpty()) }
    var host by remember { mutableStateOf(editing?.host?.ifEmpty { "%" } ?: "%") }
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var grant by remember { mutableStateOf<String?>(null) }
    var grantMenu by remember { mutableStateOf(false) }
    val mismatch = repeat.isNotEmpty() && password != repeat
    val valid = password.isNotEmpty() && password == repeat && (isEdit || name.isNotBlank())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isEdit) "Edit user · ${editing?.name}" else "New user") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!isEdit) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("User name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (isMaria) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = host,
                            onValueChange = { host = it },
                            label = { Text("Host") },
                            placeholder = { Text("%") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else if (isMaria && editing != null) {
                    Text(
                        "Account: ${editing.name}@${editing.host}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(if (isEdit) "New password" else "Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = repeat,
                    onValueChange = { repeat = it },
                    label = { Text("Repeat password") },
                    singleLine = true,
                    isError = mismatch,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Grant all privileges on database (optional)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Box {
                    OutlinedButton(
                        onClick = { grantMenu = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            grant ?: "None",
                            modifier = Modifier.weight(1f),
                            maxLines = 1
                        )
                        Icon(Icons.Default.ArrowDropDown, contentDescription = "Select database")
                    }
                    DropdownMenu(
                        expanded = grantMenu,
                        onDismissRequest = { grantMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("None") },
                            onClick = {
                                grant = null
                                grantMenu = false
                            }
                        )
                        databases.forEach { database ->
                            DropdownMenuItem(
                                text = { Text(database, fontFamily = FontFamily.Monospace) },
                                onClick = {
                                    grant = database
                                    grantMenu = false
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.trim(), host.trim(), password, grant) },
                enabled = valid
            ) { Text(if (isEdit) "Save" else "Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
