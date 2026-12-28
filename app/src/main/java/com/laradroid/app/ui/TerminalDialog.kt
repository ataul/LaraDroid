package com.laradroid.app.ui

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.view.KeyEvent as AndroidKeyEvent
import android.view.View
import android.view.ViewParent
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laradroid.app.model.Site
import com.laradroid.app.runtime.RuntimeManager
import com.laradroid.app.runtime.TerminalColors
import com.laradroid.app.runtime.TerminalSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val TERMINAL_BG = Color(TerminalColors.BG)
private val TERMINAL_FG = Color(TerminalColors.FG)
private val BAR_BG = Color(0xFF161B22)
private val KEY_BG = Color(0xFF21262D)
private val KEY_FG = Color(0xFFE6E6E6)
private const val CURSOR_COLOR = 0xFFE5E5E5.toInt()
private val DIM_TEXT = Color(0xFF9CA3AF)

private val EXTRA_KEYS = listOf(
    "ESC", "CTRL", "TAB", "HOME", "END", "PGUP", "PGDN", "←", "↓", "↑", "→", "|", "-", "/", "KEY"
)

/** Full-screen Termux-style shell for one site, opened from the site's three-dot menu. */
@Composable
fun TerminalDialog(site: Site, rt: RuntimeManager, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val fontPx = remember(density) { with(density) { 13.sp.toPx() } }
    val padPx = remember(density) { with(density) { 6.dp.toPx() } }
    val cellW = remember(fontPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = fontPx
        }.measureText("M").coerceAtLeast(1f)
    }
    val lineH = cellW * 2f
    val cols = remember(config.screenWidthDp, cellW, padPx) {
        val widthPx = with(density) { config.screenWidthDp.dp.toPx() }
        ((widthPx - 2 * padPx) / cellW).toInt().coerceIn(20, 400)
    }

    val session = remember(site, rt, cols) { TerminalSession(rt, site, scope, cols) }
    val screen by session.screen.collectAsStateWithLifecycle()
    val busy by session.busy.collectAsStateWithLifecycle()
    val ready by session.ready.collectAsStateWithLifecycle()

    var field by remember { mutableStateOf(TextFieldValue("")) }
    var historyIndex by remember { mutableIntStateOf(-1) }
    var ctrl by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val focusRequester = remember { FocusRequester() }
    // The dialog has its own focus, keyboard and view objects. The content inside
    // Dialog sets this handler so it controls the dialog window, not the activity.
    val ime = remember { ImeBridge() }

    fun showKeyboard() {
        ime.show?.invoke()
    }

    DisposableEffect(session) {
        session.start()
        onDispose { session.cancel() }
    }
    LaunchedEffect(session) {
        delay(200)
        showKeyboard()
    }
    LaunchedEffect(scroll.maxValue, screen.revision) {
        scroll.scrollTo(scroll.maxValue)
    }

    fun submitLine() {
        val line = field.text
        field = TextFieldValue("")
        historyIndex = -1
        ctrl = false
        session.submit(line)
    }

    fun doComplete() {
        if (busy) {
            session.sendRaw("\t")
            return
        }
        val result = session.complete(field.text) ?: return
        field = TextFieldValue(result.text, TextRange(result.text.length))
    }

    fun moveCursor(delta: Int) {
        val text = field.text
        val sel = field.selection
        val base = if (sel.collapsed) sel.start else if (delta < 0) sel.min else sel.max
        val pos = (base + delta).coerceIn(0, text.length)
        field = field.copy(selection = TextRange(pos))
    }

    fun historyUp() {
        if (session.historySize == 0) return
        historyIndex = (historyIndex + 1).coerceAtMost(session.historySize - 1)
        val text = session.historyAt(session.historySize - 1 - historyIndex) ?: return
        field = TextFieldValue(text, TextRange(text.length))
    }

    fun historyDown() {
        if (historyIndex < 0) return
        historyIndex--
        val text = if (historyIndex >= 0) {
            session.historyAt(session.historySize - 1 - historyIndex) ?: ""
        } else {
            ""
        }
        field = TextFieldValue(text, TextRange(text.length))
    }

    fun insertKey(key: String) {
        if (busy) {
            session.sendRaw(key)
            return
        }
        val text = field.text
        val start = field.selection.min.coerceIn(0, text.length)
        val end = field.selection.max.coerceIn(0, text.length)
        val updated = text.substring(0, start) + key + text.substring(end)
        field = TextFieldValue(updated, TextRange(start + key.length))
    }

    fun handleCtrl(ch: Char) {
        val text = field.text
        when (ch.lowercaseChar()) {
            'c' -> if (busy) session.interrupt() else field = TextFieldValue("")
            'd' -> if (busy) {
                session.sendRaw("\u0004")
            } else if (text.isEmpty()) {
                session.submit("exit")
            }
            'l' -> session.clearScreen()
            'u' -> field = TextFieldValue("")
            'a' -> field = field.copy(selection = TextRange(0))
            'e' -> field = field.copy(selection = TextRange(text.length))
            'k' -> {
                val start = field.selection.min.coerceIn(0, text.length)
                field = TextFieldValue(text.substring(0, start), TextRange(start))
            }
            'w' -> {
                val start = field.selection.min.coerceIn(0, text.length)
                var i = start
                while (i > 0 && text[i - 1] == ' ') i--
                while (i > 0 && text[i - 1] != ' ') i--
                field = TextFieldValue(text.substring(0, i) + text.substring(start), TextRange(i))
            }
            'z' -> if (busy) session.sendRaw("\u001a")
            else -> if (busy) session.sendRaw((ch.code and 0x1F).toChar().toString())
        }
    }

    fun onKey(key: String) {
        when (key) {
            "ESC" -> if (busy) session.sendRaw("\u001b")
            "CTRL" -> ctrl = !ctrl
            "TAB" -> doComplete()
            "HOME" -> field = field.copy(selection = TextRange(0))
            "END" -> field = field.copy(selection = TextRange(field.text.length))
            "PGUP" -> scope.launch { scroll.animateScrollBy(-lineH * 8f) }
            "PGDN" -> scope.launch { scroll.animateScrollBy(lineH * 8f) }
            "←" -> moveCursor(-1)
            "→" -> moveCursor(1)
            "↑" -> historyUp()
            "↓" -> historyDown()
            "KEY" -> {
                showKeyboard()
                return
            }
            else -> insertKey(key)
        }
        focusRequester.requestFocus()
    }

    val drawPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE } }
    val fillPaint = remember { Paint().apply { style = Paint.Style.FILL } }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val dialogFocus = LocalFocusManager.current
        val dialogKeyboard = LocalSoftwareKeyboardController.current
        val dialogView = LocalView.current
        val dialogContext = LocalContext.current

        // Android keeps focus on the hidden field after the Back key closes the keyboard,
        // so show() alone does nothing. Drop focus, take it again, then ask the IME to open.
        DisposableEffect(Unit) {
            ime.show = {
                dialogFocus.clearFocus()
                scope.launch {
                    delay(50)
                    focusRequester.requestFocus()
                    delay(50)
                    dialogKeyboard?.show()
                    val window = dialogView.dialogWindow()
                    if (window != null) {
                        WindowInsetsControllerCompat(window, window.decorView)
                            .show(WindowInsetsCompat.Type.ime())
                    }
                    val imm = dialogContext.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    val focused = dialogView.findFocus() ?: dialogView
                    imm?.showSoftInput(focused, InputMethodManager.SHOW_IMPLICIT)
                }
            }
            onDispose { ime.show = null }
        }

        Surface(Modifier.fillMaxSize(), color = TERMINAL_BG) {
            Column(Modifier.fillMaxSize().imePadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(BAR_BG)
                        .statusBarsPadding()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TERMINAL_FG)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Terminal · " + site.name,
                            style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                            color = TERMINAL_FG,
                            maxLines = 1
                        )
                        Text(
                            session.prompt.trimEnd(),
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                            color = DIM_TEXT,
                            maxLines = 1
                        )
                    }
                    if (busy) {
                        TextButton(onClick = { session.interrupt() }) {
                            Text("Stop", color = Color(0xFFF14C4C))
                        }
                    }
                    TextButton(onClick = { session.clearScreen() }) {
                        Text("Clear", color = Color(0xFFE5E510))
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(TERMINAL_BG)
                        .verticalScroll(scroll)
                        .pointerInput(Unit) {
                            detectTapGestures { showKeyboard() }
                        }
                ) {
                    val contentHeight = with(density) {
                        (screen.rows.size * lineH + 2 * padPx).coerceAtLeast(lineH * 2f).toDp()
                    }
                    Canvas(Modifier.fillMaxWidth().height(contentHeight)) {
                        val native = drawContext.canvas.nativeCanvas
                        val rowCount = screen.rows.size
                        drawPaint.textSize = fontPx
                        drawPaint.typeface = Typeface.MONOSPACE
                        val fm = drawPaint.fontMetrics
                        val baselineOffset = (lineH - (fm.descent - fm.ascent)) / 2f - fm.ascent

                        screen.rows.forEachIndexed { index, row ->
                            val top = padPx + index * lineH
                            val baseline = top + baselineOffset
                            for (span in row.spans) {
                                if (span.bg != TerminalColors.BG) {
                                    fillPaint.color = span.bg
                                    native.drawRect(
                                        padPx + span.start * cellW,
                                        top,
                                        padPx + span.end * cellW,
                                        top + lineH,
                                        fillPaint
                                    )
                                }
                                if (span.end > span.start) {
                                    drawPaint.color = span.fg
                                    native.drawText(
                                        row.text,
                                        span.start,
                                        span.end,
                                        padPx + span.start * cellW,
                                        baseline,
                                        drawPaint
                                    )
                                }
                            }
                        }

                        if (rowCount > 0 && ready) {
                            val curRow = screen.cursorRow.coerceIn(0, rowCount - 1)
                            val curCol = screen.cursorCol.coerceIn(0, cols - 1)
                            val top = padPx + curRow * lineH
                            val baseline = top + baselineOffset
                            if (!busy) {
                                val typed = field.text.replace("\n", " ")
                                if (typed.isNotEmpty()) {
                                    drawPaint.color = TerminalColors.FG
                                    native.drawText(
                                        typed,
                                        0,
                                        typed.length.coerceAtMost(cols - curCol),
                                        padPx + curCol * cellW,
                                        baseline,
                                        drawPaint
                                    )
                                }
                                val sel = field.selection
                                val caret = (if (sel.collapsed) sel.start else sel.end)
                                    .coerceIn(0, typed.length)
                                val caretCol = (curCol + caret).coerceAtMost(cols - 1)
                                val x = padPx + caretCol * cellW
                                fillPaint.color = CURSOR_COLOR
                                native.drawRect(x, top, x + cellW, top + lineH, fillPaint)
                                if (caret < typed.length) {
                                    drawPaint.color = TerminalColors.BG
                                    native.drawText(
                                        typed,
                                        caret,
                                        caret + 1,
                                        x,
                                        baseline,
                                        drawPaint
                                    )
                                }
                            } else if (screen.cursorVisible) {
                                val x = padPx + curCol * cellW
                                fillPaint.color = 0x66E5E5E5
                                native.drawRect(x, top, x + cellW, top + lineH, fillPaint)
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(BAR_BG)
                        .navigationBarsPadding()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EXTRA_KEYS.forEach { key ->
                        KeyCap(
                            label = key,
                            active = key == "CTRL" && ctrl,
                            onClick = { onKey(key) }
                        )
                    }
                }

                BasicTextField(
                    value = field,
                    onValueChange = { value ->
                        val old = field.text
                        val new = value.text
                        if (ctrl) {
                            ctrl = false
                            val added = insertedChar(old, new)
                            if (added != null) handleCtrl(added)
                        } else {
                            val cut = new.indexOfFirst { it == '\n' || it == '\r' }
                            if (cut >= 0) {
                                val line = new.substring(0, cut)
                                val rest = new.substring(cut + 1).replace("\n", " ").replace("\r", " ")
                                field = TextFieldValue(rest, TextRange(rest.length))
                                historyIndex = -1
                                session.submit(line)
                            } else {
                                field = value
                            }
                        }
                    },
                    modifier = Modifier
                        .size(1.dp)
                        .focusRequester(focusRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.nativeKeyEvent.keyCode) {
                                AndroidKeyEvent.KEYCODE_DPAD_UP -> {
                                    historyUp(); true
                                }
                                AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
                                    historyDown(); true
                                }
                                AndroidKeyEvent.KEYCODE_TAB -> {
                                    doComplete(); true
                                }
                                AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                    submitLine(); true
                                }
                                else -> false
                            }
                        },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
                    cursorBrush = SolidColor(Color.Transparent),
                    keyboardOptions = KeyboardOptions(
                        imeAction = ImeAction.Done,
                        capitalization = KeyboardCapitalization.None,
                        autoCorrect = false,
                        keyboardType = KeyboardType.Ascii
                    ),
                    keyboardActions = KeyboardActions(onDone = { submitLine() })
                )
            }
        }
    }
}

/** Shows the soft keyboard of the dialog window. */
private class ImeBridge {
    var show: (() -> Unit)? = null
}

private fun View.dialogWindow(): android.view.Window? {
    var parent: ViewParent? = this.parent
    while (parent != null) {
        if (parent is DialogWindowProvider) return parent.window
        parent = parent.parent
    }
    return null
}

/** Returns the character that was added at the cursor, if exactly one was added. */
private fun insertedChar(old: String, new: String): Char? {
    if (new.length != old.length + 1) return null
    var i = 0
    while (i < old.length && i < new.length && old[i] == new[i]) i++
    return new[i]
}

@Composable
private fun KeyCap(label: String, active: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (active) Color(0xFFD92D20) else KEY_BG,
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
            color = KEY_FG,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}
