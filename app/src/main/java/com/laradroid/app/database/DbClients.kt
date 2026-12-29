package com.laradroid.app.database

import com.laradroid.app.runtime.RuntimeManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

object DatabaseClients {
    fun open(rt: RuntimeManager, config: DbConfig): DbClient = when (config.engine) {
        DbEngine.SQLITE -> SqliteClient(
            config.sqlitePath ?: throw DbException("SQLite database path is missing.")
        )
        DbEngine.MARIADB -> MariaDbClient(rt, config)
        DbEngine.POSTGRESQL -> PostgresClient(rt, config)
    }
}

data class CliOutput(val stdout: String, val stderr: String, val exit: Int)

/** Runs a database client binary and captures stdout and stderr separately. */
object Cli {
    fun run(command: List<String>, env: Map<String, String>, cwd: File, timeoutSeconds: Long = 120): CliOutput {
        val pb = ProcessBuilder(command)
            .directory(cwd)
            .redirectErrorStream(false)
        pb.environment().clear()
        pb.environment().putAll(env)
        val process = try {
            pb.start()
        } catch (e: Exception) {
            throw DbException("Could not start database client: ${e.message ?: e}")
        }
        val outBuf = ByteArrayOutputStream()
        val errBuf = ByteArrayOutputStream()
        val outThread = thread(name = "db-stdout") { process.inputStream.use { it.copyTo(outBuf) } }
        val errThread = thread(name = "db-stderr") { process.errorStream.use { it.copyTo(errBuf) } }
        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            process.waitFor()
            outThread.join(2000)
            errThread.join(2000)
            throw DbException("Database command timed out after ${timeoutSeconds}s.")
        }
        outThread.join(5000)
        errThread.join(5000)
        return CliOutput(outBuf.toString("UTF-8"), errBuf.toString("UTF-8"), process.exitValue())
    }
}

class MariaDbClient(private val rt: RuntimeManager, private val config: DbConfig) : DbClient {
    private val binary = File(rt.prefix, "bin/mariadb")

    override val engine: DbEngine = DbEngine.MARIADB
    override val target: String = config.target

    private fun baseArgs(): List<String> {
        val args = mutableListOf(
            binary.absolutePath,
            "--host=${config.host}",
            "--port=${config.port}",
            "--user=${config.username}",
            "--database=${config.database}",
            "--connect-timeout=10",
            "--default-character-set=utf8mb4"
        )
        if (!config.host.startsWith("/")) args.add("--protocol=TCP")
        return args
    }

    private fun cliEnv(): Map<String, String> {
        val extra = mutableMapOf<String, String>()
        if (config.password.isNotEmpty()) extra["MYSQL_PWD"] = config.password
        return rt.env(extra)
    }

    private fun invoke(sql: String, vararg flags: String): CliOutput {
        if (!binary.isFile) {
            throw DbException("MariaDB runtime is not installed. Install it on the Runtimes tab.")
        }
        val command = baseArgs() + flags.toList() + listOf("--execute=$sql")
        val out = Cli.run(command, cliEnv(), rt.home)
        if (out.exit != 0) {
            val message = out.stderr.trim().ifEmpty { out.stdout.trim() }
                .ifEmpty { "MariaDB command failed (exit ${out.exit})." }
            throw DbException(message)
        }
        return out
    }

    @Synchronized
    override fun run(sql: String): QueryResult {
        if (!SqlText.isQueryStatement(sql)) {
            invoke(sql)
            return QueryResult(emptyList(), emptyList(), "Statement executed.", isQuery = false)
        }
        val out = invoke(sql, "--xml")
        val parsed = SqlParse.parseMysqlXml(out.stdout)
        if (parsed.rows.isNotEmpty()) {
            return QueryResult(parsed.columns, parsed.rows, "OK", isQuery = true)
        }
        // XML output does not include columns when there are no rows. Get the header in batch mode.
        val batch = invoke(sql, "--batch")
        return QueryResult(SqlParse.parseMysqlBatchColumns(batch.stdout), emptyList(), "OK", isQuery = true)
    }

    @Synchronized
    override fun listTables(): List<TableInfo> {
        val result = run(DbQueries.listTables(engine))
        return result.rows.mapNotNull { row ->
            val name = row.getOrNull(0) ?: return@mapNotNull null
            TableInfo(name, row.getOrNull(1) ?: "table")
        }
    }

