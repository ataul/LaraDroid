package com.laradroid.app.runtime

import org.apache.commons.compress.archivers.ar.ArArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Paths

/**
 * Extracts a Termux .deb package into an app-private prefix folder.
 * Paths are rewritten from /data/data/com.termux/files/usr to [prefixDir].
 */
object DebExtractor {
    fun extract(debFile: File, prefixDir: File, onEntry: (String) -> Unit = {}) {
        ArArchiveInputStream(BufferedInputStream(FileInputStream(debFile))).use { ar ->
            while (true) {
                val entry = ar.nextEntry ?: break
                val name = entry.name
                if (!name.startsWith("data.tar")) continue
                val data: InputStream = when {
                    name.endsWith(".xz") -> XZCompressorInputStream(ar)
                    name.endsWith(".gz") -> GzipCompressorInputStream(ar)
                    name.endsWith(".tar") -> ar
                    else -> throw IllegalStateException("Unsupported deb compression: $name")
                }
                extractTar(data, prefixDir, onEntry)
                return
            }
        }
        throw IllegalStateException("No data.tar member found in ${debFile.name}")
    }

    private fun extractTar(data: InputStream, prefixDir: File, onEntry: (String) -> Unit) {
        val prefixPath = prefixDir.absolutePath.trimEnd('/')
        TarArchiveInputStream(data).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                val rawName = entry.name.removePrefix("./")
                val idx = rawName.indexOf(TermuxRepo.TERMUX_PREFIX)
                if (idx < 0) continue
                val rel = rawName.substring(idx + TermuxRepo.TERMUX_PREFIX.length).trimStart('/')
                if (rel.isEmpty() || rel.contains("..")) continue

                val dest = File(prefixDir, rel)
                try {
                    when {
                        entry.isDirectory -> dest.mkdirs()
                        entry.isSymbolicLink -> {
                            dest.parentFile?.mkdirs()
                            rewriteLinkTarget(entry.linkName, prefixPath)?.let { target ->
                                if (dest.exists()) dest.delete()
                                Files.createSymbolicLink(dest.toPath(), Paths.get(target))
                            }
                        }
                        entry.isLink -> {
                            dest.parentFile?.mkdirs()
                            val target = mapPrefixPath(entry.linkName, prefixPath)
                            val targetFile = if (target != null) File(target) else null
                            if (targetFile != null && targetFile.exists()) {
                                if (dest.exists()) dest.delete()
                                try {
                                    Files.createLink(dest.toPath(), targetFile.toPath())
                                } catch (e: Exception) {
                                    targetFile.copyTo(dest, overwrite = true)
                                }
                            }
                        }
                        else -> {
                            dest.parentFile?.mkdirs()
                            FileOutputStream(dest).use { out -> tar.copyTo(out) }
                            val mode = entry.mode
                            if (mode and 0b001_001_001 != 0) {
                                dest.setExecutable(true, false)
                            }
                        }
                    }
                    onEntry(rel)
                } catch (e: Exception) {
                    // Symlink or read-only entry: keep the rest of the package.
                }
            }
        }
    }

    private fun mapPrefixPath(rawPath: String, prefixPath: String): String? {
        val path = rawPath.removePrefix("./")
        return when {
            path.startsWith("/${TermuxRepo.TERMUX_PREFIX}") ->
                prefixPath + path.removePrefix("/${TermuxRepo.TERMUX_PREFIX}")
            path.startsWith(TermuxRepo.TERMUX_PREFIX) ->
                prefixPath + "/" + path.removePrefix(TermuxRepo.TERMUX_PREFIX).trimStart('/')
            else -> null
        }
    }

    private fun rewriteLinkTarget(target: String, prefixPath: String): String? {
        val mapped = mapPrefixPath(target, prefixPath)
        if (mapped != null) return mapped
        // Relative symlink: keep it as-is, but reject empty targets.
        return target.ifEmpty { null }
    }
}
