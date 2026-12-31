package com.laradroid.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.laradroid.app.file.FileTree
import com.laradroid.app.ftp.FtpConfig
import com.laradroid.app.ftp.FtpRemoteEntry
import com.laradroid.app.ftp.FtpFileState
import com.laradroid.app.ftp.FtpLocalFile
import com.laradroid.app.ftp.FtpManager
import com.laradroid.app.ftp.FtpUploadRecord
import com.laradroid.app.ftp.FtpUploadSummary
import com.laradroid.app.git.GitCommit
import com.laradroid.app.model.Site
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class FtpSource { FILES, REMOTE, COMMITS }

@Composable
fun FtpDialog(
    site: Site,
    ftp: FtpManager,
    isGitSite: Boolean,
    loadCommits: suspend () -> List<GitCommit>,
    loadCommitFiles: suspend (String) -> List<String>,
    startInCommits: Boolean = false,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val initial = remember(site.id) { ftp.config(site) }

    var config by remember { mutableStateOf(initial) }
    var settingsOpen by remember { mutableStateOf(!initial.isConfigured && !(startInCommits && isGitSite)) }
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

    var source by remember { mutableStateOf(if (startInCommits && isGitSite) FtpSource.COMMITS else FtpSource.FILES) }
    var relDir by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var onlyModified by remember { mutableStateOf(true) }
    var refreshKey by remember { mutableStateOf(0) }

    // Remote browsing state
    var remoteDir by remember { mutableStateOf("/") }
    var remoteEntries by remember { mutableStateOf<List<FtpRemoteEntry>>(emptyList()) }
    var remoteLoading by remember { mutableStateOf(false) }
    var remoteError by remember { mutableStateOf<String?>(null) }
    var remoteFile by remember { mutableStateOf<Pair<String, String>?>(null) }
    var remoteFileLoading by remember { mutableStateOf(false) }

    // Commit mode state
    var commits by remember { mutableStateOf<List<GitCommit>>(emptyList()) }
    var commitsLoading by remember { mutableStateOf(false) }
    var commitsError by remember { mutableStateOf<String?>(null) }
    var selectedCommit by remember { mutableStateOf<GitCommit?>(null) }
    var commitFiles by remember { mutableStateOf<List<String>>(emptyList()) }
    var commitFilesLoading by remember { mutableStateOf(false) }

    val portNumber = port.trim().toIntOrNull()
    val formValid = host.isNotBlank() && user.isNotBlank() && portNumber != null && portNumber in 1..65535
    val siteRoot = remember(site.id) { File(site.dir) }

    val records by produceState(initialValue = emptyMap<String, FtpUploadRecord>(), refreshKey, config) {
        value = withContext(Dispatchers.IO) { ftp.records(site) }
    }

    // Files mode data (listed on IO, like the site file manager)
    val folderEntries by produceState(initialValue = emptyList<com.laradroid.app.file.FileEntry>(), relDir, refreshKey, source) {
        value = if (source != FtpSource.FILES) emptyList()
        else withContext(Dispatchers.IO) { FileTree.list(siteRoot, relDir).filter { it.name != ".ftp-logs" } }
    }
    val folderFiles = folderEntries.filter { !it.isDir }

    // Remote folder load
    LaunchedEffect(source, remoteDir, config, refreshKey) {
        if (source != FtpSource.REMOTE || !config.isConfigured) return@LaunchedEffect
        remoteLoading = true
        remoteError = null
        try {
            remoteEntries = withContext(Dispatchers.IO) { ftp.listRemote(config, remoteDir) }
        } catch (e: Exception) {
            remoteEntries = emptyList()
            remoteError = e.message ?: e.toString()
        } finally {
            remoteLoading = false
        }
    }

    // Commits load
    LaunchedEffect(source, isGitSite) {
        if (source == FtpSource.COMMITS && isGitSite && commits.isEmpty() && !commitsLoading) {
            commitsLoading = true
            commitsError = null
            try {
                commits = loadCommits()
                if (commits.isEmpty()) commitsError = "No commits found in this repository."
            } catch (e: Exception) {
                commitsError = "Could not read commits: ${e.message ?: e}"
            } finally {
                commitsLoading = false
            }
        }
    }

    // Commit files load
    LaunchedEffect(selectedCommit?.hash) {
        val hash = selectedCommit?.hash ?: return@LaunchedEffect
        commitFilesLoading = true
        commitFiles = emptyList()
        try {
            commitFiles = withContext(Dispatchers.IO) { loadCommitFiles(hash) }
                .filter { rel -> FileTree.resolve(siteRoot, rel)?.isFile == true }
            selected = commitFiles.toSet()
        } catch (e: Exception) {
            status = "Could not read commit files: ${e.message ?: e}"
            statusError = true
        } finally {
            commitFilesLoading = false
        }
    }

    fun stateFor(rel: String, size: Long, mtime: Long): FtpFileState {
        val file = FtpLocalFile(rel, size, mtime)
        return ftp.stateOf(file, config, records)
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

    fun setRemoteAsDefaultRoot() {
        val newRoot = FtpConfig.normalizeRoot(remoteDir)
        val newConfig = config.copy(rootDir = newRoot)
        ftp.saveConfig(site, newConfig)
        config = newConfig
        rootDir = newRoot
        remoteDir = newRoot
        status = "Default root directory set to $newRoot"
        statusError = false
        refreshKey++
    }

    fun uploadSelected(rels: List<String>) {
        if (uploading || testing) return
        val clean = rels.distinct().sorted()
        if (clean.isEmpty()) return
        uploading = true
        status = null
        summary = null
        progressDone = 0
        progressTotal = clean.size
        progressFile = ""
        scope.launch {
            try {
                val result = ftp.upload(site, config, clean) { done, total, name ->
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
                        when {
                            settingsOpen && config.isConfigured -> { settingsOpen = false; status = null }
                            source == FtpSource.FILES && relDir.isNotEmpty() -> { relDir = FileTree.parent(relDir) }
                            source == FtpSource.REMOTE && remoteFile != null -> { remoteFile = null }
                            source == FtpSource.REMOTE && remoteDir != "/" && remoteDir != config.root -> {
                                remoteDir = remoteParent(remoteDir, config.root)
                            }
                            source == FtpSource.COMMITS && selectedCommit != null -> { selectedCommit = null; commitFiles = emptyList(); selected = emptySet() }
                            !uploading -> onDismiss()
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
                        val sub = when {
                            settingsOpen -> site.name
                            source == FtpSource.REMOTE && remoteFile != null -> "Remote · ${remoteFile!!.first}"
                            source == FtpSource.REMOTE -> "Remote · $remoteDir"
                            source == FtpSource.COMMITS && selectedCommit != null -> "${site.name} · ${selectedCommit!!.subject}"
                            source == FtpSource.COMMITS -> "${site.name} · commits"
                            relDir.isEmpty() -> site.name
                            else -> "${site.name} / $relDir"
                        }
                        Text(
                            sub,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    if (!settingsOpen) {
                        OutlinedButton(
                            onClick = { settingsOpen = true; status = null; summary = null },
                            enabled = !uploading && !testing
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Settings")
                        }
                    } else {
                        Text("Server settings", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(8.dp))

                if (settingsOpen) {
                    FtpSettingsForm(
                        host = host, onHost = { host = it },
                        port = port, onPort = { input -> port = input.filter { it.isDigit() }.take(5) },
                        user = user, onUser = { user = it },
                        password = password, onPassword = { password = it },
                        rootDir = rootDir, onRootDir = { rootDir = it },
                        showPassword = showPassword, onTogglePassword = { showPassword = !showPassword },
                        enabled = !uploading && !testing,
                        status = status, statusError = statusError,
                        testing = testing, formValid = formValid,
                        onTest = {
                            testConnection(FtpConfig(host.trim(), portNumber ?: 21, user.trim(), password, FtpConfig.normalizeRoot(rootDir)))
                        },
                        onSave = { saveSettings() }
                    )
                } else {
                    Column(Modifier.fillMaxSize()) {
                        if (config.isConfigured) {
                            FtpConnectionCard(
                                config = config, connected = connected, testing = testing,
                                enabled = !testing && !uploading,
                                onConnect = { testConnection(config) }
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        status?.let { message ->
                            FtpStatusCard(message, statusError)
                            Spacer(Modifier.height(8.dp))
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SourceChip("Files", source == FtpSource.FILES, enabled = !uploading) {
                                source = FtpSource.FILES; status = null; summary = null; selected = emptySet()
                            }
                            Spacer(Modifier.width(8.dp))
                            SourceChip("Remote", source == FtpSource.REMOTE, enabled = !uploading) {
                                source = FtpSource.REMOTE; remoteDir = config.root; remoteFile = null; status = null; summary = null; selected = emptySet()
                            }
                            if (isGitSite) {
                                Spacer(Modifier.width(8.dp))
                                SourceChip("GitHub commits", source == FtpSource.COMMITS, enabled = !uploading) {
                                    source = FtpSource.COMMITS; status = null; summary = null; selected = emptySet(); selectedCommit = null; commitFiles = emptyList()
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))

                        if (source == FtpSource.REMOTE) {
                            RemoteSourceView(
                                config = config,
                                remoteDir = remoteDir,
                                entries = remoteEntries,
                                loading = remoteLoading,
                                error = remoteError,
                                remoteFile = remoteFile,
                                fileLoading = remoteFileLoading,
                                uploading = uploading,
                                onOpenDir = { name -> remoteDir = joinRemote(remoteDir, name); remoteFile = null },
                                onParent = { remoteDir = remoteParent(remoteDir, config.root); remoteFile = null },
                                onSetDefaultRoot = { setRemoteAsDefaultRoot() },
                                onRefresh = { refreshKey++ },
                                onOpenFile = { name ->
                                    val path = joinRemote(remoteDir, name)
                                    remoteFileLoading = true
                                    remoteFile = null
                                    status = null
                                    summary = null
                                    scope.launch {
                                        try {
                                            val text = withContext(Dispatchers.IO) { ftp.readRemoteText(config, path) }
                                            remoteFile = path to text
                                        } catch (e: Exception) {
                                            status = "Could not view file: ${e.message ?: e}"
                                            statusError = true
                                        } finally {
                                            remoteFileLoading = false
                                        }
                                    }
                                },
                                onCloseFile = { remoteFile = null }
                            )
                        } else if (source == FtpSource.COMMITS) {
                            CommitSourceView(
                                siteRoot = siteRoot,
                                commits = commits,
                                commitsLoading = commitsLoading,
                                commitsError = commitsError,
                                selectedCommit = selectedCommit,
                                commitFiles = commitFiles,
                                commitFilesLoading = commitFilesLoading,
                                selected = selected,
                                uploading = uploading,
                                records = records,
                                onSelectCommit = { selectedCommit = it; summary = null; status = null },
                                onToggleFile = { rel -> selected = if (rel in selected) selected - rel else selected + rel },
                                onSelectAll = { selected = commitFiles.toSet() },
                                onClear = { selected = emptySet() },
                                onUpload = { uploadSelected(commitFiles.filter { it in selected }) }
                            )
                        } else {
                            FilesSourceView(
                                siteRoot = siteRoot,
                                relDir = relDir,
                                folderEntries = folderEntries,
                                folderFiles = folderFiles,
                                config = config,
                                records = records,
                                onlyModified = onlyModified,
                                selected = selected,
                                uploading = uploading,
                                onOnlyModified = { onlyModified = it; selected = emptySet() },
                                onOpenDir = { name -> relDir = FileTree.join(relDir, name); selected = emptySet() },
                                onToggle = { rel -> selected = if (rel in selected) selected - rel else selected + rel },
                                onSelectAll = { files -> selected = files.map { FileTree.join(relDir, it.name) }.toSet() },
                                onClear = { selected = emptySet() },
                                onUpload = { rels -> uploadSelected(rels) },
                                stateFor = { rel, size, mtime -> stateFor(rel, size, mtime) }
                            )
                        }

                        if (uploading) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Uploading $progressDone / $progressTotal · $progressFile",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { if (progressTotal > 0) progressDone.toFloat() / progressTotal else 0f },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        summary?.let { result ->
                            if (result.errors.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Surface(
                                    color = Color(0xFFFFF1F0),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 110.dp)
                                ) {
                                    Column(Modifier.padding(8.dp).verticalScroll(rememberScrollState())) {
                                        Text("Failed files", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Color(0xFFB42318))
                                        result.errors.take(30).forEach { line ->
                                            Text(line, style = MaterialTheme.typography.labelSmall, color = Color(0xFFB42318))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceChip(label: String, active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val bg = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(color = bg, shape = RoundedCornerShape(999.dp), modifier = Modifier.clickable(enabled = enabled, onClick = onClick)) {
        Text(label, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium, color = fg, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun FtpConnectionCard(config: FtpConfig, connected: Boolean, testing: Boolean, enabled: Boolean, onConnect: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp), modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
            Icon(if (connected) Icons.Default.CloudDone else Icons.Default.CloudOff, contentDescription = null, tint = if (connected) Color(0xFF166534) else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("${config.user}@${config.host}:${config.port}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("Root folder: ${config.root}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = onConnect, enabled = enabled) {
                if (testing) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(6.dp)); Text("Connecting…") } else { Text("Connect") }
            }
        }
    }
}

@Composable
private fun ColumnScope.FilesSourceView(
    siteRoot: File,
    relDir: String,
    folderEntries: List<com.laradroid.app.file.FileEntry>,
    folderFiles: List<com.laradroid.app.file.FileEntry>,
    config: FtpConfig,
    records: Map<String, FtpUploadRecord>,
    onlyModified: Boolean,
    selected: Set<String>,
    uploading: Boolean,
    onOnlyModified: (Boolean) -> Unit,
    onOpenDir: (String) -> Unit,
    onToggle: (String) -> Unit,
    onSelectAll: (List<com.laradroid.app.file.FileEntry>) -> Unit,
    onClear: () -> Unit,
    onUpload: (List<String>) -> Unit,
    stateFor: (String, Long, Long) -> FtpFileState
) {
    val visibleFiles = if (onlyModified) {
        folderFiles.filter { e -> val rel = FileTree.join(relDir, e.name); stateFor(rel, e.size, File(siteRoot, rel).lastModified()) != FtpFileState.UPLOADED }
    } else folderFiles
    val visibleRels = visibleFiles.map { FileTree.join(relDir, it.name) }.toSet()
    val visibleSelected = selected.intersect(visibleRels)
    val modifiedCount = folderFiles.count { e -> val rel = FileTree.join(relDir, e.name); stateFor(rel, e.size, File(siteRoot, rel).lastModified()) != FtpFileState.UPLOADED }
    val uploadedCount = folderFiles.size - modifiedCount

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable(enabled = !uploading) { onOnlyModified(!onlyModified) }.padding(vertical = 2.dp)) {
            Checkbox(checked = onlyModified, onCheckedChange = onOnlyModified, enabled = !uploading)
            Spacer(Modifier.width(4.dp))
            Text("Only modified files", style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { onSelectAll(visibleFiles) }, enabled = !uploading && visibleFiles.isNotEmpty()) { Text("Select all") }
        TextButton(onClick = onClear, enabled = !uploading && visibleSelected.isNotEmpty()) { Text("Clear") }
    }
    Text("$modifiedCount changed · $uploadedCount already uploaded in this folder", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(6.dp))

    Surface(modifier = Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface) {
        if (folderEntries.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("This folder is empty.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                val dirs = folderEntries.filter { it.isDir }
                items(dirs, key = { "d:${it.name}" }) { entry ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(enabled = !uploading) { onOpenDir(entry.name) }.padding(horizontal = 12.dp, vertical = 12.dp)) {
                        Icon(Icons.Default.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(entry.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }
                    HorizontalDivider()
                }

                items(visibleFiles, key = { "f:${it.name}" }) { entry ->
                    val rel = FileTree.join(relDir, entry.name)
                    val mtime = File(siteRoot, rel).lastModified()
                    val st = stateFor(rel, entry.size, mtime)
                    val checked = rel in selected
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(enabled = !uploading) { onToggle(rel) }.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        Checkbox(checked = checked, onCheckedChange = { onToggle(rel) }, enabled = !uploading)
                        Icon(Icons.Default.Description, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(entry.name, style = MaterialTheme.typography.bodySmall)
                            Text(formatFtpBytes(entry.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(6.dp))
                        FtpFileStateChip(st)
                    }
                    HorizontalDivider()
                }

                if (visibleFiles.isEmpty() && onlyModified && folderFiles.isNotEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                            Text("All files in this folder are uploaded. Nothing changed since the last upload.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    val totalBytes = visibleFiles.filter { FileTree.join(relDir, it.name) in visibleSelected }.sumOf { it.size }
    Button(onClick = { onUpload(visibleFiles.map { FileTree.join(relDir, it.name) }.filter { it in visibleSelected }) }, enabled = !uploading && visibleSelected.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(50.dp)) {
        Icon(Icons.Default.CloudUpload, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(if (visibleSelected.isEmpty()) "Select files to upload" else "Upload ${visibleSelected.size} file${if (visibleSelected.size == 1) "" else "s"} (${formatFtpBytes(totalBytes)})")
    }
}


@Composable
private fun ColumnScope.RemoteSourceView(
    config: FtpConfig,
    remoteDir: String,
    entries: List<FtpRemoteEntry>,
    loading: Boolean,
    error: String?,
    remoteFile: Pair<String, String>?,
    fileLoading: Boolean,
    uploading: Boolean,
    onOpenDir: (String) -> Unit,
    onParent: () -> Unit,
    onSetDefaultRoot: () -> Unit,
    onRefresh: () -> Unit,
    onOpenFile: (String) -> Unit,
    onCloseFile: () -> Unit
) {
    if (remoteFile != null) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(remoteFile.first, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            TextButton(onClick = onCloseFile) { Text("Close file") }
        }
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
            value = remoteFile.second,
            onValueChange = {},
            readOnly = true,
            modifier = Modifier.fillMaxWidth().weight(1f),
            textStyle = androidx.compose.ui.text.TextStyle(
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        )
        return
    }

    if (fileLoading) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator(); Spacer(Modifier.height(8.dp)); Text("Reading remote file…", style = MaterialTheme.typography.bodySmall) }
        }
        return
    }

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(remoteDir, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        TextButton(onClick = onSetDefaultRoot, enabled = remoteDir != config.root) { Text("Set default") }
        TextButton(onClick = onParent, enabled = remoteDir != "/" && remoteDir != config.root) { Text("Up") }
        TextButton(onClick = onRefresh, enabled = !loading) { Text("Refresh") }
    }
    Spacer(Modifier.height(6.dp))

    Surface(modifier = Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface) {
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            error != null -> Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            entries.isEmpty() -> Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                Text("This remote folder is empty.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(entries, key = { "${it.isDir}:${it.name}" }) { entry ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !uploading) {
                                if (entry.isDir) onOpenDir(entry.name) else onOpenFile(entry.name)
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                    ) {
                        if (entry.isDir) {
                            Icon(Icons.Default.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(entry.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        } else {
                            Icon(Icons.Default.Description, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(entry.name, style = MaterialTheme.typography.bodySmall, softWrap = true)
                                Text(formatFtpBytes(entry.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.width(6.dp))
                            TextButton(onClick = { onOpenFile(entry.name) }) { Text("View") }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.CommitSourceView(
    siteRoot: File,
    commits: List<GitCommit>,
    commitsLoading: Boolean,
    commitsError: String?,
    selectedCommit: GitCommit?,
    commitFiles: List<String>,
    commitFilesLoading: Boolean,
    selected: Set<String>,
    uploading: Boolean,
    records: Map<String, FtpUploadRecord>,
    onSelectCommit: (GitCommit) -> Unit,
    onToggleFile: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    onUpload: () -> Unit
) {
    if (selectedCommit == null) {
        when {
            commitsLoading -> {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator(); Spacer(Modifier.height(8.dp)); Text("Loading commits…", style = MaterialTheme.typography.bodySmall) }
                }
            }
            commitsError != null -> {
                Box(Modifier.fillMaxWidth().weight(1f).padding(20.dp), contentAlignment = Alignment.Center) {
                    Text(commitsError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            commits.isEmpty() -> {
                Box(Modifier.fillMaxWidth().weight(1f).padding(20.dp), contentAlignment = Alignment.Center) {
                    Text("No commits found.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            else -> {
                Text("Select a commit to upload its changed files.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Surface(modifier = Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface) {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(commits, key = { it.hash }) { commit ->
                            Column(Modifier.fillMaxWidth().clickable(enabled = !uploading) { onSelectCommit(commit) }.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                Text(commit.subject, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(2.dp))
                                Text("${commit.shortHash} · ${commit.author} · ${formatCommitTime(commit.time)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth().height(50.dp)) {
            Icon(Icons.Default.CloudUpload, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Select a commit to continue")
        }
        return
    }

    val selectedFiles = commitFiles.filter { it in selected }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("${commitFiles.size} changed file${if (commitFiles.size == 1) "" else "s"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onSelectAll, enabled = !uploading && commitFiles.isNotEmpty()) { Text("Select all") }
        TextButton(onClick = onClear, enabled = !uploading && selected.isNotEmpty()) { Text("Clear") }
    }
    Spacer(Modifier.height(6.dp))
    Surface(modifier = Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface) {
        when {
            commitFilesLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            commitFiles.isEmpty() -> Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) { Text("No uploadable files found in this commit (files may have been deleted).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(commitFiles, key = { it }) { rel ->
                    val checked = rel in selected
                    val record = records[rel]
                    val state = if (record == null) FtpFileState.NEW else FtpFileState.MODIFIED
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(enabled = !uploading) { onToggleFile(rel) }.padding(horizontal = 8.dp, vertical = 6.dp)) {
                        Checkbox(checked = checked, onCheckedChange = { onToggleFile(rel) }, enabled = !uploading)
                        Column(Modifier.weight(1f)) {
                            Text(rel, style = MaterialTheme.typography.bodySmall)
                            Text(if (record == null) "Not uploaded before" else "Uploaded before (may have changed)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    Button(onClick = onUpload, enabled = !uploading && selectedFiles.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(50.dp)) {
        Icon(Icons.Default.CloudUpload, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(if (selectedFiles.isEmpty()) "Select files to upload" else "Upload ${selectedFiles.size} file${if (selectedFiles.size == 1) "" else "s"} from commit")
    }
}

@Composable
private fun FtpSettingsForm(
    host: String, onHost: (String) -> Unit,
    port: String, onPort: (String) -> Unit,
    user: String, onUser: (String) -> Unit,
    password: String, onPassword: (String) -> Unit,
    rootDir: String, onRootDir: (String) -> Unit,
    showPassword: Boolean, onTogglePassword: () -> Unit,
    enabled: Boolean,
    status: String?, statusError: Boolean,
    testing: Boolean, formValid: Boolean,
    onTest: () -> Unit,
    onSave: () -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text("Enter your FTP server details. They are saved on this device only.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = host, onValueChange = onHost, label = { Text("Host") }, placeholder = { Text("ftp.example.com") }, singleLine = true, enabled = enabled, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(10.dp))
            OutlinedTextField(value = port, onValueChange = onPort, label = { Text("Port") }, placeholder = { Text("21") }, singleLine = true, enabled = enabled, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(100.dp))
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = user, onValueChange = onUser, label = { Text("Username") }, singleLine = true, enabled = enabled, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = password, onValueChange = onPassword, label = { Text("Password") }, singleLine = true, enabled = enabled, visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(), trailingIcon = { TextButton(onClick = onTogglePassword) { Text(if (showPassword) "Hide" else "Show") } }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = rootDir, onValueChange = onRootDir, label = { Text("Default root directory") }, placeholder = { Text("/public_html") }, singleLine = true, enabled = enabled, supportingText = { Text("Folder on the server for uploads. Use / for the login folder.") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        status?.let { message -> FtpStatusCard(message, statusError); Spacer(Modifier.height(10.dp)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onTest, enabled = formValid && !testing && enabled) {
                if (testing) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(6.dp)); Text("Testing…") } else { Icon(Icons.Default.CloudDone, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Test connection") }
            }
            Spacer(Modifier.weight(1f))
            Button(onClick = onSave, enabled = formValid && !testing && enabled) { Text("Save") }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun FtpStatusCard(message: String, isError: Boolean) {
    val background = if (isError) Color(0xFFFFF1F0) else Color(0xFFDCFCE7)
    val foreground = if (isError) Color(0xFFB42318) else Color(0xFF166534)
    Surface(color = background, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
        Text(message, modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall, color = foreground)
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
        Text(label, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall, color = foreground, fontWeight = FontWeight.SemiBold)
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

private fun formatCommitTime(epochMs: Long): String {
    if (epochMs <= 0L) return "unknown time"
    return try { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(Date(epochMs)) } catch (_: Exception) { "unknown time" }
}

private fun joinRemote(dir: String, name: String): String {
    val base = if (dir == "/") "" else dir.trimEnd('/')
    return "$base/$name"
}

private fun remoteParent(dir: String, root: String): String {
    val clean = dir.trimEnd('/')
    if (clean.isEmpty() || clean == root || clean == "/") return root
    val parent = clean.substringBeforeLast('/', "")
    return if (parent.length < root.length) root else if (parent.isEmpty()) "/" else parent
}
