package com.laradroid.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SiteStoreTest {

    @Test
    fun savesAndLoadsSites() {
        val dir = Files.createTempDirectory("site-store").toFile()
        val store = SiteStore(File(dir, "sites.json"))
        assertTrue(store.load().isEmpty())

        val sites = listOf(
            Site("blog", "blog", SiteType.LARAVEL_PHP, "/data/sites/blog", 8000, 123L),
            Site("api", "api", SiteType.GO, "/data/sites/api", 8001, 456L),
            Site("fast", "fast", SiteType.RUST, "/data/sites/fast", 8002, 789L)
        )
        store.save(sites)

        val loaded = store.load()
        assertEquals(sites, loaded)
        assertEquals("http://127.0.0.1:8001", loaded[1].url)

        dir.deleteRecursively()
    }

    @Test
    fun brokenFileGivesEmptyList() {
        val dir = Files.createTempDirectory("site-store-broken").toFile()
        val file = File(dir, "sites.json")
        file.writeText("not json")
        assertTrue(SiteStore(file).load().isEmpty())
        dir.deleteRecursively()
    }
}
