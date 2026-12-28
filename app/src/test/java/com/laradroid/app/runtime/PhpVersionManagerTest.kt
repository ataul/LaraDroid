package com.laradroid.app.runtime

import com.laradroid.app.model.PhpVersionSource
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

class PhpVersionManagerTest {

    @Test
    fun listsSwitchesAndDeletesVersions() {
        val root = Files.createTempDirectory("php-versions-test").toFile()
        try {
            val prefix = File(root, "usr").apply { mkdirs() }
            val versionsDir = File(root, "php-versions").apply { mkdirs() }

            // Create fake Termux PHP runtime.
            File(prefix, "bin").mkdirs()
            val termuxPhp = File(prefix, "bin/php").apply { writeText("#!/bin/sh\necho 8.5.14\n") }
            File(prefix, ".laradroid-php").writeText("8.5.14")

            val manager = PhpVersionManager(versionsDir, prefix)
            val initial = manager.listVersions()
            assertEquals(1, initial.size)
            assertEquals(PhpVersionManager.TERMUX_ID, initial[0].id)
            assertTrue(initial[0].active)
            assertEquals(termuxPhp.absolutePath, manager.activeBinary().absolutePath)

            // Create a fake tar.gz archive with nested folder php-8.3.14/bin/php.
            val archive = File(root, "php-8.3.14-aarch64.tar.gz")
            writeTarGz(
                archive,
                mapOf("php-8.3.14/bin/php" to "#!/bin/sh\necho 8.3.14\n".toByteArray())
            )

            val imported = manager.installFromArchive(archive, labelInput = null, source = PhpVersionSource.IMPORTED)
            assertEquals("8.3.14", imported.version)
            assertEquals("PHP 8.3.14 (Imported)", imported.label)
            assertTrue(File(imported.binaryPath).isFile)

            // Switch to imported version.
            val selected = manager.selectVersion(imported.id)
            assertTrue(selected.active)
            assertEquals(imported.binaryPath, manager.activeBinary().absolutePath)
            assertNotNull(manager.activeRootDir())

            val listAfterSelect = manager.listVersions()
            assertEquals(2, listAfterSelect.size)
            assertFalse(listAfterSelect.first { it.id == PhpVersionManager.TERMUX_ID }.active)
            assertTrue(listAfterSelect.first { it.id == imported.id }.active)

            // Deleting the active custom version falls back to Termux.
            manager.deleteVersion(imported.id)
            val afterDelete = manager.listVersions()
            assertEquals(1, afterDelete.size)
            assertTrue(afterDelete[0].active)
            assertEquals(PhpVersionManager.TERMUX_ID, afterDelete[0].id)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsArchiveWithoutPhpBinary() {
        val root = Files.createTempDirectory("php-versions-bad").toFile()
        try {
            val archive = File(root, "not-php.tar.gz")
            writeTarGz(archive, mapOf("README.txt" to "hello".toByteArray()))
            val manager = PhpVersionManager(File(root, "versions"), File(root, "usr"))
            manager.installFromArchive(archive)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun infersVersionAndSanitizesId() {
        assertEquals("8.3.14", PhpVersionManager.inferVersionFromName("php_8.3.14_aarch64.deb"))
        assertEquals("8.2.25", PhpVersionManager.inferVersionFromName("php-8.2.25-cli-linux-aarch64.tar.gz"))
        assertEquals("custom-termux", PhpVersionManager.sanitizeId("termux"))
        assertEquals("php-8.3", PhpVersionManager.sanitizeId("PHP 8.3!"))
    }

    private fun writeTarGz(dest: File, files: Map<String, ByteArray>) {
        FileOutputStream(dest).use { fos ->
            GzipCompressorOutputStream(fos).use { gzos ->
                TarArchiveOutputStream(gzos).use { tos ->
                    for ((name, bytes) in files) {
                        val entry = TarArchiveEntry(name)
                        entry.size = bytes.size.toLong()
                        entry.mode = 0b111_101_101 // 0755
                        tos.putArchiveEntry(entry)
                        tos.write(bytes)
                        tos.closeArchiveEntry()
                    }
                    tos.finish()
                }
            }
        }
    }
}
