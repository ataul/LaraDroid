package com.laradroid.app.runtime

import com.laradroid.app.model.Site
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader

/** Result of a Tab press: the new input line and, if ambiguous, the matching names. */
data class Completion(val text: String, val candidates: List<String>)

/**
 * A Termux-like shell session. One `/system/bin/sh` process stays alive for
 * the whole session, so `cd`, variables and shell functions persist. Output
 * goes through [TerminalBuffer] which understands ANSI colors and cursor
 * control. After each command a hidden marker reports the exit code and the
 * working folder, so the session knows when the prompt is ready again.
 */
class TerminalSession(
    private val rt: RuntimeManager,
    private val site: Site,
    private val scope: CoroutineScope,
    cols: Int = 80
) {
    private val siteDir = File(site.dir).canonicalFile
    private val buffer = TerminalBuffer(cols.coerceIn(20, 400))
    val cols: Int get() = buffer.cols

    private val _screen = MutableStateFlow(buffer.snapshot())
    val screen: StateFlow<TerminalScreen> = _screen.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val history = mutableListOf<String>()
    val historySize: Int get() = history.size
    fun historyAt(index: Int): String? = history.getOrNull(index)

    @Volatile private var cwd: File = siteDir
    @Volatile private var process: Process? = null
    @Volatile private var writer: BufferedWriter? = null
    @Volatile private var closed = false
    private var job: Job? = null
    private var started = false
    private var pendingLine: String? = null

    private var markerSeen = false
    private val markerBuf = StringBuilder()
    private val outBuf = StringBuilder()
    private val writeLock = Any()

    val prompt: String
        get() {
            val path = cwd.absolutePath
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
        val localJob = scope.launch(Dispatchers.IO) {
            try {
                rt.ensurePhpIni()
                rt.ensureBinWrappers()
                val env = rt.env(
                    mapOf(
                        "TERM" to "xterm-256color",
                        "COLORTERM" to "truecolor",
                        "PWD" to siteDir.absolutePath,
                        "PS1" to "",
                        "COLUMNS" to buffer.cols.toString()
                    )
                )
                val pb = ProcessBuilder("/system/bin/sh")
                    .directory(siteDir)
                    .redirectErrorStream(true)
                pb.environment().putAll(env)
                val proc = pb.start()
                val w = proc.outputStream.bufferedWriter(Charsets.UTF_8)
                synchronized(writeLock) {
                    process = proc
                    writer = w
                }
                writeRaw("clear() { printf '\\033[2J\\033[H'; }\n")
                writeRaw(ShellScripts.prelude(rt.prefix, php = rt.phpBin, node = File(rt.prefix, "bin/node")) + "\n")
                writeRaw("cd " + ShellScripts.quote(siteDir.absolutePath) + "\n")
                writeRaw("printf 'LaraDroid terminal · %s\\n' " + ShellScripts.quote(site.name) + "\n")
                requestMarker()
                _ready.value = true

                InputStreamReader(proc.inputStream, Charsets.UTF_8).use { reader ->
                    val chunk = CharArray(4096)
                    while (!closed) {
                        val n = reader.read(chunk)
                        if (n < 0) break
                        onOutput(chunk, n)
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
                synchronized(writeLock) {
                    process = null
                    writer = null
                }
                started = false
                _busy.value = false
                _ready.value = false
                if (!wasClosed) {
                    buffer.feed("\n[Process completed]\n")
                    emit()
                }
            }
        }
        job = localJob
    }

    /** Runs a line typed by the user, or passes it to the running program. */
    fun submit(raw: String) {
        val line = raw.trim()
        if (line.isEmpty()) return
        if (_busy.value) {
            sendInput(raw)
            return
        }
        history.add(line)
        when (line) {
            "help" -> {
                printLocal(HELP_LINES, withPrompt = true)
                return
            }
            "clear", "cls" -> {
                clearScreen()
                return
            }
        }
        if (!started) {
            pendingLine = line
            start()
            return
        }
        sendLine(line)
    }

    /** Sends a raw string to the running program (keys such as ESC). */
    fun sendRaw(text: String) {
        writeRaw(text)
        synchronized(writeLock) { runCatching { writer?.flush() } }
    }

    /** Sends one input line to the running program's standard input. */
    private fun sendInput(raw: String) {
        writeRaw(raw + "\n")
        synchronized(writeLock) { runCatching { writer?.flush() } }
    }

    /** Stops the running command but keeps the shell alive. */
    fun interrupt() {
        if (!_busy.value) return
        process?.let { Processes.interruptChildren(it) }
    }

    fun clearScreen() {
        buffer.clear()
        if (_ready.value && !_busy.value) buffer.print(prompt)
        emit()
    }

    fun cancel() {
        closed = true
        process?.let { Processes.killTree(it) }
        process = null
        synchronized(writeLock) { writer = null }
        job?.cancel()
        job = null
    }

    /** Tab completion for commands and file paths, relative to the shell folder. */
    fun complete(line: String): Completion? {
        if (_busy.value) return null
        val lastSpace = line.indexOfLast { it.isWhitespace() }
        val before = line.substring(0, lastSpace + 1)
        val token = line.substring(lastSpace + 1)
        val slash = token.lastIndexOf('/')
        val dirPart = if (slash >= 0) token.substring(0, slash + 1) else ""
        val namePart = token.substring(slash + 1)
        val commandPosition = before.isBlank() && slash < 0

        val names: List<String> = if (commandPosition) {
            val set = sortedSetOf<String>()
            rt.prefix.resolve("bin").listFiles()?.forEach { if (it.isFile && it.name.startsWith(namePart)) set.add(it.name) }
            File("/system/bin").listFiles()?.forEach { if (it.isFile && it.name.startsWith(namePart)) set.add(it.name) }
            BUILTINS.filter { it.startsWith(namePart) }.forEach { set.add(it) }
            set.toList()
        } else {
            val dir = when {
                dirPart.startsWith("~/") -> File(rt.home, dirPart.substring(2))
                dirPart.startsWith("~") -> File(rt.home.absolutePath + dirPart.substring(1))
                dirPart.startsWith("/") -> File(dirPart)
                else -> File(cwd, dirPart.ifEmpty { "." })
            }
            dir.listFiles().orEmpty()
                .filter { it.name.startsWith(namePart) && (!it.name.startsWith(".") || namePart.startsWith(".")) }
                .sortedBy { it.name }
                .map { it.name + if (it.isDirectory) "/" else "" }
        }
        if (names.isEmpty()) return null

        val single = names.size == 1
        val common = if (single) names[0] else longestCommon(names)
        var newText = before + dirPart + common
        if (single && !common.endsWith("/")) newText += " "
        val shown = if (single) emptyList() else names
        if (shown.isNotEmpty()) {
            // Keep the typed line visible above the list of matches.
            buffer.feed(line)
            buffer.feed("\n" + shown.joinToString("  ") + "\n")
            buffer.print(prompt)
            emit()
        }
        return Completion(newText, shown)
    }

    private fun longestCommon(values: List<String>): String {
        if (values.isEmpty()) return ""
        var prefix = values[0]
        for (value in values.drop(1)) {
            var i = 0
            while (i < prefix.length && i < value.length && prefix[i] == value[i]) i++
            prefix = prefix.substring(0, i)
        }
        return prefix
    }

    private fun sendLine(line: String) {
        val w = writer ?: run {
            _busy.value = false
            return
        }
        synchronized(writeLock) {
            _busy.value = true
            try {
                w.write(line)
                w.write("\n")
                w.write(MARKER_CMD)
                w.flush()
            } catch (e: Exception) {
                _busy.value = false
            }
        }
        rt.log.append("terminal", prompt + line)
    }

    private fun requestMarker() = writeRaw(MARKER_CMD)

    private fun writeRaw(text: String) {
        synchronized(writeLock) {
            val w = writer ?: return
            runCatching { w.write(text) }
        }
    }

    private fun onOutput(chunk: CharArray, n: Int) {
        outBuf.setLength(0)
        for (i in 0 until n) {
            val c = chunk[i]
            if (markerSeen) {
                if (c == MARK_END) {
                    markerSeen = false
                    handleMarker(markerBuf.toString())
                    markerBuf.setLength(0)
                } else {
                    markerBuf.append(c)
                }
            } else if (c == MARK_START) {
                if (outBuf.isNotEmpty()) {
                    buffer.feed(outBuf)
                    outBuf.setLength(0)
                }
                markerSeen = true
                markerBuf.setLength(0)
            } else {
                outBuf.append(c)
            }
        }
        if (outBuf.isNotEmpty()) {
            buffer.feed(outBuf)
            outBuf.setLength(0)
        }
        emit()
    }

    private fun handleMarker(payload: String) {
        val sep = payload.lastIndexOf('|')
        if (sep >= 0) {
            val pwd = payload.substring(sep + 1)
            if (pwd.startsWith("/")) cwd = File(pwd)
        }
        buffer.feed("\n")
        buffer.print(prompt)
        _busy.value = false
        emit()
        val next = pendingLine
        pendingLine = null
        if (next != null) sendLine(next)
    }

    private fun printLocal(lines: List<String>, withPrompt: Boolean) {
        buffer.feed("\n" + lines.joinToString("\n") + "\n")
        if (withPrompt) buffer.print(prompt)
        _busy.value = false
        emit()
    }

    private fun emit() {
        _screen.value = buffer.snapshot()
    }

    companion object {
        private const val MARK_START = '\u001E'
        private const val MARK_END = '\u001F'

        // Hidden marker: prints the exit code and working folder after a command.
        private const val MARKER_CMD = "printf '\u001E%s|%s\u001F' \"\$?\" \"\$PWD\"\n"

        private val HELP_LINES = listOf(
            "Real shell session in the site folder. Commands run with the app's PHP, Go, Rust, Node.js, MariaDB and PostgreSQL.",
            "Examples: ls -la, cd app, php artisan route:list, composer install, git status",
            "Keys: CTRL then C stops a command, CTRL then D exits the shell, TAB completes paths,",
            "the arrow keys walk through history, PgUp and PgDn scroll the output."
        )

        private val BUILTINS = listOf(
            "cd", "echo", "pwd", "exit", "export", "set", "unset", "alias", "source",
            "printf", "read", "exec", "command", "type", "true", "false", "test", "clear", "help"
        )
    }
}
