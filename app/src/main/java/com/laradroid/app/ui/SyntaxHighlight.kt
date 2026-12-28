package com.laradroid.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

/** Shared dark palette for code editing and the terminal. */
object CodeEditorColors {
    val BACKGROUND = Color(0xFF1E2430)
    val TEXT = Color(0xFFE5E7EB)
    val CURSOR = Color(0xFFFF9B8A)
    val BORDER = Color(0xFF4B5563)
    val PROMPT = Color(0xFF86EFAC)
    val OUTPUT = Color(0xFFE5E7EB)
    val ERROR = Color(0xFFFCA5A5)
    val SYSTEM = Color(0xFF93C5FD)
    val INPUT = Color(0xFFFDE68A)
}

private object SyntaxColors {
    val KEYWORD = Color(0xFFC792EA)
    val STRING = Color(0xFFC3E88D)
    val NUMBER = Color(0xFFF78C6C)
    val COMMENT = Color(0xFF8B95A5)
    val FUNCTION = Color(0xFF82AAFF)
    val TYPE = Color(0xFFFFCB6B)
    val VARIABLE = Color(0xFFF07178)
    val TAG = Color(0xFF89DDFF)
    val ATTRIBUTE = Color(0xFFFFCB6B)
    val HEADING = Color(0xFF89DDFF)
}

enum class CodeLanguage(val label: String) {
    PHP("PHP"), JS("JavaScript"), JSON("JSON"), XML("HTML/XML"),
    YAML("YAML"), CSS("CSS"), MARKDOWN("Markdown"), SHELL("Shell"),
    SQL("SQL"), INI("Config"), CODE("Code");

    companion object {
        fun forFile(name: String): CodeLanguage {
            val lower = name.lowercase()
            val ext = lower.substringAfterLast('.', missingDelimiterValue = "")
            if (lower == ".env" || lower.startsWith(".env.")) return INI
            return when (ext) {
                "php", "phtml" -> PHP
                "js", "jsx", "mjs", "cjs", "ts", "tsx", "vue", "svelte" -> JS
                "json" -> JSON
                "xml", "html", "htm", "svg", "xsd", "plist" -> XML
                "yaml", "yml" -> YAML
                "css", "scss", "less" -> CSS
                "md", "markdown" -> MARKDOWN
                "sh", "bash", "zsh", "fish" -> SHELL
                "sql" -> SQL
                "ini", "cfg", "conf", "toml", "properties", "env", "lock" -> INI
                else -> if (lower == "makefile" || lower.startsWith("dockerfile")) SHELL else CODE
            }
        }
    }
}

private val COMMON_KEYWORDS = setOf(
    "if", "else", "for", "while", "do", "switch", "case", "default", "break", "continue",
    "return", "true", "false", "null", "class", "function", "const", "var", "new",
    "try", "catch", "finally", "throw", "import", "export", "from", "as", "in", "of",
    "this", "self", "public", "private", "protected", "static", "void", "int", "float",
    "double", "string", "bool", "boolean", "struct", "enum", "interface", "type", "def",
    "fn", "match", "async", "await", "yield", "package", "func", "let", "mut", "pub",
    "impl", "trait", "mod", "use", "where", "ref", "unsafe", "super", "crate", "defer",
    "go", "chan", "map", "range", "select", "nil", "make", "len", "cap", "append",
    "None", "Some", "Ok", "Err", "True", "False", "def", "elif", "except", "raise",
    "with", "pass", "lambda", "global", "nonlocal", "assert", "del", "print"
)

