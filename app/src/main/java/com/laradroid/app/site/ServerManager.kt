package com.laradroid.app.site

import com.laradroid.app.model.Site
import com.laradroid.app.model.SiteType
import com.laradroid.app.runtime.Processes
import com.laradroid.app.runtime.RuntimeManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

data class ServerState(
    val starting: Boolean = false,
    val running: Boolean = false,
    val error: String? = null,
    val logs: List<String> = emptyList()
)

/**
 * Builds (if needed) and runs a site's web server on 127.0.0.1.
 */
class ServerManager(private val rt: RuntimeManager) {

    private val _states = MutableStateFlow<Map<String, ServerState>>(emptyMap())
    val states: StateFlow<Map<String, ServerState>> = _states.asStateFlow()

    private val processes = ConcurrentHashMap<String, Process>()
    private val jobs = ConcurrentHashMap<String, Job>()

    private fun setState(id: String, transform: (ServerState) -> ServerState) {
        _states.value = _states.value + (id to transform(_states.value[id] ?: ServerState()))
    }

    fun start(scope: CoroutineScope, site: Site) {
        if (processes.containsKey(site.id) || jobs.containsKey(site.id)) return
        val logs = mutableListOf<String>()

        fun log(line: String) {
            val clean = line.trimEnd()
            if (clean.isBlank()) return
            val snapshot = synchronized(logs) {
                logs.add(clean)
                while (logs.size > 150) logs.removeAt(0)
                logs.toList()
            }
            setState(site.id) { it.copy(logs = snapshot) }
        }

        setState(site.id) { ServerState(starting = true) }

        val job = scope.launch(Dispatchers.IO) {
            try {
                val dir = File(site.dir)
                if (!dir.isDirectory) throw IllegalStateException("Project folder is missing")

                val env = mapOf(
                    "PORT" to site.port.toString(),
                    "ADDR" to "127.0.0.1:${site.port}",
                    "SERVER_HOST" to "127.0.0.1",
                    "SERVER_PORT" to site.port.toString(),
                    "APP_URL" to site.url
                )
                val command: List<String> = when (site.type) {
                    SiteType.LARAVEL_PHP -> {
                        rt.ensurePhpIni()
                        listOf(
                            rt.phpBin.absolutePath,
                            "artisan", "serve",
                            "--host=127.0.0.1",
                            "--port=${site.port}",
                            "--no-reload"
                        )
                    }

                    SiteType.GO -> {
                        rt.ensureAndroidToolSymlinks()
                        log("Building Go app…")
                        val code = rt.runCommand(
                            listOf(File(rt.prefix, "bin/go").absolutePath, "build", "-o", "bin/server", "."),
                            dir, extraEnv = env, onLine = ::log
                        )
                        if (code != 0) throw RuntimeException("go build failed (exit $code)")
                        listOf(
                            File(dir, "bin/server").absolutePath,
                            "serve",
                            "--host", "127.0.0.1",
                            "--port", site.port.toString()
                        )
                    }

                    SiteType.RUST -> {
                        rt.ensureAndroidToolSymlinks()
                        log("Building Rust app… (the first build can take a few minutes)")
                        val code = rt.runCommand(
                            listOf(File(rt.prefix, "bin/cargo").absolutePath, "build", "--release"),
                            dir, extraEnv = env, onLine = ::log
                        )
                        if (code != 0) throw RuntimeException("cargo build failed (exit $code)")
                        val binName = site.name
                        val bin = File(dir, "target/release/$binName")
                        if (!bin.exists()) throw RuntimeException("Built binary not found: $binName")
                        listOf(
                            bin.absolutePath,
                            "serve",
                            "--host", "127.0.0.1",
                            "--port", site.port.toString()
                        )
                    }
                }

                ensureActive()
                log("Starting server on ${site.url} …")
                val pb = ProcessBuilder(command)
                    .directory(dir)
                    .redirectErrorStream(true)
                pb.environment().putAll(rt.env(env))
                val process = pb.start()
                processes[site.id] = process

                launch(Dispatchers.IO) {
                    try {
                        process.inputStream.bufferedReader().use { reader ->
                            reader.forEachLine { log(it) }
                        }
                    } catch (e: Exception) {
                        // Stream closed.
                    }
                }

                val deadline = System.currentTimeMillis() + 120_000
                var ready = false
                while (System.currentTimeMillis() < deadline) {
                    if (portOpen(site.port)) {
                        ready = true
                        break
                    }
                    if (!process.isAlive) break
                    delay(300)
                }

                if (ready) {
                    setState(site.id) { it.copy(starting = false, running = true, error = null) }
                } else if (process.isAlive) {
                    // Still alive after the wait; assume it is up.
                    setState(site.id) { it.copy(starting = false, running = true) }
                } else {
                    processes.remove(site.id)
                    process.destroy()
                    val tail = synchronized(logs) { logs.takeLast(8).joinToString("\n") }
                    setState(site.id) {
                        it.copy(starting = false, running = false, error = "Server exited\n$tail")
                    }
                }
            } catch (e: CancellationException) {
                processes.remove(site.id)?.let { Processes.killTree(it) }
                setState(site.id) { ServerState(logs = it.logs) }
                throw e
            } catch (e: Exception) {
                processes.remove(site.id)?.let { Processes.killTree(it) }
                setState(site.id) {
                    it.copy(starting = false, running = false, error = e.message ?: "Failed to start")
                }
            }
        }
        jobs[site.id] = job
        job.invokeOnCompletion { jobs.remove(site.id, job) }
    }

    fun stop(siteId: String) {
        jobs.remove(siteId)?.cancel()
        processes.remove(siteId)?.let { Processes.killTree(it) }
        setState(siteId) { ServerState(logs = it.logs) }
    }

    fun stopAll() {
        jobs.keys.toList().forEach { stop(it) }
    }

    private fun portOpen(port: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", port), 400)
                true
            }
        } catch (e: Exception) {
            false
        }
    }
}
