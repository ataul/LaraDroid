package com.laradroid.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Edit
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.laradroid.app.ftp.FtpConfig
import com.laradroid.app.ftp.FtpFileState
import com.laradroid.app.ftp.FtpLocalFile
import com.laradroid.app.ftp.FtpManager
import com.laradroid.app.ftp.FtpUploadRecord
import com.laradroid.app.ftp.FtpUploadSummary
import com.laradroid.app.model.Site
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun FtpDialog(site: Site, ftp: FtpManager, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val initial = remember(site.id) { ftp.config(site) }

    var config by remember { mutableStateOf(initial) }
    var settingsOpen by remember { mutableStateOf(!initial.isConfigured) }
    var host by remember { mutableStateOf(initial.host) }
    var port by remember { mutableStateOf(initial.port.toString()) }
    var user by remember { mutableStateOf(initial.user) }
    var password by remember { mutableStateOf(initial.password) }
    var rootDir by remember { mutableStateOf(initial.rootDir) }
    var showPassword by remember { mutableStateOf(false) }

    var testing by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    var progressDone by remember { mutableStateOf(0) }
    var progressTotal by remember { mutableStateOf(0) }
    var progressFile by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<FtpUploadSummary?>(null) }

    var selected by remember { mutableStateOf(setOf<String>()) }
    var onlyModified by remember { mutableStateOf(true) }
    var refreshKey by remember { mutableStateOf(0) }

    val portNumber = port.trim().toIntOrNull()
    val formValid = host.isNotBlank() && user.isNotBlank() && portNumber != null && portNumber in 1..65535

    val allFiles by produceState(initialValue = emptyList<FtpLocalFile>(), refreshKey, config) {
        value = withContext(Dispatchers.IO) { ftp.localFiles(site) }
    }
    val records by produceState(initialValue = emptyMap<String, FtpUploadRecord>(), refreshKey, config) {
        value = withContext(Dispatchers.IO) { ftp.records(site) }
    }
    val fileStates = remember(allFiles, records, config) {
        allFiles.associate { it.rel to ftp.stateOf(it, config, records) }
    }
    val visibleFiles = remember(allFiles, fileStates, onlyModified) {
        if (onlyModified) allFiles.filter { fileStates[it.rel] != FtpFileState.UPLOADED } else allFiles
    }
    val visibleSelected = selected.intersect(visibleFiles.map { it.rel }.toSet())
    val modifiedCount = allFiles.count { fileStates[it.rel] != FtpFileState.UPLOADED }
    val uploadedCount = allFiles.size - modifiedCount

    LaunchedEffect(onlyModified, visibleFiles) {
        selected = visibleFiles.map { it.rel }.toSet()
    }

    fun testConnection(cfg: FtpConfig) {
        if (testing || uploading) return
        testing = true
        status = null
        summary = null
        scope.launch {
            try {
                val msg = ftp.test(cfg)
                connected = true
                status = msg
                statusError = false
            } catch (e: Exception) {
                connected = false
                status = "Connection failed: ${e.message ?: e}"
                statusError = true
            } finally {
                testing = false
            }
        }
    }

    fun saveSettings() {
        val p = port.trim().toIntOrNull() ?: return
        if (!formValid) return
        val newConfig = FtpConfig(
            host = host.trim(),
            port = p,
            user = user.trim(),
            password = password,
            rootDir = FtpConfig.normalizeRoot(rootDir)
        )
        ftp.saveConfig(site, newConfig)
        config = newConfig
        host = newConfig.host
        port = newConfig.port.toString()
        user = newConfig.user
        rootDir = newConfig.root
        settingsOpen = false
        summary = null
        status = "Settings saved"
        statusError = false
        refreshKey++
    }

    fun uploadSelected() {
        if (uploading || testing) return
        val rels = visibleSelected.toList().sorted()
        if (rels.isEmpty()) return
        uploading = true
        status = null
        summary = null
        progressDone = 0
        progressTotal = rels.size
        progressFile = ""
        scope.launch {
            try {
                val result = ftp.upload(site, config, rels) { done, total, name ->
                    scope.launch {
                        progressDone = done
                        progressTotal = total
                        progressFile = name
                    }
                }
                summary = result
                connected = true
                refreshKey++
                status = if (result.failed == 0) {
                    "Uploaded ${result.uploaded} file${if (result.uploaded == 1) "" else "s"}"
                } else {
                    "Uploaded ${result.uploaded}, failed ${result.failed}"
                }
                statusError = result.failed > 0
            } catch (e: Exception) {
                status = "Upload failed: ${e.message ?: e}"
                statusError = true
            } finally {
                uploading = false
                progressTotal = 0
                progressFile = ""
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!uploading) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        if (settingsOpen && config.isConfigured) {
                            settingsOpen = false
                            status = null
                        } else if (!uploading) {
                            onDismiss()
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            "FTP",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Text(
                            site.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    if (settingsOpen) {
                        Text(
                            "Server settings",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        OutlinedButton(
                            onClick = {
                                settingsOpen = true
                                status = null
                                summary = null
                            },
                            enabled = !uploading && !testing
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Settings")
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))

                if (settingsOpen) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        Text(
                            "Enter your FTP server details. They are saved on this device only.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = host,
                            onValueChange = { host = it },
                            label = { Text("Host") },
                            placeholder = { Text("ftp.example.com or 192.168.1.10") },
                            singleLine = true,
                            enabled = !uploading && !testing,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = port,
                                onValueChange = { input -> port = input.filter { it.isDigit() }.take(5) },
                                label = { Text("Port") },
                                placeholder = { Text("21") },
                                singleLine = true,
                                enabled = !uploading && !testing,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.width(110.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            OutlinedTextField(
                                value = user,
                                onValueChange = { user = it },
                                label = { Text("Username") },
                                singleLine = true,
                                enabled = !uploading && !testing,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Password") },
                            singleLine = true,
                            enabled = !uploading && !testing,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(onClick = { showPassword = !showPassword }) {
                                    Text(if (showPassword) "Hide" else "Show")
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = rootDir,
                            onValueChange = { rootDir = it },
                            label = { Text("Default root directory") },
                            placeholder = { Text("/public_html") },
                            singleLine = true,
                            enabled = !uploading && !testing,
                            supportingText = {
                                Text("Folder on the server for uploads. Use / for the login folder.")
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(12.dp))
                        status?.let { message ->
                            FtpStatusCard(message, statusError)
                            Spacer(Modifier.height(10.dp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(
                                onClick = {
                                    testConnection(
                                        FtpConfig(
                                            host = host.trim(),
                                            port = portNumber ?: 21,
                                            user = user.trim(),
                                            password = password,
                                            rootDir = FtpConfig.normalizeRoot(rootDir)
                                        )
                                    )
                                },
                                enabled = formValid && !testing && !uploading
                            ) {
                                if (testing) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Testing…")
                                } else {
                                    Icon(Icons.Default.CloudDone, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Test connection")
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            Button(
                                onClick = { saveSettings() },
                                enabled = formValid && !testing && !uploading
                            ) { Text("Save") }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Icon(
                                    if (connected) Icons.Default.CloudDone else Icons.Default.CloudOff,
                                    contentDescription = null,
                                    tint = if (connected) Color(0xFF166534) else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "${config.user}@${config.host}:${config.port}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                    Text(
                                        "Root folder: ${config.root}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(
                                    onClick = { testConnection(config) },
                                    enabled = !testing && !uploading
                                ) {
                                    if (testing) {
                                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Connecting…")
                                    } else {
                                        Text("Connect")
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        status?.let { message ->
                            FtpStatusCard(message, statusError)
                            Spacer(Modifier.height(8.dp))
                        }

                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clickable(enabled = !uploading) { onlyModified = !onlyModified }
                                    .padding(vertical = 2.dp)
                            ) {
                                Checkbox(
                                    checked = onlyModified,
                                    onCheckedChange = { onlyModified = it },
                                    enabled = !uploading
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Only modified files", style = MaterialTheme.typography.bodySmall)
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                onClick = { selected = visibleFiles.map { it.rel }.toSet() },
                                enabled = !uploading && visibleFiles.isNotEmpty()
                            ) { Text("Select all") }
                            TextButton(
                                onClick = { selected = emptySet() },
                                enabled = !uploading && visibleSelected.isNotEmpty()
                            ) { Text("Clear") }
                        }
                        Text(
                            "$modifiedCount changed · $uploadedCount already uploaded",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))

                        Surface(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            if (visibleFiles.isEmpty()) {
                                Box(
                                    Modifier.fillMaxSize().padding(24.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        if (onlyModified && allFiles.isNotEmpty()) {
                                            "All files are uploaded. Nothing changed since the last upload."
                                        } else {
                                            "No local files found in this site."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                LazyColumn(Modifier.fillMaxSize()) {
                                    items(visibleFiles, key = { it.rel }) { file ->
                                        val state = fileStates[file.rel] ?: FtpFileState.NEW
                                        val checked = file.rel in visibleSelected
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable(enabled = !uploading) {
                                                    selected = if (checked) selected - file.rel else selected + file.rel
                                                }
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Checkbox(
                                                checked = checked,
                                                onCheckedChange = { on ->
                                                    selected = if (on) selected + file.rel else selected - file.rel
                                                },
                                                enabled = !uploading
                                            )
                                            Column(Modifier.weight(1f)) {
                                                Text(file.rel, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                                Text(
                                                    formatFtpBytes(file.size),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Spacer(Modifier.width(6.dp))
                                            FtpFileStateChip(state)
                                        }
                                        HorizontalDivider()
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))

                        if (uploading) {
                            Text(
                                "Uploading $progressDone / $progressTotal · $progressFile",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = {
                                    if (progressTotal > 0) progressDone.toFloat() / progressTotal else 0f
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                        }

                        summary?.let { result ->
                            if (result.errors.isNotEmpty()) {
                                Surface(
                                    color = Color(0xFFFFF1F0),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 110.dp)
                                ) {
                                    Column(
                                        Modifier.padding(8.dp).verticalScroll(rememberScrollState())
                                    ) {
                                        Text(
                                            "Failed files",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFFB42318)
                                        )
                                        result.errors.take(30).forEach { line ->
                                            Text(
                                                line,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color(0xFFB42318)
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                        }

                        val totalBytes = visibleFiles.filter { it.rel in visibleSelected }.sumOf { it.size }
                        Button(
                            onClick = { uploadSelected() },
                            enabled = !uploading && !testing && visibleSelected.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth().height(50.dp)
                        ) {
                            Icon(Icons.Default.CloudUpload, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (visibleSelected.isEmpty()) {
                                    "Select files to upload"
                                } else {
                                    "Upload ${visibleSelected.size} file${if (visibleSelected.size == 1) "" else "s"} (${formatFtpBytes(totalBytes)})"
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FtpStatusCard(message: String, isError: Boolean) {
    val background = if (isError) Color(0xFFFFF1F0) else Color(0xFFDCFCE7)
    val foreground = if (isError) Color(0xFFB42318) else Color(0xFF166534)
    Surface(color = background, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
        Text(
            message,
            modifier = Modifier.padding(10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = foreground
        )
    }
}

@Composable
private fun FtpFileStateChip(state: FtpFileState) {
    val (label, background, foreground) = when (state) {
        FtpFileState.NEW -> Triple("New", Color(0xFFDBEAFE), Color(0xFF1D4ED8))
        FtpFileState.MODIFIED -> Triple("Modified", Color(0xFFFEF3C7), Color(0xFF92400E))
        FtpFileState.UPLOADED -> Triple("Uploaded", Color(0xFFDCFCE7), Color(0xFF166534))
    }
    Surface(color = background, shape = RoundedCornerShape(999.dp)) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = foreground,
            fontWeight = FontWeight.SemiBold
        )
    }
}

private fun formatFtpBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}
