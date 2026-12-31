package com.laradroid.app.ftp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FtpClientParsingTest {

    @Test
    fun parsesMlsdFactsAndNames() {
        val client = FtpClient("localhost", 21, "u", "p")
        val entries = listOf(
            "type=dir;modify=20240101000000; public_html",
            "type=file;size=1234;modify=20240101000000; index.php",
            "type=file;size=9; app/main.js",
            "type=cdir;cwdir; /public_html"
        ).mapNotNull { client.parseMlsd(it) }

        assertEquals(4, entries.size)
        assertTrue(entries[0].isDir)
        assertEquals("public_html", entries[0].name)
        assertTrue(entries[3].isDir)
        assertEquals("public_html", entries[3].name)
        assertEquals("index.php", entries[1].name)
        assertEquals(1234L, entries[1].size)
        assertEquals("main.js", entries[2].name)
        assertFalse(entries[2].isDir)

        val noFacts = client.parseMlsd(" notes; today.txt")
        assertEquals("notes; today.txt", noFacts?.name)
        assertFalse(noFacts!!.isDir)
    }

    @Test
    fun parsesUnixAndDosListings() {
        val client = FtpClient("localhost", 21, "u", "p")
        val unix = client.parseList("drwxr-xr-x 2 ftp ftp 4096 Jan 1 12:00 app")!!
        assertTrue(unix.isDir)
        assertEquals("app", unix.name)

        val file = client.parseList("-rw-r--r-- 1 ftp ftp 2048 Dec 31 2025 index.php")!!
        assertFalse(file.isDir)
        assertEquals(2048L, file.size)
        assertEquals("index.php", file.name)

        val spaced = client.parseList("-rw-r--r-- 1 ftp ftp 77 Jan 1 12:00 my long file.txt")!!
        assertEquals("my long file.txt", spaced.name)

        val dos = client.parseList("01-01-26  12:00PM       <DIR>          storage")!!
        assertTrue(dos.isDir)
        assertEquals("storage", dos.name)

        assertEquals(null, client.parseList("total 12"))
    }
}
