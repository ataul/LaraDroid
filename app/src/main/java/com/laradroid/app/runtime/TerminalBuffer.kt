package com.laradroid.app.runtime

/** One colored run of characters in a terminal row. */
data class TerminalSpan(val start: Int, val end: Int, val fg: Int, val bg: Int)

/** One visible row of the terminal screen. */
data class TerminalRow(val text: String, val spans: List<TerminalSpan>)

/** Immutable view of the terminal screen for drawing. */
data class TerminalScreen(
    val rows: List<TerminalRow>,
    val cursorRow: Int,
    val cursorCol: Int,
    val cursorVisible: Boolean,
    val revision: Long
) {
    companion object {
        val EMPTY = TerminalScreen(emptyList(), 0, 0, true, 0L)
    }
}

object TerminalColors {
    const val BG = 0xFF0D1117.toInt()
    const val FG = 0xFFE6E6E6.toInt()

    /** Termux default 16 colors. */
    val PALETTE = intArrayOf(
        0xFF000000.toInt(), 0xFFCD3131.toInt(), 0xFF0DBC79.toInt(), 0xFFE5E510.toInt(),
        0xFF2472C8.toInt(), 0xFFBC3FBC.toInt(), 0xFF11A8CD.toInt(), 0xFFE5E5E5.toInt(),
        0xFF666666.toInt(), 0xFFF14C4C.toInt(), 0xFF23D18B.toInt(), 0xFFF5F543.toInt(),
        0xFF3B8EEA.toInt(), 0xFFD670D6.toInt(), 0xFF29B8DB.toInt(), 0xFFFFFFFF.toInt()
    )

    fun xterm256(index: Int): Int {
        val i = index.coerceIn(0, 255)
        if (i < 16) return PALETTE[i]
        if (i < 232) {
            val n = i - 16
            val r = n / 36
            val g = (n % 36) / 6
            val b = n % 6
            val levels = intArrayOf(0, 95, 135, 175, 215, 255)
            return argb(levels[r], levels[g], levels[b])
        }
        val gray = 8 + (i - 232) * 10
        return argb(gray, gray, gray)
    }

    fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
}

/**
 * Small ANSI/VT screen model. It understands the escape sequences that
 * command line tools use for colors, cursor movement and line clearing.
 * Output is kept as a scrolling list of rows, like a terminal scrollback.
 */
class TerminalBuffer(val cols: Int) {
    private class Row(cols: Int) {
        val chars = CharArray(cols) { ' ' }
        val fg = IntArray(cols) { TerminalColors.FG }
        val bg = IntArray(cols) { TerminalColors.BG }
    }

    private val rows = ArrayList<Row>()
    private var cursorRow = 0
    private var cursorCol = 0
    private var fg = TerminalColors.FG
    private var bg = TerminalColors.BG
    private var reverse = false
    private var cursorVisible = true
    private var revision = 0L

    // Escape sequence state: 0 = text, 1 = after ESC, 2 = CSI, 3 = OSC, 4 = OSC after ESC
    private var escState = 0
    private val esc = StringBuilder()

    init {
        rows.add(Row(cols))
    }

    fun feed(text: CharSequence) {
        for (i in text.indices) handle(text[i])
        revision++
    }

    /** Writes plain text (such as the prompt) into the buffer. */
    fun print(text: String) {
        val savedFg = fg
        val savedBg = bg
        val savedReverse = reverse
        fg = TerminalColors.FG
        bg = TerminalColors.BG
        reverse = false
        feed(text)
        fg = savedFg
        bg = savedBg
        reverse = savedReverse
    }

    fun clear() {
        rows.clear()
        rows.add(Row(cols))
        cursorRow = 0
        cursorCol = 0
        fg = TerminalColors.FG
        bg = TerminalColors.BG
        reverse = false
        cursorVisible = true
        escState = 0
        esc.setLength(0)
        revision++
    }

