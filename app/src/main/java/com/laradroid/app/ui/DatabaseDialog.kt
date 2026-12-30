package com.laradroid.app.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laradroid.app.database.DbConfig
import com.laradroid.app.database.QueryResult
import com.laradroid.app.model.Site
import com.laradroid.app.runtime.DbServices
import com.laradroid.app.runtime.RuntimeManager
import java.io.File

/** Full-screen database manager for one site. The connection comes from the site's .env file. */
@Composable
fun DatabaseDialog(site: Site, rt: RuntimeManager, db: DbServices, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val session = remember(site.id, rt, db) { DatabaseSession(rt, db, File(site.dir), scope) }
    val state by session.state.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(0) }
    val sqlPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val name = queryDisplayName(context, uri)
            session.importSql(uri, name) { context.contentResolver.openInputStream(it) }
        }
    }

    LaunchedEffect(session) { session.connect() }
    DisposableEffect(session) {
        onDispose { session.close() }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        when {
                            state.openTable != null -> session.closeTable()
                            tab == 1 -> tab = 0
                            else -> onDismiss()
                        }
                    }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Database · ${site.name}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Text(
                            state.config?.let { "${it.engine.label} · ${it.target}" }
                                ?: File(site.dir, ".env").absolutePath,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                state.sqlImport?.let { imp ->
                    val percent = imp.percent
                    if (percent != null) {
                        LinearProgressIndicator(
                            progress = { percent / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Text(
                        if (percent != null) {
                            "Importing ${imp.fileName}… $percent% (${formatBytes(imp.bytes)} / ${formatBytes(imp.totalBytes)})"
                        } else {
                            "Preparing ${imp.fileName}…"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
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
                    state.openTable != null -> DatabaseTablePane(session, state)
                    else -> {
                        TabRow(selectedTabIndex = tab) {
                            Tab(
                                selected = tab == 0,
                                onClick = { tab = 0 },
                                text = { Text("Tables (${state.tables.size})") }
                            )
                            Tab(
                                selected = tab == 1,
                                onClick = { tab = 1 },
                                text = { Text("SQL") }
                            )
                        }
                        if (tab == 0) {
                            DbTablesTab(
                                session = session,
                                state = state
                            )
                        } else {
                            DbSqlTab(
                                session = session,
                                state = state,
                                onImportClick = { sqlPicker.launch(arrayOf("*/*")) }
                            )
                        }
                    }
                }
            }
        }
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
                    modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                Button(onClick = { session.dismissError() }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun FatalView(message: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("Could not connect", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Surface(
            color = MaterialTheme.colorScheme.errorContainer,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                message,
                modifier = Modifier.padding(12.dp).heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "The connection settings come from the site's .env file (DB_CONNECTION, DB_HOST, " +
                "DB_PORT, DB_DATABASE, DB_USERNAME, DB_PASSWORD).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        Button(onClick = onRetry) {
            Icon(Icons.Default.Refresh, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Retry")
        }
    }
}

@Composable
private fun DbTablesTab(session: DatabaseSession, state: DbUiState) {
    val scroll = rememberScrollState()
    val actionsEnabled = state.busy == null && state.sqlImport == null
    var confirmDrop by remember { mutableStateOf(false) }
    val selected = state.selectedTables
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                state.config?.let { describeConnection(it) } ?: "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { session.refreshTables() }, enabled = actionsEnabled) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Refresh")
            }
        }
        if (state.tables.isNotEmpty()) {
            val allSelected = selected.size == state.tables.size
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (selected.isEmpty()) "${state.tables.size} table(s)" else "${selected.size} selected",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        if (allSelected) session.clearTableSelection() else session.selectAllTables()
                    },
                    enabled = actionsEnabled
                ) {
                    Text(if (allSelected) "Deselect all" else "Select all")
                }
                if (selected.isNotEmpty()) {
                    if (!allSelected) {
                        TextButton(onClick = { session.clearTableSelection() }, enabled = actionsEnabled) {
                            Text("Clear")
                        }
                    }
                    Button(
                        onClick = { confirmDrop = true },
                        enabled = actionsEnabled,
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    ) {
                        Text("Drop selected (${selected.size})")
                    }
                }
            }
        }
        if (state.tables.isEmpty()) {
            Text(
                "This database has no tables. Use the SQL tab to create one.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        }
        state.tables.forEach { table ->
            val isSelected = table.name in selected
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (isSelected) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surface
                    }
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth().clickable(enabled = actionsEnabled) {
                    if (selected.isNotEmpty()) session.toggleTableSelection(table.name)
                    else session.openTable(table.name)
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = {
                            if (actionsEnabled) session.toggleTableSelection(table.name)
                        }
                    )
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        Text(
                            table.name,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            if (table.type.contains("VIEW", ignoreCase = true)) "View" else "Table",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text("Open", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmDrop) {
        val names = selected.toList()
        AlertDialog(
            onDismissRequest = { confirmDrop = false },
            title = { Text("Drop ${names.size} table(s)?") },
            text = {
                Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        "This permanently deletes the selected tables and all their rows. It cannot be undone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    names.forEach { name ->
                        Text(name, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDrop = false
                        session.dropSelectedTables()
                    },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("Drop") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDrop = false }) { Text("Cancel") }
            }
        )
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "database.sql"

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> "%.1f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

private fun describeConnection(config: DbConfig): String = when (config.engine) {
    com.laradroid.app.database.DbEngine.SQLITE -> "SQLite file: ${config.database}"
    else -> "${config.engine.label} at ${config.host}:${config.port}, database ${config.database}, user ${config.username}"
}

@Composable
private fun DbSqlTab(session: DatabaseSession, state: DbUiState, onImportClick: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = state.sqlText,
            onValueChange = { session.setSqlText(it) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 130.dp, max = 220.dp),
            label = { Text("SQL (use ; to separate statements)") },
            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp),
            visualTransformation = remember { syntaxHighlight("query.sql") },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = CodeEditorColors.TEXT,
                unfocusedTextColor = CodeEditorColors.TEXT,
                focusedContainerColor = CodeEditorColors.BACKGROUND,
                unfocusedContainerColor = CodeEditorColors.BACKGROUND,
                cursorColor = CodeEditorColors.CURSOR,
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = CodeEditorColors.BORDER
            )
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { session.runSql() },
                enabled = state.sqlText.isNotBlank() && !state.sqlRunning && state.busy == null
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(if (state.sqlRunning) "Running…" else "Run")
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { session.clearSql() }, enabled = !state.sqlRunning) { Text("Clear") }
            Spacer(Modifier.weight(1f))
            Text("Custom SQL", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        OutlinedButton(
            onClick = onImportClick,
            enabled = state.busy == null && state.sqlImport == null && !state.sqlRunning,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Import")
        }
        if (state.sqlRunning) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
        }
        HorizontalDivider()
        Spacer(Modifier.height(4.dp))
        val resultsScroll = rememberScrollState()
        Column(Modifier.fillMaxSize().verticalScroll(resultsScroll)) {
            if (state.sqlResults.isEmpty()) {
                Text(
                    "Results appear here. SELECT, SHOW and other read statements show a table. " +
                        "INSERT, UPDATE, DELETE, CREATE and ALTER show a status message.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
            state.sqlResults.forEachIndexed { index, outcome ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(
                        "Statement ${index + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        outcome.sql,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                    val error = outcome.error
                    val result = outcome.result
                    if (error != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                error,
                                modifier = Modifier.padding(8.dp),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    } else if (result != null) {
                        if (result.isQuery) {
                            Text(
                                "${result.rows.size} row(s)" + if (result.truncated) " (first ${result.rows.size} shown)" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                            ResultTable(result)
                        } else {
                            Text(result.message, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    HorizontalDivider()
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Scrollable result grid with a fixed cell width. */
@Composable
internal fun ResultTable(result: QueryResult, maxRows: Int = 200) {
    if (result.columns.isEmpty()) return
    val shown = result.rows.take(maxRows)
    val hScroll = rememberScrollState()
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.horizontalScroll(hScroll)) {
            Row(Modifier.background(Color(0xFFE8EDF5)).padding(vertical = 6.dp)) {
                result.columns.forEach { name ->
                    Text(
                        name,
                        modifier = Modifier.width(150.dp).padding(horizontal = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            shown.forEachIndexed { rowIndex, row ->
                Row(
                    Modifier
                        .background(if (rowIndex % 2 == 0) Color.Transparent else Color(0x0F000000))
                        .padding(vertical = 4.dp)
                ) {
                    result.columns.indices.forEach { colIndex ->
                        val value = row.getOrNull(colIndex)
                        Text(
                            value ?: "NULL",
                            modifier = Modifier.width(150.dp).padding(horizontal = 6.dp),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                HorizontalDivider()
            }
        }
        if (result.rows.size > maxRows) {
            Text(
                "Showing the first $maxRows of ${result.rows.size} rows.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}
