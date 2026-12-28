package com.laradroid.app.runtime

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/**
 * Termux binaries (php, git, ...) have the Termux shell path compiled in:
 *   /data/data/com.termux/files/usr/bin/sh
 * That path does not exist inside this app, so shell calls from PHP (proc_open,
 * Composer scripts) fail with exit code 127.
 *
 * This replaces that path with Android's /system/bin/sh.
 * ELF binaries are patched in place (the shorter path is padded with NUL bytes).
 * Small text scripts get the path replaced and are rewritten.
 */
object ShellPathFixer {
    private const val TERMUX_SHELL = "/data/data/com.termux/files/usr/bin/sh"
    private const val ANDROID_SHELL = "/system/bin/sh"
    private const val MAX_TEXT_SCRIPT_BYTES = 2_000_000L

    /** Files that can call a shell. */
    private val BIN_TARGETS = listOf("php", "php-cgi", "phpdbg", "git", "scalar", "git-shell")

    fun patch(prefix: File): Int {
        var changed = 0
        val targets = mutableListOf<File>()
        for (name in BIN_TARGETS) {
            val file = File(prefix, "bin/$name")
            if (file.isFile && !Files.isSymbolicLink(file.toPath())) targets += file
        }
        File(prefix, "libexec/git-core").takeIf { it.isDirectory }?.listFiles()?.forEach { file ->
            if (file.isFile && !Files.isSymbolicLink(file.toPath())) targets += file
        }
        for (file in targets) {
            try {
                if (patchFile(file)) changed++
            } catch (e: Exception) {
                // Keep the rest working.
            }
        }
        return changed
    }

    private fun patchFile(file: File): Boolean {
        val needle = TERMUX_SHELL.toByteArray(Charsets.US_ASCII)
        val replacement = ANDROID_SHELL.toByteArray(Charsets.US_ASCII)
        val len = file.length()
        if (len < needle.size) return false

        if (len <= MAX_TEXT_SCRIPT_BYTES) {
            val bytes = file.readBytes()
            val binary = bytes.any { it == 0.toByte() }
            if (!binary) {
                val text = String(bytes, Charsets.UTF_8)
                if (!text.contains(TERMUX_SHELL)) return false
                file.writeText(text.replace(TERMUX_SHELL, ANDROID_SHELL))
                return true
            }
        }

        RandomAccessFile(file, "rw").use { raf ->
            val hits = findOffsets(raf, len, needle)
            if (hits.isEmpty()) return false
            val pad = ByteArray((needle.size - replacement.size).coerceAtLeast(0))
            for (offset in hits) {
                raf.seek(offset)
                raf.write(replacement)
                if (pad.isNotEmpty()) raf.write(pad)
            }
            return true
        }
    }

    private fun findOffsets(raf: RandomAccessFile, len: Long, needle: ByteArray): List<Long> {
        val hits = ArrayList<Long>()
        val readBuf = ByteArray(64 * 1024)
        var tail = ByteArray(0)
        var pos = 0L
        while (pos < len) {
            raf.seek(pos)
            val n = raf.read(readBuf, 0, minOf(readBuf.size.toLong(), len - pos).toInt())
            if (n <= 0) break
            val data = ByteArray(tail.size + n)
            System.arraycopy(tail, 0, data, 0, tail.size)
            System.arraycopy(readBuf, 0, data, tail.size, n)
            val dataStart = pos - tail.size
            var i = 0
            while (true) {
                val idx = indexOf(data, needle, i)
                if (idx < 0) break
                hits += dataStart + idx
                i = idx + 1
            }
            val keep = minOf(needle.size - 1, data.size)
            tail = data.copyOfRange(data.size - keep, data.size)
            pos += n
        }
        return hits
    }

    private fun indexOf(data: ByteArray, needle: ByteArray, from: Int): Int {
        val last = data.size - needle.size
        if (last < 0) return -1
        var i = from.coerceAtLeast(0)
        outer@ while (i <= last) {
            for (j in needle.indices) {
                if (data[i + j] != needle[j]) {
                    i++
                    continue@outer
                }
            }
            return i
        }
        return -1
    }
}
