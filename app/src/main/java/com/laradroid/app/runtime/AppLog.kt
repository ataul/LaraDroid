package com.laradroid.app.runtime

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Persistent plain-text log kept in the app's private files folder. */
class AppLog(private val file: File) {

    fun path(): String = file.absolutePath

    @Synchronized
    fun append(tag: String, message: String) {
        file.parentFile?.mkdirs()
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val entry = message.trimEnd().lineSequence().joinToString("\n") { "$stamp [$tag] $it" } + "\n"
        file.appendText(entry)
        trim()
    }

    @Synchronized
    fun read(): String = if (file.exists()) file.readText() else ""

    @Synchronized
    fun clear() {
        if (file.exists()) file.delete()
    }

    private fun trim() {
        if (file.length() <= MAX_BYTES) return
        val text = file.readText()
        val kept = text.takeLast((MAX_BYTES * 3 / 4).toInt())
        // Drop the first partial line.
        val start = kept.indexOf('\n')
        file.writeText(if (start >= 0) kept.substring(start + 1) else kept)
    }

    companion object {
        private const val MAX_BYTES = 512 * 1024L
    }
}
