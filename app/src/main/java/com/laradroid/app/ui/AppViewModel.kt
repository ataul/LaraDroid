package com.laradroid.app.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.laradroid.app.ftp.FtpManager
import com.laradroid.app.git.GitManager
import com.laradroid.app.model.LaravelOptions
import com.laradroid.app.model.PhpExtensionInfo
import com.laradroid.app.model.PhpVersionInfo
import com.laradroid.app.model.RuntimeInfo
import com.laradroid.app.model.RuntimeType
import com.laradroid.app.model.Site
import com.laradroid.app.model.SiteStore
import com.laradroid.app.model.SiteType
import com.laradroid.app.runtime.DbServiceState
import com.laradroid.app.runtime.DbServices
import com.laradroid.app.runtime.RuntimeManager
import com.laradroid.app.site.ProjectCreator
import com.laradroid.app.site.ServerManager
import com.laradroid.app.site.ServerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files

data class BusyState(
    val title: String,
    val message: String,
    val progress: Int? = null
)

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val rt = RuntimeManager(app)
    private val server = ServerManager(rt)
    val db = DbServices(rt)
    private val git = GitManager(app, rt)
    val ftp = FtpManager(app, rt.log)
    private val store = SiteStore(File(app.filesDir, "sites.json"))

    private val _sites = MutableStateFlow<List<Site>>(emptyList())
    val sites: StateFlow<List<Site>> = _sites.asStateFlow()

    private val _runtimes = MutableStateFlow<Map<RuntimeType, RuntimeInfo>>(emptyMap())
    val runtimes: StateFlow<Map<RuntimeType, RuntimeInfo>> = _runtimes.asStateFlow()

    private val _phpVersions = MutableStateFlow<List<PhpVersionInfo>>(emptyList())
    val phpVersions: StateFlow<List<PhpVersionInfo>> = _phpVersions.asStateFlow()

    private val _phpExtensions = MutableStateFlow<List<PhpExtensionInfo>>(emptyList())
    val phpExtensions: StateFlow<List<PhpExtensionInfo>> = _phpExtensions.asStateFlow()

    private val _busy = MutableStateFlow<BusyState?>(null)
    val busy: StateFlow<BusyState?> = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _logText = MutableStateFlow("")
    val logText: StateFlow<String> = _logText.asStateFlow()

    val runtime: RuntimeManager get() = rt

    val logPath: String get() = rt.log.path()

    val phpIniPath: String get() = rt.phpIni.absolutePath

    val gitToken: String get() = git.token()

    fun gitRemote(site: Site): String = git.remoteUrl(site)

    fun isGitSite(site: Site): Boolean = git.isGitRepo(site)

    suspend fun githubRepos(token: String): List<com.laradroid.app.git.GitHubRepo> = git.listRepos(token)

    suspend fun gitCommits(site: Site): List<com.laradroid.app.git.GitCommit> = git.recentCommits(site)

    suspend fun gitCommitFiles(site: Site, hash: String): List<String> = git.changedFiles(site, hash)

    suspend fun gitModifiedFiles(site: Site): List<String> = git.modifiedFiles(site)

    val serverStates: StateFlow<Map<String, ServerState>> = server.states

    val dbStates: StateFlow<Map<RuntimeType, DbServiceState>> = db.states

    init {
        _sites.value = store.load()
        refreshRuntimes()
        viewModelScope.launch(Dispatchers.IO) {
            rt.ensureShellFix()
            rt.ensurePhpIni()
        }
    }

    fun refreshRuntimes() {
        _runtimes.value = RuntimeType.entries.associateWith { rt.info(it) }
        _phpVersions.value = rt.listPhpVersions()
        _phpExtensions.value = rt.listPhpExtensions()
        db.refresh()
    }

    fun clearMessage() {
        _message.value = null
    }

    fun dismissError() {
        _error.value = null
    }

    fun refreshLog() {
        _logText.value = rt.log.read()
    }

    fun clearLog() {
        rt.log.clear()
        refreshLog()
    }

    fun readPhpIni(): String = rt.readPhpIni()

    fun savePhpIni(content: String) {
        try {
            rt.savePhpIni(content)
            _message.value = "Saved php.ini. Restart running PHP sites to apply."
        } catch (e: Exception) {
            _error.value = "Could not save php.ini.\n\n${e.message ?: e}"
        }
    }

    fun resetPhpIni(): String {
        return try {
            val content = rt.resetPhpIni()
            _message.value = "Reset php.ini to defaults"
            content
        } catch (e: Exception) {
            _error.value = "Could not reset php.ini.\n\n${e.message ?: e}"
            rt.defaultPhpIniContent()
        }
    }

    fun selectPhpVersion(id: String) {
        try {
            val selected = rt.selectPhpVersion(id)
            refreshRuntimes()
            val runningPhp = _sites.value.any { site ->
                site.type == SiteType.LARAVEL_PHP && server.states.value[site.id]?.running == true
            }
            _message.value = if (runningPhp) {
                "Active PHP set to ${selected.label}. Restart running PHP sites to use it."
            } else {
                "Active PHP set to ${selected.label}"
            }
        } catch (e: Exception) {
            _error.value = "Could not switch PHP version.\n\n${e.message ?: e}"
        }
    }

    fun deletePhpVersion(id: String) {
        try {
            rt.deletePhpVersion(id)
            refreshRuntimes()
            _message.value = "Removed PHP version"
        } catch (e: Exception) {
            _error.value = "Could not remove PHP version.\n\n${e.message ?: e}"
        }
    }

    fun importPhpArchive(uri: Uri, label: String?) {
        if (_busy.value != null) return
        viewModelScope.launch {
            var failure: String? = null
            try {
                val app = getApplication<Application>()
                val fileName = queryDisplayName(app, uri) ?: "php-package.deb"
                _busy.value = BusyState("Importing PHP version", "Opening $fileName…")
                val input = app.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Could not open selected file.")
                val installed = rt.installPhpFromStream(input, fileName, label) { msg, pct ->
                    _busy.value = BusyState("Importing PHP version", msg, pct)
                }
                _message.value = "Installed and selected ${installed.label}"
            } catch (e: Exception) {
                val details = e.message ?: e.toString()
                rt.log.append("install:php", "FAILED to import PHP archive: $details")
                failure = "Could not import PHP package.\n\n$details"
            } finally {
                _busy.value = null
                refreshRuntimes()
                failure?.let { _error.value = it }
            }
        }
    }

    fun installPhpFromUrl(url: String, label: String?) {
        if (_busy.value != null) return
        viewModelScope.launch {
            var failure: String? = null
            try {
                _busy.value = BusyState("Installing PHP version", "Preparing download…")
                val installed = rt.installPhpFromUrl(url, label) { msg, pct ->
                    _busy.value = BusyState("Installing PHP version", msg, pct)
                }
                _message.value = "Installed and selected ${installed.label}"
            } catch (e: Exception) {
                val details = e.message ?: e.toString()
                rt.log.append("install:php", "FAILED to install PHP from URL: $details")
                failure = "Could not install PHP from URL.\n\n$details"
            } finally {
                _busy.value = null
                refreshRuntimes()
                failure?.let { _error.value = it }
            }
        }
    }

    private fun queryDisplayName(app: Application, uri: Uri): String? {
        return runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    fun installPhpExtension(packageName: String) {
        if (_busy.value != null) return
        viewModelScope.launch {
            var failure: String? = null
            try {
                _busy.value = BusyState("Installing PHP extension", "Preparing…")
                rt.installPhpExtension(packageName) { msg, pct ->
                    _busy.value = BusyState("Installing PHP extension", msg, pct)
                }
                _message.value = "PHP extension installed. Restart running PHP sites to load it."
            } catch (e: Exception) {
                val details = e.message ?: e.toString()
                rt.log.append("install:php", "FAILED to install extension $packageName: $details")
                failure = "Could not install the PHP extension.\n\n$details"
            } finally {
                _busy.value = null
                refreshRuntimes()
                failure?.let { _error.value = it }
            }
        }
    }

    fun installRuntime(type: RuntimeType) {
        if (_busy.value != null) return
        viewModelScope.launch {
            var failure: String? = null
            try {
                _busy.value = BusyState("Installing ${type.label} runtime", "Preparing…")
                rt.install(type) { msg, pct ->
                    _busy.value = BusyState("Installing ${type.label} runtime", msg, pct)
                }
                _message.value = "${type.label} runtime installed"
            } catch (e: Exception) {
                val details = e.message ?: e.toString()
                rt.log.append("install:${type.key}", "FAILED: $details")
                failure = "Could not install the ${type.label} runtime.\n\n$details"
            } finally {
                _busy.value = null
                refreshRuntimes()
                failure?.let { _error.value = it }
            }
        }
    }

    fun createSite(
        name: String,
        type: SiteType,
        cloneUrl: String = "",
        cloneToken: String = "",
        laravelOptions: LaravelOptions = LaravelOptions()
    ) {
        if (_busy.value != null) return
        val slug = name.trim().lowercase()
        if (!slug.matches(Regex("[a-z][a-z0-9-]{1,30}"))) {
            _message.value = "Use 2-31 characters: letters, digits or dashes. Start with a letter."
            return
        }
        if (_sites.value.any { it.name == slug }) {
            _message.value = "A site named '$slug' already exists"
            return
        }
        val cloning = cloneUrl.isNotBlank()
        if (cloning) git.saveToken(cloneToken)
        val runtime = type.runtime
        viewModelScope.launch {
            var site: Site? = null
            var failure: String? = null
            suspend fun ensureRuntime() {
                if (!rt.info(runtime).installed) {
                    _busy.value = BusyState("Installing ${runtime.label} runtime", "Preparing…")
                    rt.install(runtime) { msg, pct ->
                        _busy.value = BusyState("Installing ${runtime.label} runtime", msg, pct)
                    }
                    refreshRuntimes()
                }
            }
            try {
                rt.ensureShellFix()
                val port = nextPort()
                val newSite = Site(
                    id = slug,
                    name = slug,
                    type = type,
                    dir = File(rt.sitesDir, slug).absolutePath,
                    port = port,
                    createdAt = System.currentTimeMillis()
                )
                site = newSite
                if (cloning) {
                    _busy.value = BusyState("Cloning into '$slug'", "Preparing…")
                    git.clone(newSite, cloneUrl) { msg, pct ->
                        _busy.value = BusyState("Cloning into '$slug'", msg, pct)
                    }
                    ensureRuntime()
                } else {
                    ensureRuntime()
                    if (type == SiteType.GO || type == SiteType.RUST) {
                        if (!rt.info(RuntimeType.NODE).installed) {
                            _busy.value = BusyState("Installing Node.js runtime", "Preparing…")
                            rt.install(RuntimeType.NODE) { msg, pct ->
                                _busy.value = BusyState("Installing Node.js runtime", msg, pct)
                            }
                            refreshRuntimes()
                        }
                    }
                    _busy.value = BusyState("Creating ${type.label} site", "Preparing project…")
                    ProjectCreator(getApplication(), rt).create(newSite, laravelOptions) { message, progress ->
                        _busy.value = BusyState("Creating ${type.label} site", message.take(180), progress)
                    }
                }
                val updated = _sites.value + newSite
                _sites.value = updated
                store.save(updated)
                _message.value = if (cloning) "Cloned '${newSite.name}' from GitHub" else "Site '${newSite.name}' created"
            } catch (e: Exception) {
                site?.let { runCatching { File(it.dir).deleteRecursively() } }
                val details = e.message ?: e.toString()
                rt.log.append("create:${type.key}", "FAILED to create site '$slug':\n$details")
                failure = if (cloning) {
                    "Could not clone the repository into site '$slug'.\n\n$details"
                } else {
                    "Could not create the ${type.label} site '$slug'.\n\n$details"
                }
            } finally {
                _busy.value = null
                refreshRuntimes()
                failure?.let { _error.value = it }
            }
        }
    }

    fun pushSite(site: Site, url: String, token: String, files: List<String>, message: String) {
        if (_busy.value != null) return
        git.saveToken(token)
        viewModelScope.launch {
            var failure: String? = null
            var ok: String? = null
            try {
                _busy.value = BusyState("Pushing ${site.name}", "Preparing…")
                git.push(site, url, files, message) { msg, pct ->
                    _busy.value = BusyState("Pushing ${site.name}", msg, pct)
                }
                ok = "Pushed '${site.name}' to GitHub"
            } catch (e: Exception) {
                val details = e.message ?: e.toString()
                rt.log.append("git", "FAILED to push '${site.name}':\n$details")
                failure = "Could not push site '${site.name}'.\n\n$details"
            } finally {
                _busy.value = null
                failure?.let { _error.value = it } ?: ok?.let { _message.value = it }
            }
        }
    }

    fun pullSite(site: Site, url: String, token: String) {
        if (_busy.value != null) return
        git.saveToken(token)
        viewModelScope.launch {
            var failure: String? = null
            var ok: String? = null
            try {
                _busy.value = BusyState("Pulling ${site.name}", "Preparing…")
                git.pull(site, url) { msg, pct ->
                    _busy.value = BusyState("Pulling ${site.name}", msg, pct)
                }
                ok = "Pulled '${site.name}' from GitHub"
            } catch (e: Exception) {
                val details = e.message ?: e.toString()
                rt.log.append("git", "FAILED to pull '${site.name}':\n$details")
                failure = "Could not pull site '${site.name}'.\n\n$details"
            } finally {
                _busy.value = null
                failure?.let { _error.value = it } ?: ok?.let { _message.value = it }
            }
        }
    }

    fun deleteSite(site: Site) {
        server.stop(site.id)
        val remaining = _sites.value.filter { it.id != site.id }
        _sites.value = remaining
        store.save(remaining)
        runCatching { File(site.dir).deleteRecursively() }
    }

    fun startSite(site: Site) = server.start(viewModelScope, site)

    fun startDbService(type: RuntimeType) {
        if (_busy.value != null) return
        viewModelScope.launch {
            var failure: String? = null
            var ok: String? = null
            try {
                _busy.value = BusyState("Starting ${type.label}", "Starting ${type.label}…")
                db.start(type) { msg -> _busy.value = BusyState("Starting ${type.label}", msg) }
                ok = "${type.label} started"
            } catch (e: Exception) {
                val details = e.message ?: e.toString()
                rt.log.append("db:${type.key}", "FAILED to start: $details")
                failure = "Could not start ${type.label}.\n\n$details"
            } finally {
                _busy.value = null
                failure?.let { _error.value = it } ?: ok?.let { _message.value = it }
            }
        }
    }

    fun stopDbService(type: RuntimeType) {
        if (_busy.value != null) return
        viewModelScope.launch {
            var failure: String? = null
            var ok: String? = null
            try {
                _busy.value = BusyState("Stopping ${type.label}", "Stopping ${type.label}…")
                db.stop(type)
                ok = "${type.label} stopped"
            } catch (e: Exception) {
                val details = e.message ?: e.toString()
                rt.log.append("db:${type.key}", "FAILED to stop: $details")
                failure = "Could not stop ${type.label}.\n\n$details"
            } finally {
                _busy.value = null
                failure?.let { _error.value = it } ?: ok?.let { _message.value = it }
            }
        }
    }

    fun uninstallRuntime(type: RuntimeType) {
        if (_busy.value != null) return
        viewModelScope.launch {
            var failure: String? = null
            var ok: String? = null
            try {
                _busy.value = BusyState("Uninstalling ${type.label}", "Removing ${type.label}…")
                if (type == RuntimeType.MARIADB || type == RuntimeType.POSTGRESQL) {
                    runCatching { db.stop(type) }
                }
                rt.uninstall(type)
                ok = "${type.label} runtime uninstalled"
            } catch (e: Exception) {
                val details = e.message ?: e.toString()
                rt.log.append("uninstall:${type.key}", "FAILED: $details")
                failure = "Could not uninstall the ${type.label} runtime.\n\n$details"
            } finally {
                _busy.value = null
                refreshRuntimes()
                failure?.let { _error.value = it } ?: ok?.let { _message.value = it }
            }
        }
    }

    fun setDbRootPassword(type: RuntimeType, password: String) {
        if (_busy.value != null) return
        viewModelScope.launch {
            var failure: String? = null
            var ok: String? = null
            try {
                _busy.value = BusyState("Setting root password", "Setting ${type.label} root password…")
                db.setRootPassword(type, password)
                ok = "${type.label} root password changed. Update DB_PASSWORD in your .env files."
            } catch (e: Exception) {
                val details = e.message ?: e.toString()
                rt.log.append("db:${type.key}", "FAILED to set root password: $details")
                failure = "Could not set the ${type.label} root password.\n\n$details"
            } finally {
                _busy.value = null
                failure?.let { _error.value = it } ?: ok?.let { _message.value = it }
            }
        }
    }

    private fun runSiteTask(
        site: Site,
        title: String,
        command: List<String>,
        successMessage: String,
        extraEnv: Map<String, String> = emptyMap(),
        prepare: (() -> Unit)? = null
    ) {
        if (_busy.value != null) return
        viewModelScope.launch {
            var failure: String? = null
            var ok: String? = null
            val tail = ArrayDeque<String>()
            try {
                _busy.value = BusyState(title, "Starting…")
                val code = withContext(Dispatchers.IO) {
                    runCatching { prepare?.invoke() }
                    rt.runCommand(
                        command = command,
                        cwd = File(site.dir),
                        extraEnv = mapOf("COMPOSER_PROCESS_TIMEOUT" to "1200") + extraEnv,
                        onLine = { line ->
                            val clean = line.trimEnd()
                            rt.log.append("task:${site.name}", clean)
                            synchronized(tail) {
                                tail.addLast(clean)
                                if (tail.size > 80) tail.removeFirst()
                            }
                            val last = clean.trim().take(180)
                            if (last.isNotEmpty()) _busy.value = BusyState(title, last)
                        }
                    )
                }
                if (code != 0) {
                    val details = synchronized(tail) { tail.joinToString("\n") }
                    failure = "Could not run $title for '${site.name}'. Exit $code.\n\n$details"
                } else {
                    ok = successMessage
                }
            } catch (e: Exception) {
                val details = e.message ?: e.toString()
                rt.log.append("task:${site.name}", "FAILED $title: $details")
                failure = "Could not run $title for '${site.name}'.\n\n$details"
            } finally {
                _busy.value = null
                failure?.let { _error.value = it } ?: ok?.let { _message.value = it }
            }
        }
    }

    fun composerInstall(site: Site) {
        if (site.type != SiteType.LARAVEL_PHP) return
        if (!rt.composerPhar.isFile) {
            _error.value = "Composer is not ready. Install or reinstall the PHP runtime on the Runtimes tab first."
            return
        }
        runSiteTask(
            site,
            "Composer install",
            listOf(
                rt.phpBin.absolutePath,
                rt.composerPhar.absolutePath,
                "install",
                "--no-interaction",
                "--no-progress"
            ),
            "Composer install finished for '${site.name}'"
        )
    }

    fun runMigrations(site: Site) {
        if (site.type != SiteType.LARAVEL_PHP) return
        runSiteTask(
            site,
            "Run Migration",
            listOf(rt.phpBin.absolutePath, "artisan", "migrate", "--force"),
            "Migrations finished for '${site.name}'"
        )
    }

    fun runSeeder(site: Site) {
        if (site.type != SiteType.LARAVEL_PHP) return
        runSiteTask(
            site,
            "Run Seeder",
            listOf(rt.phpBin.absolutePath, "artisan", "db:seed", "--force"),
            "Seeder finished for '${site.name}'"
        )
    }

    fun clearCache(site: Site) {
        if (site.type != SiteType.LARAVEL_PHP) return
        runSiteTask(
            site,
            "Clear cache",
            listOf(rt.phpBin.absolutePath, "artisan", "optimize:clear"),
            "Cache cleared for '${site.name}'"
        )
    }

    /**
     * npm is a Node script with a Termux shebang, so Android cannot exec it
     * directly. Run it with the node binary instead.
     */
    /** npm runs package scripts with /bin/sh, which Android does not have. Use the Android shell. */
    private val npmEnv = mapOf(
        "npm_config_script_shell" to "/system/bin/sh",
        "SHELL" to "/system/bin/sh"
    )

    private fun npmCommand(): List<String>? {
        val node = File(rt.prefix, "bin/node")
        if (!node.isFile) return null
        val binNpm = File(rt.prefix, "bin/npm")
        val candidates = mutableListOf<File>()
        if (binNpm.exists()) {
            runCatching {
                if (Files.isSymbolicLink(binNpm.toPath())) {
                    val target = Files.readSymbolicLink(binNpm.toPath()).toString()
                    candidates += if (target.startsWith("/")) File(target)
                    else File(binNpm.parentFile, target)
                }
            }
            if (binNpm.isFile) candidates += binNpm
        }
        candidates += File(rt.prefix, "lib/node_modules/npm/bin/npm-cli.js")
        val script = candidates.firstOrNull { it.isFile && it.canRead() } ?: return null
        return listOf(node.absolutePath, script.absolutePath)
    }

    fun npmInstall(site: Site) {
        if (site.type != SiteType.LARAVEL_PHP && site.type != SiteType.GO && site.type != SiteType.RUST) return
        val npm = npmCommand()
        if (npm == null) {
            _error.value = "npm is not ready. Install the Node.js + npm runtime on the Runtimes tab first."
            return
        }
        runSiteTask(
            site,
            "NPM Install",
            npm + listOf("install", "--no-audit", "--no-fund"),
            "NPM install finished for '${site.name}'",
            npmEnv
        )
    }

    fun npmBuild(site: Site) {
        if (site.type != SiteType.LARAVEL_PHP && site.type != SiteType.GO && site.type != SiteType.RUST) return
        val npm = npmCommand()
        if (npm == null) {
            _error.value = "npm is not ready. Install the Node.js + npm runtime on the Runtimes tab first."
            return
        }
        runSiteTask(
            site,
            "NPM Build",
            npm + listOf("run", "build"),
            "NPM build finished for '${site.name}'",
            npmEnv,
            prepare = { fixNodeBinShebangs(File(site.dir, "node_modules/.bin"), File(npm.first())) }
        )
    }

    /**
     * Tools in node_modules/.bin have shebangs like #!/usr/bin/env node or
     * #!/bin/sh. Those paths do not exist on Android. Point them at the app's
     * node binary and at /system/bin/sh.
     */
    private fun fixNodeBinShebangs(binDir: File, node: File) {
        val entries = binDir.listFiles() ?: return
        for (entry in entries) {
            runCatching {
                if (!entry.exists()) return@runCatching
                val target = if (Files.isSymbolicLink(entry.toPath())) {
                    entry.toPath().toRealPath().toFile()
                } else entry
                if (!target.isFile) return@runCatching
                val head = target.inputStream().use { input ->
                    val buf = ByteArray(128)
                    val n = input.read(buf)
                    if (n <= 0) "" else String(buf, 0, n, Charsets.US_ASCII)
                }
                if (!head.startsWith("#!")) return@runCatching
                val line = head.substringBefore('\n')
                val newLine = when {
                    line.contains("env node") || line.endsWith("/node") -> "#!${node.absolutePath}"
                    line.endsWith("/sh") || line.contains("env sh") || line.endsWith("/bash") ->
                        "#!/system/bin/sh"
                    else -> return@runCatching
                }
                if (newLine == line) return@runCatching
                val text = target.readText()
                target.writeText(newLine + "\n" + text.substringAfter('\n', ""))
                target.setExecutable(true, false)
            }
        }
    }

    fun stopSite(site: Site) = server.stop(site.id)

    private fun nextPort(): Int = (_sites.value.maxOfOrNull { it.port } ?: 7999) + 1

    override fun onCleared() {
        server.stopAll()
        super.onCleared()
    }
}