    @Synchronized
    override fun columns(table: String): List<ColumnInfo> {
        val result = run(DbQueries.columns(engine, table))
        return result.rows.mapNotNull { row ->
            val name = row.getOrNull(0) ?: return@mapNotNull null
            val nullable = row.getOrNull(2)?.equals("YES", ignoreCase = true) == true
            val key = row.getOrNull(4).orEmpty()
            ColumnInfo(
                name = name,
                type = row.getOrNull(1).orEmpty(),
                nullable = nullable,
                defaultValue = row.getOrNull(3),
                primaryKey = key.equals("PRI", ignoreCase = true),
                extra = row.getOrNull(5).orEmpty()
            )
        }
    }

    override fun close() {}
}

class PostgresClient(private val rt: RuntimeManager, private val config: DbConfig) : DbClient {
    private val binary = File(rt.prefix, "bin/psql")

    override val engine: DbEngine = DbEngine.POSTGRESQL
    override val target: String = config.target

    private fun cliEnv(): Map<String, String> {
        val extra = mutableMapOf(
            "PGCONNECT_TIMEOUT" to "10",
            "PGCLIENTENCODING" to "UTF8"
        )
        if (config.password.isNotEmpty()) extra["PGPASSWORD"] = config.password
        return rt.env(extra)
    }

    private fun invoke(sql: String, csv: Boolean): CliOutput {
        if (!binary.isFile) {
            throw DbException("PostgreSQL runtime is not installed. Install it on the Runtimes tab.")
        }
        val command = mutableListOf(
            binary.absolutePath,
            "-X", "-q", "-w",
            "-v", "ON_ERROR_STOP=1",
            "-P", "pager=off",
            "-h", config.host,
            "-p", config.port.toString(),
            "-U", config.username,
            "-d", config.database
        )
        if (csv) command.add("--csv")
        command.add("-c")
        command.add(sql)
        val out = Cli.run(command, cliEnv(), rt.home)
        if (out.exit != 0) {
            val message = out.stderr.trim().ifEmpty { out.stdout.trim() }
                .ifEmpty { "PostgreSQL command failed (exit ${out.exit})." }
            throw DbException(message)
        }
        return out
    }

    @Synchronized
    override fun run(sql: String): QueryResult {
        if (!SqlText.isQueryStatement(sql)) {
            val out = invoke(sql, csv = false)
            val message = out.stdout.trim().lines().firstOrNull { it.isNotBlank() }?.trim()
                ?: "Statement executed."
            return QueryResult(emptyList(), emptyList(), message, isQuery = false)
        }
        val out = invoke(sql, csv = true)
        val trimmed = out.stdout.trim()
        if (COMMAND_TAG.matches(trimmed)) {
            return QueryResult(emptyList(), emptyList(), trimmed, isQuery = false)
        }
        val rows = SqlParse.parseCsv(out.stdout)
        if (rows.isEmpty()) return QueryResult(emptyList(), emptyList(), "OK", isQuery = true)
        val columns = rows.first().map { it ?: "" }
        return QueryResult(columns, rows.drop(1), "OK", isQuery = true)
    }

    @Synchronized
    override fun listTables(): List<TableInfo> {
        val result = run(DbQueries.listTables(engine))
        return result.rows.mapNotNull { row ->
            val name = row.getOrNull(0) ?: return@mapNotNull null
            TableInfo(name, row.getOrNull(1) ?: "table")
        }
    }

    @Synchronized
    override fun columns(table: String): List<ColumnInfo> {
        val result = run(DbQueries.columns(engine, table))
        return result.rows.mapNotNull { row ->
            val name = row.getOrNull(0) ?: return@mapNotNull null
            ColumnInfo(
                name = name,
                type = row.getOrNull(1).orEmpty(),
                nullable = row.getOrNull(2).equals("t", ignoreCase = true),
                defaultValue = row.getOrNull(3),
                primaryKey = row.getOrNull(4).equals("t", ignoreCase = true)
            )
        }
    }

    override fun close() {}

    companion object {
        private val COMMAND_TAG = Regex("(?s)^(INSERT|UPDATE|DELETE|MERGE)\\s+\\d+(\\s+\\d+)?$")
    }
}
