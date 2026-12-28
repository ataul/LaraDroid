package com.laradroid.app.ui

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laradroid.app.model.Site
import com.laradroid.app.runtime.RuntimeManager
import com.laradroid.app.runtime.TerminalLineKind
import com.laradroid.app.runtime.TerminalSession

/** Full-screen shell for one site, opened from the site's three-dot menu. */
@Composable
fun TerminalDialog(site: Site, rt: RuntimeManager, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val session = remember(site, rt, scope) { TerminalSession(rt, site, scope) }
    val lines by session.lines.collectAsStateWithLifecycle()
    val busy by session.busy.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    var historyIndex by remember { mutableIntStateOf(-1) }
    val scroll = rememberScrollState()

    DisposableEffect(session) {
        onDispose { session.cancel() }
    }
    LaunchedEffect(lines.size) {
        scroll.scrollTo(scroll.maxValue)
    }

    fun submitCurrent() {
        if (busy || input.isBlank()) return
        session.submit(input)
        input = ""
        historyIndex = -1
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = CodeEditorColors.BACKGROUND) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Terminal · " + site.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = CodeEditorColors.TEXT,
                            maxLines = 1
                        )
                        Text(
                            site.dir,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF9CA3AF),
                            maxLines = 1
                        )
                    }
                    TextButton(onClick = { session.clear() }) {
                        Text("Clear", color = CodeEditorColors.PROMPT)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = CodeEditorColors.TEXT)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(Color(0xFF141A24), RoundedCornerShape(10.dp))
                        .verticalScroll(scroll)
                        .padding(10.dp)
                ) {
                    lines.forEach { line ->
                        Text(
                            text = line.text.ifEmpty { " " },
                            color = when (line.kind) {
                                TerminalLineKind.INPUT -> CodeEditorColors.INPUT
                                TerminalLineKind.OUTPUT -> CodeEditorColors.OUTPUT
                                TerminalLineKind.ERROR -> CodeEditorColors.ERROR
                                TerminalLineKind.SYSTEM -> CodeEditorColors.SYSTEM
                            },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (busy) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = CodeEditorColors.PROMPT
                        )
                        Text(
                            "Running command…",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF9CA3AF)
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { session.cancel() }) {
                            Text("Stop", color = CodeEditorColors.ERROR)
                        }
                    }
                }
                Text(
                    session.prompt.trimEnd(),
                    color = CodeEditorColors.PROMPT,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    maxLines = 1
                )
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .onKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                            val code = event.nativeKeyEvent.keyCode
                            if (code == AndroidKeyEvent.KEYCODE_DPAD_UP && session.historySize > 0) {
                                historyIndex = (historyIndex + 1).coerceAtMost(session.historySize - 1)
                                input = session.historyAt(session.historySize - 1 - historyIndex) ?: input
                                true
                            } else if (code == AndroidKeyEvent.KEYCODE_DPAD_DOWN && historyIndex >= 0) {
                                historyIndex--
                                input = if (historyIndex >= 0) {
                                    session.historyAt(session.historySize - 1 - historyIndex) ?: ""
                                } else {
                                    ""
                                }
                                true
                            } else {
                                false
                            }
                        },
                    singleLine = true,
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        color = CodeEditorColors.TEXT
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitCurrent() }),
                    trailingIcon = {
                        IconButton(onClick = { submitCurrent() }, enabled = !busy && input.isNotBlank()) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Run command", tint = CodeEditorColors.PROMPT)
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = CodeEditorColors.TEXT,
                        unfocusedTextColor = CodeEditorColors.TEXT,
                        focusedContainerColor = Color(0xFF141A24),
                        unfocusedContainerColor = Color(0xFF141A24),
                        cursorColor = CodeEditorColors.CURSOR,
                        focusedBorderColor = CodeEditorColors.PROMPT,
                        unfocusedBorderColor = CodeEditorColors.BORDER
                    )
                )
            }
        }
    }
}
