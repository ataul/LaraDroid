package com.laradroid.app.runtime

import org.apache.commons.compress.archivers.ar.ArArchiveEntry
import org.apache.commons.compress.archivers.ar.ArArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

class DebExtractorTest {

    private fun buildDeb(target: File) {
        val tarBytes = ByteArrayOutputStream()
        XZCompressorOutputStream(tarBytes).use { xz ->
            TarArchiveOutputStream(xz).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)

                fun dir(name: String) {
                    val e = TarArchiveEntry("$name/")
                    e.mode = 0b111_101_101
                    tar.putArchiveEntry(e)
                    tar.closeArchiveEntry()
                }

                fun file(name: String, content: String, mode: Int) {
                    val e = TarArchiveEntry(name)
                    val data = content.toByteArray()
                    e.size = data.size.toLong()
                    e.mode = mode
                    tar.putArchiveEntry(e)
                    tar.write(data)
                    tar.closeArchiveEntry()
                }

                fun symlink(name: String, target: String) {
                    val e = TarArchiveEntry(name, TarArchiveEntry.LF_SYMLINK)
                    e.linkName = target
                    tar.putArchiveEntry(e)
                    tar.closeArchiveEntry()
                }

                val root = "./data/data/com.termux/files/usr"
                dir(root)
                dir("$root/bin")
                file("$root/bin/hello", "#!/bin/sh\necho hi\n", 0b111_101_101)
                file("$root/bin/data.txt", "plain", 0b110_100_100)
                symlink("$root/bin/hello-link", "$root/bin/hello")
                symlink("$root/bin/rel-link", "hello")
                file("./data/data/com.termux/files/home/ignored.txt", "skip", 0b110_100_100)
            }
        }
        val debBytes = tarBytes.toByteArray()

        ArArchiveOutputStream(target.outputStream().buffered()).use { ar ->
            val magic = "!<arch>\n".toByteArray()
            // ArArchiveOutputStream writes the magic itself.
            val dataEntry = ArArchiveEntry("data.tar.xz", debBytes.size.toLong())
            ar.putArchiveEntry(dataEntry)
            ar.write(debBytes)
            ar.closeArchiveEntry()
        }
    }

    @Test
    fun extractsFilesPermissionsAndSymlinksUnderPrefix() {
        val work = Files.createTempDirectory("deb-test").toFile()
        val deb = File(work, "hello.deb")
        val prefix = File(work, "usr")
        buildDeb(deb)

        DebExtractor.extract(deb, prefix)

        val hello = File(prefix, "bin/hello")
        val data = File(prefix, "bin/data.txt")
        assertTrue(hello.exists())
        assertEquals("#!/bin/sh\necho hi\n", hello.readText())
        assertTrue("binary file must be executable", hello.canExecute())
        assertFalse("data file must not be executable", data.canExecute())

        val link = Paths.get(File(prefix, "bin/hello-link").absolutePath)
        assertTrue(Files.isSymbolicLink(link))
        assertEquals(hello.absolutePath, Files.readSymbolicLink(link).toString())

        val relLink = File(prefix, "bin/rel-link")
        assertTrue(Files.isSymbolicLink(relLink.toPath()))
        assertEquals("hello", Files.readSymbolicLink(relLink.toPath()).toString())

        // Files outside the termux prefix are not extracted.
        assertFalse(File(work, "home/ignored.txt").exists())

        work.deleteRecursively()
    }
}
