package com.laradroid.app.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ShellPathFixerTest {

    @Test
    fun goResolvConfPathMatchesTermuxPathLength() {
        val prefix = Files.createTempDirectory("go-prefix").toFile()
        val oldPath = "/" + TermuxRepo.TERMUX_PREFIX + "/etc/resolv.conf"
        val file = ShellPathFixer.goResolvConfFile(prefix)
        assertNotNull(file)
        assertEquals(oldPath.toByteArray(Charsets.US_ASCII).size, file!!.absolutePath.toByteArray(Charsets.US_ASCII).size)
        prefix.deleteRecursively()
    }

    @Test
    fun patchesGoResolvConfInBinariesAndSourcesWithoutNullPadding() {
        val prefix = Files.createTempDirectory("go-patch").toFile()
        val oldPath = "/" + TermuxRepo.TERMUX_PREFIX + "/etc/resolv.conf"
        val expected = ShellPathFixer.goResolvConfFile(prefix)!!
        val expectedPath = expected.absolutePath

        val goBinDir = File(prefix, "lib/go/bin").apply { mkdirs() }
        val goBin = File(goBinDir, "go")
        val elfHeader = byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())
        goBin.writeBytes(
            elfHeader +
                oldPath.toByteArray(Charsets.US_ASCII) +
                byteArrayOf(0, 1, 2, 3)
        )

        val srcDir = File(prefix, "lib/go/src/net").apply { mkdirs() }
        val src = File(srcDir, "dnsclient_android.go").apply {
            writeText("return getSystemDNSConfigNamed(\"$oldPath\")\n")
        }

        assertEquals(2, ShellPathFixer.patchGoResolvConf(prefix))

        val patched = goBin.readBytes()
        val newBytes = expectedPath.toByteArray(Charsets.US_ASCII)
        val oldBytes = oldPath.toByteArray(Charsets.US_ASCII)
        assertFalse(String(patched, Charsets.US_ASCII).contains(oldPath))
        val idx = indexOf(patched, newBytes)
        assertTrue(idx >= 0)
        assertEquals(newBytes.size, oldBytes.size)
        // The byte right after the replacement must stay the original trailing byte.
        assertEquals(0.toByte(), patched[idx + newBytes.size])
        assertEquals(1.toByte(), patched[idx + newBytes.size + 1])

        assertTrue(src.readText().contains("\"$expectedPath\""))
        assertFalse(src.readText().contains(oldPath))

        // Already patched files are left alone.
        assertEquals(0, ShellPathFixer.patchGoResolvConf(prefix))
        prefix.deleteRecursively()
    }

    private fun indexOf(data: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..data.size - needle.size) {
            for (j in needle.indices) {
                if (data[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
