package com.laradroid.app.database

/** SQL text helpers. All functions here are pure and covered by unit tests. */
object SqlText {
    fun quoteIdentifier(name: String, engine: DbEngine): String =
        if (engine == DbEngine.MARIADB) {
            "`" + name.replace("`", "``") + "`"
        } else {
            "\"" + name.replace("\"", "\"\"") + "\""
        }

    fun literal(value: String, engine: DbEngine): String {
        if (engine == DbEngine.MARIADB) {
            val escaped = buildString {
                for (ch in value) {
                    when (ch) {
                        '\\' -> append("\\\\")
                        '\'' -> append("\\'")
                        '\u0000' -> append("\\0")
                        '\n' -> append("\\n")
                        '\r' -> append("\\r")
                        '\u001a' -> append("\\Z")
                        else -> append(ch)
                    }
                }
            }
            return "'$escaped'"
        }
        return "'" + value.replace("'", "''") + "'"
    }

    /** Removes leading whitespace and SQL comments. */
    fun stripLeadingComments(sql: String): String {
        var i = 0
        val n = sql.length
        while (i < n) {
            val c = sql[i]
            if (c.isWhitespace()) {
                i++
            } else if (sql.startsWith("--", i) || (c == '#' && (i == 0 || sql[i - 1].isWhitespace()))) {
                val nl = sql.indexOf('\n', i)
                i = if (nl < 0) n else nl + 1
            } else if (sql.startsWith("/*", i)) {
                val end = sql.indexOf("*/", i + 2)
                i = if (end < 0) n else end + 2
            } else {
                break
            }
        }
        return sql.substring(i)
    }

    fun firstKeyword(sql: String): String {
        val clean = stripLeadingComments(sql)
        var i = 0
        while (i < clean.length && (clean[i].isLetter() || clean[i] == '_')) i++
        return clean.substring(0, i).uppercase()
    }

    fun isQueryStatement(sql: String): Boolean = when (firstKeyword(sql)) {
        "SELECT", "WITH", "SHOW", "DESCRIBE", "DESC", "EXPLAIN", "PRAGMA", "VALUES", "TABLE" -> true
        else -> false
    }

    /**
     * Splits SQL into statements at top-level semicolons.
     * Quotes, backtick identifiers and comments are respected. Empty and comment-only parts are dropped.
     */
    fun splitStatements(sql: String): List<String> {
        val result = ArrayList<String>()
        val sb = StringBuilder()
        var hasCode = false
        var quote: Char? = null
        var i = 0
        val n = sql.length

        fun finish() {
            val text = sb.toString().trim()
            if (hasCode && text.isNotEmpty()) result.add(text)
            sb.setLength(0)
            hasCode = false
        }

        while (i < n) {
            val c = sql[i]
            if (quote != null) {
                sb.append(c)
                if (c == '\\' && i + 1 < n) {
                    sb.append(sql[i + 1])
                    i += 2
                    continue
                }
                if (c == quote) {
                    if (i + 1 < n && sql[i + 1] == quote) {
                        sb.append(sql[i + 1])
                        i += 2
                        continue
                    }
                    quote = null
                }
                i++
                continue
            }

            if (c == '\'' || c == '"' || c == '`') {
                quote = c
                hasCode = true
                sb.append(c)
                i++
                continue
            }
            if (sql.startsWith("--", i) || (c == '#' && (i == 0 || sql[i - 1].isWhitespace()))) {
                var end = sql.indexOf('\n', i)
                if (end < 0) end = n
                sb.append(sql, i, end)
                i = end
                continue
            }
            if (sql.startsWith("/*", i)) {
                var end = sql.indexOf("*/", i + 2)
                end = if (end < 0) n else end + 2
                sb.append(sql, i, end)
                i = end
                continue
            }
            if (c == ';') {
                finish()
                i++
                continue
            }
            if (!c.isWhitespace()) hasCode = true
            sb.append(c)
            i++
        }
        finish()
        return result
    }
}

