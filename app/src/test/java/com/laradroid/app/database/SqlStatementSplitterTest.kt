package com.laradroid.app.database

import org.junit.Assert.assertEquals
import org.junit.Test

class SqlStatementSplitterTest {
    @Test
    fun splitsAcrossChunkBoundaries() {
        val splitter = SqlStatementSplitter()
        val all = ArrayList<String>()
        val sql = "CREATE TABLE a (x TEXT);\nINSERT INTO a VALUES ('one;two');"
        for (ch in sql) all.addAll(splitter.feed(ch.toString()))
        all.addAll(splitter.finish())
        assertEquals(
            listOf(
                "CREATE TABLE a (x TEXT)",
                "INSERT INTO a VALUES ('one;two')"
            ),
            all
        )
    }

    @Test
    fun handlesCommentsAndQuotes() {
        val splitter = SqlStatementSplitter()
        val all = ArrayList<String>()
        all.addAll(splitter.feed("-- comment; here\nSELECT 'it''s; fine'; /* a; b */ SELECT 2;"))
        all.addAll(splitter.finish())
        assertEquals(2, all.size)
        assertEquals("-- comment; here\nSELECT 'it''s; fine'", all[0])
        assertEquals("/* a; b */ SELECT 2", all[1])
    }

    @Test
    fun dropsEmptyInput() {
        val splitter = SqlStatementSplitter()
        assertEquals(emptyList<String>(), splitter.feed("   \n-- only a comment\n"))
        assertEquals(emptyList<String>(), splitter.finish())
    }
}
