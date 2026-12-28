package com.laradroid.app.file

import java.io.File

data class FileEntry(val name: String, val isDir: Boolean, val size: Long)

/** Lists files inside a site folder. Paths are relative to the site folder. */
object FileTree {
    const val MAX_EDIT_BYTES = 1_000_000L

    /** Maps a relative path to a file inside [root]. Returns null for paths outside [root]. */
    fun resolve(root: File, rel: String): File? {
        if (rel.contains('\u0000')) return null
        val rootPath = root.canonicalFile
        val target = if (rel.isEmpty()) rootPath else File(rootPath, rel).canonicalFile
        val base = rootPath.path
        val path = target.path
        return if (path == base || path.startsWith(base + File.separator)) target else null
    }

    fun join(dir: String, name: String): String = if (dir.isEmpty()) name else "$dir/$name"

    fun parent(dir: String): String = if (dir.contains('/')) dir.substringBeforeLast('/') else ""

    fun list(root: File, rel: String): List<FileEntry> {
        val dir = resolve(root, rel) ?: return emptyList()
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles().orEmpty()
            .filter { it.name != ".git" }
            .map { FileEntry(it.name, it.isDirectory, if (it.isDirectory) 0L else it.length()) }
            .sortedWith(compareByDescending<FileEntry> { it.isDir }.thenBy { it.name.lowercase() })
    }

    /** Returns the file text, or null if the file is too large or looks binary. */
    fun readText(file: File): String? {
        if (!file.isFile || file.length() > MAX_EDIT_BYTES) return null
        val bytes = file.readBytes()
        if (bytes.any { it == 0.toByte() }) return null
        return String(bytes, Charsets.UTF_8)
    }

    fun isValidName(name: String): Boolean {
        val n = name.trim()
        return n.isNotEmpty() && n != "." && n != ".." && !n.contains('/') && !n.contains('\\') && !n.contains('\u0000')
    }
}
