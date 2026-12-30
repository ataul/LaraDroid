package com.laradroid.app.runtime

import android.os.Process as AndroidProcess
import com.laradroid.app.database.DbConfig
import com.laradroid.app.database.DbEngine
import com.laradroid.app.model.RuntimeType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class DbServiceState(
    val running: Boolean = false,
    val error: String? = null
)

/** Starts, stops and sets the root password for the MariaDB and PostgreSQL servers. */
class DbServices(private val rt: RuntimeManager) {

    private val _states = MutableStateFlow<Map<RuntimeType, DbServiceState>>(emptyMap())
    val states: StateFlow<Map<RuntimeType, DbServiceState>> = _states.asStateFlow()

    private val processes = ConcurrentHashMap<RuntimeType, Process>()

    val mariaSocket: File get() = File(rt.tmp, "mysqld.sock")
    private val pgSocketDir: File get() = File(rt.tmp, "pg-socket")

    private fun isSupported(type: RuntimeType) =
        type == RuntimeType.MARIADB || type == RuntimeType.POSTGRESQL

    private fun portOf(type: RuntimeType): Int = when (type) {
        RuntimeType.MARIADB -> 3306
        RuntimeType.POSTGRESQL -> 5432
        else -> 0
    }

    private fun logTag(type: RuntimeType) = when (type) {
        RuntimeType.MARIADB -> "mariadb"
        RuntimeType.POSTGRESQL -> "postgresql"
        else -> type.key
    }

    private fun passwordFile(type: RuntimeType) = File(rt.filesDir, "db-root-${type.key}.pw")

    private fun savedPassword(type: RuntimeType): String =
        passwordFile(type).takeIf { it.isFile }?.readText().orEmpty()

    /** Admin connection for managing databases and users. A blank name opens the server's own database. */
    fun adminConfig(type: RuntimeType, database: String = ""): DbConfig = when (type) {
        RuntimeType.MARIADB -> DbConfig(
            engine = DbEngine.MARIADB,
            host = "127.0.0.1",
            port = 3306,
            database = database.ifBlank { "mysql" },
            username = "root",
            password = savedPassword(type)
        )
        RuntimeType.POSTGRESQL -> DbConfig(
            engine = DbEngine.POSTGRESQL,
            host = "127.0.0.1",
            port = 5432,
            database = database.ifBlank { "postgres" },
            username = "postgres",
            password = savedPassword(type)
        )
        else -> throw IllegalArgumentException("${type.label} is not a database service.")
    }

    private fun setState(type: RuntimeType, state: DbServiceState) {
        _states.value = _states.value + (type to state)
    }

    fun refresh() {
        for (type in listOf(RuntimeType.MARIADB, RuntimeType.POSTGRESQL)) {
            val running = portOpen(portOf(type)) || processes[type]?.isAlive == true
            setState(type, DbServiceState(running = running))
        }
    }

    suspend fun start(type: RuntimeType, onProgress: (String) -> Unit = {}) =
        startInternal(type, emptyList(), onProgress)

