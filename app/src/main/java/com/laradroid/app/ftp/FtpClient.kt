package com.laradroid.app.ftp

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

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
    }
}
