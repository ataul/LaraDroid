package com.laradroid.app.ftp

import android.content.Context
import com.laradroid.app.model.Site
import com.laradroid.app.runtime.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

data class FtpConfig(
    val host: String = "",
    val port: Int = 21,
    val user: String = "",
    val password: String = "",
    val rootDir: String = "/"
) {
    val root: String get() = normalizeRoot(rootDir)

    /** Host and user are set and the values contain no line breaks. */
    val isConfigured: Boolean
        get() = host.isNotBlank() && user.isNotBlank()

    val isValid: Boolean
        get() = isConfigured && port in 1..65535 &&
            host.none { it == '\n' || it == '\r' } &&
            user.none { it == '\n' || it == '\r' } &&
            password.none { it == '\n' || it == '\r' }

    companion object {
        fun normalizeRoot(value: String): String {
            val replaced = value.trim().replace('\\', '/')
            if (replaced.isEmpty()) return "/"
            var root = if (replaced.startsWith("/")) replaced else "/$replaced"
            root = root.replace(Regex("/+"), "/")
            if (root.length > 1) root = root.trimEnd('/')
            return if (root.isEmpty()) "/" else root
        }
    }
}

data class FtpLocalFile(
    val rel: String,
    val size: Long,
    val modifiedAt: Long
)

enum class FtpFileState { NEW, MODIFIED, UPLOADED }

data class FtpUploadRecord(
    val remotePath: String,
    val size: Long,
    val modifiedAt: Long,
    val uploadedAt: Long
)

data class FtpUploadSummary(
    val uploaded: Int,
    val failed: Int,
    val errors: List<String>
)

/**
 * Saves FTP settings per site and keeps an upload log per site.
 * The log records the size and time of each file that was uploaded, so the
 * next upload can show only the files that changed since then.
 */
class FtpManager(private val context: Context, private val log: AppLog) {

    private val prefs = context.getSharedPreferences("ftp", Context.MODE_PRIVATE)
    private val logsDir = File(context.filesDir, "ftp-logs")

    fun config(site: Site): FtpConfig {
        val raw = prefs.getString("config_${site.id}", null) ?: return FtpConfig()
        return try {
            val o = JSONObject(raw)
            FtpConfig(
                host = o.optString("host", ""),
                port = o.optInt("port", 21),
                user = o.optString("user", ""),
                password = o.optString("password", ""),
                rootDir = o.optString("root", "/")
            )
        } catch (e: Exception) {
            FtpConfig()
        }
    }

    fun saveConfig(site: Site, config: FtpConfig) {
        val json = JSONObject()
            .put("host", config.host.trim())
            .put("port", config.port)
            .put("user", config.user.trim())
            .put("password", config.password)
            .put("root", config.root)
        prefs.edit().putString("config_${site.id}", json.toString()).apply()
        log.append("ftp", "Saved FTP settings for '${site.name}': ${config.user.trim()}@${config.host.trim()}:${config.port}${config.root}")
    }

    fun localFiles(site: Site): List<FtpLocalFile> {
        val root = File(site.dir)
        if (!root.isDirectory) return emptyList()
        val out = mutableListOf<FtpLocalFile>()
        fun walk(dir: File, prefix: String) {
            val entries = dir.listFiles() ?: return
            for (entry in entries) {
                if (entry.name == ".git") continue
                val rel = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
                if (entry.isDirectory) {
                    walk(entry, rel)
                } else if (entry.isFile) {
                    out += FtpLocalFile(rel, entry.length(), entry.lastModified())
                }
            }
        }
        walk(root, "")
        return out.sortedBy { it.rel.lowercase() }
    }

