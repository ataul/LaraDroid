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
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.laradroid.app.database.ColumnInfo
import com.laradroid.app.database.DbEngine

@Composable
internal fun DatabaseTablePane(session: DatabaseSession, state: DbUiState) {
    val table = state.openTable ?: return
    val engine = state.config?.engine ?: DbEngine.SQLITE
    var rowEditor by remember(table) { mutableStateOf<RowEditTarget?>(null) }
    var showAddColumn by remember(table) { mutableStateOf(false) }
    var renameTarget by remember(table) { mutableStateOf<ColumnInfo?>(null) }
    var changeTarget by remember(table) { mutableStateOf<ColumnInfo?>(null) }
    var dropTarget by remember(table) { mutableStateOf<ColumnInfo?>(null) }
    var deleteRowTarget by remember(table) { mutableStateOf<List<String?>?>(null) }
    var confirmDeleteRows by remember(table) { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                table,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            TextButton(onClick = { session.reloadTable() }, enabled = state.busy == null) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Refresh")
            }
        }
        TabRow(selectedTabIndex = state.tableTab) {
            Tab(
                selected = state.tableTab == 0,
                onClick = { session.setTableTab(0) },
                text = { Text("Data") }
            )
            Tab(
                selected = state.tableTab == 1,
                onClick = { session.setTableTab(1) },
                text = { Text("Schema") }
            )
        }
        Spacer(Modifier.height(6.dp))
        if (state.tableTab == 0) {
            TableDataTab(
                session = session,
                state = state,
                table = table,
                onAddRow = { rowEditor = RowEditTarget(null) },
                onEditRow = { row -> rowEditor = RowEditTarget(row) },
                onDeleteRow = { row -> deleteRowTarget = row },
                onDeleteSelected = { confirmDeleteRows = true }
            )
        } else {
            TableSchemaTab(
                state = state,
                engine = engine,
                onAddColumn = { showAddColumn = true },
                onRename = { renameTarget = it },
                onChange = { changeTarget = it },
                onDrop = { dropTarget = it }
            )
        }
    }

    rowEditor?.let { target ->
        RowEditorDialog(
            session = session,
            table = table,
            columns = state.columns,
            engine = engine,
            originalRow = target.originalRow,
            onDismiss = { rowEditor = null }
        )
    }
    if (showAddColumn) {
        AddColumnDialog(session, table, engine, onDismiss = { showAddColumn = false })
    }
    renameTarget?.let { col ->
        RenameColumnDialog(session, table, col, onDismiss = { renameTarget = null })
    }
    changeTarget?.let { col ->
        ChangeColumnDialog(session, table, col, onDismiss = { changeTarget = null })
    }
    dropTarget?.let { col ->
        DropColumnDialog(session, table, col, onDismiss = { dropTarget = null })
    }
    if (confirmDeleteRows) {
        val rows = state.selectedRows.sorted().mapNotNull { state.data?.rows?.getOrNull(it) }
        AlertDialog(
            onDismissRequest = { confirmDeleteRows = false },
            title = { Text("Delete ${rows.size} row(s)?") },
            text = {
                Text(
                    "This permanently deletes the selected rows. It cannot be undone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDeleteRows = false
                        session.deleteSelectedRows(table, state.columns, rows)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteRows = false }) { Text("Cancel") }
            }
        )
    }
    deleteRowTarget?.let { row ->
        val pk = state.columns.filter { it.primaryKey }
        AlertDialog(
            onDismissRequest = { deleteRowTarget = null },
            title = { Text("Delete row?") },
            text = {
                Text(
                    if (pk.isEmpty()) "Delete this row?"
                    else "Delete the row where " + pk.joinToString(", ") { it.name } + " = " +
                        pk.joinToString(", ") { col ->
                            val index = state.columns.indexOf(col)
                            row.getOrNull(index)?.let { "'$it'" } ?: "NULL"
                        } + "?"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    session.deleteRow(table, state.columns, row) { ok -> if (ok) deleteRowTarget = null }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteRowTarget = null }) { Text("Cancel") }
            }
        )
    }
}

private data class RowEditTarget(val originalRow: List<String?>?)

