package com.laradroid.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laradroid.app.database.CellValue
import com.laradroid.app.database.ColumnInfo
import com.laradroid.app.database.DbEngine
import com.laradroid.app.database.DbTypes
import com.laradroid.app.database.NewColumn
import com.laradroid.app.database.isAutoIncrement

private data class RowField(
    val text: String = "",
    val isNull: Boolean = false,
    val useDefault: Boolean = false
)

@Composable
internal fun RowEditorDialog(
    session: DatabaseSession,
    table: String,
    columns: List<ColumnInfo>,
    engine: DbEngine,
    originalRow: List<String?>?,
    onDismiss: () -> Unit
) {
    val isInsert = originalRow == null
    val fields = remember(originalRow, columns) {
        mutableStateListOf<RowField>().apply {
            columns.forEachIndexed { index, col ->
                val value = originalRow?.getOrNull(index)
                val autoInc = isInsert && isAutoIncrement(engine, col, columns)
                add(
                    RowField(
                        text = value ?: "",
                        isNull = !isInsert && value == null,
                        useDefault = autoInc
                    )
                )
            }
        }
    }
    var saving by remember { mutableStateOf(false) }

    fun save() {
        val values = ArrayList<Pair<String, CellValue>>()
        columns.forEachIndexed { index, col ->
            val autoInc = isInsert && isAutoIncrement(engine, col, columns)
            if (!isInsert && autoInc) return@forEachIndexed
            val field = fields[index]
            val cell = when {
                field.useDefault -> CellValue.Default
                field.isNull -> CellValue.Null
                else -> CellValue.Text(field.text)
            }
            values.add(col.name to cell)
        }
        saving = true
        val done: (Boolean) -> Unit = { ok ->
            saving = false
            if (ok) onDismiss()
        }
        if (originalRow == null) {
            session.insertRow(table, values, done)
        } else {
            session.updateRow(table, columns, originalRow, values, done)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (isInsert) "Add row · $table" else "Edit row · $table") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "Check NULL for a NULL value. Check Default to use the column default. " +
                        "An empty text box is an empty string.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                columns.forEachIndexed { index, col ->
                    val field = fields[index]
                    val autoInc = isInsert && isAutoIncrement(engine, col, columns)
                    val canDefault = isInsert && (autoInc || col.defaultValue != null)
                    val readOnly = (autoInc && field.useDefault)
                    OutlinedTextField(
                        value = field.text,
                        onValueChange = { fields[index] = field.copy(text = it) },
                        label = { Text(col.name) },
                        enabled = !readOnly && !field.isNull && !saving,
                        singleLine = false,
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!isInsert && autoInc) {
                        Text(
                            "Auto-generated value cannot be changed.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (col.nullable && !(isInsert && autoInc)) {
                            Checkbox(
                                checked = field.isNull,
                                enabled = !saving,
                                onCheckedChange = { checked ->
                                    fields[index] = field.copy(
                                        isNull = checked,
                                        useDefault = if (checked) false else field.useDefault
                                    )
                                }
                            )
                            Text("NULL", style = MaterialTheme.typography.labelSmall)
                            Spacer(Modifier.width(8.dp))
                        }
                        if (canDefault) {
                            Checkbox(
                                checked = field.useDefault,
                                enabled = !saving,
                                onCheckedChange = { checked ->
                                    fields[index] = field.copy(useDefault = checked, isNull = false)
                                }
                            )
                            Text("Default / auto", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        },
        confirmButton = {
            Button(onClick = { save() }, enabled = !saving) {
                Text(if (saving) "Saving…" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        }
    )
}

@Composable
internal fun AddColumnDialog(
    session: DatabaseSession,
    table: String,
    engine: DbEngine,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("TEXT") }
    var nullable by remember { mutableStateOf(true) }
    var defaultText by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Add column · $table") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Column name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                TypeDropdown(
                    label = "Type",
                    selected = type,
                    options = remember(engine) { DbTypes.forEngine(engine) },
                    onSelect = { type = it },
                    enabled = !saving
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = nullable, onCheckedChange = { nullable = it }, enabled = !saving)
                    Text("Allow NULL values", style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = defaultText,
                    onValueChange = { defaultText = it },
                    label = { Text("Default value (optional SQL expression)") },
                    placeholder = { Text("e.g. 0, 'abc', CURRENT_TIMESTAMP") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Leave the default empty for no default. In SQLite, NOT NULL columns on a table " +
                        "with rows need a default value.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    saving = true
                    val defaultExpr = defaultText.trim().ifEmpty { null }
                    session.addColumn(table, name.trim(), type.trim(), nullable, defaultExpr) { ok ->
                        saving = false
                        if (ok) onDismiss()
                    }
                },
                enabled = !saving && name.isNotBlank() && type.isNotBlank()
            ) { Text(if (saving) "Saving…" else "Add") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        }
    )
}

@Composable
private fun TypeDropdown(
    label: String,
    selected: String,
    options: List<String>,
    onSelect: (String) -> Unit,
    enabled: Boolean = true
) {
    var open by remember { mutableStateOf(false) }
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(2.dp))
    Box {
        OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(selected, modifier = Modifier.weight(1f), maxLines = 1)
            Icon(Icons.Default.ArrowDropDown, contentDescription = label)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            option,
                            fontWeight = if (option == selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    },
                    onClick = {
                        open = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}

private data class ColumnDraft(
    val name: String = "",
    val type: String = "",
    val nullable: Boolean = true,
    val primaryKey: Boolean = false
)

@Composable
internal fun NewTableDialog(
    session: DatabaseSession,
    engine: DbEngine,
    onDismiss: () -> Unit
) {
    val types = remember(engine) { DbTypes.forEngine(engine) }
    val idType = if (engine == DbEngine.MARIADB) "INT" else "INTEGER"
    var tableName by remember { mutableStateOf("") }
    val columns = remember(engine) {
        mutableStateListOf(
            ColumnDraft(name = "id", type = idType, nullable = false, primaryKey = true)
        )
    }
    var saving by remember { mutableStateOf(false) }
    val valid = tableName.isNotBlank() && columns.isNotEmpty() &&
        columns.all { it.name.isNotBlank() && it.type.isNotBlank() }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("New table") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = tableName,
                    onValueChange = { tableName = it },
                    label = { Text("Table name") },
                    singleLine = true,
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                columns.forEachIndexed { index, col ->
                    val current = col
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = current.name,
                            onValueChange = { columns[index] = current.copy(name = it) },
                            label = { Text("Column name") },
                            singleLine = true,
                            enabled = !saving,
                            modifier = Modifier.weight(1f)
                        )
                        if (columns.size > 1) {
                            IconButton(onClick = { columns.removeAt(index) }, enabled = !saving) {
                                Icon(Icons.Default.Close, contentDescription = "Remove column")
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    TypeDropdown(
                        label = "Type",
                        selected = current.type,
                        options = types,
                        onSelect = { columns[index] = current.copy(type = it) },
                        enabled = !saving
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = current.primaryKey,
                            onCheckedChange = { checked ->
                                columns[index] = current.copy(
                                    primaryKey = checked,
                                    nullable = if (checked) false else current.nullable
                                )
                            },
                            enabled = !saving
                        )
                        Text("Primary key", style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.width(8.dp))
                        Checkbox(
                            checked = current.nullable,
                            onCheckedChange = { checked -> columns[index] = current.copy(nullable = checked) },
                            enabled = !saving && !current.primaryKey
                        )
                        Text("Allow NULL", style = MaterialTheme.typography.labelSmall)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                TextButton(
                    onClick = { columns.add(ColumnDraft(type = types.first())) },
                    enabled = !saving
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Add column")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    saving = true
                    val list = columns.map {
                        NewColumn(
                            name = it.name.trim(),
                            type = it.type.trim(),
                            nullable = if (it.primaryKey) false else it.nullable,
                            primaryKey = it.primaryKey
                        )
                    }
                    session.createTable(tableName.trim(), list) { ok ->
                        saving = false
                        if (ok) onDismiss()
                    }
                },
                enabled = valid && !saving
            ) { Text(if (saving) "Creating…" else "Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        }
    )
}

@Composable
internal fun RenameColumnDialog(
    session: DatabaseSession,
    table: String,
    column: ColumnInfo,
    onDismiss: () -> Unit
) {
    var newName by remember { mutableStateOf(column.name) }
    var saving by remember { mutableStateOf(false) }
    val valid = newName.isNotBlank() && newName.trim() != column.name

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Rename column") },
        text = {
            Column {
                Text(
                    "Table $table, column ${column.name} (${column.type.ifBlank { "no type" }})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("New column name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    saving = true
                    session.renameColumn(table, column.name, newName.trim()) { ok ->
                        saving = false
                        if (ok) onDismiss()
                    }
                },
                enabled = valid && !saving
            ) { Text(if (saving) "Saving…" else "Rename") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        }
    )
}

@Composable
internal fun ChangeColumnDialog(
    session: DatabaseSession,
    table: String,
    column: ColumnInfo,
    onDismiss: () -> Unit
) {
    var type by remember { mutableStateOf(column.type) }
    var nullable by remember { mutableStateOf(column.nullable) }
    var defaultText by remember { mutableStateOf(column.defaultValue ?: "") }
    var saving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Change column · ${column.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = type,
                    onValueChange = { type = it },
                    label = { Text("Type") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = nullable, onCheckedChange = { nullable = it }, enabled = !saving)
                    Text("Allow NULL values", style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = defaultText,
                    onValueChange = { defaultText = it },
                    label = { Text("Default value (SQL expression)") },
                    placeholder = { Text("e.g. 0, 'abc', CURRENT_TIMESTAMP") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Leave the default empty for no default. Existing data must fit the new type.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    saving = true
                    val defaultExpr = defaultText.trim().ifEmpty { null }
                    session.changeColumn(table, column, type.trim(), nullable, defaultExpr) { ok ->
                        saving = false
                        if (ok) onDismiss()
                    }
                },
                enabled = type.isNotBlank() && !saving
            ) { Text(if (saving) "Saving…" else "Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        }
    )
}

@Composable
internal fun DropColumnDialog(
    session: DatabaseSession,
    table: String,
    column: ColumnInfo,
    onDismiss: () -> Unit
) {
    var saving by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Drop column?") },
        text = { Text("Drop column ${column.name} from $table? All data in this column is deleted.") },
        confirmButton = {
            TextButton(
                onClick = {
                    saving = true
                    session.dropColumn(table, column.name) { ok ->
                        saving = false
                        if (ok) onDismiss()
                    }
                },
                enabled = !saving
            ) { Text(if (saving) "Dropping…" else "Drop", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        }
    )
}
