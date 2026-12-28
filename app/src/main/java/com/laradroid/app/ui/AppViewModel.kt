package com.laradroid.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.laradroid.app.git.GitManager
import com.laradroid.app.model.RuntimeInfo
import com.laradroid.app.model.RuntimeType
import com.laradroid.app.model.Site
import com.laradroid.app.model.SiteStore
import com.laradroid.app.model.SiteType
import com.laradroid.app.runtime.RuntimeManager
import com.laradroid.app.site.ProjectCreator
import com.laradroid.app.site.ServerManager
import com.laradroid.app.site.ServerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

data class BusyState(
    val title: String,
    val message: String,
    val progress: Int? = null
)

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val rt = RuntimeManager(app)
    private val server = ServerManager(rt)
    private val git = GitManager(app, rt)
    private val store = SiteStore(File(app.filesDir, "sites.json"))

    private val _sites = MutableStateFlow<List<Site>>(emptyList())
    val sites: StateFlow<List<Site>> = _sites.asStateFlow()

    private val _runtimes = MutableStateFlow<Map<RuntimeType, RuntimeInfo>>(emptyMap())
    val runtimes: StateFlow<Map<RuntimeType, RuntimeInfo>> = _runtimes.asStateFlow()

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

    val gitToken: String get() = git.token()

    fun gitRemote(site: Site): String = git.remoteUrl(site)

    val serverStates: StateFlow<Map<String, ServerState>> = server.states

    init {
        _sites.value = store.load()
        refreshRuntimes()
        viewModelScope.launch(Dispatchers.IO) { rt.ensureShellFix() }
    }

    fun refreshRuntimes() {
        _runtimes.value = RuntimeType.entries.associateWith { rt.info(it) }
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

    fun createSite(name: String, type: SiteType, cloneUrl: String = "", cloneToken: String = "") {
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
                    if (type == SiteType.LARAVEL_PHP) ensureRuntime()
                    _busy.value = BusyState("Creating ${type.label} site", "Preparing project…")
                    ProjectCreator(getApplication(), rt).create(newSite) { line ->
                        _busy.value = BusyState("Creating ${type.label} site", line.takeLast(180))
                    }
                    ensureRuntime()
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

    fun pushSite(site: Site, url: String, token: String) {
        if (_busy.value != null) return
        git.saveToken(token)
        viewModelScope.launch {
            var failure: String? = null
            var ok: String? = null
            try {
                _busy.value = BusyState("Pushing ${site.name}", "Preparing…")
                git.push(site, url) { msg, pct ->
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

    fun stopSite(site: Site) = server.stop(site.id)

    private fun nextPort(): Int = (_sites.value.maxOfOrNull { it.port } ?: 7999) + 1

    override fun onCleared() {
        server.stopAll()
        super.onCleared()
    }
}