@Composable
private fun TableDataTab(
    session: DatabaseSession,
    state: DbUiState,
    table: String,
    onAddRow: () -> Unit,
    onEditRow: (List<String?>) -> Unit,
    onDeleteRow: (List<String?>) -> Unit,
    onDeleteSelected: () -> Unit
) {
    val columns = state.columns
    val result = state.data
    val pk = columns.filter { it.primaryKey }
    val selectedRows = state.selectedRows
    val scroll = rememberScrollState()

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(
                onClick = onAddRow,
                enabled = state.busy == null && columns.isNotEmpty()
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add row")
            }
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = state.rowFilter,
                onValueChange = { session.setRowFilter(it) },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Search rows", style = MaterialTheme.typography.bodySmall) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.rowFilter.isNotEmpty()) {
                        IconButton(onClick = { session.clearRowFilter() }) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                textStyle = MaterialTheme.typography.bodySmall
            )
        }
        Spacer(Modifier.height(4.dp))
        if (result == null || (columns.isEmpty() && state.busy != null)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (state.busy != null) CircularProgressIndicator() else Text(
                    "No data loaded.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Column
        }
        if (pk.isEmpty()) {
            Text(
                "This table has no primary key. Add, edit or delete rows in the SQL tab.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
        if (pk.isNotEmpty() && result.rows.isNotEmpty()) {
            val allSelected = result.rows.indices.all { it in selectedRows }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (selectedRows.isEmpty()) "Select rows to delete" else "${selectedRows.size} selected",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        if (allSelected) session.clearRowSelection()
                        else session.selectAllRows(result.rows.size)
                    },
                    enabled = state.busy == null
                ) {
                    Text(if (allSelected) "Deselect all" else "Select all")
                }
                if (selectedRows.isNotEmpty()) {
                    IconButton(onClick = onDeleteSelected, enabled = state.busy == null) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Delete selected (${selectedRows.size})",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
        Text(
            state.totalRows?.let { total ->
                if (state.rowFilter.isNotBlank()) "$total matching row(s)" else "$total row(s)"
            } ?: "",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.End)
        )
        if (result.rows.isEmpty()) {
            Text(
                if (state.rowFilter.isNotBlank()) "No rows match this search." else "This table has no rows.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        } else {
            Column(
                Modifier.weight(1f).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                result.rows.forEachIndexed { index, row ->
                    val isSelected = index in selectedRows
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        modifier = Modifier.fillMaxWidth().clickable(enabled = pk.isNotEmpty() && state.busy == null) {
                            if (selectedRows.isNotEmpty()) session.toggleRowSelection(index)
                            else onEditRow(row)
                        }
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (pk.isNotEmpty()) {
                                    Checkbox(
                                        checked = isSelected,
                                        enabled = state.busy == null,
                                        onCheckedChange = { session.toggleRowSelection(index) }
                                    )
                                }
                                Text(
                                    "#${state.page * DB_PAGE_SIZE + index + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                if (pk.isNotEmpty()) {
                                    IconButton(onClick = { onEditRow(row) }, enabled = state.busy == null) {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription = "Edit row",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    IconButton(onClick = { onDeleteRow(row) }, enabled = state.busy == null) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "Delete row",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                            columns.forEachIndexed { colIndex, col ->
                                val value = row.getOrNull(colIndex)
                                Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
                                    Text(
                                        col.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.width(112.dp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        value ?: "NULL",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant
                                        else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        val nextEnabled = state.busy == null && state.totalRows?.let { total ->
            ((state.page + 1).toLong() * DB_PAGE_SIZE) < total
        } ?: (state.busy == null && result.rows.isNotEmpty())
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
        ) {
            OutlinedButton(onClick = { session.prevPage() }, enabled = state.page > 0 && state.busy == null) {
                Text("Prev")
            }
            Text(
                "Page ${state.page + 1}",
                modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedButton(onClick = { session.nextPage() }, enabled = nextEnabled) { Text("Next") }
        }
    }
}

@Composable
private fun TableSchemaTab(
    state: DbUiState,
    engine: DbEngine,
    onAddColumn: () -> Unit,
    onRename: (ColumnInfo) -> Unit,
    onChange: (ColumnInfo) -> Unit,
    onDrop: (ColumnInfo) -> Unit
) {
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onAddColumn, enabled = state.busy == null && state.columns.isNotEmpty()) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Add column")
            }
        }
        Spacer(Modifier.height(6.dp))
        if (state.columns.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (state.busy != null) CircularProgressIndicator() else Text(
                    "No columns loaded.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Column
        }
        Column(
            Modifier.weight(1f).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            state.columns.forEach { col ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                col.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f)
                            )
                            if (col.primaryKey) Badge("PRIMARY KEY")
                            if (!col.nullable) {
                                Spacer(Modifier.width(4.dp))
                                Badge("NOT NULL")
                            }
                        }
                        Text(
                            col.type.ifBlank { "(no type)" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (col.defaultValue != null) {
                            Text(
                                "Default: ${col.defaultValue}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (col.extra.isNotBlank()) {
                            Text(
                                col.extra,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { onRename(col) }, enabled = state.busy == null) {
                                Text("Rename")
                            }
                            if (engine != DbEngine.SQLITE) {
                                TextButton(onClick = { onChange(col) }, enabled = state.busy == null) {
                                    Text("Change")
                                }
                            }
                            TextButton(onClick = { onDrop(col) }, enabled = state.busy == null) {
                                Text("Drop", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
            if (engine == DbEngine.SQLITE) {
                Text(
                    "SQLite supports ADD COLUMN here. RENAME and DROP COLUMN need a newer SQLite " +
                        "version. To change a column type, rebuild the table in the SQL tab.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Badge(text: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(999.dp)) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            fontWeight = FontWeight.SemiBold
        )
    }
}