    fun snapshot(): TerminalScreen {
        val out = ArrayList<TerminalRow>(rows.size)
        for (row in rows) {
            var end = cols
            while (end > 0 && row.chars[end - 1] == ' ') end--
            val text = StringBuilder(end)
            val spans = ArrayList<TerminalSpan>()
            var runStart = 0
            var runFg = 0
            var runBg = 0
            for (i in 0 until end) {
                text.append(row.chars[i])
                if (i == 0) {
                    runStart = 0
                    runFg = row.fg[0]
                    runBg = row.bg[0]
                } else if (row.fg[i] != runFg || row.bg[i] != runBg) {
                    spans.add(TerminalSpan(runStart, i, runFg, runBg))
                    runStart = i
                    runFg = row.fg[i]
                    runBg = row.bg[i]
                }
            }
            if (end > 0) spans.add(TerminalSpan(runStart, end, runFg, runBg))
            out.add(TerminalRow(text.toString(), spans))
        }
        return TerminalScreen(
            rows = out,
            cursorRow = cursorRow.coerceIn(0, rows.size - 1),
            cursorCol = cursorCol.coerceIn(0, cols),
            cursorVisible = cursorVisible,
            revision = revision
        )
    }

    private fun handle(c: Char) {
        when (escState) {
            0 -> when {
                c == '\u001b' -> escState = 1
                c == '\n' -> newline()
                c == '\r' -> cursorCol = 0
                c == '\b' -> if (cursorCol > 0) cursorCol--
                c == '\t' -> tab()
                c == '\u0007' -> Unit
                c >= ' ' -> put(c)
            }
            1 -> when (c) {
                '[' -> {
                    escState = 2
                    esc.setLength(0)
                }
                ']' -> {
                    escState = 3
                    esc.setLength(0)
                }
                else -> escState = 0
            }
            2 -> {
                if (c in '@'..'~') {
                    escState = 0
                    csi(esc.toString(), c)
                } else if (esc.length < 64) {
                    esc.append(c)
                } else {
                    escState = 0
                }
            }
            3 -> when (c) {
                '\u0007' -> escState = 0
                '\u001b' -> escState = 4
            }
            else -> {
                if (c == '\\') escState = 0 else if (c != '\u001b') escState = 3
            }
        }
    }

    private fun ensureRow(r: Int) {
        while (rows.size <= r) rows.add(Row(cols))
        if (rows.size > MAX_ROWS) {
            val drop = rows.size - MAX_ROWS
            repeat(drop) { rows.removeAt(0) }
            cursorRow = (cursorRow - drop).coerceAtLeast(0)
        }
    }

    private fun newline() {
        cursorRow++
        cursorCol = 0
        ensureRow(cursorRow)
    }

    private fun put(c: Char) {
        if (cursorCol >= cols) {
            cursorRow++
            cursorCol = 0
            ensureRow(cursorRow)
        }
        ensureRow(cursorRow)
        val row = rows[cursorRow]
        row.chars[cursorCol] = c
        row.fg[cursorCol] = if (reverse) bg else fg
        row.bg[cursorCol] = if (reverse) fg else bg
        cursorCol++
    }

    private fun tab() {
        val next = ((cursorCol / 8) + 1) * 8
        while (cursorCol < next && cursorCol < cols) put(' ')
    }

    private fun csi(params: String, final: Char) {
        when (final) {
            'm' -> sgr(params)
            'K' -> eraseLine(param(params, 0, 0))
            'J' -> eraseDisplay(param(params, 0, 0))
            'A' -> {
                cursorRow = (cursorRow - param(params, 0, 1)).coerceAtLeast(0)
            }
            'B' -> {
                cursorRow += param(params, 0, 1)
                ensureRow(cursorRow)
            }
            'C' -> cursorCol = (cursorCol + param(params, 0, 1)).coerceAtMost(cols - 1)
            'D' -> cursorCol = (cursorCol - param(params, 0, 1)).coerceAtLeast(0)
            'G' -> cursorCol = (param(params, 0, 1) - 1).coerceIn(0, cols - 1)
            'H', 'f' -> {
                val row = (param(params, 0, 1) - 1).coerceAtLeast(0)
                val col = (param(params, 1, 1) - 1).coerceIn(0, cols - 1)
                cursorRow = row
                ensureRow(cursorRow)
                cursorCol = col
            }
            'd' -> {
                cursorRow = (param(params, 0, 1) - 1).coerceAtLeast(0)
                ensureRow(cursorRow)
            }
            'E' -> {
                cursorRow += param(params, 0, 1)
                cursorCol = 0
                ensureRow(cursorRow)
            }
            'F' -> {
                cursorRow = (cursorRow - param(params, 0, 1)).coerceAtLeast(0)
                cursorCol = 0
            }
            'X' -> {
                val count = param(params, 0, 1)
                ensureRow(cursorRow)
                val row = rows[cursorRow]
                for (i in cursorCol until (cursorCol + count).coerceAtMost(cols)) blank(row, i)
            }
            '@' -> {
                val count = param(params, 0, 1)
                ensureRow(cursorRow)
                val row = rows[cursorRow]
                for (i in cols - 1 downTo cursorCol) {
                    val from = i - count
                    row.chars[i] = if (from >= cursorCol) row.chars[from] else ' '
                    row.fg[i] = if (from >= cursorCol) row.fg[from] else TerminalColors.FG
                    row.bg[i] = if (from >= cursorCol) row.bg[from] else TerminalColors.BG
                }
            }
            'P' -> {
                val count = param(params, 0, 1)
                val row = rows[cursorRow]
                for (i in cursorCol until cols) {
                    val from = i + count
                    row.chars[i] = if (from < cols) row.chars[from] else ' '
                    row.fg[i] = if (from < cols) row.fg[from] else TerminalColors.FG
                    row.bg[i] = if (from < cols) row.bg[from] else TerminalColors.BG
                }
            }
            'h', 'l' -> {
                if (params.startsWith("?")) {
                    for (p in params.drop(1).split(';')) {
                        when (p.toIntOrNull()) {
                            25 -> cursorVisible = final == 'h'
                        }
                    }
                }
            }
        }
    }