/**
 * Incremental statement splitter for streaming large SQL files.
 * Feed text chunks with [feed] and call [finish] at the end. Quotes, comments and
 * escaping are respected across chunk boundaries.
 */
class SqlStatementSplitter {
    private val sb = StringBuilder()
    private val out = ArrayList<String>()
    private var hasCode = false
    private var quote: Char? = null
    private var escapeNext = false
    private var quoteEndPending = false
    private var inLineComment = false
    private var inBlockComment = false
    private var blockStar = false
    private var pendingDash = false
    private var pendingSlash = false
    private var lastWasWhitespace = true

    fun feed(chunk: String): List<String> {
        out.clear()
        var i = 0
        while (i < chunk.length) {
            val c = chunk[i]
            if (inLineComment) {
                sb.append(c)
                if (c == '\n') {
                    inLineComment = false
                    lastWasWhitespace = true
                }
                i++
                continue
            }
            if (inBlockComment) {
                sb.append(c)
                if (blockStar && c == '/') {
                    inBlockComment = false
                    blockStar = false
                } else {
                    blockStar = c == '*'
                }
                i++
                continue
            }
            val q = quote
            if (q != null) {
                if (quoteEndPending) {
                    quoteEndPending = false
                    if (c == q) {
                        sb.append(c)
                        i++
                        continue
                    }
                    quote = null
                    // Fall through and handle the current char in normal state.
                } else {
                    sb.append(c)
                    if (escapeNext) {
                        escapeNext = false
                    } else if (c == '\\') {
                        escapeNext = true
                    } else if (c == q) {
                        quoteEndPending = true
                    }
                    i++
                    continue
                }
            }
            if (pendingDash) {
                pendingDash = false
                if (c == '-') {
                    sb.append("--")
                    inLineComment = true
                    i++
                    continue
                }
                sb.append('-')
                // Fall through and handle the current char normally.
            }
            if (pendingSlash) {
                pendingSlash = false
                if (c == '*') {
                    sb.append("/*")
                    inBlockComment = true
                    blockStar = false
                    i++
                    continue
                }
                sb.append('/')
            }
            when {
                c == '-' -> pendingDash = true
                c == '/' -> pendingSlash = true
                c == '#' && lastWasWhitespace -> {
                    sb.append(c)
                    inLineComment = true
                }
                c == '\'' || c == '"' || c == '`' -> {
                    quote = c
                    hasCode = true
                    sb.append(c)
                }
                c == ';' -> {
                    emit()
                    lastWasWhitespace = true
                    i++
                    continue
                }
                else -> {
                    if (!c.isWhitespace()) hasCode = true
                    sb.append(c)
                }
            }
            lastWasWhitespace = c.isWhitespace()
            i++
        }
        return out.toList()
    }

    fun finish(): List<String> {
        if (pendingDash) {
            pendingDash = false
            sb.append('-')
            lastWasWhitespace = false
        }
        if (pendingSlash) {
            pendingSlash = false
            sb.append('/')
            lastWasWhitespace = false
        }
        out.clear()
        emit()
        return out.toList()
    }

    private fun emit() {
        val text = sb.toString().trim()
        if (hasCode && text.isNotEmpty()) out.add(text)
        sb.setLength(0)
        hasCode = false
        quote = null
        escapeNext = false
        quoteEndPending = false
        inLineComment = false
        inBlockComment = false
        blockStar = false
        pendingDash = false
        pendingSlash = false
        lastWasWhitespace = true
    }
}

data class ParsedTable(val columns: List<String>, val rows: List<List<String?>>)

