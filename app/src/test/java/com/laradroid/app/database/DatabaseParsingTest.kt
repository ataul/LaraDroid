package com.laradroid.app.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DatabaseParsingTest {

    @Test
    fun parsesEnvValuesWithQuotesAndComments() {
        val env = EnvFile.parse(
            """
            # comment
            APP_NAME="My App"
            DB_CONNECTION=mysql
            DB_PASSWORD='p@ss #1'
            DB_USERNAME=root # inline comment
            export DB_DATABASE=laravel
            EMPTY=
            """.trimIndent()
        )
        assertEquals("My App", env["APP_NAME"])
        assertEquals("mysql", env["DB_CONNECTION"])
        assertEquals("p@ss #1", env["DB_PASSWORD"])
        assertEquals("root", env["DB_USERNAME"])
        assertEquals("laravel", env["DB_DATABASE"])
        assertEquals("", env["EMPTY"])
    }

    @Test
    fun buildsConfigsForAllEngines() {
        val dir = Files.createTempDirectory("db-config").toFile()
        val sqliteFile = File(dir, "database/database.sqlite").apply {
            parentFile?.mkdirs()
            writeText("")
        }
        try {
            val sqlite = EnvDatabaseConfig.fromValues(
                mapOf("DB_CONNECTION" to "sqlite", "DB_DATABASE" to "database/database.sqlite"),
                dir
            )
            assertEquals(DbEngine.SQLITE, sqlite.engine)
            assertEquals(sqliteFile.absolutePath, sqlite.sqlitePath)

            val mysql = EnvDatabaseConfig.fromValues(
                mapOf(
                    "DB_CONNECTION" to "mariadb",
                    "DB_HOST" to "127.0.0.1",
                    "DB_PORT" to "3307",
                    "DB_DATABASE" to "app",
                    "DB_USERNAME" to "root",
                    "DB_PASSWORD" to ""
                ),
                dir
            )
            assertEquals(DbEngine.MARIADB, mysql.engine)
            assertEquals(3307, mysql.port)
            assertEquals("127.0.0.1:3307/app", mysql.target)

            val pg = EnvDatabaseConfig.fromValues(
                mapOf("DB_CONNECTION" to "pgsql", "DB_DATABASE" to "app"),
                dir
            )
            assertEquals(DbEngine.POSTGRESQL, pg.engine)
            assertEquals(5432, pg.port)
            assertEquals("postgres", pg.username)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun quotesIdentifiersAndLiterals() {
        assertEquals("`a``b`", SqlText.quoteIdentifier("a`b", DbEngine.MARIADB))
        assertEquals("\"a\"\"b\"", SqlText.quoteIdentifier("a\"b", DbEngine.POSTGRESQL))
        assertEquals("'it''s'", SqlText.literal("it's", DbEngine.SQLITE))
        assertEquals("'a\\'b\\\\c'", SqlText.literal("a'b\\c", DbEngine.MARIADB))
    }

    @Test
    fun splitsStatementsAroundQuotesAndComments() {
        val sql = """
            SELECT 'a;b' AS x; -- comment; here
            /* block; */ UPDATE t SET name = 'it''s' WHERE id = 1;
            INSERT INTO t (name) VALUES ("x;y");
            --
        """.trimIndent()
        val statements = SqlText.splitStatements(sql)
        assertEquals(3, statements.size)
        assertTrue(statements[0].startsWith("SELECT 'a;b'"))
        assertTrue(statements[1].contains("UPDATE t"))
        assertTrue(statements[2].contains("INSERT INTO t"))
        assertTrue(SqlText.isQueryStatement("  -- hi\n SELECT 1"))
        assertTrue(!SqlText.isQueryStatement("UPDATE t SET a=1"))
    }

    @Test
    fun parsesMysqlXmlWithNullsAndEntities() {
        val xml = """
            <?xml version="1.0"?>
            <resultset statement="SELECT * FROM t">
              <row>
                <field name="id">1</field>
                <field name="name">A &amp; B</field>
                <field name="note" xsi:nil="true" />
                <field name="empty"></field>
              </row>
              <row>
                <field name="id">2</field>
                <field name="name">&lt;tag&gt;</field>
                <field name="note">line1
line2</field>
                <field name="empty">x</field>
              </row>
            </resultset>
        """.trimIndent()
        val parsed = SqlParse.parseMysqlXml(xml)
        assertEquals(listOf("id", "name", "note", "empty"), parsed.columns)
        assertEquals(2, parsed.rows.size)
        assertEquals(listOf("1", "A & B", null, ""), parsed.rows[0])
        assertEquals("<tag>", parsed.rows[1][1])
        assertEquals("line1\nline2", parsed.rows[1][2])
    }

    @Test
    fun parsesCsvWithNullAndEmptyValues() {
        val rows = SqlParse.parseCsv("id,name,note\n1,\"a,b\",\n2,\"\",\"line1\nline2\"\n")
        assertEquals(3, rows.size)
        assertEquals(listOf("id", "name", "note"), rows[0])
        assertEquals(listOf("1", "a,b", null), rows[1])
        assertEquals(listOf("2", "", "line1\nline2"), rows[2])
        assertNull(rows[1][2])
    }

    @Test
    fun buildsRowAndSchemaSql() {
        val columns = listOf(
            ColumnInfo("id", "integer", false, null, true),
            ColumnInfo("name", "text", true, null, false)
        )
        val insert = DbQueries.insert(
            DbEngine.SQLITE, "users",
            listOf("id" to CellValue.Default, "name" to CellValue.Text("O'Brien"))
        )
        assertEquals("INSERT INTO \"users\" (\"name\") VALUES ('O''Brien')", insert)

        val update = DbQueries.update(
            DbEngine.SQLITE, "users", columns, listOf("7", "old"),
            listOf("name" to CellValue.Text("new"), "id" to CellValue.Text("7"))
        )
        assertEquals(
            "UPDATE \"users\" SET \"name\" = 'new', \"id\" = '7' WHERE \"id\" = '7'",
            update
        )
        val delete = DbQueries.delete(DbEngine.MARIADB, "users", columns, listOf("7", null))
        assertEquals("DELETE FROM `users` WHERE `id` = '7'", delete)

        assertEquals(
            "ALTER TABLE `users` ADD COLUMN `age` INT NOT NULL DEFAULT 0",
            DbSchema.addColumn(DbEngine.MARIADB, "users", "age", "INT", false, "0")
        )
        assertEquals(
            "ALTER TABLE \"users\" RENAME COLUMN \"name\" TO \"full_name\"",
            DbSchema.renameColumn(DbEngine.POSTGRESQL, "users", "name", "full_name")
        )
        assertEquals(
            "ALTER TABLE \"users\" ALTER COLUMN \"name\" TYPE varchar(100), ALTER COLUMN \"name\" SET NOT NULL, " +
                "ALTER COLUMN \"name\" SET DEFAULT 'x'",
            DbSchema.changeColumn(
                DbEngine.POSTGRESQL, "users", ColumnInfo("name", "text", true, null, false),
                "varchar(100)", false, "'x'"
            )
        )
    }
}