    private suspend fun startInternal(
        type: RuntimeType,
        extraArgs: List<String>,
        onProgress: (String) -> Unit,
        allowRepair: Boolean = true
    ): Unit = withContext(Dispatchers.IO) {
        require(isSupported(type)) { "${type.label} is not a database service." }
        if (!rt.info(type).installed) {
            throw IllegalStateException("${type.label} is not installed. Install it on the Runtimes tab first.")
        }
        if (portOpen(portOf(type))) {
            setState(type, DbServiceState(running = true))
            return@withContext
        }
        processes.remove(type)?.let { if (it.isAlive) Processes.killTree(it) }
        if (type == RuntimeType.POSTGRESQL) rt.preparePostgresShmem()

        if (type == RuntimeType.POSTGRESQL && !rt.postgresInitialized()) {
            onProgress("Initializing PostgreSQL data…")
            val initError = rt.ensurePostgresInit()
            if (initError != null) {
                val message = "Could not start ${type.label}.\n\n$initError"
                setState(type, DbServiceState(running = false, error = message))
                rt.log.append(logTag(type), message)
                throw IllegalStateException(message)
            }
        }

        onProgress("Starting ${type.label}…")
        val lines = ArrayDeque<String>()
        val command = startCommand(type) + extraArgs
        val pb = ProcessBuilder(command)
            .directory(rt.home)
            .redirectErrorStream(true)
        pb.environment().putAll(rt.env())
        rt.log.append(logTag(type), "Starting: ${command.joinToString(" ")}")
        val process = try {
            pb.start()
        } catch (e: Exception) {
            throw IllegalStateException("Could not start ${type.label}: ${e.message ?: e}")
        }
        processes[type] = process
        Thread {
            try {
                process.inputStream.bufferedReader().use { reader ->
                    reader.forEachLine { line ->
                        val clean = line.trimEnd()
                        rt.log.append(logTag(type), clean)
                        synchronized(lines) {
                            lines.addLast(clean)
                            while (lines.size > 80) lines.removeFirst()
                        }
                    }
                }
            } catch (e: Exception) {
                // Stream closed.
            }
        }.apply {
            isDaemon = true
            name = "db-${type.key}"
        }.start()

        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            if (portOpen(portOf(type)) && process.isAlive) {
                // Give the server a moment to stay up; a process that opens the
                // port and then crashes (e.g. missing privilege tables) must not
                // be reported as running.
                Thread.sleep(500)
                if (process.isAlive && portOpen(portOf(type))) {
                    setState(type, DbServiceState(running = true))
                    rt.log.append(logTag(type), "${type.label} is running")
                    onProgress("${type.label} started")
                    return@withContext
                }
            }
            if (!process.isAlive) break
            Thread.sleep(250)
        }

