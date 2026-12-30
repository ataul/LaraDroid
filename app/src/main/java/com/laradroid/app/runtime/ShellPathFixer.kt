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
    private const val GO_RESOLV_CONF_SUFFIX = "/etc/resolv.conf"
    private const val ANDROID_SHMEM_LIB = "lib/libandroid-shmem.so"
    private val SHMEM_KEY_NAME = Regex("^k[0-9]+$")

    /** Files that can call a shell. */
    private val BIN_TARGETS = listOf("php", "php-cgi", "phpdbg", "git", "scalar", "git-shell", "curl", "tar")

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
                if (patchFile(file, TERMUX_SHELL, ANDROID_SHELL)) changed++
            } catch (e: Exception) {
                // Keep the rest working.
            }
        }
        return changed
    }

    private fun termuxResolvConfPath(): String = "/" + TermuxRepo.TERMUX_PREFIX + GO_RESOLV_CONF_SUFFIX

    private fun androidShmemKeyFormat(): String =
        "/" + TermuxRepo.TERMUX_PREFIX + "/tmp/ashv_key_%d"

    /**
     * Termux's libandroid-shmem puts its SysV shared-memory key symlinks under
     * the compiled-in Termux tmp path, which does not exist here. When symlink()
     * fails, shmget() loops forever, so PostgreSQL initdb and postgres hang at
     * "selecting default max_connections". Use a directory in our own tmp path
     * instead. The replacement must fit in the compiled-in string.
     */
    fun shmemKeyDir(tmpDir: File): File? {
        val maxDirLength = androidShmemKeyFormat().length - "/k%d".length
        return listOf(File(tmpDir, "s"), tmpDir)
            .firstOrNull { it.absolutePath.trimEnd('/').length <= maxDirLength }
    }

    /** Patches libandroid-shmem.so so key symlinks use [tmpDir]. Returns 1 if changed. */
    fun patchAndroidShmem(prefix: File, tmpDir: File): Int {
        val lib = File(prefix, ANDROID_SHMEM_LIB)
        if (!lib.isFile) return 0
        val dir = shmemKeyDir(tmpDir) ?: return 0
        dir.mkdirs()
        val replacement = dir.absolutePath.trimEnd('/') + "/k%d"
        val needle = androidShmemKeyFormat()
        if (replacement.length > needle.length) return 0
        return try {
            if (patchFile(lib, needle, replacement)) 1 else 0
        } catch (e: Exception) {
            0
        }
    }

    /** Removes leftover key symlinks that a dead process may have left behind. */
    fun clearAndroidShmemKeys(tmpDir: File) {
        val dir = shmemKeyDir(tmpDir) ?: return
        if (!dir.isDirectory) return
        dir.listFiles()?.forEach { file ->
            if (SHMEM_KEY_NAME.matches(file.name)) runCatching { file.delete() }
        }
    }

    /**
     * Returns the short path used to store Go's resolv.conf inside the app prefix.
     * Go's string constants carry an explicit length, so the replacement must be
     * exactly as long as the compiled-in Termux path (no NUL padding).
     */
    fun goResolvConfFile(prefix: File): File? {
        val prefixPath = prefix.absolutePath.trimEnd('/')
        val nameLength = termuxResolvConfPath().length - prefixPath.length - 1
        if (nameLength < 1) return null
        val stem = "go-dns"
        val name = if (nameLength <= stem.length) {
            stem.take(nameLength)
        } else {
            stem + "x".repeat(nameLength - stem.length)
        }
        return File(prefixPath, name)
    }

    /**
     * Termux's Go toolchain patches the standard library to read
     * $TERMUX_PREFIX/etc/resolv.conf. That path does not exist in this app,
     * so Go binaries fall back to [::1]:53 and DNS fails. Replace the compiled-in
     * path in the Go toolchain, its stdlib sources and the Laravel CLI with a
     * same-length path under our prefix.
     */
    fun patchGoResolvConf(prefix: File): Int {
        val resolvFile = goResolvConfFile(prefix) ?: return 0
        val oldPath = termuxResolvConfPath()
        val newPath = resolvFile.absolutePath
        if (oldPath.toByteArray(Charsets.US_ASCII).size != newPath.toByteArray(Charsets.US_ASCII).size) return 0

        val targets = mutableListOf<File>()
        fun addRegular(file: File) {
            if (file.isFile && !Files.isSymbolicLink(file.toPath())) targets += file
        }
        File(prefix, "lib/go/bin").takeIf { it.isDirectory }?.listFiles()?.forEach(::addRegular)
        File(prefix, "lib/go/pkg/tool").takeIf { it.isDirectory }?.walkTopDown()?.forEach(::addRegular)
        File(prefix, "lib/go/src/net").takeIf { it.isDirectory }?.listFiles()?.forEach { file ->
            if (file.name.endsWith(".go")) addRegular(file)
        }
        addRegular(File(prefix, "bin/laravel"))

        var changed = 0
        for (file in targets.distinct()) {
            try {
                if (patchFile(file, oldPath, newPath)) changed++
            } catch (e: Exception) {
                // Keep the rest working.
            }
        }
        return changed
    }

    private fun patchFile(file: File, needleText: String, replacementText: String): Boolean {
        val needle = needleText.toByteArray(Charsets.US_ASCII)
        val replacement = replacementText.toByteArray(Charsets.US_ASCII)
        val len = file.length()
        if (len < needle.size) return false

        if (len <= MAX_TEXT_SCRIPT_BYTES) {
            val bytes = file.readBytes()
            val binary = bytes.any { it == 0.toByte() }
            if (!binary) {
                val text = String(bytes, Charsets.UTF_8)
                if (!text.contains(needleText)) return false
                file.writeText(text.replace(needleText, replacementText))
                return true
            }
        }

        if (replacement.size > needle.size) return false
        RandomAccessFile(file, "rw").use { raf ->
            val hits = findOffsets(raf, len, needle)
            if (hits.isEmpty()) return false
            val pad = ByteArray(needle.size - replacement.size)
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
