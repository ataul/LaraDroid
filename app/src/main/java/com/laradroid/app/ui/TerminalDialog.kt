package com.laradroid.app.ui

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.view.KeyEvent as AndroidKeyEvent
import android.view.View
import android.view.ViewParent
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.layout.onSizeChanged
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
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
    val ready by session.ready.collectAsStateWithLifecycle()

    var field by remember { mutableStateOf(TextFieldValue("")) }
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

    fun clearField() {
        field = TextFieldValue("")
    }

    /** Turns the change of the hidden input field into bytes for the PTY. */
    fun sendDiff(old: String, new: String) {
        var prefix = 0
        while (prefix < old.length && prefix < new.length && old[prefix] == new[prefix]) prefix++
        var suffix = 0
        while (suffix < old.length - prefix && suffix < new.length - prefix &&
            old[old.length - 1 - suffix] == new[new.length - 1 - suffix]
        ) suffix++
        val removed = old.length - prefix - suffix
        val added = new.substring(prefix, new.length - suffix)
        if (removed > 0) session.sendRaw("\u007f".repeat(removed))
        if (added.isNotEmpty()) session.sendRaw(added.replace('\n', '\r'))
    }

    fun ctrlBytes(ch: Char): String = ((ch.uppercaseChar().code and 0x1F)).toChar().toString()

    fun sendKey(seq: String) {
        if (ctrl) {
            ctrl = false
            if (seq.length == 1) {
                session.sendRaw(ctrlBytes(seq[0]))
                return
            }
        }
        session.sendRaw(seq)
    }

    fun onKey(key: String) {
        when (key) {
            "CTRL" -> {
                ctrl = !ctrl
                focusRequester.requestFocus()
                return
            }
            "KEY" -> {
                showKeyboard()
                return
            }
            "ESC" -> sendKey("\u001b")
            "TAB" -> sendKey("\t")
            "HOME" -> sendKey("\u001b[H")
            "END" -> sendKey("\u001b[F")
            "PGUP" -> sendKey("\u001b[5~")
            "PGDN" -> sendKey("\u001b[6~")
            "←" -> sendKey("\u001b[D")
            "↑" -> sendKey("\u001b[A")
            "↓" -> sendKey("\u001b[B")
            "→" -> sendKey("\u001b[C")
            else -> sendKey(key)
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

        // The dialog window must stay full height when the IME shows. Otherwise Android
        // resizes the window AND Compose pads for the IME inset, leaving a keyboard-sized gap.
        DisposableEffect(dialogView) {
            val window = dialogView.dialogWindow()
            val previous = window?.attributes?.softInputMode
            window?.setSoftInputMode(
                ((previous ?: 0) and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST.inv()) or
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            )
            onDispose {
                if (previous != null) window?.setSoftInputMode(previous)
            }
        }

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
            Column(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            ) {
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
                        .onSizeChanged { size ->
                            val newRows = ((size.height - 2 * padPx) / lineH).toInt().coerceAtLeast(5)
                            session.resize(cols, newRows)
                            scope.launch { scroll.scrollTo(scroll.maxValue) }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures {
                                if (!ready) session.start()
                                showKeyboard()
                            }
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

                        if (rowCount > 0 && ready && screen.cursorVisible) {
                            val curRow = screen.cursorRow.coerceIn(0, rowCount - 1)
                            val curCol = screen.cursorCol.coerceIn(0, cols - 1)
                            val top = padPx + curRow * lineH
                            val baseline = top + baselineOffset
                            val x = padPx + curCol * cellW
                            fillPaint.color = CURSOR_COLOR
                            native.drawRect(x, top, x + cellW, top + lineH, fillPaint)
                            val row = screen.rows.getOrNull(curRow)
                            val under = row?.text?.getOrNull(curCol)
                            if (under != null && under != ' ') {
                                drawPaint.color = TerminalColors.BG
                                native.drawText(under.toString(), x, baseline, drawPaint)
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(BAR_BG)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                            if (added != null) session.sendRaw(ctrlBytes(added))
                            field = field.copy(selection = TextRange(old.length))
                        } else {
                            sendDiff(old, new)
                            // Keep the IME buffer small: newlines end the command line.
                            if (new.contains('\n')) {
                                field = TextFieldValue("")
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
                                AndroidKeyEvent.KEYCODE_DEL -> {
                                    session.sendRaw("\u007f"); true
                                }
                                AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                    if (!ready) session.start()
                                    sendKey("\r"); clearField(); true
                                }
                                AndroidKeyEvent.KEYCODE_DPAD_UP -> {
                                    sendKey("\u001b[A"); true
                                }
                                AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
                                    sendKey("\u001b[B"); true
                                }
                                AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                                    sendKey("\u001b[D"); true
                                }
                                AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                                    sendKey("\u001b[C"); true
                                }
                                AndroidKeyEvent.KEYCODE_TAB -> {
                                    sendKey("\t"); true
                                }
                                AndroidKeyEvent.KEYCODE_ESCAPE -> {
                                    sendKey("\u001b"); true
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
                    keyboardActions = KeyboardActions(onDone = {
                        sendKey("\r")
                        clearField()
                        focusRequester.requestFocus()
                    })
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
        color = if (active) Color(0xFF2563EB) else KEY_BG,
        shape = RoundedCornerShape(8.dp),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            color = if (active) Color.White else KEY_FG,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