private val KEYWORDS: Map<CodeLanguage, Set<String>> = mapOf(
    CodeLanguage.PHP to (COMMON_KEYWORDS + setOf(
        "php", "echo", "print", "foreach", "elseif", "endif", "endforeach", "endfor",
        "endwhile", "endswitch", "namespace", "extends", "implements", "trait",
        "abstract", "final", "readonly", "declare", "require", "require_once",
        "include", "include_once", "isset", "unset", "empty", "array", "list",
        "clone", "instanceof", "callable", "iterable", "mixed", "die", "exit",
        "global", "parent", "static", "match", "fn"
    )),
    CodeLanguage.JS to (COMMON_KEYWORDS + setOf(
        "undefined", "typeof", "instanceof", "delete", "extends", "super", "get", "set",
        "keyof", "satisfies", "implements", "readonly", "declare", "never", "unknown",
        "any", "number", "symbol", "bigint", "object", "arguments"
    )),
    CodeLanguage.SQL to setOf(
        "select", "from", "where", "insert", "into", "values", "update", "set", "delete",
        "create", "table", "drop", "alter", "add", "column", "join", "left", "right",
        "inner", "outer", "full", "cross", "on", "group", "by", "order", "having",
        "limit", "offset", "as", "and", "or", "not", "null", "is", "in", "like",
        "between", "exists", "primary", "foreign", "key", "references", "unique",
        "default", "index", "constraint", "begin", "commit", "rollback", "union",
        "all", "distinct", "case", "when", "then", "else", "end", "asc", "desc",
        "true", "false", "int", "varchar", "text", "timestamp", "boolean", "count", "sum"
    ),
    CodeLanguage.SHELL to setOf(
        "if", "then", "else", "elif", "fi", "for", "in", "do", "done", "while", "until",
        "case", "esac", "function", "return", "export", "local", "source", "echo",
        "cd", "set", "unset", "exit", "trap", "shift", "read", "eval", "exec", "true",
        "false", "mkdir", "rm", "cp", "mv", "cat", "grep", "chmod"
    ),
    CodeLanguage.JSON to setOf("true", "false", "null"),
    CodeLanguage.CSS to setOf(
        "import", "media", "charset", "font-face", "keyframes", "supports", "root",
        "important", "inherit", "initial", "unset", "auto", "none", "solid", "dashed"
    )
)

private fun keywordsFor(language: CodeLanguage): Set<String> =
    KEYWORDS[language] ?: COMMON_KEYWORDS

/** Applies token colors to any text while keeping the original text and cursor offsets intact. */
fun syntaxHighlight(fileName: String): VisualTransformation {
    val language = CodeLanguage.forFile(fileName)
    return object : VisualTransformation {
        override fun filter(text: AnnotatedString): TransformedText =
            TransformedText(highlightCode(text.text, language), OffsetMapping.Identity)
    }
}

