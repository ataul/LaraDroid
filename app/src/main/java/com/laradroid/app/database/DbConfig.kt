package com.laradroid.app.database

import java.io.File

enum class DbEngine(val label: String) {
    SQLITE("SQLite"),
    MARIADB("MariaDB"),
    POSTGRESQL("PostgreSQL")
}

data class DbConfig(
    val engine: DbEngine,
    val host: String = "",
    val port: Int = 0,
    val database: String = "",
    val username: String = "",
    val password: String = "",
    val sqlitePath: String? = null
) {
    /** Short name for the connection. Does not include the password. */
    val target: String
        get() = when (engine) {
            DbEngine.SQLITE -> database
            else -> "$host:$port/$database"
        }
}

class DbException(message: String) : Exception(message)

/** Reads Laravel-style `.env` files. */
object EnvFile {
    fun parse(text: String): Map<String, String> {
        val values = linkedMapOf<String, String>()
        for (rawLine in text.lineSequence()) {
            var line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.startsWith("export ")) line = line.substring(7).trim()
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim()
            if (key.isEmpty()) continue
            values[key] = parseValue(line.substring(eq + 1).trim())
        }
        return values
    }

    fun parseValue(raw: String): String {
        if (raw.isEmpty()) return ""
        val quote = raw[0]
        if (quote == '"' || quote == '\'') {
            val out = StringBuilder()
            var i = 1
            while (i < raw.length) {
                val c = raw[i]
                if (c == '\\' && i + 1 < raw.length) {
                    val next = raw[i + 1]
                    if (next == quote || next == '\\') {
                        out.append(next)
                        i += 2
                        continue
                    }
                    if (quote == '"' && next == 'n') { out.append('\n'); i += 2; continue }
                    if (quote == '"' && next == 'r') { out.append('\r'); i += 2; continue }
                    if (quote == '"' && next == 't') { out.append('\t'); i += 2; continue }
                }
                if (c == quote) break
                out.append(c)
                i++
            }
            return out.toString()
        }
        // Unquoted value: a comment starts at whitespace followed by '#'.
        val comment = Regex("\\s+#").find(raw)
        return (if (comment != null) raw.substring(0, comment.range.first) else raw).trim()
    }
}

object EnvDatabaseConfig {
    fun fromSite(siteDir: File): DbConfig {
        val envFile = File(siteDir, ".env")
        if (!envFile.isFile) {
            throw DbException(
                "No .env file in this site. Add a .env file with DB_CONNECTION, DB_DATABASE " +
                    "and other DB settings, then try again."
            )
        }
        return fromValues(EnvFile.parse(envFile.readText()), siteDir)
    }

    fun fromValues(values: Map<String, String>, siteDir: File): DbConfig {
        val connection = values["DB_CONNECTION"]?.trim()?.lowercase().orEmpty().ifEmpty { "sqlite" }
        return when (connection) {
            "sqlite", "sqlite3" -> sqliteConfig(values, siteDir)
            "mysql", "mariadb" -> DbConfig(
                engine = DbEngine.MARIADB,
                host = values["DB_HOST"]?.trim().orEmpty().ifEmpty { "127.0.0.1" },
                port = values["DB_PORT"]?.trim()?.toIntOrNull() ?: 3306,
                database = values["DB_DATABASE"]?.trim().orEmpty().ifEmpty {
                    throw DbException("DB_DATABASE is empty in .env.")
                },
                username = values["DB_USERNAME"]?.trim().orEmpty().ifEmpty { "root" },
                password = values["DB_PASSWORD"].orEmpty()
            )
            "pgsql", "postgres", "postgresql" -> DbConfig(
                engine = DbEngine.POSTGRESQL,
                host = values["DB_HOST"]?.trim().orEmpty().ifEmpty { "127.0.0.1" },
                port = values["DB_PORT"]?.trim()?.toIntOrNull() ?: 5432,
                database = values["DB_DATABASE"]?.trim().orEmpty().ifEmpty {
                    throw DbException("DB_DATABASE is empty in .env.")
                },
                username = values["DB_USERNAME"]?.trim().orEmpty().ifEmpty { "postgres" },
                password = values["DB_PASSWORD"].orEmpty()
            )
            else -> throw DbException(
                "Unsupported DB_CONNECTION '$connection' in .env. " +
                    "Use sqlite, mysql/mariadb or pgsql/postgresql."
            )
        }
    }

    private fun sqliteConfig(values: Map<String, String>, siteDir: File): DbConfig {
        val rawPath = values["DB_DATABASE"]?.trim().orEmpty().ifEmpty { "database/database.sqlite" }
        val path = if (rawPath.startsWith("/")) File(rawPath) else File(siteDir, rawPath)
        if (!path.isFile) {
            throw DbException("SQLite database file not found: ${path.absolutePath}")
        }
        return DbConfig(
            engine = DbEngine.SQLITE,
            database = path.absolutePath,
            sqlitePath = path.absolutePath
        )
    }
}
