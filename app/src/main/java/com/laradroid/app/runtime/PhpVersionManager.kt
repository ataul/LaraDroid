package com.laradroid.app.runtime

import com.laradroid.app.model.PhpVersionInfo
import com.laradroid.app.model.PhpVersionSource
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Paths

/**
 * Manages multiple PHP runtime binaries alongside the default Termux installation.
 * Custom versions live under [versionsDir]/<id>/ with their own optional lib/ directory.
 */
class PhpVersionManager(
    private val versionsDir: File,
    private val prefix: File
) {
    private val activeFile = File(versionsDir, ".active")

    fun listVersions(): List<PhpVersionInfo> {
        val entries = mutableListOf<PhpVersionInfo>()
        val termuxBin = File(prefix, "bin/php")
        val termuxMarker = File(prefix, ".laradroid-php")
        if (termuxMarker.exists() && termuxBin.isFile) {
            val ver = termuxMarker.readText().trim().ifEmpty { "latest" }
            entries += PhpVersionInfo(
                id = TERMUX_ID,
                label = "PHP $ver (Termux)",
                version = ver,
                source = PhpVersionSource.TERMUX,
                binaryPath = termuxBin.absolutePath,
                rootDir = null,
                active = false
            )
        }

        val customDirs = versionsDir.listFiles().orEmpty()
            .filter { it.isDirectory && !it.name.startsWith('.') }
            .sortedBy { it.name.lowercase() }

        for (dir in customDirs) {
            val bin = File(dir, "bin/php")
            if (!bin.isFile) continue
            val meta = readMeta(dir)
            val id = meta?.optString("id")?.takeIf { it.isNotBlank() } ?: dir.name
            val version = meta?.optString("version")?.takeIf { it.isNotBlank() } ?: dir.name
            val source = PhpVersionSource.fromKey(meta?.optString("source"))
            val label = meta?.optString("label")?.takeIf { it.isNotBlank() }
                ?: "PHP $version (${source.label})"
            entries += PhpVersionInfo(
                id = id,
                label = label,
                version = version,
                source = source,
                binaryPath = bin.absolutePath,
                rootDir = dir.absolutePath,
                active = false
            )
        }

        if (entries.isEmpty()) return emptyList()

        val savedId = readActiveId()
        val activeId = when {
            savedId != null && entries.any { it.id == savedId } -> savedId
            entries.any { it.id == TERMUX_ID } -> TERMUX_ID
            else -> entries.first().id
        }
        return entries.map { it.copy(active = it.id == activeId) }
    }

    fun activeVersion(): PhpVersionInfo? = listVersions().firstOrNull { it.active }

    fun activeBinary(): File =
        activeVersion()?.let { File(it.binaryPath) } ?: File(prefix, "bin/php")

    fun activeRootDir(): File? =
        activeVersion()?.rootDir?.let { File(it) }

    fun selectVersion(id: String): PhpVersionInfo {
        val found = listVersions().firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("PHP version not found: $id")
        versionsDir.mkdirs()
        activeFile.writeText(found.id)
        return found.copy(active = true)
    }

    fun deleteVersion(id: String) {
        if (id == TERMUX_ID) {
            throw IllegalArgumentException("The default Termux PHP runtime cannot be removed here.")
        }
        val target = listVersions().firstOrNull { it.id == id }?.rootDir?.let { File(it) }
            ?: return
        target.deleteRecursively()
        if (readActiveId() == id) {
            if (activeFile.exists()) activeFile.delete()
        }
    }

    fun updateVersionMetadata(id: String, detectedVersion: String, labelOverride: String? = null): PhpVersionInfo {
        val current = listVersions().firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("PHP version not found: $id")
        val rootPath = current.rootDir ?: return current
        val dir = File(rootPath)
        val newLabel = labelOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: "PHP $detectedVersion (${current.source.label})"
        writeMeta(dir, current.id, newLabel, detectedVersion, current.source)
        return current.copy(version = detectedVersion, label = newLabel)
    }

    /**
     * Installs a PHP runtime from a local .deb, .tar.gz, .tgz, .tar.xz, .txz, or .tar archive
     * into an isolated directory under [versionsDir].
     */
    fun installFromArchive(
        archiveFile: File,
        labelInput: String? = null,
        source: PhpVersionSource = PhpVersionSource.IMPORTED
    ): PhpVersionInfo {
        if (!archiveFile.isFile) {
            throw IllegalArgumentException("Archive file not found: ${archiveFile.name}")
        }
        versionsDir.mkdirs()
        val staging = File(versionsDir, ".tmp-${System.currentTimeMillis()}")
        staging.mkdirs()
        try {
            val lower = archiveFile.name.lowercase()
            when {
                lower.endsWith(".deb") -> DebExtractor.extract(archiveFile, staging)
                lower.endsWith(".tar.gz") || lower.endsWith(".tgz") ->
                    BufferedInputStream(FileInputStream(archiveFile)).use { bis ->
                        GzipCompressorInputStream(bis).use { gz -> extractTar(gz, staging) }
                    }
                lower.endsWith(".tar.xz") || lower.endsWith(".txz") ->
                    BufferedInputStream(FileInputStream(archiveFile)).use { bis ->
                        XZCompressorInputStream(bis).use { xz -> extractTar(xz, staging) }
                    }
                lower.endsWith(".tar") ->
                    BufferedInputStream(FileInputStream(archiveFile)).use { bis ->
                        extractTar(bis, staging)
                    }
                else -> throw IllegalArgumentException(
                    "Unsupported file type '${archiveFile.name}'. Use .deb, .tar.gz, .tgz, .tar.xz, or .tar."
                )
            }
            return finalizeStaging(staging, archiveFile.name, labelInput, source)
        } catch (e: Exception) {
            staging.deleteRecursively()
            throw e
        }
    }

    /**
     * Creates a staging directory for multi-package Termux repository installs (e.g. php + deps)
     * and promotes it into [versionsDir] with [finalizeStaging].
     */
    fun createStagingDir(): File {
        versionsDir.mkdirs()
        val staging = File(versionsDir, ".tmp-${System.currentTimeMillis()}")
        staging.mkdirs()
        return staging
    }

    fun finalizeStaging(
        staging: File,
        sourceName: String,
        labelInput: String? = null,
        source: PhpVersionSource
    ): PhpVersionInfo {
        val phpRoot = locatePhpRoot(staging)
            ?: throw IllegalStateException(
                "No PHP binary (bin/php) found in $sourceName. Ensure it is a valid Android/Termux PHP package."
            )

        // Ensure bin/php exists directly inside phpRoot/bin/php.
        val binDir = File(phpRoot, "bin")
        binDir.mkdirs()
        val phpExe = File(binDir, "php")
        if (!phpExe.isFile) {
            val topPhp = File(phpRoot, "php")
            if (topPhp.isFile) {
                topPhp.copyTo(phpExe, overwrite = true)
                topPhp.delete()
            } else {
                throw IllegalStateException("PHP binary missing after extraction.")
            }
        }

        // Make binaries executable.
        binDir.listFiles().orEmpty().forEach { f ->
            if (f.isFile && !f.setExecutable(true)) f.setExecutable(true, false)
        }
        ShellPathFixer.patch(phpRoot)

        val inferredVersion = inferVersionFromName(sourceName)
        val cleanLabelInput = labelInput?.trim()?.takeIf { it.isNotEmpty() }
        val version = inferredVersion
        val id = sanitizeId(cleanLabelInput ?: inferredVersion, fallback = "php-${System.currentTimeMillis()}")
        val finalLabel = cleanLabelInput ?: "PHP $version (${source.label})"

        val dest = File(versionsDir, id)
        if (dest.exists()) dest.deleteRecursively()

        if (phpRoot.canonicalPath == staging.canonicalPath) {
            if (!staging.renameTo(dest)) {
                staging.copyRecursively(dest, overwrite = true)
                staging.deleteRecursively()
            }
        } else {
            if (!phpRoot.renameTo(dest)) {
                phpRoot.copyRecursively(dest, overwrite = true)
            }
            staging.deleteRecursively()
        }

        writeMeta(dest, id, finalLabel, version, source)

        return PhpVersionInfo(
            id = id,
            label = finalLabel,
            version = version,
            source = source,
            binaryPath = File(dest, "bin/php").absolutePath,
            rootDir = dest.absolutePath,
            active = readActiveId() == id
        )
    }

    private fun readActiveId(): String? =
        activeFile.takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null }

    private fun readMeta(dir: File): JSONObject? {
        val file = File(dir, META_FILE)
        if (!file.isFile) return null
        return runCatching { JSONObject(file.readText()) }.getOrNull()
    }

    private fun writeMeta(
        dir: File,
        id: String,
        label: String,
        version: String,
        source: PhpVersionSource
    ) {
        val json = JSONObject()
            .put("id", id)
            .put("label", label)
            .put("version", version)
            .put("source", source.key)
            .put("installedAt", System.currentTimeMillis())
        File(dir, META_FILE).writeText(json.toString())
    }

    private fun locatePhpRoot(dir: File): File? {
        if (File(dir, "bin/php").isFile) return dir
        if (File(dir, "php").isFile) return dir
        val subDirs = dir.listFiles().orEmpty().filter { it.isDirectory }
        for (sub in subDirs) {
            if (File(sub, "bin/php").isFile) return sub
            if (File(sub, "php").isFile) return sub
        }
        return null
    }

    private fun extractTar(input: InputStream, destRoot: File) {
        val rootCanonical = destRoot.canonicalFile
        TarArchiveInputStream(input).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                val rawName = entry.name.removePrefix("./").trimStart('/')
                if (rawName.isEmpty() || rawName.contains("..")) continue
                val dest = File(destRoot, rawName)
                if (!dest.canonicalPath.startsWith(rootCanonical.path)) continue
                try {
                    when {
                        entry.isDirectory -> dest.mkdirs()
                        entry.isSymbolicLink -> {
                            dest.parentFile?.mkdirs()
                            val link = entry.linkName
                            if (link.isNotEmpty() && !link.startsWith('/')) {
                                if (dest.exists()) dest.delete()
                                Files.createSymbolicLink(dest.toPath(), Paths.get(link))
                            }
                        }
                        entry.isLink -> {
                            val linkTarget = File(destRoot, entry.linkName.removePrefix("./").trimStart('/'))
                            if (linkTarget.exists() && linkTarget.canonicalPath.startsWith(rootCanonical.path)) {
                                dest.parentFile?.mkdirs()
                                if (dest.exists()) dest.delete()
                                try {
                                    Files.createLink(dest.toPath(), linkTarget.toPath())
                                } catch (e: Exception) {
                                    linkTarget.copyTo(dest, overwrite = true)
                                }
                            }
                        }
                        else -> {
                            dest.parentFile?.mkdirs()
                            FileOutputStream(dest).use { out -> tar.copyTo(out) }
                            if (entry.mode and 0b001_001_001 != 0) {
                                dest.setExecutable(true, false)
                            }
                        }
                    }
                } catch (e: Exception) {
                    // Keep extracting remaining files if a symlink/entry fails.
                }
            }
        }
    }

    companion object {
        const val TERMUX_ID = "termux"
        private const val META_FILE = ".laradroid-meta"
        private val VERSION_REGEX = Regex(
            "(\\d+\\.\\d+(?:\\.\\d+)?(?:[-+~](?:(?:alpha|beta|rc|dev)[A-Za-z0-9.]*|\\d+(?![A-Za-z])))?)",
            RegexOption.IGNORE_CASE
        )

        fun inferVersionFromName(fileName: String): String {
            val match = VERSION_REGEX.find(fileName)
            if (match != null) return match.groupValues[1]
            val stem = fileName
                .removeSuffix(".tar.gz")
                .removeSuffix(".tar.xz")
                .removeSuffix(".tgz")
                .removeSuffix(".txz")
                .removeSuffix(".tar")
                .removeSuffix(".deb")
                .trim()
            return stem.ifEmpty { "custom" }
        }

        fun sanitizeId(raw: String, fallback: String = "custom"): String {
            val cleaned = raw.lowercase()
                .replace(Regex("[^a-z0-9._-]+"), "-")
                .trim('-', '.', '_')
                .take(40)
            return if (cleaned.isEmpty() || cleaned == TERMUX_ID) {
                if (cleaned == TERMUX_ID) "custom-termux" else fallback
            } else {
                cleaned
            }
        }
    }
}