    fun records(site: Site): Map<String, FtpUploadRecord> {
        val file = logFile(site)
        if (!file.isFile) return emptyMap()
        return try {
            val files = JSONObject(file.readText()).optJSONObject("files") ?: return emptyMap()
            val out = mutableMapOf<String, FtpUploadRecord>()
            for (key in files.keys()) {
                val o = files.optJSONObject(key) ?: continue
                out[key] = FtpUploadRecord(
                    remotePath = o.optString("remote", ""),
                    size = o.optLong("size", -1),
                    modifiedAt = o.optLong("mtime", -1),
                    uploadedAt = o.optLong("at", 0)
                )
            }
            out
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun stateOf(file: FtpLocalFile, config: FtpConfig, records: Map<String, FtpUploadRecord>): FtpFileState {
        val record = records[file.rel] ?: return FtpFileState.NEW
        val remote = remotePath(config.root, file.rel)
        return if (record.remotePath == remote && record.size == file.size && record.modifiedAt == file.modifiedAt) {
            FtpFileState.UPLOADED
        } else {
            FtpFileState.MODIFIED
        }
    }

    suspend fun test(config: FtpConfig): String = withContext(Dispatchers.IO) {
        if (!config.isValid) throw IllegalStateException("FTP settings are not complete.")
        val host = config.host.trim()
        val user = config.user.trim()
        val client = FtpClient(host, config.port, user, config.password)
        try {
            client.connect()
            val reply = client.changeDirectory(config.root)
            if (!reply.ok) throw FtpException("Remote root folder '${config.root}' was not found: ${reply.text}")
            val pwd = client.currentDirectory().ifBlank { config.root }
            log.append("ftp", "Connection test OK: $user@$host:${config.port} ($pwd)")
            "Connected to $host:${config.port} · remote folder $pwd"
        } catch (e: Exception) {
            log.append("ftp", "Connection test FAILED for $host:${config.port}: ${e.message ?: e}")
            throw e
        } finally {
            runCatching { client.close() }
        }
    }

    suspend fun listRemote(config: FtpConfig, dir: String): List<FtpRemoteEntry> = withContext(Dispatchers.IO) {
        if (!config.isValid) throw IllegalStateException("FTP settings are not complete.")
        val client = FtpClient(config.host.trim(), config.port, config.user.trim(), config.password)
        try {
            client.connect()
            client.list(dir)
        } finally {
            runCatching { client.close() }
        }
    }

    suspend fun readRemoteText(config: FtpConfig, remotePath: String): String = withContext(Dispatchers.IO) {
        if (!config.isValid) throw IllegalStateException("FTP settings are not complete.")
        val client = FtpClient(config.host.trim(), config.port, config.user.trim(), config.password)
        try {
            client.connect()
            client.readTextFile(remotePath)
        } finally {
            runCatching { client.close() }
        }
    }

    suspend fun upload(
        site: Site,
        config: FtpConfig,
        relPaths: List<String>,
        onProgress: (done: Int, total: Int, current: String) -> Unit
    ): FtpUploadSummary = withContext(Dispatchers.IO) {
        if (!config.isValid) throw IllegalStateException("FTP settings are not complete.")
        val host = config.host.trim()
        val user = config.user.trim()
        val localRoot = File(site.dir)
        val records = records(site).toMutableMap()
        val client = FtpClient(host, config.port, user, config.password)
        val created = mutableSetOf<String>()
        var uploaded = 0
        var failed = 0
        val errors = mutableListOf<String>()
        try {
            client.connect()
            ensureRemoteDir(client, config.root, created)
            val total = relPaths.size
            var done = 0
            for (rel in relPaths) {
                val file = File(localRoot, rel)
                if (!file.isFile) {
                    failed++
                    errors += "$rel: local file not found"
                    log.append("ftp", "FAILED to upload $rel: local file not found")
                    done++
                    onProgress(done, total, rel)
                    continue
                }
                val remote = remotePath(config.root, rel)
                try {
                    val parent = remote.substringBeforeLast('/', "")
                    ensureRemoteDir(client, parent, created)
                    client.upload(remote, file)
                    records[rel] = FtpUploadRecord(remote, file.length(), file.lastModified(), System.currentTimeMillis())
                    saveRecords(site, records)
                    uploaded++
                    log.append("ftp", "Uploaded $rel -> $remote")
                } catch (e: Exception) {
                    failed++
                    val message = e.message ?: e.toString()
                    errors += "$rel: $message"
                    log.append("ftp", "FAILED to upload $rel: $message")
                }
                done++
                onProgress(done, total, rel)
            }
        } catch (e: Exception) {
            log.append("ftp", "FAILED FTP upload for '${site.name}': ${e.message ?: e}")
            throw e
        } finally {
            runCatching { client.close() }
        }
        FtpUploadSummary(uploaded, failed, errors)
    }

    private fun ensureRemoteDir(client: FtpClient, dir: String, created: MutableSet<String>) {
        val clean = dir.trim('/')
        if (clean.isEmpty()) return
        if (!created.add(clean)) return
        var current = ""
        for (part in clean.split('/')) {
            if (part.isEmpty()) continue
            current = "$current/$part"
            client.mkdir(current)
        }
        val reply = client.changeDirectory("/$clean")
        if (!reply.ok) throw FtpException("Cannot open remote folder /$clean: ${reply.text}")
    }

    private fun logFile(site: Site): File = File(logsDir, "${site.id}.json")

    private fun saveRecords(site: Site, records: Map<String, FtpUploadRecord>) {
        val files = JSONObject()
        for ((rel, record) in records) {
            files.put(
                rel,
                JSONObject()
                    .put("remote", record.remotePath)
                    .put("size", record.size)
                    .put("mtime", record.modifiedAt)
                    .put("at", record.uploadedAt)
            )
        }
        logsDir.mkdirs()
        logFile(site).writeText(JSONObject().put("files", files).toString())
    }

    companion object {
        fun remotePath(root: String, rel: String): String {
            val cleanRel = rel.trimStart('/')
            val base = FtpConfig.normalizeRoot(root)
            return if (base == "/") "/$cleanRel" else "$base/$cleanRel"
        }
    }
}