        if (!process.isAlive) {
            processes.remove(type)
            val tail = synchronized(lines) { lines.takeLast(8).joinToString("\n") }
            val brokenTables = type == RuntimeType.MARIADB && allowRepair &&
                extraArgs.isEmpty() &&
                (tail.contains("privilege tables") || tail.contains("mysql.db") ||
                    tail.contains("mysql.user") || tail.contains("mysql.servers"))
            if (brokenTables) {
                rt.log.append(logTag(type), "MariaDB system tables are broken. Recreating them.")
                onProgress("Repairing MariaDB data…")
                if (rt.reinitMariaDb()) {
                    startInternal(type, emptyList(), onProgress, allowRepair = false)
                    return@withContext
                }
            }
            val brokenPostgres = type == RuntimeType.POSTGRESQL && allowRepair &&
                extraArgs.isEmpty() &&
                (tail.contains("could not find the database system") ||
                    tail.contains("pg_control") ||
                    tail.contains("not a valid data directory") ||
                    tail.contains("database files are incompatible"))
            if (brokenPostgres) {
                rt.log.append(logTag(type), "PostgreSQL data is missing or broken. Recreating it.")
                onProgress("Repairing PostgreSQL data…")
                val initError = rt.ensurePostgresInit(reset = true)
                if (initError == null) {
                    startInternal(type, emptyList(), onProgress, allowRepair = false)
                    return@withContext
                }
                rt.log.append(logTag(type), initError)
            }
            val message = "Could not start ${type.label}." + if (tail.isNotBlank()) "\n\n$tail" else ""
            setState(type, DbServiceState(running = false, error = message))
            rt.log.append(logTag(type), message)
            throw IllegalStateException(message)
        }
        // Still alive after the wait; assume it is up.
        setState(type, DbServiceState(running = true))
        onProgress("${type.label} started")
    }

    suspend fun stop(type: RuntimeType) = withContext(Dispatchers.IO) {
        require(isSupported(type)) { "${type.label} is not a database service." }
        val process = processes.remove(type)
        if (type == RuntimeType.MARIADB && mariaSocket.exists()) {
            runCatching { adminMariaDb("SHUTDOWN;", savedPassword(type)) }
        }
        if (type == RuntimeType.POSTGRESQL) {
            val pgCtl = File(rt.prefix, "bin/pg_ctl")
            if (pgCtl.isFile) {
                runCatching {
                    rt.runCommand(
                        listOf(pgCtl.absolutePath, "-D", rt.pgData.absolutePath, "stop", "-m", "fast"),
                        rt.home,
                        onLine = { rt.log.append(logTag(type), it.trimEnd()) }
                    )
                }
            }
        }
        if (process != null) {
            if (process.isAlive) {
                process.destroy()
                runCatching { process.waitFor(5, TimeUnit.SECONDS) }
            }
            if (process.isAlive) Processes.killTree(process)
        } else if (type == RuntimeType.MARIADB) {
            // The server may have been started earlier and its process handle is gone.
            killMariaByPidFile()
        }
        if (type == RuntimeType.MARIADB) {
            val deadline = System.currentTimeMillis() + 5_000
            while (portOpen(3306) && System.currentTimeMillis() < deadline) {
                Thread.sleep(150)
            }
        }
        setState(type, DbServiceState(running = false))
        rt.log.append(logTag(type), "${type.label} stopped")
    }

    suspend fun setRootPassword(type: RuntimeType, password: String) = withContext(Dispatchers.IO) {
        require(isSupported(type)) { "${type.label} is not a database service." }
        if (password.isEmpty()) throw IllegalArgumentException("Enter a password.")
        if (rt.info(type).installed && !portOpen(portOf(type)) && processes[type]?.isAlive != true) {
            start(type)
        }
        when (type) {
            RuntimeType.MARIADB -> {
                val escaped = password.replace("\\", "\\\\").replace("'", "''")
                val sql = buildString {
                    append("ALTER USER 'root'@'localhost' IDENTIFIED BY '$escaped'; ")
                    append("CREATE USER IF NOT EXISTS 'root'@'127.0.0.1' IDENTIFIED BY '$escaped'; ")
                    append("GRANT ALL PRIVILEGES ON *.* TO 'root'@'127.0.0.1' WITH GRANT OPTION; ")
                    append("CREATE USER IF NOT EXISTS 'root'@'%' IDENTIFIED BY '$escaped'; ")
                    append("GRANT ALL PRIVILEGES ON *.* TO 'root'@'%' WITH GRANT OPTION; ")
                    append("FLUSH PRIVILEGES;")
                }
                var lastError: String? = null
                val candidates = listOf(savedPassword(type), "").distinct()
                var ok = false
                val tail = mutableListOf<String>()
                for (current in candidates) {
                    tail.clear()
                    val result = runCatching { adminMariaDb(sql, current, tail) }
                    if (result.isSuccess) {
                        ok = true
                        break
                    }
                    lastError = result.exceptionOrNull()?.message
                }
                if (!ok) {
                    // The root account may use socket auth or an unknown password.
                    // Restart the server without grant checks, set the password, then restart normally.
                    rt.log.append("mariadb", "Normal password change failed: ${lastError ?: ""}")
                    rt.log.append("mariadb", "Retrying with --skip-grant-tables")
                    stopMariaServer()
                    startInternal(type, listOf("--skip-grant-tables"), {})
                    try {
                        adminMariaDb("FLUSH PRIVILEGES; $sql", "", tail)
                    } catch (e: Exception) {
                        val details = tail.takeLast(8).joinToString("\n")
                        throw IllegalStateException(
                            "Could not set the MariaDB root password. ${e.message ?: ""}" +
                                if (details.isNotBlank()) "\n\n$details" else ""
                        )
                    } finally {
                        stopMariaServer()
                    }
                    startInternal(type, emptyList(), {})
                    val verifyTail = mutableListOf<String>()
                    adminMariaDb("SELECT 1;", password, verifyTail)
                }
            }
            RuntimeType.POSTGRESQL -> {
                val psql = File(rt.prefix, "bin/psql")
                if (!psql.isFile) throw IllegalStateException("PostgreSQL is not installed.")
                val escaped = password.replace("'", "''")
                var lastError: String? = null
                var ok = false
                for (host in listOf(pgSocketDir.absolutePath, "127.0.0.1")) {
                    val command = listOf(
                        psql.absolutePath, "-X", "-q", "-w", "-v", "ON_ERROR_STOP=1",
                        "-h", host, "-p", "5432", "-U", "postgres", "-d", "postgres",
                        "-c", "ALTER USER postgres WITH PASSWORD '$escaped';"
                    )
                    val code = runCatching {
                        rt.runCommand(command, rt.home, onLine = { rt.log.append("postgresql", it.trimEnd()) })
                    }.getOrDefault(-1)
                    if (code == 0) {
                        ok = true
                        break
                    }
                    lastError = "exit $code"
                }
                if (!ok) throw IllegalStateException("Could not set the PostgreSQL password ($lastError).")
            }
            else -> {}
        }
        passwordFile(type).writeText(password)
        rt.log.append(logTag(type), "Changed root password")
    }

    private fun stopMariaServer() {
        val process = processes.remove(RuntimeType.MARIADB)
        if (mariaSocket.exists()) {
            runCatching { adminMariaDb("SHUTDOWN;", savedPassword(RuntimeType.MARIADB)) }
        }
        if (process != null) {
            if (process.isAlive) {
                process.destroy()
                runCatching { process.waitFor(5, TimeUnit.SECONDS) }
            }
            if (process.isAlive) Processes.killTree(process)
        } else {
            killMariaByPidFile()
        }
        val deadline = System.currentTimeMillis() + 5_000
        while (portOpen(3306) && System.currentTimeMillis() < deadline) {
            Thread.sleep(150)
        }
    }

    private fun killMariaByPidFile() {
        val pid = File(rt.tmp, "mariadbd.pid").takeIf { it.isFile }
            ?.let { runCatching { it.readText().trim().toIntOrNull() }.getOrNull() }
            ?: return
        runCatching { AndroidProcess.sendSignal(pid, AndroidProcess.SIGNAL_KILL) }
    }

    private fun adminMariaDb(
        sql: String,
        password: String,
        output: MutableList<String>? = null
    ) {
        val admin = File(rt.prefix, "bin/mariadb")
        if (!admin.isFile) throw IllegalStateException("MariaDB is not installed.")
        val command = listOf(
            admin.absolutePath,
            "--protocol=SOCKET",
            "--socket=${mariaSocket.absolutePath}",
            "-u", "root",
            "--connect-timeout=5",
            "--execute=$sql"
        )
        val extra = if (password.isNotEmpty()) mapOf("MYSQL_PWD" to password) else emptyMap()
        val code = rt.runCommand(
            command, rt.home,
            onLine = { line ->
                val clean = line.trimEnd()
                rt.log.append("mariadb", clean)
                synchronized(this) { output?.add(clean) }
            },
            extraEnv = extra
        )
        if (code != 0) {
            val details = synchronized(this) { output?.takeLast(5)?.joinToString("\n") }.orEmpty()
            throw IllegalStateException(
                "MariaDB admin command failed (exit $code)" + if (details.isNotBlank()) ": $details" else ""
            )
        }
    }

    private fun startCommand(type: RuntimeType): List<String> = when (type) {
        RuntimeType.MARIADB -> listOf(
            File(rt.prefix, "bin/mariadbd").absolutePath,
            "--basedir=${rt.prefix.absolutePath}",
            "--datadir=${rt.mariaData.absolutePath}",
            "--socket=${mariaSocket.absolutePath}",
            "--pid-file=${File(rt.tmp, "mariadbd.pid").absolutePath}",
            "--port=3306",
            "--bind-address=127.0.0.1",
            "--character-set-server=utf8mb4"
        )
        RuntimeType.POSTGRESQL -> {
            pgSocketDir.mkdirs()
            listOf(
                File(rt.prefix, "bin/postgres").absolutePath,
                "-D", rt.pgData.absolutePath,
                "-k", pgSocketDir.absolutePath,
                "-h", "127.0.0.1",
                "-p", "5432"
            )
        }
        else -> emptyList()
    }

    private fun portOpen(port: Int): Boolean {
        if (port <= 0) return false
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
