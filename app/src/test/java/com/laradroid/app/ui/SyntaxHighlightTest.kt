package com.laradroid.app.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntaxHighlightTest {

    @Test
    fun detectsLanguageFromFileName() {
        assertEquals(CodeLanguage.PHP, CodeLanguage.forFile("app/Http/Controllers/HomeController.php"))
        assertEquals(CodeLanguage.JSON, CodeLanguage.forFile("composer.json"))
        assertEquals(CodeLanguage.YAML, CodeLanguage.forFile("config/app.yml"))
        assertEquals(CodeLanguage.XML, CodeLanguage.forFile("resources/views/welcome.blade.php".replace("blade.php", "html")))
        assertEquals(CodeLanguage.CSS, CodeLanguage.forFile("resources/css/app.css"))
        assertEquals(CodeLanguage.MARKDOWN, CodeLanguage.forFile("README.md"))
        assertEquals(CodeLanguage.SHELL, CodeLanguage.forFile("deploy.sh"))
        assertEquals(CodeLanguage.SQL, CodeLanguage.forFile("dump.sql"))
        assertEquals(CodeLanguage.INI, CodeLanguage.forFile(".env"))
        assertEquals(CodeLanguage.JS, CodeLanguage.forFile("resources/js/app.js"))
        assertEquals(CodeLanguage.CODE, CodeLanguage.forFile("LICENSE"))
    }

    @Test
    fun highlightsEveryKindOfFileWithoutChangingItsText() {
        val samples = mapOf(
            "controller.php" to "<?php\n// comment\nclass HomeController {\n  public function index(): string { return \"hello\"; }\n}\n",
            "package.json" to "{\"name\": \"app\", \"version\": 1, \"private\": true}\n",
            "routes.yaml" to "# routes\nserver:\n  port: 8000\n  debug: true\n",
            "README.md" to "# Title\nSome **bold** and `code`\n",
            "index.html" to "<!-- hi -->\n<div class=\"box\">Hello</div>\n",
            "app.js" to "const x = 42; // number\nfunction run() { return 'ok'; }\n",
            "app.css" to "body { color: #fff; /* comment */ }\n",
            "main.go" to "package main\nfunc main() { println(123) }\n",
            "query.sql" to "SELECT * FROM users WHERE id = 1; -- find\n",
            ".env" to "APP_NAME=Laradroid\n# comment\n",
            "script.sh" to "#!/bin/sh\ncd \$HOME && echo \"done\"\n",
            "unknown.xyz" to "key = \"value\" # note\n42\n"
        )
        for ((name, code) in samples) {
            val highlighted = highlightCode(code, CodeLanguage.forFile(name))
            assertEquals("text changed for $name", code, highlighted.text)
            assertTrue("no spans for $name", highlighted.spanStyles.isNotEmpty())

            val transform = syntaxHighlight(name)
            val transformed = transform.filter(AnnotatedString(code))
            assertEquals(code, transformed.text.text)
            assertTrue(transformed.text.spanStyles.isNotEmpty())
            assertEquals(OffsetMapping.Identity, transformed.offsetMapping)
        }
    }

    @Test
    fun colorsKeywordsStringsCommentsAndNumbersInPhp() {
        val code = "<?php\n// note\nreturn \"hi\" . 42;\n"
        val highlighted = highlightCode(code, CodeLanguage.PHP)
        assertEquals(code, highlighted.text)
        val spans = highlighted.spanStyles
        assertTrue(spans.size >= 4)
        // Every styled range is within the original text.
        spans.forEach {
            assertTrue(it.start >= 0 && it.end <= code.length && it.end > it.start)
        }
    }
}