object SqlParse {
    /** Parses `mariadb --xml` output. NULL fields are returned as null. */
    fun parseMysqlXml(xml: String): ParsedTable {
        val rowRegex = Regex("<row>(.*?)</row>", RegexOption.DOT_MATCHES_ALL)
        val fieldRegex = Regex("<field\\b([^>]*?)(?:/>|>(.*?)</field>)", RegexOption.DOT_MATCHES_ALL)
        val nameRegex = Regex("\\bname=\"([^\"]*)\"")
        var columns: List<String> = emptyList()
        val rows = ArrayList<List<String?>>()
        for (rowMatch in rowRegex.findAll(xml)) {
            val rowText = rowMatch.groupValues[1]
            val values = ArrayList<String?>()
            val names = ArrayList<String>()
            for (field in fieldRegex.findAll(rowText)) {
                val attrs = field.groupValues[1]
                val name = nameRegex.find(attrs)?.groupValues?.get(1)?.let(::unescapeXml) ?: ""
                val selfClosing = field.value.endsWith("/>")
                val isNull = attrs.contains("nil=\"true\"") || attrs.contains("nil='true'")
                val value = when {
                    isNull -> null
                    selfClosing -> ""
                    else -> unescapeXml(field.groupValues[2])
                }
                names.add(name)
                values.add(value)
            }
            if (columns.isEmpty() && names.isNotEmpty()) columns = names.toList()
            rows.add(values)
        }
        return ParsedTable(columns, rows)
    }

    /** Returns the column names from `mariadb --batch` output. */
    fun parseMysqlBatchColumns(text: String): List<String> {
        val firstLine = text.lineSequence().firstOrNull { it.isNotEmpty() } ?: return emptyList()
        return firstLine.split('\t').map(::unescapeMysql)
    }

    private fun unescapeMysql(value: String): String {
        if (!value.contains('\\')) return value
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                when (val next = value[i + 1]) {
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    '0' -> out.append('\u0000')
                    '\\' -> out.append('\\')
                    else -> out.append(next)
                }
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    /**
     * Parses CSV output from `psql --csv`.
     * Unquoted empty fields are NULL. Quoted empty fields (`""`) are empty strings.
     */
    fun parseCsv(text: String): List<List<String?>> {
        val rows = ArrayList<List<String?>>()
        if (text.isEmpty()) return rows
        var i = 0
        val n = text.length
        while (i < n) {
            val row = ArrayList<String?>()
            while (true) {
                if (i < n && text[i] == '"') {
                    val sb = StringBuilder()
                    i++
                    while (i < n) {
                        val c = text[i]
                        if (c == '"') {
                            if (i + 1 < n && text[i + 1] == '"') {
                                sb.append('"')
                                i += 2
                            } else {
                                i++
                                break
                            }
                        } else {
                            sb.append(c)
                            i++
                        }
                    }
                    row.add(sb.toString())
                    while (i < n && text[i] != ',' && text[i] != '\r' && text[i] != '\n') i++
                } else {
                    val start = i
                    while (i < n && text[i] != ',' && text[i] != '\r' && text[i] != '\n') i++
                    val raw = text.substring(start, i)
                    row.add(if (raw.isEmpty()) null else raw)
                }
                if (i < n && text[i] == ',') {
                    i++
                    continue
                }
                if (i < n && text[i] == '\r') i++
                if (i < n && text[i] == '\n') i++
                break
            }
            rows.add(row)
        }
        return rows
    }

    fun unescapeXml(value: String): String {
        if (!value.contains('&')) return value
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '&') {
                val semi = value.indexOf(';', i + 1)
                if (semi in (i + 1)..(i + 10)) {
                    val entity = value.substring(i + 1, semi)
                    val replacement: String? = when (entity) {
                        "lt" -> "<"
                        "gt" -> ">"
                        "amp" -> "&"
                        "quot" -> "\""
                        "apos" -> "'"
                        else -> when {
                            entity.startsWith("#x") || entity.startsWith("#X") ->
                                entity.substring(2).toIntOrNull(16)?.let { codePoint(it) }
                            entity.startsWith("#") ->
                                entity.substring(1).toIntOrNull()?.let { codePoint(it) }
                            else -> null
                        }
                    }
                    if (replacement != null) {
                        out.append(replacement)
                        i = semi + 1
                        continue
                    }
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    private fun codePoint(value: Int): String? =
        if (value in 0..0x10FFFF) String(Character.toChars(value)) else null
}
