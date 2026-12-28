package com.laradroid.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laradroid.app.model.RuntimeInfo
import com.laradroid.app.model.RuntimeType
import com.laradroid.app.model.Site
import com.laradroid.app.model.SiteType
import com.laradroid.app.site.ServerState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LaraDroidApp(vm: AppViewModel) {
    val sites by vm.sites.collectAsStateWithLifecycle()
    val runtimes by vm.runtimes.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val logText by vm.logText.collectAsStateWithLifecycle()
    val serverStates by vm.serverStates.collectAsStateWithLifecycle()

    var tab by remember { mutableStateOf(0) }
    var showNewSite by remember { mutableStateOf(false) }
    val snackbarHost = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        val text = message
        if (text != null) {
            snackbarHost.showSnackbar(text)
            vm.clearMessage()
        }
    }

    LaunchedEffect(tab) {
        if (tab == 2) vm.refreshLog()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("LaraDroid", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "mobile dev sites",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Default.Language, contentDescription = null) },
                    label = { Text("Sites") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Default.Build, contentDescription = null) },
                    label = { Text("Runtimes") }
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Icon(Icons.Default.List, contentDescription = null) },
                    label = { Text("Logs") }
                )
            }
        },
        floatingActionButton = {
            if (tab == 0) {
                ExtendedFloatingActionButton(
                    onClick = { showNewSite = true },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("New site") }
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHost) }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (tab == 0) {
                SitesScreen(
                    sites = sites,
                    states = serverStates,
                    onStart = vm::startSite,
                    onStop = vm::stopSite,
                    onDelete = vm::deleteSite,
                    onNew = { showNewSite = true }
                )
            } else if (tab == 1) {
                RuntimesScreen(
                    runtimes = runtimes,
                    onInstall = vm::installRuntime,
                    onRefresh = vm::refreshRuntimes
                )
            } else {
                LogsScreen(
                    logText = logText,
                    logPath = vm.logPath,
                    onRefresh = vm::refreshLog,
                    onClear = vm::clearLog
                )
            }
        }
    }

    if (showNewSite) {
        NewSiteDialog(
            runtimes = runtimes,
            onDismiss = { showNewSite = false },
            onCreate = { name, type ->
                showNewSite = false
                vm.createSite(name, type)
            }
        )
    }

    busy?.let { BusyDialog(it) }

    error?.let { text ->
        ErrorDialog(
            message = text,
            logPath = vm.logPath,
            onViewLog = {
                vm.dismissError()
                tab = 2
                vm.refreshLog()
            },
            onDismiss = vm::dismissError
        )
    }
}

@Composable
private fun SitesScreen(
    sites: List<Site>,
    states: Map<String, ServerState>,
    onStart: (Site) -> Unit,
    onStop: (Site) -> Unit,
    onDelete: (Site) -> Unit,
    onNew: () -> Unit
) {
    if (sites.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Default.Language,
                    contentDescription = null,
                    modifier = Modifier.size(56.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(16.dp))
                Text("No sites yet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Create a Laravel, Go or Rust site. Start it and open it in your browser.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(20.dp))
                Button(onClick = onNew) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("New site")
                }
            }
        }
        return
    }

    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        sites.forEach { site ->
            SiteCard(
                site = site,
                state = states[site.id] ?: ServerState(),
                onStart = { onStart(site) },
                onStop = { onStop(site) },
                onDelete = { onDelete(site) }
            )
        }
        Spacer(Modifier.height(72.dp))
    }
}