fun highlightCode(text: String, language: CodeLanguage): AnnotatedString {
    val out = AnnotatedString.Builder(text.length)
    val n = text.length
    val keywords = keywordsFor(language)
    val ignoreCase = language == CodeLanguage.SQL || language == CodeLanguage.CSS

    fun appendStyled(
        start: Int,
        end: Int,
        color: Color,
        fontStyle: FontStyle? = null,
        fontWeight: FontWeight? = null
    ) {
        if (end <= start) return
        out.append(text, start, end)
        out.addStyle(SpanStyle(color = color, fontStyle = fontStyle, fontWeight = fontWeight), start, end)
    }

    fun atLineStart(pos: Int): Boolean {
        var p = pos - 1
        while (p >= 0 && (text[p] == ' ' || text[p] == '\t')) p--
        return p < 0 || text[p] == '\n'
    }

    var i = 0
    var inTag = false
    while (i < n) {
        val c = text[i]

        // Whitespace (including newlines) is never styled.
        if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
            val start = i
            while (i < n && text[i] in " \t\r\n") i++
            out.append(text, start, i)
            continue
        }

        if (language == CodeLanguage.MARKDOWN) {
            when {
                c == '#' && atLineStart(i) -> {
                    var end = text.indexOf('\n', i)
                    if (end < 0) end = n
                    appendStyled(i, end, SyntaxColors.HEADING, fontWeight = FontWeight.Bold)
                    i = end
                }
                c == '>' && atLineStart(i) -> {
                    var end = text.indexOf('\n', i)
                    if (end < 0) end = n
                    appendStyled(i, end, SyntaxColors.COMMENT, fontStyle = FontStyle.Italic)
                    i = end
                }
                c == '\u0060' -> {
                    val close = text.indexOf('\u0060', i + 1)
                    val newline = text.indexOf('\n', i + 1)
                    val stop = when {
                        close < 0 -> if (newline < 0) n else newline
                        newline in 0 until close -> newline
                        else -> close + 1
                    }
                    appendStyled(i, stop, SyntaxColors.STRING)
                    i = stop
                }
                c == '*' || c == '_' -> {
                    val marker = c
                    val count = if (i + 1 < n && text[i + 1] == marker) 2 else 1
                    val close = text.indexOf(marker.toString().repeat(count), i + count)
                    val newline = text.indexOf('\n', i + count)
                    if (close > i && (newline < 0 || close < newline)) {
                        val end = close + count
                        appendStyled(i, end, SyntaxColors.TYPE, fontWeight = if (count == 2) FontWeight.Bold else null)
                        i = end
                    } else {
                        out.append(c)
                        i++
                    }
                }
                c == '[' -> {
                    val close = text.indexOf(']', i + 1)
                    val newline = text.indexOf('\n', i + 1)
                    if (close > i && (newline < 0 || close < newline)) {
                        appendStyled(i, close + 1, SyntaxColors.TAG)
                        i = close + 1
                        if (i < n && text[i] == '(') {
                            val end = text.indexOf(')', i + 1)
                            if (end > i && (newline < 0 || end < newline)) {
                                appendStyled(i, end + 1, SyntaxColors.STRING)
                                i = end + 1
                            }
                        }
                    } else {
                        out.append(c)
                        i++
                    }
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
            continue
        }

        // Block comments.
        val block = when (language) {
            CodeLanguage.XML -> "<!--" to "-->"
            CodeLanguage.CSS, CodeLanguage.CODE, CodeLanguage.JS,
            CodeLanguage.PHP, CodeLanguage.SQL -> "/*" to "*/"
            else -> null
        }
        if (block != null && text.startsWith(block.first, i)) {
            var end = text.indexOf(block.second, i + block.first.length)
            end = if (end < 0) n else end + block.second.length
            appendStyled(i, end, SyntaxColors.COMMENT, fontStyle = FontStyle.Italic)
            i = end
            continue
        }

        // Line comments. '#' needs whitespace before it outside PHP to avoid URLs/hex colors.
        val lineMarker: String? = when (language) {
            CodeLanguage.XML, CodeLanguage.CSS, CodeLanguage.JSON -> null
            CodeLanguage.SQL -> "--"
            CodeLanguage.YAML, CodeLanguage.SHELL, CodeLanguage.INI -> "#"
            CodeLanguage.PHP -> if (c == '#') "#" else "//"
            else -> "//"
        }
        if (lineMarker != null && text.startsWith(lineMarker, i)) {
            val needsBoundary = lineMarker == "#" && language != CodeLanguage.PHP
            if (!needsBoundary || i == 0 || text[i - 1].isWhitespace()) {
                var end = text.indexOf('\n', i)
                if (end < 0) end = n
                appendStyled(i, end, SyntaxColors.COMMENT, fontStyle = FontStyle.Italic)
                i = end
                continue
            }
        }
        if (language == CodeLanguage.INI && c == ';' && atLineStart(i)) {
            var end = text.indexOf('\n', i)
            if (end < 0) end = n
            appendStyled(i, end, SyntaxColors.COMMENT, fontStyle = FontStyle.Italic)
            i = end
            continue
        }

        // XML tags and their attributes.
        if (language == CodeLanguage.XML) {
            when {
                c == '<' -> {
                    inTag = true
                    var j = i + 1
                    if (j < n && (text[j] == '/' || text[j] == '!' || text[j] == '?')) j++
                    while (j < n && (text[j].isLetterOrDigit() || text[j] in "-_.:!?")) j++
                    appendStyled(i, j, SyntaxColors.TAG)
                    i = j
                    continue
                }
                c == '>' && inTag -> {
                    inTag = false
                    out.append(c)
                    i++
                    continue
                }
                inTag && c == '=' -> {
                    appendStyled(i, i + 1, SyntaxColors.TAG)
                    i++
                    continue
                }
                inTag && (c.isLetter() || c == '_' || c == '-' || c == ':') -> {
                    val start = i
                    while (i < n && (text[i].isLetterOrDigit() || text[i] in "_-:.")) i++
                    appendStyled(start, i, SyntaxColors.ATTRIBUTE)
                    continue
                }
            }
        }

        // YAML keys and INI / .env keys and section headers.
        if ((language == CodeLanguage.YAML || language == CodeLanguage.INI) && atLineStart(i)) {
            if (language == CodeLanguage.INI && c == '[') {
                val end = text.indexOf(']', i + 1)
                if (end > i) {
                    appendStyled(i, end + 1, SyntaxColors.TYPE, fontWeight = FontWeight.Medium)
                    i = end + 1
                    continue
                }
            }
            val delimiter = if (language == CodeLanguage.INI) '=' else ':'
            var j = i
            while (j < n && text[j] != '\n' && text[j] != delimiter && text[j] != '#' && text[j] != ';' && text[j] != ' ') {
                j++
            }
            if (j > i && j < n && text[j] == delimiter) {
                appendStyled(i, j + 1, SyntaxColors.ATTRIBUTE)
                i = j + 1
                continue
            }
        }

        // PHP open/close tags.
        if (language == CodeLanguage.PHP) {
            val tagLength = when {
                text.regionMatches(i, "<?php", 0, 5, ignoreCase = true) -> 5
                text.regionMatches(i, "<?=", 0, 3, ignoreCase = true) -> 3
                text.regionMatches(i, "?>", 0, 2, ignoreCase = true) -> 2
                else -> 0
            }
            if (tagLength > 0) {
                appendStyled(i, i + tagLength, SyntaxColors.KEYWORD, fontWeight = FontWeight.Bold)
                i += tagLength
                continue
            }
        }

        // Variables: $foo, ${foo} in PHP and shell.
        if ((language == CodeLanguage.PHP || language == CodeLanguage.SHELL) && c == '$') {
            var j = i + 1
            if (j < n && text[j] == '{') {
                val close = text.indexOf('}', j + 1)
                if (close > j && close - j < 80) {
                    appendStyled(i, close + 1, SyntaxColors.VARIABLE)
                    i = close + 1
                    continue
                }
            }
            while (j < n && (text[j].isLetterOrDigit() || text[j] == '_')) j++
            if (j > i + 1) {
                appendStyled(i, j, SyntaxColors.VARIABLE)
                i = j
                continue
            }
        }

        // Strings, with JSON keys and XML attribute values tinted differently.
        if (c == '\'' || c == '"' || c == '\u0060') {
            val quote = c
            val start = i
            i++
            while (i < n) {
                if (text[i] == '\\' && i + 1 < n) {
                    i += 2
                    continue
                }
                if (text[i] == quote) {
                    i++
                    break
                }
                if (text[i] == '\n' && quote != '\u0060') break
                i++
            }
            var k = i
            while (k < n && (text[k] == ' ' || text[k] == '\t')) k++
            val isKey = (language == CodeLanguage.JSON || language == CodeLanguage.YAML) && k < n && text[k] == ':'
            appendStyled(start, i, if (isKey) SyntaxColors.ATTRIBUTE else SyntaxColors.STRING)
            continue
        }

        // CSS hex colors and @-rules.
        if (language == CodeLanguage.CSS && c == '#') {
            var j = i + 1
            while (j < n && (text[j].isDigit() || text[j] in 'a'..'f' || text[j] in 'A'..'F')) j++
            if (j > i + 1) {
                appendStyled(i, j, SyntaxColors.NUMBER)
                i = j
                continue
            }
        }
        if (language == CodeLanguage.CSS && c == '@') {
            var j = i + 1
            while (j < n && (text[j].isLetterOrDigit() || text[j] == '-')) j++
            if (j > i + 1) {
                appendStyled(i, j, SyntaxColors.KEYWORD)
                i = j
                continue
            }
        }

        // Numbers (decimal, float, exponent, hex, suffixed).
        if (c.isDigit() || (c == '.' && i + 1 < n && text[i + 1].isDigit())) {
            val start = i
            i++
            while (i < n) {
                val ch = text[i]
                val allowed = ch.isDigit() || ch == '_' || ch == '.' || ch in 'a'..'f' ||
                    ch in 'A'..'F' || ch == 'x' || ch == 'X' || ch == 'e' || ch == 'E' ||
                    ((ch == '+' || ch == '-') && text[i - 1] in "eE")
                if (!allowed) break
                i++
            }
            appendStyled(start, i, SyntaxColors.NUMBER)
            continue
        }

        // Identifiers, keywords, function calls and types.
        if (c.isLetter() || c == '_') {
            val start = i
            while (i < n && (text[i].isLetterOrDigit() || text[i] == '_')) i++
            var k = i
            while (k < n && (text[k] == ' ' || text[k] == '\t')) k++
            val word = text.substring(start, i)
            val key = if (ignoreCase) word.lowercase() else word
            when {
                keywords.contains(key) || keywords.contains(word) ->
                    appendStyled(start, i, SyntaxColors.KEYWORD)
                k < n && text[k] == '(' ->
                    appendStyled(start, i, SyntaxColors.FUNCTION)
                language == CodeLanguage.CSS && k < n && text[k] == ':' ->
                    appendStyled(start, i, SyntaxColors.ATTRIBUTE)
                word.first().isUpperCase() && language in setOf(
                    CodeLanguage.CODE, CodeLanguage.JS, CodeLanguage.PHP
                ) -> appendStyled(start, i, SyntaxColors.TYPE)
                else -> out.append(text, start, i)
            }
            continue
        }

        out.append(c)
        i++
    }
    return out.toAnnotatedString()
}