    private fun param(params: String, index: Int, default: Int): Int {
        if (params.startsWith("?")) return default
        val parts = params.split(';')
        return parts.getOrNull(index)?.toIntOrNull() ?: default
    }

    private fun eraseLine(mode: Int) {
        val row = rows[cursorRow]
        val from = when (mode) {
            1 -> 0
            else -> cursorCol
        }
        val to = when (mode) {
            0 -> cols
            1 -> (cursorCol + 1).coerceAtMost(cols)
            else -> cols
        }
        if (mode == 2) {
            for (i in 0 until cols) blank(row, i)
        } else {
            for (i in from until to) blank(row, i)
        }
    }

    private fun eraseDisplay(mode: Int) {
        when (mode) {
            0 -> {
                eraseLine(0)
                while (rows.size > cursorRow + 1) rows.removeAt(rows.size - 1)
            }
            1 -> {
                for (r in 0 until cursorRow) {
                    val row = rows[r]
                    for (i in 0 until cols) blank(row, i)
                }
                eraseLine(1)
            }
            else -> {
                rows.clear()
                rows.add(Row(cols))
                cursorRow = 0
                cursorCol = 0
            }
        }
    }

    private fun blank(row: Row, index: Int) {
        row.chars[index] = ' '
        row.fg[index] = TerminalColors.FG
        row.bg[index] = TerminalColors.BG
    }

    private fun sgr(params: String) {
        val parts = if (params.isEmpty()) listOf(0) else params.split(';').map { it.toIntOrNull() ?: 0 }
        var i = 0
        while (i < parts.size) {
            when (val p = parts[i]) {
                0 -> {
                    fg = TerminalColors.FG
                    bg = TerminalColors.BG
                    reverse = false
                }
                7 -> reverse = true
                27 -> reverse = false
                in 30..37 -> fg = TerminalColors.PALETTE[p - 30]
                in 40..47 -> bg = TerminalColors.PALETTE[p - 40]
                in 90..97 -> fg = TerminalColors.PALETTE[p - 90 + 8]
                in 100..107 -> bg = TerminalColors.PALETTE[p - 100 + 8]
                39 -> fg = TerminalColors.FG
                49 -> bg = TerminalColors.BG
                38, 48 -> {
                    val isFg = p == 38
                    when (parts.getOrNull(i + 1)) {
                        5 -> {
                            val color = TerminalColors.xterm256(parts.getOrNull(i + 2) ?: 0)
                            if (isFg) fg = color else bg = color
                            i += 2
                        }
                        2 -> {
                            val color = TerminalColors.argb(
                                parts.getOrNull(i + 2) ?: 0,
                                parts.getOrNull(i + 3) ?: 0,
                                parts.getOrNull(i + 4) ?: 0
                            )
                            if (isFg) fg = color else bg = color
                            i += 4
                        }
                    }
                }
            }
            i++
        }
    }

    companion object {
        const val MAX_ROWS = 2000
    }
}