@Composable
private fun SiteCard(
    site: Site,
    state: ServerState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(site.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${site.type.label} · ${site.url}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusBadge(state)
                IconButton(onClick = { confirmDelete = true }) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete site", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            state.error?.let { error ->
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        error,
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.running) {
                    Button(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(site.url))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }) {
                        Icon(Icons.Default.OpenInBrowser, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Open in browser")
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = onStop) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Stop")
                    }
                } else if (state.starting) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Building and starting…", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onStop) { Text("Cancel") }
                } else {
                    Button(onClick = onStart) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Start")
                    }
                }
            }

            if (state.logs.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = { showLogs = !showLogs }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                    Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (showLogs) "Hide logs" else "Show logs")
                }
                if (showLogs) {
                    Surface(
                        color = Color(0xFF1F2937),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = state.logs.takeLast(25).joinToString("\n"),
                            modifier = Modifier.padding(10.dp).verticalScroll(rememberScrollState()),
                            color = Color(0xFFE5E7EB),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${site.name}?") },
            text = { Text("This stops the server and deletes the project files.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun StatusBadge(state: ServerState) {
    val (label, bg, fg) = when {
        state.running -> Triple("Running", Color(0xFFDCFCE7), Color(0xFF166534))
        state.starting -> Triple("Starting", Color(0xFFFEF3C7), Color(0xFF92400E))
        else -> Triple("Stopped", Color(0xFFE5E7EB), Color(0xFF374151))
    }
    Surface(color = bg, shape = RoundedCornerShape(999.dp)) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold
        )
    }
}

private data class RuntimeMeta(
    val type: RuntimeType,
    val title: String,
    val description: String,
    val sizeHint: String
)

private val RUNTIME_META = listOf(
    RuntimeMeta(RuntimeType.PHP, "PHP + Composer", "Runs Laravel and other PHP sites. Composer creates Laravel projects.", "about 40 MB download"),
    RuntimeMeta(RuntimeType.GO, "Go toolchain", "Builds and runs Go web sites.", "about 130 MB download"),
    RuntimeMeta(RuntimeType.RUST, "Rust toolchain", "Builds and runs Rust web sites. Uses a lot of storage.", "about 230 MB download, over 1 GB extracted")
)

@Composable
private fun RuntimesScreen(
    runtimes: Map<RuntimeType, RuntimeInfo>,
    onInstall: (RuntimeType) -> Unit,
    onRefresh: () -> Unit
) {
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Runtimes are downloaded from the Termux package repository and installed inside this app. No root is needed.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        RUNTIME_META.forEach { meta ->
            val info = runtimes[meta.type]
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(meta.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                meta.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (info?.installed == true) {
                            Surface(color = Color(0xFFDCFCE7), shape = RoundedCornerShape(999.dp)) {
                                Text(
                                    "Installed",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    color = Color(0xFF166534),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (info?.installed == true) "Version ${info.version ?: "unknown"}"
                        else "Not installed · ${meta.sizeHint}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { onInstall(meta.type) }) {
                        Text(if (info?.installed == true) "Reinstall" else "Install")
                    }
                }
            }
        }
        TextButton(onClick = onRefresh) { Text("Refresh status") }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun NewSiteDialog(
    runtimes: Map<RuntimeType, RuntimeInfo>,
    onDismiss: () -> Unit,
    onCreate: (String, SiteType) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(SiteType.LARAVEL_PHP) }
    val runtimeInfo = runtimes[type.runtime]
    val nameValid = name.trim().lowercase().matches(Regex("[a-z][a-z0-9-]{1,30}"))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New site") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Site name") },
                    placeholder = { Text("my-app") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        imeAction = ImeAction.Done
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                Text("Template", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                SiteType.entries.forEach { option ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                    ) {
                        RadioButton(selected = type == option, onClick = { type = option })
                        Spacer(Modifier.width(4.dp))
                        Column {
                            Text(option.label, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                when (option) {
                                    SiteType.LARAVEL_PHP -> "Full Laravel project via Composer"
                                    SiteType.GO -> "Laravel-style starter server in Go"
                                    SiteType.RUST -> "Laravel-style starter server in Rust"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                Text(
                    if (runtimeInfo?.installed == true) {
                        "${type.runtime.label} runtime is ready (${runtimeInfo.version ?: "installed"})."
                    } else {
                        "${type.runtime.label} runtime is not installed. It installs first, then the site is created."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name.trim().lowercase(), type) },
                enabled = nameValid
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ErrorDialog(
    message: String,
    logPath: String,
    onViewLog: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Error") },
        text = {
            Column {
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState())
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "This error is saved in the log file.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    logPath,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Close") }
        },
        dismissButton = {
            TextButton(onClick = onViewLog) { Text("View log") }
        }
    )
}

@Composable
private fun LogsScreen(
    logText: String,
    logPath: String,
    onRefresh: () -> Unit,
    onClear: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Log file", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onRefresh) { Text("Refresh") }
            TextButton(onClick = onClear) { Text("Clear") }
        }
        Text(
            logPath,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))
        if (logText.isBlank()) {
            Text(
                "No log entries yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            val scroll = rememberScrollState()
            LaunchedEffect(logText) {
                scroll.scrollTo(scroll.maxValue)
            }
            Surface(
                color = Color(0xFF1F2937),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().weight(1f)
            ) {
                Text(
                    text = logText,
                    modifier = Modifier.padding(10.dp).verticalScroll(scroll),
                    color = Color(0xFFE5E7EB),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
    }
}

@Composable
private fun BusyDialog(busy: BusyState) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(busy.title) },
        text = {
            Column {
                Text(
                    busy.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                if (busy.progress != null) {
                    LinearProgressIndicator(
                        progress = { (busy.progress ?: 0) / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("${busy.progress}%", style = MaterialTheme.typography.labelSmall)
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {}
    )
}
