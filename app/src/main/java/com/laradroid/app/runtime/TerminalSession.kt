package com.laradroid.app.runtime

import com.laradroid.app.model.Site
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

enum class TerminalLineKind { SYSTEM, INPUT, OUTPUT, ERROR }

data class TerminalLine(val text: String, val kind: TerminalLineKind)

/**
 * Runs shell commands in a site's folder with the app's runtime environment.
 * Commands are executed one at a time through /system/bin/sh; the working
 * directory and command history persist for the lifetime of the session.
 */
class TerminalSession(
    private val rt: RuntimeManager,
    private val site: Site,
    private val scope: CoroutineScope
) {
    private var cwd = File(site.dir).canonicalFile
    private var previousDir: File? = null
    private val history = mutableListOf<String>()
    private val _lines = MutableStateFlow<List<TerminalLine>>(emptyList())
    val lines: StateFlow<List<TerminalLine>> = _lines.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private var process: Process? = null
    private var job: Job? = null

    val historySize: Int get() = history.size

    init {
        _lines.value = listOf(
            TerminalLine("LaraDroid terminal · " + site.name, TerminalLineKind.SYSTEM),
            TerminalLine("Folder: " + site.dir, TerminalLineKind.SYSTEM),
            TerminalLine("Type 'help' for hints, 'clear' to clear the screen.", TerminalLineKind.SYSTEM),
            TerminalLine("", TerminalLineKind.SYSTEM)
        )
    }

    val prompt: String
        get() {
            val rel = cwd.relativeTo(File(site.dir).canonicalFile).path
            val label = if (rel.isEmpty() || rel == ".") "." else rel
            return site.name + ":" + label + "$ "
        }

    fun historyAt(index: Int): String? = history.getOrNull(index)

    fun clear() {
        _lines.value = emptyList()
    }

    fun submit(raw: String) {
        if (_busy.value) return
        val command = raw.trim()
        if (command.isEmpty()) return
        history.add(command)
        append(TerminalLine(prompt + command, TerminalLineKind.INPUT))
        when (command) {
            "clear", "cls" -> {
                clear()
                return
            }
            "help" -> {
                append(
                    listOf(
                        TerminalLine("Run any shell command in the site folder.", TerminalLineKind.SYSTEM),
                        TerminalLine("Examples: ls -la, php artisan route:list, composer install, git status", TerminalLineKind.SYSTEM),
                        TerminalLine("Built in: cd <dir>, cd -, clear, help", TerminalLineKind.SYSTEM)
                    )
                )
                return
            }
        }
        val cdArg = simpleCdArg(command)
        if (cdArg != null) {
            changeDir(cdArg)
            return
        }
        run(command)
    }

    fun cancel() {
        job?.cancel()
        job = null
        process?.let { Processes.killTree(it) }
        process = null
        _busy.value = false
    }

    private fun simpleCdArg(command: String): String? {
        if (command != "cd" && !command.startsWith("cd ")) return null
        val arg = command.removePrefix("cd").trim()
        if (arg.any { it == '\u0060' || it in "&|;<>$()\\\"'" }) return null
        return arg
    }

    private fun changeDir(arg: String) {
        val target = when {
            arg.isEmpty() || arg == "~" -> rt.home.canonicalFile
            arg.startsWith("~/") -> File(rt.home, arg.removePrefix("~/")).canonicalFile
            arg.startsWith("~") -> File(rt.home.absolutePath + arg.removePrefix("~")).canonicalFile
            arg == "-" -> previousDir ?: rt.home.canonicalFile
            arg.startsWith("/") -> File(arg).canonicalFile
            else -> File(cwd, arg).canonicalFile
        }
        if (!target.isDirectory) {
            append(TerminalLine("cd: no such directory: $arg", TerminalLineKind.ERROR))
        } else {
            previousDir = cwd
            cwd = target
        }
    }

    private fun run(command: String) {
        _busy.value = true
        job = scope.launch(Dispatchers.IO) {
            val batch = mutableListOf<TerminalLine>()
            try {
                rt.ensurePhpIni()
                rt.ensureBinWrappers()
                val script = ShellScripts.prelude(rt.prefix, php = rt.phpBin) + command
                val pb = ProcessBuilder("/system/bin/sh", "-c", script)
                    .directory(cwd)
                    .redirectErrorStream(true)
                pb.environment().putAll(
                    rt.env(
                        mapOf(
                            "PWD" to cwd.absolutePath,
                            "TERM" to "dumb",
                            "PS1" to prompt
                        )
                    )
                )
                val proc = pb.start()
                process = proc
                proc.inputStream.bufferedReader().use { reader ->
                    reader.forEachLine { line ->
                        batch.add(TerminalLine(line, TerminalLineKind.OUTPUT))
                        if (batch.size >= 40) {
                            append(batch.toList())
                            batch.clear()
                        }
                    }
                }
                val code = proc.waitFor()
                if (batch.isNotEmpty()) append(batch.toList())
                if (code != 0) append(TerminalLine("exit $code", TerminalLineKind.ERROR))
                rt.log.append("terminal", prompt + command + " (exit $code)")
            } catch (e: Exception) {
                if (batch.isNotEmpty()) append(batch.toList())
                append(TerminalLine("Error: " + (e.message ?: e.toString()), TerminalLineKind.ERROR))
                rt.log.append("terminal", "FAILED: $command: " + (e.message ?: e))
            } finally {
                process = null
                _busy.value = false
            }
        }
        job?.invokeOnCompletion { if (it != null) _busy.value = false }
    }

    private fun append(line: TerminalLine) = append(listOf(line))

    private fun append(newLines: List<TerminalLine>) {
        val current = _lines.value.toMutableList()
        current.addAll(newLines)
        while (current.size > 600) current.removeAt(0)
        _lines.value = current
    }
}
