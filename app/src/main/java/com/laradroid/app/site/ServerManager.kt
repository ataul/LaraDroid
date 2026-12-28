package com.laradroid.app.site

import android.os.Process as AndroidProcess
import com.laradroid.app.model.Site
import com.laradroid.app.model.SiteType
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

                val env = mapOf("PORT" to site.port.toString(), "ADDR" to "127.0.0.1:${site.port}")
                val command: List<String> = when (site.type) {
                    SiteType.LARAVEL_PHP -> listOf(
                        File(rt.prefix, "bin/php").absolutePath,
                        "artisan", "serve",
                        "--host=127.0.0.1",
                        "--port=${site.port}"
                    )

                    SiteType.GO -> {
                        log("Building Go app…")
                        val code = rt.runCommand(
                            listOf(File(rt.prefix, "bin/go").absolutePath, "build", "-o", "bin/server", "."),
                            dir, extraEnv = env, onLine = ::log
                        )
                        if (code != 0) throw RuntimeException("go build failed (exit $code)")
                        listOf(File(dir, "bin/server").absolutePath)
                    }

                    SiteType.RUST -> {
                        log("Building Rust app… (the first build can take a few minutes)")
                        val code = rt.runCommand(
                            listOf(File(rt.prefix, "bin/cargo").absolutePath, "build", "--release"),
                            dir, extraEnv = env, onLine = ::log
                        )
                        if (code != 0) throw RuntimeException("cargo build failed (exit $code)")
                        val binName = site.name.replace('-', '_')
                        val bin = File(dir, "target/release/$binName")
                        if (!bin.exists()) throw RuntimeException("Built binary not found: $binName")
                        listOf(bin.absolutePath)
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
                processes.remove(site.id)?.let { killTree(it) }
                setState(site.id) { ServerState(logs = it.logs) }
                throw e
            } catch (e: Exception) {
                processes.remove(site.id)?.let { killTree(it) }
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
        processes.remove(siteId)?.let { killTree(it) }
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

    private fun pidOf(process: Process): Int {
        try {
            val method = process.javaClass.getMethod("pid")
            return (method.invoke(process) as Number).toInt()
        } catch (e: Throwable) {
            // Fall through to parsing the process description.
        }
        val match = Regex("pid=(\\d+)").find(process.toString())
        return match?.groupValues?.get(1)?.toIntOrNull() ?: -1
    }

    private fun killTree(process: Process) {
        try {
            val pid = pidOf(process)
            if (pid <= 0) {
                process.destroy()
                return
            }
            val children = childPids()
            val toKill = mutableListOf<Int>()
            fun collect(parent: Int) {
                children[parent]?.forEach { child ->
                    collect(child)
                    toKill.add(child)
                }
            }
            collect(pid)
            toKill.add(pid)
            for (id in toKill) {
                try {
                    AndroidProcess.sendSignal(id, 15)
                } catch (e: Throwable) {
                }
            }
            Thread.sleep(150)
            for (id in toKill.reversed()) {
                try {
                    AndroidProcess.sendSignal(id, 9)
                } catch (e: Throwable) {
                }
            }
        } catch (e: Throwable) {
            // Fall back to a plain destroy below.
        }
        process.destroy()
    }

    /** Reads parent/child relations from /proc. */
    private fun childPids(): Map<Int, List<Int>> {
        val result = HashMap<Int, MutableList<Int>>()
        val proc = File("/proc")
        val dirs = proc.listFiles() ?: return result
        for (dir in dirs) {
            val pid = dir.name.toIntOrNull() ?: continue
            try {
                val stat = File(dir, "stat").readText()
                val close = stat.lastIndexOf(')')
                if (close < 0) continue
                val rest = stat.substring(close + 1).trim().split(' ')
                val ppid = rest.getOrNull(1)?.toIntOrNull() ?: continue
                result.getOrPut(ppid) { mutableListOf() }.add(pid)
            } catch (e: Exception) {
                // Process vanished while reading.
            }
        }
        return result
    }
}
