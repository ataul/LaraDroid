package com.laradroid.app.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laradroid.app.R
import com.laradroid.app.file.FileTree
import com.laradroid.app.git.GitHubRepo
import kotlinx.coroutines.launch
import com.laradroid.app.model.LaravelOptions
import com.laradroid.app.model.PhpExtensionInfo
import com.laradroid.app.model.PhpVersionInfo
import com.laradroid.app.model.PhpVersionSource
import com.laradroid.app.model.RuntimeInfo
import com.laradroid.app.model.RuntimeType
import com.laradroid.app.model.Site
import com.laradroid.app.model.SiteType
import com.laradroid.app.runtime.DbServiceState
import com.laradroid.app.site.ServerState
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LaraDroidApp(vm: AppViewModel) {
    val sites by vm.sites.collectAsStateWithLifecycle()
    val runtimes by vm.runtimes.collectAsStateWithLifecycle()
    val phpVersions by vm.phpVersions.collectAsStateWithLifecycle()
    val phpExtensions by vm.phpExtensions.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val logText by vm.logText.collectAsStateWithLifecycle()
    val serverStates by vm.serverStates.collectAsStateWithLifecycle()
    val dbStates by vm.dbStates.collectAsStateWithLifecycle()

    var tab by remember { mutableStateOf(0) }
    var showNewSite by remember { mutableStateOf(false) }
    var showPhpIniEditor by remember { mutableStateOf(false) }
    var showPhpVersions by remember { mutableStateOf(false) }
    var showPhpExtensions by remember { mutableStateOf(false) }
    var filesSite by remember { mutableStateOf<Site?>(null) }
    var gitSite by remember { mutableStateOf<Site?>(null) }
    var gitPushSite by remember { mutableStateOf<Site?>(null) }
    var gitPushUrl by remember { mutableStateOf("") }
    var gitPushToken by remember { mutableStateOf("") }
    var ftpSite by remember { mutableStateOf<Site?>(null) }
    var ftpStartCommits by remember { mutableStateOf(false) }
    var terminalSite by remember { mutableStateOf<Site?>(null) }
    var databaseSite by remember { mutableStateOf<Site?>(null) }
    var runtimeDatabase by remember { mutableStateOf<RuntimeType?>(null) }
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
                        Image(
                            painter = painterResource(R.drawable.ic_app_logo),
                            contentDescription = null,
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("LaraDroid", fontWeight = FontWeight.Bold)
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
                    icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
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
                    onNew = { showNewSite = true },
                    onFiles = { filesSite = it },
                    onGit = { gitSite = it },
                    onFtp = { ftpStartCommits = false; ftpSite = it },
                    onTerminal = { terminalSite = it },
                    onDatabase = { databaseSite = it },
                    onComposerInstall = vm::composerInstall,
                    onMigrate = vm::runMigrations,
                    onSeed = vm::runSeeder,
                    onClearCache = vm::clearCache,
                    onNpmInstall = vm::npmInstall,
                    onNpmBuild = vm::npmBuild
                )
            } else if (tab == 1) {
                RuntimesScreen(
                    runtimes = runtimes,
                    phpVersions = phpVersions,
                    onInstall = vm::installRuntime,
                    onSelectPhpVersion = vm::selectPhpVersion,
                    onManagePhpVersions = { showPhpVersions = true },
                    onManagePhpExtensions = { showPhpExtensions = true },
                    onEditPhpIni = { showPhpIniEditor = true },
                    onRefresh = vm::refreshRuntimes,
                    dbStates = dbStates,
                    onStartDb = vm::startDbService,
                    onStopDb = vm::stopDbService,
                    onManageDb = { runtimeDatabase = it },
                    onSetDbPassword = vm::setDbRootPassword,
                    onUninstall = vm::uninstallRuntime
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
            initialToken = vm.gitToken,
            existingNames = sites.map { it.name }.toSet(),
            loadRepos = vm::githubRepos,
            onDismiss = { showNewSite = false },
            onCreate = { name, type, url, token, options ->
                showNewSite = false
                vm.createSite(name, type, url, token, options)
            }
        )
    }

    if (showPhpIniEditor) {
        PhpIniEditorDialog(
            path = vm.phpIniPath,
            initialText = remember(showPhpIniEditor) { vm.readPhpIni() },
            onSave = vm::savePhpIni,
            onReset = vm::resetPhpIni,
            onDismiss = { showPhpIniEditor = false }
        )
    }

    if (showPhpVersions) {
        PhpVersionsDialog(
            versions = phpVersions,
            onSelect = vm::selectPhpVersion,
            onDelete = vm::deletePhpVersion,
            onImportArchive = { uri, label ->
                vm.importPhpArchive(uri, label)
            },
            onInstallFromUrl = { url, label ->
                vm.installPhpFromUrl(url, label)
            },
            onDismiss = { showPhpVersions = false }
        )
    }

    if (showPhpExtensions) {
        PhpExtensionsDialog(
            extensions = phpExtensions,
            onInstall = vm::installPhpExtension,
            onDismiss = { showPhpExtensions = false }
        )
    }

    filesSite?.let { site ->
        FileManagerDialog(site) { filesSite = null }
    }

    terminalSite?.let { site ->
        TerminalDialog(site, vm.runtime) { terminalSite = null }
    }

    databaseSite?.let { site ->
        DatabaseDialog(site, vm.runtime, vm.db) { databaseSite = null }
    }

    runtimeDatabase?.let { type ->
        RuntimeDatabaseDialog(type, vm.runtime, vm.db) { runtimeDatabase = null }
    }

    gitSite?.let { site ->
        GitHubDialog(
            site = site,
            initialUrl = vm.gitRemote(site),
            initialToken = vm.gitToken,
            onDismiss = { gitSite = null },
            onPull = { url, token ->
                gitSite = null
                vm.pullSite(site, url, token)
            },
            onPush = { url, token ->
                gitSite = null
                gitPushUrl = url
                gitPushToken = token
                gitPushSite = site
            },
            onCommits = {
                gitSite = null
                ftpStartCommits = true
                ftpSite = site
            }
        )
    }

    gitPushSite?.let { site ->
        GitPushDialog(
            site = site,
            url = gitPushUrl,
            loadFiles = { vm.gitModifiedFiles(site) },
            onConfirm = { files, comment ->
                gitPushSite = null
                vm.pushSite(site, gitPushUrl, gitPushToken, files, comment)
            },
            onDismiss = { gitPushSite = null }
        )
    }

    ftpSite?.let { site ->
        FtpDialog(
            site = site,
            ftp = vm.ftp,
            isGitSite = vm.isGitSite(site),
            loadCommits = { vm.gitCommits(site) },
            loadCommitFiles = { hash -> vm.gitCommitFiles(site, hash) },
            startInCommits = ftpStartCommits,
            onDismiss = { ftpSite = null; ftpStartCommits = false }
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
    onNew: () -> Unit,
    onFiles: (Site) -> Unit,
    onGit: (Site) -> Unit,
    onFtp: (Site) -> Unit,
    onTerminal: (Site) -> Unit,
    onDatabase: (Site) -> Unit,
    onComposerInstall: (Site) -> Unit,
    onMigrate: (Site) -> Unit,
    onSeed: (Site) -> Unit,
    onClearCache: (Site) -> Unit,
    onNpmInstall: (Site) -> Unit,
    onNpmBuild: (Site) -> Unit
) {
    if (sites.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Image(
                    painter = painterResource(R.drawable.ic_app_logo),
                    contentDescription = null,
                    modifier = Modifier.size(96.dp)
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
                onDelete = { onDelete(site) },
                onFiles = { onFiles(site) },
                onGit = { onGit(site) },
                onFtp = { onFtp(site) },
                onTerminal = { onTerminal(site) },
                onDatabase = { onDatabase(site) },
                onComposerInstall = { onComposerInstall(site) },
                onMigrate = { onMigrate(site) },
                onSeed = { onSeed(site) },
                onClearCache = { onClearCache(site) },
                onNpmInstall = { onNpmInstall(site) },
                onNpmBuild = { onNpmBuild(site) }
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
    onDelete: () -> Unit,
    onFiles: () -> Unit,
    onGit: () -> Unit,
    onFtp: () -> Unit,
    onTerminal: () -> Unit,
    onDatabase: () -> Unit,
    onComposerInstall: () -> Unit,
    onMigrate: () -> Unit,
    onSeed: () -> Unit,
    onClearCache: () -> Unit,
    onNpmInstall: () -> Unit,
    onNpmBuild: () -> Unit
) {
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RuntimeLogo(site.type.runtime)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(site.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        site.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusBadge(state)
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Site menu", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Database") },
                            leadingIcon = { Icon(Icons.Default.Storage, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                onDatabase()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Files") },
                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                onFiles()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Terminal") },
                            leadingIcon = { Icon(Icons.Default.Terminal, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                onTerminal()
                            }
                        )
                        if (site.type == SiteType.LARAVEL_PHP) {
                            DropdownMenuItem(
                                text = { Text("Composer install") },
                                leadingIcon = { Icon(Icons.Default.Build, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onComposerInstall()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Run Migration") },
                                leadingIcon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onMigrate()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Run Seeder") },
                                leadingIcon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onSeed()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Clear cache") },
                                leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onClearCache()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("NPM Install") },
                                leadingIcon = { Icon(Icons.Default.Build, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onNpmInstall()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("NPM Build") },
                                leadingIcon = { Icon(Icons.Default.Build, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onNpmBuild()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("GitHub") },
                            leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                onGit()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("FTP") },
                            leadingIcon = { Icon(Icons.Default.CloudUpload, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                onFtp()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Remove", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                            onClick = {
                                menuOpen = false
                                confirmDelete = true
                            }
                        )
                    }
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
                        Text("Browse")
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
                        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)
                    ) {
                        SelectionContainer {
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
private fun RuntimeLogo(type: RuntimeType) {
    val (iconRes, color) = when (type) {
        RuntimeType.PHP -> R.drawable.ic_runtime_php to Color(0xFF777BB4)
        RuntimeType.GO -> R.drawable.ic_runtime_go to Color(0xFF00ADD8)
        RuntimeType.RUST -> R.drawable.ic_runtime_rust to Color(0xFF1F1F1F)
        RuntimeType.NODE -> R.drawable.ic_runtime_node to Color(0xFF3C873A)
        RuntimeType.MARIADB -> R.drawable.ic_runtime_mariadb to Color(0xFF003545)
        RuntimeType.POSTGRESQL -> R.drawable.ic_runtime_postgresql to Color(0xFF336791)
    }
    Icon(
        painterResource(iconRes),
        contentDescription = type.label,
        tint = color,
        modifier = Modifier.size(26.dp)
    )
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
    RuntimeMeta(RuntimeType.PHP, "PHP", "Runs Laravel and other PHP sites. Composer and the Laravel installer are included.", "about 40 MB download"),
    RuntimeMeta(RuntimeType.GO, "Go toolchain", "Builds and runs Go web sites.", "about 130 MB download"),
    RuntimeMeta(RuntimeType.RUST, "Rust toolchain", "Builds and runs Rust web sites. Uses a lot of storage.", "about 230 MB download, over 1 GB extracted"),
    RuntimeMeta(RuntimeType.NODE, "Node.js + npm", "JavaScript runtime and npm package manager.", "about 13 MB download"),
    RuntimeMeta(RuntimeType.MARIADB, "MariaDB", "MySQL-compatible database server and client.", "about 15 MB download"),
    RuntimeMeta(RuntimeType.POSTGRESQL, "PostgreSQL", "PostgreSQL database server and client.", "about 7 MB download")
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuntimesScreen(
    runtimes: Map<RuntimeType, RuntimeInfo>,
    phpVersions: List<PhpVersionInfo>,
    onInstall: (RuntimeType) -> Unit,
    onSelectPhpVersion: (String) -> Unit,
    onManagePhpVersions: () -> Unit,
    onManagePhpExtensions: () -> Unit,
    onEditPhpIni: () -> Unit,
    onRefresh: () -> Unit,
    dbStates: Map<RuntimeType, DbServiceState>,
    onStartDb: (RuntimeType) -> Unit,
    onStopDb: (RuntimeType) -> Unit,
    onManageDb: (RuntimeType) -> Unit,
    onSetDbPassword: (RuntimeType, String) -> Unit,
    onUninstall: (RuntimeType) -> Unit
) {
    val scroll = rememberScrollState()
    var phpMenuOpen by remember { mutableStateOf(false) }
    var phpActionsOpen by remember { mutableStateOf(false) }
    var passwordType by remember { mutableStateOf<RuntimeType?>(null) }
    var uninstallType by remember { mutableStateOf<RuntimeType?>(null) }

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
            val activePhp = if (meta.type == RuntimeType.PHP) phpVersions.firstOrNull { it.active } else null
            val isDb = meta.type == RuntimeType.MARIADB || meta.type == RuntimeType.POSTGRESQL
            var dbMenuOpen by remember(meta.type) { mutableStateOf(false) }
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
                        if (meta.type == RuntimeType.PHP) {
                            Box {
                                IconButton(onClick = { phpActionsOpen = true }) {
                                    Icon(
                                        Icons.Default.MoreVert,
                                        contentDescription = "PHP actions",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                DropdownMenu(
                                    expanded = phpActionsOpen,
                                    onDismissRequest = { phpActionsOpen = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Versions") },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                                        onClick = {
                                            phpActionsOpen = false
                                            onManagePhpVersions()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Extensions") },
                                        leadingIcon = { Icon(Icons.Default.Build, contentDescription = null) },
                                        onClick = {
                                            phpActionsOpen = false
                                            onManagePhpExtensions()
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Edit php.ini") },
                                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                        onClick = {
                                            phpActionsOpen = false
                                            onEditPhpIni()
                                        }
                                    )
                                    if (info?.installed == true) {
                                        DropdownMenuItem(
                                            text = { Text("Reinstall") },
                                            leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                                            onClick = {
                                                phpActionsOpen = false
                                                onInstall(meta.type)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        if (info?.installed == true && isDb) {
                            Box {
                                IconButton(onClick = { dbMenuOpen = true }) {
                                    Icon(
                                        Icons.Default.MoreVert,
                                        contentDescription = "Database actions",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                DropdownMenu(
                                    expanded = dbMenuOpen,
                                    onDismissRequest = { dbMenuOpen = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Manage databases") },
                                        leadingIcon = { Icon(Icons.Default.Storage, contentDescription = null) },
                                        onClick = {
                                            dbMenuOpen = false
                                            onManageDb(meta.type)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Set root password") },
                                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                                        onClick = {
                                            dbMenuOpen = false
                                            passwordType = meta.type
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Reinstall") },
                                        leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                                        onClick = {
                                            dbMenuOpen = false
                                            onInstall(meta.type)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Uninstall", color = MaterialTheme.colorScheme.error) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        },
                                        onClick = {
                                            dbMenuOpen = false
                                            uninstallType = meta.type
                                        }
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (meta.type == RuntimeType.PHP && activePhp != null) {
                            "Active: ${activePhp.label}"
                        } else if (info?.installed == true) {
                            val dbSuffix = if (meta.type == RuntimeType.MARIADB || meta.type == RuntimeType.POSTGRESQL) {
                                if (dbStates[meta.type]?.running == true) " · Running" else " · Stopped"
                            } else {
                                ""
                            }
                            "Version ${info.version ?: "unknown"}$dbSuffix"
                        } else {
                            "Not installed · ${meta.sizeHint}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (meta.type == RuntimeType.PHP && phpVersions.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Box {
                            OutlinedButton(
                                onClick = { phpMenuOpen = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = activePhp?.label ?: "Select PHP version",
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1
                                )
                                Icon(Icons.Default.ArrowDropDown, contentDescription = "Select PHP version")
                            }
                            DropdownMenu(
                                expanded = phpMenuOpen,
                                onDismissRequest = { phpMenuOpen = false }
                            ) {
                                phpVersions.forEach { ver ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(ver.label, fontWeight = if (ver.active) FontWeight.SemiBold else FontWeight.Normal)
                                                Text(
                                                    ver.source.label,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        },
                                        leadingIcon = {
                                            if (ver.active) {
                                                Icon(Icons.Default.Check, contentDescription = "Active")
                                            }
                                        },
                                        onClick = {
                                            phpMenuOpen = false
                                            if (!ver.active) onSelectPhpVersion(ver.id)
                                        }
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Add or manage versions…") },
                                    leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                                    onClick = {
                                        phpMenuOpen = false
                                        onManagePhpVersions()
                                    }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (info?.installed != true) {
                            Button(onClick = { onInstall(meta.type) }) {
                                Text("Install")
                            }
                        }
                        if (info?.installed == true && isDb) {
                            if (dbStates[meta.type]?.running == true) {
                                OutlinedButton(onClick = { onStopDb(meta.type) }) {
                                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Stop")
                                }
                            } else {
                                Button(onClick = { onStartDb(meta.type) }) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Start")
                                }
                            }
                        }
                    }
                }
            }
        }
        TextButton(onClick = onRefresh) { Text("Refresh status") }
        Spacer(Modifier.height(24.dp))
    }

    passwordType?.let { type ->
        RootPasswordDialog(
            engineLabel = type.label,
            onConfirm = { password ->
                passwordType = null
                onSetDbPassword(type, password)
            },
            onDismiss = { passwordType = null }
        )
    }

    uninstallType?.let { type ->
        AlertDialog(
            onDismissRequest = { uninstallType = null },
            title = { Text("Uninstall ${type.label}?") },
            text = {
                Text(
                    "This stops the server and removes the ${type.label} program files. Your database data stays on this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        uninstallType = null
                        onUninstall(type)
                    },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("Uninstall") }
            },
            dismissButton = {
                TextButton(onClick = { uninstallType = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun RootPasswordDialog(
    engineLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val mismatch = confirm.isNotEmpty() && password != confirm
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Set root password · $engineLabel") },
        text = {
            Column {
                Text(
                    "This changes the database root password. If the server is stopped, it starts first. Update DB_PASSWORD in your site's .env file to the same password",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("New root password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it },
                    label = { Text("Repeat password") },
                    singleLine = true,
                    isError = mismatch,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(password) },
                enabled = password.isNotEmpty() && password == confirm
            ) { Text("Set password") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun NewSiteDialog(
    runtimes: Map<RuntimeType, RuntimeInfo>,
    initialToken: String,
    existingNames: Set<String>,
    loadRepos: suspend (String) -> List<GitHubRepo>,
    onDismiss: () -> Unit,
    onCreate: (String, SiteType, String, String, LaravelOptions) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(SiteType.LARAVEL_PHP) }
    var clone by remember { mutableStateOf(false) }
    var repoUrl by remember { mutableStateOf("https://github.com/") }
    var token by remember { mutableStateOf(initialToken) }
    var repos by remember { mutableStateOf<List<GitHubRepo>>(emptyList()) }
    var reposLoaded by remember { mutableStateOf(false) }
    var reposLoading by remember { mutableStateOf(false) }
    var reposError by remember { mutableStateOf<String?>(null) }
    var repoMenuOpen by remember { mutableStateOf(false) }
    var repoQuery by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(token) {
        repos = emptyList()
        reposLoaded = false
        reposError = null
        repoMenuOpen = false
        repoQuery = ""
    }
    var advancedOpen by remember { mutableStateOf(false) }
    var starterKit by remember { mutableStateOf("none") }
    var usingPackage by remember { mutableStateOf("") }
    var database by remember { mutableStateOf("sqlite") }
    var testing by remember { mutableStateOf("pest") }
    var initGit by remember { mutableStateOf(false) }
    var noAuth by remember { mutableStateOf(false) }
    var teams by remember { mutableStateOf(false) }
    var workos by remember { mutableStateOf(false) }
    var livewireClass by remember { mutableStateOf(false) }
    var boost by remember { mutableStateOf(false) }
    var installNode by remember { mutableStateOf(false) }
    val options = LaravelOptions(
        starterKit = starterKit,
        using = usingPackage,
        database = database,
        testing = testing,
        git = initGit,
        noAuthentication = noAuth,
        teams = teams,
        workos = workos,
        livewireClassComponents = livewireClass,
        boost = boost,
        installNode = installNode
    )
    val runtimeInfo = runtimes[type.runtime]
    val slugName = name.trim().lowercase()
    val nameTaken = slugName.isNotEmpty() && slugName in existingNames
    val nameValid = slugName.matches(Regex("[a-z][a-z0-9-]{1,30}")) && !nameTaken
    val repoFilled = repoUrl.trim().length > "https://github.com/".length
    val usingValid = starterKit != "custom" || usingPackage.trim().isNotEmpty()
    val canCreate = nameValid && (!clone || repoFilled) && (clone || type != SiteType.LARAVEL_PHP || usingValid)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New site") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Site name") },
                    placeholder = { Text("my-app") },
                    singleLine = true,
                    isError = nameTaken,
                    supportingText = if (nameTaken) {
                        { Text("A site named '$slugName' already exists") }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        imeAction = ImeAction.Done
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                Text("Source", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = !clone, onClick = { clone = false })
                    Text("New project", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.width(12.dp))
                    RadioButton(selected = clone, onClick = { clone = true })
                    Text("GitHub", style = MaterialTheme.typography.bodyMedium)
                }
                if (clone) {
                    OutlinedTextField(
                        value = repoUrl,
                        onValueChange = { repoUrl = it },
                        label = { Text("Repository URL") },
                        placeholder = { Text("https://github.com/you/repo") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text("Access token (for private repos)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (token.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = {
                                if (reposLoaded) {
                                    repoMenuOpen = !repoMenuOpen
                                } else if (!reposLoading) {
                                    reposLoading = true
                                    reposError = null
                                    scope.launch {
                                        try {
                                            repos = loadRepos(token)
                                            reposLoaded = true
                                            repoQuery = ""
                                            repoMenuOpen = true
                                        } catch (e: Exception) {
                                            reposError = e.message ?: e.toString()
                                        } finally {
                                            reposLoading = false
                                        }
                                    }
                                }
                            },
                            enabled = !reposLoading,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (reposLoading) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Loading repositories…")
                            } else {
                                Text(
                                    if (reposLoaded) "Choose from your repositories (${repos.size})"
                                    else "Load repositories from GitHub"
                                )
                            }
                        }
                        if (reposLoaded) {
                            val matches = if (repoQuery.isBlank()) {
                                repos
                            } else {
                                val q = repoQuery.trim().lowercase()
                                repos.filter { it.fullName.lowercase().contains(q) }
                            }
                            if (repoMenuOpen) {
                                Spacer(Modifier.height(6.dp))
                                OutlinedTextField(
                                    value = repoQuery,
                                    onValueChange = { repoQuery = it },
                                    label = { Text("Search repositories") },
                                    placeholder = { Text("Type a repository name") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(
                                        capitalization = KeyboardCapitalization.None,
                                        imeAction = ImeAction.Done
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(4.dp))
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp)
                                ) {
                                    if (matches.isEmpty()) {
                                        Text(
                                            if (repos.isEmpty()) "No repositories found" else "No matching repositories",
                                            modifier = Modifier.padding(12.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    } else {
                                        Column(Modifier.verticalScroll(rememberScrollState())) {
                                            matches.forEach { repo ->
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable {
                                                            repoMenuOpen = false
                                                            repoUrl = repo.cloneUrl
                                                            if (name.isBlank()) {
                                                                name = uniqueSiteName(repo.name, existingNames)
                                                            }
                                                        }
                                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                                ) {
                                                    Text(repo.fullName, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                                    Text(
                                                        if (repo.isPrivate) "Private" else "Public",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        reposError?.let { err ->
                            Spacer(Modifier.height(4.dp))
                            Text(
                                err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Git installs on first use. The site name is the folder name. Enter the language below so the app knows how to run the site.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text("Language", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                SiteType.entries.forEach { option ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                    ) {
                        RadioButton(selected = type == option, onClick = { type = option })
                        Spacer(Modifier.width(4.dp))
                        Text(option.label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (type == SiteType.LARAVEL_PHP && !clone) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { advancedOpen = !advancedOpen }) {
                        Text("Advanced")
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            if (advancedOpen) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown,
                            contentDescription = if (advancedOpen) "Collapse" else "Expand"
                        )
                    }
                    if (advancedOpen) {
                        val starterKits = listOf(
                            "none" to "None (Blade)",
                            "react" to "React",
                            "vue" to "Vue",
                            "svelte" to "Svelte",
                            "livewire" to "Livewire",
                            "custom" to "Custom package (--using)"
                        )
                        val databases = listOf(
                            "sqlite" to "SQLite",
                            "mysql" to "MySQL",
                            "mariadb" to "MariaDB",
                            "pgsql" to "PostgreSQL",
                            "sqlsrv" to "SQL Server"
                        )
                        val testings = listOf(
                            "pest" to "Pest",
                            "phpunit" to "PHPUnit"
                        )
                        OptionDropdown(
                            label = "Starter kit",
                            selected = starterKits.firstOrNull { it.first == starterKit }?.second ?: "None (Blade)",
                            options = starterKits,
                            onSelect = { starterKit = it }
                        )
                        if (starterKit == "custom") {
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = usingPackage,
                                onValueChange = { usingPackage = it },
                                label = { Text("Starter kit package") },
                                placeholder = { Text("vendor/package") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        OptionDropdown(
                            label = "Database",
                            selected = databases.firstOrNull { it.first == database }?.second ?: "SQLite",
                            options = databases,
                            onSelect = { database = it }
                        )
                        Spacer(Modifier.height(6.dp))
                        OptionDropdown(
                            label = "Testing framework",
                            selected = testings.firstOrNull { it.first == testing }?.second ?: "Pest",
                            options = testings,
                            onSelect = { testing = it }
                        )
                        Spacer(Modifier.height(6.dp))
                        OptionCheckbox("Initialize Git repository", initGit) { initGit = it }
                        OptionCheckbox("No authentication", noAuth) { noAuth = it }
                        OptionCheckbox("Install Livewire class components", livewireClass) { livewireClass = it }
                        OptionCheckbox("Teams support", teams) { teams = it }
                        OptionCheckbox("WorkOS authentication", workos) { workos = it }
                        OptionCheckbox("Install Laravel Boost", boost) { boost = it }
                        OptionCheckbox("Install Node dependencies", installNode) { installNode = it }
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
                onClick = {
                    onCreate(
                        slugName,
                        type,
                        if (clone) repoUrl.trim() else "",
                        if (clone) token.trim() else "",
                        if (clone) LaravelOptions() else options
                    )
                },
                enabled = canCreate
            ) { Text(if (clone) "Clone" else "Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

private fun uniqueSiteName(repoName: String, existing: Set<String>): String {
    val cleaned = repoName.lowercase().replace(Regex("[^a-z0-9-]+"), "-").trim('-')
    var base = cleaned
    if (base.isEmpty() || base.first() !in 'a'..'z') base = "site-$base"
    base = base.take(31).trimEnd('-')
    if (!base.matches(Regex("[a-z][a-z0-9-]{1,30}"))) base = "site"
    if (base !in existing) return base
    var n = 2
    while (true) {
        val suffix = "-$n"
        val candidate = base.take(31 - suffix.length).trimEnd('-') + suffix
        if (candidate !in existing) return candidate
        n++
    }
}

@Composable
private fun OptionDropdown(
    label: String,
    selected: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(2.dp))
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(selected, modifier = Modifier.weight(1f), maxLines = 1)
            Icon(Icons.Default.ArrowDropDown, contentDescription = label)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (key, text) ->
                DropdownMenuItem(
                    text = { Text(text, fontWeight = if (key == options.firstOrNull { it.second == selected }?.first) FontWeight.SemiBold else FontWeight.Normal) },
                    onClick = {
                        open = false
                        onSelect(key)
                    }
                )
            }
        }
    }
}

@Composable
private fun OptionCheckbox(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 2.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ErrorDialog(
    message: String,
    logPath: String,
    onViewLog: () -> Unit,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(message))
                    copied = true
                }) { Text(if (copied) "Copied" else "Copy") }
                Button(onClick = onDismiss) { Text("Close") }
            }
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
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    val pageSize = 200
    val lines = remember(logText) { logText.lines() }
    var pageCount by remember { mutableStateOf(1) }
    val shownCount = minOf(lines.size, pageCount * pageSize)
    val shownText = remember(lines, shownCount) {
        if (lines.size <= shownCount) logText else lines.takeLast(shownCount).joinToString("\n")
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Log file", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = {
                    clipboard.setText(AnnotatedString(logText))
                    copied = true
                },
                enabled = logText.isNotBlank()
            ) { Text(if (copied) "Copied" else "Copy") }
            TextButton(onClick = {
                copied = false
                onRefresh()
            }) { Text("Refresh") }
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
            if (lines.size > shownCount) {
                TextButton(onClick = { pageCount++ }) {
                    Text("Load earlier (${lines.size - shownCount} more lines)")
                }
            }
            Surface(
                color = Color(0xFF1F2937),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().weight(1f)
            ) {
                SelectionContainer {
                    Text(
                        text = shownText,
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

private enum class NewEntryKind { FILE, FOLDER }

@Composable
private fun FileManagerDialog(site: Site, onDismiss: () -> Unit) {
    val root = remember(site.id) { File(site.dir) }
    var relDir by remember { mutableStateOf("") }
    var editPath by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var savedText by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    var newEntry by remember { mutableStateOf<NewEntryKind?>(null) }
    var newName by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var version by remember { mutableStateOf(0) }

    fun openFile(rel: String) {
        val file = FileTree.resolve(root, rel) ?: return
        if (!file.isFile) return
        val content = FileTree.readText(file)
        if (content == null) {
            notice = if (file.length() > FileTree.MAX_EDIT_BYTES) "File is too large to edit (over 1 MB)." else "This file is binary and cannot be edited here."
            return
        }
        editPath = rel
        text = content
        savedText = content
        notice = null
    }

    fun saveFile() {
        val rel = editPath ?: return
        val file = FileTree.resolve(root, rel) ?: return
        try {
            file.writeText(text)
            savedText = text
            notice = "Saved"
        } catch (e: Exception) {
            notice = "Save failed: ${e.message}"
        }
    }

    fun createEntry() {
        val kind = newEntry ?: return
        val name = newName.trim()
        if (!FileTree.isValidName(name)) {
            notice = "Invalid name."
            return
        }
        val rel = FileTree.join(relDir, name)
        val target = FileTree.resolve(root, rel)
        when {
            target == null -> notice = "Invalid name."
            target.exists() -> notice = "A file or folder named '$name' already exists."
            else -> runCatching {
                if (kind == NewEntryKind.FOLDER) {
                    if (!target.mkdirs()) throw IllegalStateException("mkdirs failed")
                } else {
                    target.parentFile?.mkdirs()
                    target.writeText("")
                }
            }.onSuccess {
                newEntry = null
                newName = ""
                version++
                if (kind == NewEntryKind.FILE) {
                    openFile(rel)
                } else {
                    notice = "Created folder '$name'"
                }
            }.onFailure {
                notice = "Could not create ${if (kind == NewEntryKind.FOLDER) "folder" else "file"}: ${it.message}"
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        notice = null
                        if (editPath != null) {
                            editPath = null
                        } else if (relDir.isNotEmpty()) {
                            relDir = FileTree.parent(relDir)
                        } else {
                            onDismiss()
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Column(Modifier.weight(1f)) {
                        val title = editPath?.substringAfterLast('/') ?: if (relDir.isEmpty()) site.name else relDir
                        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(
                            "/${editPath ?: relDir}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    if (editPath != null) {
                        Surface(
                            color = CodeEditorColors.BACKGROUND,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                CodeLanguage.forFile(editPath ?: "").label,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = CodeEditorColors.PROMPT
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { saveFile() }, enabled = text != savedText) { Text("Save") }
                        Spacer(Modifier.width(4.dp))
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }
                notice?.let { msg ->
                    Text(
                        msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))

                if (editPath == null) {
                    if (newEntry == null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = {
                                newEntry = NewEntryKind.FILE
                                newName = ""
                                notice = null
                            }) { Text("New file") }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(onClick = {
                                newEntry = NewEntryKind.FOLDER
                                newName = ""
                                notice = null
                            }) { Text("New folder") }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = newName,
                                onValueChange = { newName = it },
                                label = { Text(if (newEntry == NewEntryKind.FOLDER) "Folder name" else "File name") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { createEntry() }),
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(4.dp))
                            TextButton(onClick = {
                                newEntry = null
                                newName = ""
                                notice = null
                            }) { Text("Cancel") }
                            TextButton(
                                enabled = FileTree.isValidName(newName),
                                onClick = { createEntry() }
                            ) { Text("Create") }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    val entries = remember(relDir, version) { FileTree.list(root, relDir) }
                    val listScroll = rememberScrollState()
                    Column(Modifier.fillMaxSize().verticalScroll(listScroll)) {
                        if (entries.isEmpty()) {
                            Text(
                                "This folder is empty.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        entries.forEach { entry ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        notice = null
                                        if (entry.isDir) relDir = FileTree.join(relDir, entry.name)
                                        else openFile(FileTree.join(relDir, entry.name))
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp)
                            ) {
                                Icon(
                                    if (entry.isDir) Icons.Default.Folder else Icons.Default.Description,
                                    contentDescription = null,
                                    tint = if (entry.isDir) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    entry.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (entry.isDir) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f)
                                )
                                if (!entry.isDir) {
                                    val sizeText = if (entry.size < 1024) "${entry.size} B" else "${entry.size / 1024} KB"
                                    Text(
                                        sizeText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    TextButton(onClick = { deleteTarget = FileTree.join(relDir, entry.name) }) {
                                        Text("Delete", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp),
                        visualTransformation = remember(editPath) { syntaxHighlight(editPath ?: "") },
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
                }
            }
        }
    }

    deleteTarget?.let { rel ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete ${rel.substringAfterLast('/')}?") },
            text = { Text("This deletes the file from the site folder.") },
            confirmButton = {
                TextButton(onClick = {
                    val file = FileTree.resolve(root, rel)
                    deleteTarget = null
                    if (file != null) {
                        if (file.delete()) {
                            version++
                            notice = "Deleted ${rel.substringAfterLast('/')}"
                        } else {
                            notice = "Could not delete the file."
                        }
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun GitHubDialog(
    site: Site,
    initialUrl: String,
    initialToken: String,
    onDismiss: () -> Unit,
    onPull: (String, String) -> Unit,
    onPush: (String, String) -> Unit,
    onCommits: () -> Unit
) {
    var url by remember { mutableStateOf(initialUrl) }
    var token by remember { mutableStateOf(initialToken) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("GitHub · ${site.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Repository URL") },
                    placeholder = { Text("https://github.com/you/repo") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("Access token") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Pull downloads and merges the latest files. Push lets you select the modified files to upload and add a comment. The token is saved only on this device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onPull(url, token) }, enabled = url.isNotBlank()) { Text("Pull") }
                Spacer(Modifier.width(4.dp))
                Button(onClick = { onPush(url, token) }, enabled = url.isNotBlank()) { Text("Push") }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = onCommits) { Text("Commits") }
            }
        }
    )
}

@Composable
private fun GitPushDialog(
    site: Site,
    url: String,
    loadFiles: suspend () -> List<String>,
    onConfirm: (List<String>, String) -> Unit,
    onDismiss: () -> Unit
) {
    var files by remember(url) { mutableStateOf<List<String>?>(null) }
    var loadError by remember(url) { mutableStateOf<String?>(null) }
    var selected by remember(url) { mutableStateOf(setOf<String>()) }
    var comment by remember(url) { mutableStateOf("") }
    LaunchedEffect(url) {
        try {
            val list = loadFiles()
            files = list
            selected = list.toSet()
        } catch (e: Exception) {
            loadError = e.message ?: e.toString()
            files = emptyList()
        }
    }
    val loaded = files ?: emptyList()
    val needComment = selected.isNotEmpty()
    val canPush = files != null && (!needComment || comment.isNotBlank())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Push · ${site.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Select the modified files to commit and push. Files you leave unselected stay in the site folder.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                when {
                    files == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Loading modified files…", style = MaterialTheme.typography.bodySmall)
                    }
                    loadError != null -> Text(
                        "Could not read modified files: $loadError",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    loaded.isEmpty() -> Text(
                        "No modified files. Push uploads your existing local commits.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    else -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${loaded.size} modified file${if (loaded.size == 1) "" else "s"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { selected = loaded.toSet() }, enabled = selected.size != loaded.size) { Text("Select all") }
                            TextButton(onClick = { selected = emptySet() }, enabled = selected.isNotEmpty()) { Text("Clear") }
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                loaded.forEach { rel ->
                                    val checked = rel in selected
                                    val toggle = { selected = if (checked) selected - rel else selected + rel }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth().clickable { toggle() }.padding(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Checkbox(checked = checked, onCheckedChange = { toggle() })
                                        Text(rel, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = comment,
                    onValueChange = { comment = it },
                    label = { Text("Comment") },
                    placeholder = { Text("Describe your changes") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (needComment && comment.isBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Enter a comment to push the selected files.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(loaded.filter { it in selected }, comment.trim()) },
                enabled = canPush
            ) {
                Text(if (selected.isEmpty()) "Push" else "Push ${selected.size} file${if (selected.size == 1) "" else "s"}")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun PhpIniEditorDialog(
    path: String,
    initialText: String,
    onSave: (String) -> Unit,
    onReset: () -> String,
    onDismiss: () -> Unit
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    var savedText by remember(initialText) { mutableStateOf(initialText) }
    var notice by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Column(Modifier.weight(1f)) {
                        Text("php.ini", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(
                            path,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    Surface(
                        color = CodeEditorColors.BACKGROUND,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            CodeLanguage.INI.label,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = CodeEditorColors.PROMPT
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            onSave(text)
                            savedText = text
                            notice = "Saved. Restart running PHP sites to apply changes."
                        },
                        enabled = text != savedText
                    ) { Text("Save") }
                    Spacer(Modifier.width(4.dp))
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Text(
                        notice ?: "Used by PHP CLI, Composer, and PHP sites started in LaraDroid.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (notice != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { confirmReset = true }) {
                        Text("Reset defaults")
                    }
                }
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp),
                    visualTransformation = remember { syntaxHighlight("php.ini") },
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
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset php.ini?") },
            text = { Text("This replaces php.ini with LaraDroid's safe defaults (including OPcache and temp folder settings).") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    val defaults = onReset()
                    text = defaults
                    savedText = defaults
                    notice = "Reset to defaults."
                }) { Text("Reset") }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun PhpVersionsDialog(
    versions: List<PhpVersionInfo>,
    onSelect: (String) -> Unit,
    onDelete: (String) -> Unit,
    onImportArchive: (Uri, String?) -> Unit,
    onInstallFromUrl: (String, String?) -> Unit,
    onDismiss: () -> Unit
) {
    var labelInput by remember { mutableStateOf("") }
    var urlInput by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<PhpVersionInfo?>(null) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onImportArchive(uri, labelInput.trim().ifEmpty { null })
            labelInput = ""
        }
    }

    val validUrl = urlInput.trim().let { it.startsWith("https://") || it.startsWith("http://") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("PHP versions") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Installed versions", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                if (versions.isEmpty()) {
                    Text(
                        "No PHP version is installed yet. Install the default Termux runtime or add a package below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    versions.forEach { ver ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { if (!ver.active) onSelect(ver.id) }
                                .padding(vertical = 4.dp)
                        ) {
                            RadioButton(
                                selected = ver.active,
                                onClick = { if (!ver.active) onSelect(ver.id) }
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    ver.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (ver.active) FontWeight.SemiBold else FontWeight.Normal
                                )
                                Text(
                                    if (ver.active) "${ver.source.label} · Active" else ver.source.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (ver.source != PhpVersionSource.TERMUX) {
                                IconButton(onClick = { deleteTarget = ver }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Remove ${ver.label}",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))

                Text("Add PHP version", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Termux's main repo only hosts the latest rolling PHP package. Add another Android/Termux-compatible PHP version from a local file or custom URL.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = labelInput,
                    onValueChange = { labelInput = it },
                    label = { Text("Version label (optional)") },
                    placeholder = { Text("e.g. PHP 8.3") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { filePicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import .deb / .tar.gz / .tar.xz")
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("Package or Termux repo URL") },
                    placeholder = { Text("https://…/php_8.3.deb") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        val url = urlInput.trim()
                        val label = labelInput.trim().ifEmpty { null }
                        urlInput = ""
                        labelInput = ""
                        onInstallFromUrl(url, label)
                    },
                    enabled = validUrl,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Download & install")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Remove ${target.label}?") },
            text = { Text("This deletes the imported PHP files from app storage.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    onDelete(target.id)
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun PhpExtensionsDialog(
    extensions: List<PhpExtensionInfo>,
    onInstall: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("PHP extensions") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Extensions come from the Termux PHP packages and load with the PHP runtime. Restart running PHP sites after you install one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                extensions.forEach { ext ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                ext.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                ext.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                ext.packageName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (ext.installed) {
                            Surface(color = Color(0xFFDCFCE7), shape = RoundedCornerShape(999.dp)) {
                                Text(
                                    "Installed",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    color = Color(0xFF166534),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        } else {
                            OutlinedButton(onClick = { onInstall(ext.packageName) }) {
                                Text("Install")
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}
