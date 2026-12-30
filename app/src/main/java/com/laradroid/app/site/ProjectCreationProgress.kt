package com.laradroid.app.site

import java.io.File

/**
 * Progress for the single `laravel new` command.
 *
 * The Laravel CLI captures Composer/npm output internally and prints one line
 * only when a whole step finishes. We therefore combine those completion
 * markers with files written to the project folder and a gentle time-based
 * creep toward the end of the current step, so the dialog keeps moving even
 * while an external command is busy and silent.
 */
internal class ProjectCreationProgress(
    private val stages: List<Stage>,
    private val emit: (String, Int) -> Unit,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    data class Stage(
        val label: String,
        val completionMarker: String?,
        val endPercent: Int,
        val detail: (() -> String?)? = null
    )

    private var completed = -1
    private var floorPercent = START_PERCENT
    private var phaseStartedAt = clock()
    private var lastPercent = -1
    private var lastMessage = ""
    private var finished = false

    @Synchronized
    fun start() {
        emitCurrent(force = true)
    }

    /** Handle one line of output from `laravel new`. */
    @Synchronized
    fun onOutputLine(rawLine: String) {
        if (finished) return
        val line = cleanLine(rawLine)
        if (line.isEmpty()) return
        var matched = -1
        for (index in stages.indices) {
            val marker = stages[index].completionMarker ?: continue
            if (index > completed && line.contains(marker, ignoreCase = true)) matched = index
        }
        if (matched > completed) {
            completed = matched
            floorPercent = maxOf(floorPercent, stages[matched].endPercent)
            phaseStartedAt = clock()
            emitCurrent(force = true)
        }
    }

    /** Refresh the time-based part of the progress. Call periodically while the command runs. */
    @Synchronized
    fun poll() {
        if (!finished) emitCurrent(force = false)
    }

    @Synchronized
    fun complete(message: String = "Project created") {
        if (finished) return
        finished = true
        lastMessage = message
        lastPercent = 100
        emit(message, 100)
    }

    private fun emitCurrent(force: Boolean) {
        val stageIndex = completed + 1
        val cap = if (stageIndex < stages.size) stages[stageIndex].endPercent else FINAL_PERCENT
        val span = (cap - floorPercent).coerceAtLeast(0)
        val elapsed = (clock() - phaseStartedAt).coerceAtLeast(0L)
        val crept = if (span <= 0) {
            floorPercent
        } else {
            floorPercent + ((span * elapsed.toDouble()) / (elapsed + CREEP_WINDOW_MS)).toInt()
        }
        val percent = maxOf(lastPercent, floorPercent, crept).coerceIn(0, FINAL_PERCENT)
        val message = messageFor(stageIndex)
        if (!force && percent == lastPercent && message == lastMessage) return
        lastPercent = percent
        lastMessage = message
        emit(message, percent)
    }

    private fun messageFor(stageIndex: Int): String {
        if (stageIndex >= stages.size) return "Finishing project…"
        val stage = stages[stageIndex]
        val detail = stage.detail?.invoke()?.trim()?.takeIf { it.isNotEmpty() }
        return if (detail == null) stage.label else "${stage.label} $detail"
    }

    companion object {
        const val START_PERCENT = 2
        const val FINAL_PERCENT = 99
        private const val CREEP_WINDOW_MS = 45_000.0

        private val ANSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
        private val LEADING_RAIL = Regex("^[\\s│╭╰├└─]*")
        private val LEADING_SYMBOL = Regex("^[✔✓●•]\\s*")

        fun cleanLine(raw: String): String =
            raw.replace(ANSI, "")
                .replace(LEADING_RAIL, "")
                .replace(LEADING_SYMBOL, "")
                .trim()

        fun composerPackageCount(dir: File): Int {
            val vendor = File(dir, "vendor")
            if (!vendor.isDirectory) return 0
            var count = 0
            vendor.listFiles()?.forEach { owner ->
                if (owner.isDirectory && owner.name != "composer" && owner.name != "bin") {
                    count += owner.listFiles()?.count { it.isDirectory } ?: 0
                }
            }
            return count
        }

        fun nodeModuleCount(dir: File): Int {
            val modules = File(dir, "node_modules")
            if (!modules.isDirectory) return 0
            return modules.listFiles()?.count { !it.name.startsWith(".") } ?: 0
        }
    }
}
