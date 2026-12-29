package com.laradroid.app.runtime

import android.os.ParcelFileDescriptor
import com.laradroid.app.model.Site
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharsetDecoder
import java.nio.charset.CodingErrorAction

/**
 * A Termux-like shell session. One `/system/bin/sh` process runs on a real
 * pseudo-terminal (PTY), so line editing, colors, Ctrl+C, tab completion,
 * history and full-screen programs such as `top` or `nano` work the usual way.
 * Output goes through [TerminalBuffer], which understands ANSI escape codes.
 */
class TerminalSession(
    private val rt: RuntimeManager,
    private val site: Site,
    private val scope: CoroutineScope,
    cols: Int = 80,
    rows: Int = 24
) {
    private val siteDir = File(site.dir).canonicalFile
    private val buffer = TerminalBuffer(cols.coerceIn(20, 400))
    val cols: Int get() = buffer.cols

    @Volatile private var rows: Int = rows.coerceIn(5, 200)

    private val _screen = MutableStateFlow(buffer.snapshot())
    val screen: StateFlow<TerminalScreen> = _screen.asStateFlow()
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    @Volatile private var fd: Int = -1
    @Volatile private var pid: Int = -1
    @Volatile private var descriptor: ParcelFileDescriptor? = null
    @Volatile private var input: FileOutputStream? = null
    @Volatile private var closed = false
    private var job: Job? = null
    private var started = false
    @Volatile private var startedAt = 0L
    @Volatile private var firstStart = true
    private val writeLock = Any()

    val prompt: String
        get() {
            val path = siteDir.absolutePath
            val homePath = rt.home.canonicalFile.absolutePath
            val shown = when {
                path == homePath -> "~"
                path.startsWith(homePath + "/") -> "~" + path.removePrefix(homePath)
                else -> path
            }
            return "$shown $ "
        }

    /** Starts the shell process. Safe to call more than once. */
    fun start() {
        if (started || closed) return
        started = true
        startedAt = System.currentTimeMillis()
        val localJob = scope.launch(Dispatchers.IO) {
            try {
                rt.ensurePhpIni()
                rt.ensureBinWrappers()
                val env = rt.env(
                    mapOf(
                        "TERM" to "xterm-256color",
                        "COLORTERM" to "truecolor",
                        "PWD" to siteDir.absolutePath,
                        "COLUMNS" to buffer.cols.toString(),
                        "LINES" to rows.toString()
                    )
                ).map { "${it.key}=${it.value}" }.toTypedArray()

                val result = Pty.open("/system/bin/sh", siteDir.absolutePath, env, buffer.cols, rows)
                    ?: throw IOException("Cannot create pseudo-terminal")
                val masterFd = result[0]
                val childPid = result[1]
                val localDescriptor = ParcelFileDescriptor.adoptFd(masterFd)
                val out = FileOutputStream(localDescriptor.fileDescriptor)
                val incoming = FileInputStream(localDescriptor.fileDescriptor)
                synchronized(writeLock) {
                    fd = masterFd
                    pid = childPid
                    descriptor = localDescriptor
                    input = out
                }
                _ready.value = true

                // First input goes to the fresh interactive shell.
                val isFirst = firstStart
                firstStart = false
                writeRaw(setupCommands(clearScreen = isFirst))

                val decoder = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                val byteBuf = ByteArray(8192)
                incoming.use { stream ->
                    while (!closed) {
                        val n = try {
                            stream.read(byteBuf)
                        } catch (e: IOException) {
                            break
                        }
                        if (n < 0) break
                        if (n == 0) continue
                        val chars = decode(decoder, byteBuf, n)
                        if (chars.isNotEmpty()) {
                            buffer.feed(chars)
                            emit()
                        }
                    }
                }
            } catch (e: Exception) {
                if (!closed) {
                    buffer.feed("\n[Error: " + (e.message ?: e.toString()) + "]\n")
                    emit()
                }
                rt.log.append("terminal", "Session error: " + (e.message ?: e))
            } finally {
                val wasClosed = closed
                val ranLongEnough = (System.currentTimeMillis() - startedAt) > 1000
                synchronized(writeLock) {
                    input = null
                    descriptor = null
                    fd = -1
                    pid = -1
                }
                started = false
                _ready.value = false
                if (!wasClosed) {
                    buffer.feed("\r\n[Process completed]\r\n")
                    emit()
                    if (ranLongEnough) {
                        // Give the user a fresh shell so the terminal stays usable after a command/exit.
                        kotlinx.coroutines.delay(250)
                        if (!closed) start()
                    } else {
                        buffer.feed("[Shell exited too quickly. Tap the screen to retry.]\r\n")
                        emit()
                    }
                }
            }
        }
        job = localJob
    }

    /** Sends typed text or raw key bytes to the shell or the running program. */
    fun sendRaw(text: String) {
        if (text.isEmpty()) return
        writeRaw(text)
        synchronized(writeLock) { runCatching { input?.flush() } }
    }

    fun clearScreen() {
        buffer.clear()
        emit()
    }

    /** Tells the pseudo-terminal the new screen size, so programs redraw correctly. */
    fun resize(newCols: Int, newRows: Int) {
        val safeCols = newCols.coerceIn(20, 400)
        val safeRows = newRows.coerceIn(5, 200)
        if (safeRows == rows) {
            if (fd >= 0) Pty.resize(fd, safeCols, safeRows)
            return
        }
        rows = safeRows
        val currentFd = fd
        if (currentFd >= 0) Pty.resize(currentFd, safeCols, safeRows)
    }

    fun cancel() {
        closed = true
        val childPid = pid
        val localFd = fd
        synchronized(writeLock) {
            runCatching { input?.close() }
            runCatching { descriptor?.close() }
            input = null
            descriptor = null
            fd = -1
            if (localFd >= 0) runCatching { Pty.kill(childPid, 1) }
            pid = -1
        }
        job?.cancel()
        job = null
    }

    private fun writeRaw(text: String) {
        synchronized(writeLock) {
            val out = input ?: return
            runCatching { out.write(text.toByteArray(Charsets.UTF_8)) }
        }
    }

    private fun decode(decoder: CharsetDecoder, bytes: ByteArray, n: Int): CharSequence {
        val inBuf = ByteBuffer.wrap(bytes, 0, n)
        val outBuf = CharBuffer.allocate(n + 8)
        decoder.decode(inBuf, outBuf, false)
        outBuf.flip()
        return outBuf
    }

    private fun setupCommands(clearScreen: Boolean): String {
        val lines = StringBuilder()
        lines.append("clear() { printf '\\033[2J\\033[H'; }\n")
        lines.append("help() { printf '%s\\n'")
        HELP_LINES.forEach { line -> lines.append(" ").append(ShellScripts.quote(line)) }
        lines.append("; }\n")
        val prelude = ShellScripts.prelude(rt.prefix, php = rt.phpBin, node = File(rt.prefix, "bin/node"))
        if (prelude.isNotBlank()) lines.append(prelude).append('\n')
        lines.append("cd ").append(ShellScripts.quote(siteDir.absolutePath)).append('\n')
        // mksh expands $PWD each time it draws the prompt. Single quotes keep it live.
        lines.append("PS1='\${PWD/#\$HOME/~} \$ '\n")
        if (clearScreen) {
            lines.append("printf 'LaraDroid terminal · %s\\n' ")
                .append(ShellScripts.quote(site.name)).append('\n')
            lines.append("clear\n")
        }
        return lines.toString()
    }

    private fun emit() {
        _screen.value = buffer.snapshot()
    }

    companion object {
        private val HELP_LINES = listOf(
            "Real PTY shell session in the site folder. Commands run with the app's PHP, Go, Rust, Node.js, MariaDB and PostgreSQL.",
            "Examples: ls -la, cd app, php artisan route:list, composer install, git status, npm, top, nano",
            "Keys: CTRL then C stops a command, CTRL then D exits the shell, TAB completes paths,",
            "the arrow keys walk through history, PgUp and PgDn scroll the output."
        )
    }
}
