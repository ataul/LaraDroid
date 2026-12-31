package com.laradroid.app.ftp

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

data class FtpRemoteEntry(
    val name: String,
    val isDir: Boolean,
    val size: Long
)

/** A small FTP error with a message that can be shown to the user. */
class FtpException(message: String) : IOException(message)

/**
 * Minimal plain FTP client built on sockets. It uses passive mode (EPSV, then
 * PASV as fallback) and binary transfers. This avoids adding a new dependency
 * for one feature.
 */
class FtpClient(
    private val host: String,
    private val port: Int,
    private val user: String,
    private val password: String
) {
    private var control: Socket? = null
    private var reader: BufferedInputStream? = null
    private var writer: BufferedOutputStream? = null

    data class Reply(val code: Int, val text: String) {
        val ok: Boolean get() = code / 100 == 2
    }

    fun connect() {
        try {
            val socket = Socket()
            socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT)
            socket.soTimeout = READ_TIMEOUT
            control = socket
            reader = BufferedInputStream(socket.getInputStream())
            writer = BufferedOutputStream(socket.getOutputStream())

            val greeting = readReply()
            if (greeting.code != 220) throw FtpException("Server rejected the connection: ${greeting.text}")

            val userReply = command("USER $user")
            when (userReply.code) {
                230 -> Unit
                331, 332 -> {
                    val passReply = command("PASS $password")
                    if (passReply.code != 230 && passReply.code != 202) {
                        throw FtpException("Login failed: ${passReply.text}")
                    }
                }
                else -> throw FtpException("Login failed: ${userReply.text}")
            }

            val type = command("TYPE I")
            if (!type.ok) throw FtpException("Server refused binary mode: ${type.text}")
        } catch (e: Exception) {
            closeQuietly()
            throw e
        }
    }

    fun changeDirectory(path: String): Reply = command("CWD ${cleanPath(path)}")

    fun mkdir(path: String): Reply = command("MKD ${cleanPath(path)}")

    fun currentDirectory(): String {
        val reply = command("PWD")
        if (!reply.ok) return ""
        val match = Regex("\"(.+)\"").find(reply.text)
        return match?.groupValues?.get(1) ?: reply.text
    }

    /**
     * Lists a remote folder using MLSD when available, otherwise LIST.
     * Entries are returned for the requested folder.
     */
    fun list(dir: String): List<FtpRemoteEntry> {
        val folder = cleanPath(dir)
        val cwd = changeDirectory(folder)
        if (!cwd.ok) throw FtpException("Cannot open remote folder '$folder': ${cwd.text}")

        val mlsdRaw = tryList("MLSD")
        val mlsdEntries = mlsdRaw?.let { raw -> raw.lines().mapNotNull { parseMlsd(it) } }.orEmpty()
        if (mlsdEntries.isNotEmpty()) return sortEntries(mlsdEntries)

        val listRaw = tryList("LIST")
            ?: throw FtpException("Server refused folder listing for '$folder'")
        val candidates = listRaw.lines().map { it.trimEnd() }.filter { it.isNotBlank() && !it.startsWith("total ") }
        val listEntries = candidates.mapNotNull { parseList(it) }
        if (listEntries.isEmpty() && mlsdEntries.isEmpty() && candidates.isNotEmpty()) {
            val sample = candidates.first().take(120)
            throw FtpException("Could not read the server's file listing (sample: $sample)")
        }
        return sortEntries(if (listEntries.isNotEmpty()) listEntries else mlsdEntries)
    }

    private fun tryList(command: String): String? {
        val data = openDataConnection()
        return try {
            val sent = command(command)
            if (sent.code != 150 && sent.code != 125) return null
            data.soTimeout = DATA_TIMEOUT
            val bytes = data.getInputStream().use { it.readBytes() }
            val done = readReply()
            if (done.code != 226 && done.code != 250) return null
            String(bytes, Charsets.UTF_8)
        } finally {
            runCatching { data.close() }
        }
    }

    /** Reads a remote text file into memory, rejecting large or binary files. */
    fun readTextFile(remotePath: String, maxBytes: Int = MAX_TEXT_BYTES): String {
        val target = cleanPath(remotePath)
        val data = openDataConnection()
        val bytes = try {
            val reply = command("RETR $target")
            if (reply.code != 150 && reply.code != 125) {
                throw FtpException("Server refused to read file: ${reply.text}")
            }
            data.soTimeout = DATA_TIMEOUT
            val out = java.io.ByteArrayOutputStream()
            data.getInputStream().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > maxBytes) throw FtpException("File is too large to view (over ${maxBytes / 1024} KB).")
                }
            }
            val done = readReply()
            if (done.code != 226 && done.code != 250) {
                throw FtpException("Reading file did not finish: ${done.text}")
            }
            out.toByteArray()
        } finally {
            runCatching { data.close() }
        }
        if (bytes.any { it == 0.toByte() }) throw FtpException("This file is binary and cannot be viewed here.")
        return String(bytes, Charsets.UTF_8)
    }

    private fun sortEntries(entries: List<FtpRemoteEntry>): List<FtpRemoteEntry> =
        entries.filter { it.name != "." && it.name != ".." }
            .distinctBy { "${it.isDir}:${it.name}" }
            .sortedWith(compareByDescending<FtpRemoteEntry> { it.isDir }.thenBy { it.name.lowercase() })

    internal fun parseMlsd(line: String): FtpRemoteEntry? {
        // MLSD: type=file;size=123;modify=20240101000000; filename.txt
        val factsPart: String
        val name: String
        if (line.startsWith(" ")) {
            // RFC 3659: a leading space means no facts, the rest is the file name.
            factsPart = ""
            name = line.trimStart()
        } else {
            val sep = line.indexOf("; ")
            if (sep >= 0) {
                factsPart = line.substring(0, sep)
                name = line.substring(sep + 2)
            } else {
            val match = Regex("^((?:[^;=]+=[^;]*;)*[^;=]+=[^;]*)\\s+(.+)$").find(line)
                    ?: return null
                factsPart = match.groupValues[1]
                name = match.groupValues[2]
            }
        }
        val facts = factsPart.split(';').mapNotNull { token ->
            val eq = token.indexOf('=')
            if (eq <= 0) null else token.substring(0, eq).trim().lowercase() to token.substring(eq + 1).trim()
        }.toMap()
        val cleanName = name.trim().substringAfterLast('/')
        if (cleanName.isEmpty()) return null
        val type = facts["type"]?.lowercase()
        if (type == null && facts.isNotEmpty()) return null
        return FtpRemoteEntry(cleanName, type == "dir" || type == "cdir" || type == "pdir", facts["size"]?.toLongOrNull() ?: 0L)
    }

    private val listDate = Regex(
        "(?:[A-Za-z]{3}\\s+\\d{1,2}\\s+(?:\\d{1,2}:\\d{2}(?::\\d{2})?|\\d{4})|" +
            "\\d{4}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}(?::\\d{2})?|" +
            "\\d{1,2}-\\d{1,2}-\\d{2,4}\\s+\\d{1,2}:\\d{2}\\s*[AP]M)",
        RegexOption.IGNORE_CASE
    )

    internal fun parseList(line: String): FtpRemoteEntry? {
        if (line.isBlank() || line.startsWith("total ")) return null
        val unixPerm = line.matches(Regex("^[bcdlps-][rwxstST-]{9}.*"))
        if (unixPerm) {
            val date = listDate.find(line) ?: return null
            val prefix = line.substring(0, date.range.first).trim().split(Regex("\\s+"))
            val isDir = prefix.firstOrNull()?.startsWith("d") == true
            val size = prefix.lastOrNull { it.all(Char::isDigit) }?.toLongOrNull() ?: 0L
            val name = line.substring(date.range.last + 1).trim().substringBefore(" -> ")
            if (name.isEmpty()) return null
            return FtpRemoteEntry(name, isDir, size)
        }
        // Windows / DOS style: 01-01-26  12:00PM  <DIR>  folder
        val dos = Regex("^\\S+\\s+\\S+\\s+(<DIR>|\\d+)\\s+(.+)$", RegexOption.IGNORE_CASE).find(line)
            ?: return null
        val dir = dos.groupValues[1].equals("<DIR>", ignoreCase = true)
        return FtpRemoteEntry(dos.groupValues[2].trim(), dir, if (dir) 0L else dos.groupValues[1].toLongOrNull() ?: 0L)
    }

    fun upload(remotePath: String, file: File) {
        val target = cleanPath(remotePath)
        val data = openDataConnection()
        try {
            val reply = command("STOR $target")
            if (reply.code != 150 && reply.code != 125) {
                throw FtpException("Server refused upload: ${reply.text}")
            }
            data.soTimeout = DATA_TIMEOUT
            FileInputStream(file).use { input ->
                data.getOutputStream().use { out ->
                    input.copyTo(out, 64 * 1024)
                }
            }
            val done = readReply()
            if (done.code != 226 && done.code != 250) {
                throw FtpException("Upload did not finish: ${done.text}")
            }
        } finally {
            runCatching { data.close() }
        }
    }

    fun close() {
        if (control != null) runCatching { command("QUIT") }
        closeQuietly()
    }

    private fun closeQuietly() {
        runCatching { reader?.close() }
        runCatching { writer?.close() }
        runCatching { control?.close() }
        reader = null
        writer = null
        control = null
    }

    private fun cleanPath(path: String): String {
        val cleaned = path.substringBefore('\n').substringBefore('\r').trim()
        return if (cleaned.isEmpty()) "/" else cleaned
    }

    private fun command(raw: String): Reply {
        val out = writer ?: throw FtpException("Not connected to the server")
        val line = raw.substringBefore('\n').substringBefore('\r')
        out.write((line + "\r\n").toByteArray(Charsets.ISO_8859_1))
        out.flush()
        return readReply()
    }

    private fun readReply(): Reply {
        val first = readLine()
        if (first.length < 3 || !first.take(3).all { it.isDigit() }) {
            throw FtpException("Unexpected server reply: $first")
        }
        val code = first.take(3).toInt()
        val full = StringBuilder(first)
        if (first.length > 3 && first[3] == '-') {
            val endPrefix = "$code "
            while (true) {
                val line = readLine()
                full.append('\n').append(line)
                if (line.startsWith(endPrefix)) break
            }
        }
        val text = full.toString()
        val summary = if (text.length > 4) text.substring(4).trim() else text
        return Reply(code, summary)
    }

    private fun readLine(): String {
        val input = reader ?: throw FtpException("Not connected to the server")
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) break
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun openDataConnection(): Socket {
        val socket = control ?: throw FtpException("Not connected to the server")
        var dataPort = 0

        val epsv = command("EPSV")
        if (epsv.code == 229) {
            val match = Regex("\\|\\|\\|(\\d+)\\|").find(epsv.text)
            if (match != null) dataPort = match.groupValues[1].toIntOrNull() ?: 0
        }
        if (dataPort <= 0) {
            val pasv = command("PASV")
            if (pasv.code == 227) {
                val match = Regex("\\((\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)\\)").find(pasv.text)
                if (match != null) {
                    val p1 = match.groupValues[5].toIntOrNull() ?: 0
                    val p2 = match.groupValues[6].toIntOrNull() ?: 0
                    dataPort = p1 * 256 + p2
                }
            }
        }
        if (dataPort <= 0) throw FtpException("Server does not support passive mode")

        val data = Socket()
        try {
            data.connect(InetSocketAddress(socket.inetAddress, dataPort), CONNECT_TIMEOUT)
        } catch (e: Exception) {
            runCatching { data.close() }
            throw FtpException("Could not open data connection: ${e.message ?: e}")
        }
        return data
    }

    companion object {
        private const val CONNECT_TIMEOUT = 15_000
        private const val READ_TIMEOUT = 30_000
        private const val DATA_TIMEOUT = 120_000
        const val MAX_TEXT_BYTES = 1_000_000
    }
}
