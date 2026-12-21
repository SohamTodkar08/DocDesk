@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.docdesk

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PdfReader(session: Session, state: DeskState) {
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    val fullscreen = landscape()
    val scale = remember(page) { mutableFloatStateOf(1f) }
    var zoom by scale
    var tool by remember { mutableStateOf<String?>(null) }
    var first by remember(page, tool, state.editing) { mutableStateOf<Offset?>(null) }
    var noteAt by remember { mutableStateOf<Offset?>(null) }
    var note by remember { mutableStateOf("") }
    var showNotes by remember { mutableStateOf(false) }
    var failed by remember(page) { mutableStateOf(false) }
    val bitmap by produceState<Bitmap?>(null, page, session) {
        value = null
        try { value = withContext(Dispatchers.IO) { Pdf.render(session.doc.source, page, 2f) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    fun place(position: Offset) {
        if (tool == "note") {
            noteAt = position
            note = ""
        } else if (tool == "highlight") {
            val start = first
            if (start == null) first = position
            else {
                if (position.x != start.x && position.y != start.y) {
                    state.mark(Mark(page, minOf(position.x, start.x), minOf(position.y, start.y),
                        maxOf(position.x, start.x), maxOf(position.y, start.y)))
                }
                first = null
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (!fullscreen) FlowRow(Modifier.padding(horizontal = 8.dp)) {
            TextButton(onClick = { page-- }, enabled = page > 0) { Text("Previous") }
            TextButton(onClick = { page++ }, enabled = page + 1 < session.pages) { Text("Next") }
            TextButton(onClick = { zoom = (zoom - .5f).coerceAtLeast(1f) }, enabled = zoom > 1f) { Text("Zoom out") }
            TextButton(onClick = { zoom = (zoom + .5f).coerceAtMost(4f) }, enabled = zoom < 4f) { Text("Zoom in") }
        }
        if (!fullscreen) Text("Page ${page + 1} of ${session.pages}", Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (!fullscreen && state.editing) {
            FlowRow(Modifier.padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(tool == "highlight", { tool = "highlight" }, { Text("Highlight") })
                FilterChip(tool == "note", { tool = "note" }, { Text("Add note") })
                if (tool == "note") TextButton(onClick = { place(Offset(.5f, .5f)) }) { Text("Note at center") }
                if (tool == "highlight") TextButton(onClick = {
                    state.mark(Mark(page, .2f, .47f, .8f, .53f))
                    first = null
                }) { Text("Highlight center") }
            }
            if (tool != null) Text(
                if (tool == "note") "Tap where you want to place your note."
                else if (first == null) "Tap the first corner of the highlight." else "Tap the opposite corner.",
                Modifier.padding(horizontal = 16.dp, vertical = 3.dp), style = MaterialTheme.typography.bodySmall
            )
        }
        val pageNotes = session.pdfNotes[page].orEmpty() + state.changes.marks
            .filter { it.page == page }.mapNotNull(Mark::note)
        if (!fullscreen && pageNotes.isNotEmpty()) TextButton(onClick = { showNotes = true }, Modifier.padding(horizontal = 8.dp)) {
            Text("Page notes (${pageNotes.size})")
        }
        if (showNotes) AlertDialog(onDismissRequest = { showNotes = false }, title = { Text("Page notes") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    pageNotes.forEach { Text(it) }
                }
            }, confirmButton = { TextButton(onClick = { showNotes = false }) { Text("Done") } })
        val scroll = key(page) { rememberScrollState() }
        ReadingSurface(Modifier.weight(1f).fillMaxWidth().background(Color.DarkGray), page, scroll, scale,
            turn = { direction, _ -> page = (page + direction).coerceIn(0, session.pages - 1) }) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val image = bitmap
            if (image == null) {
                if (failed) Text("This page could not be rendered.", Modifier.padding(16.dp))
                else CircularProgressIndicator(Modifier.align(Alignment.Center))
            } else {
                val width = maxWidth
                val height = width * (image.height.toFloat() / image.width)
                val livePlace by rememberUpdatedState<(Offset) -> Unit> { place(it) }
                Box(Modifier.fillMaxWidth().verticalScroll(scroll)) {
                    Box(Modifier.size(width, height).then(
                        if (!fullscreen && state.editing && tool != null) Modifier.pointerInput(page, tool) {
                            detectTapGestures { point ->
                                livePlace(Offset((point.x / size.width).coerceIn(0f, 1f), (point.y / size.height).coerceIn(0f, 1f)))
                            }
                        } else Modifier
                    )) {
                        Image(image.asImageBitmap(), "PDF page ${page + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                        state.changes.marks.filter { it.page == page }.forEach { mark ->
                            val left = width * mark.x
                            val top = height * mark.y
                            if (mark.note == null) Box(Modifier.offset(left, top)
                                .size((width * (mark.endX - mark.x)).coerceAtLeast(2.dp), (height * (mark.endY - mark.y)).coerceAtLeast(2.dp))
                                .background(Color(0x77ffda28)))
                            else Surface(Modifier.offset(left, top), color = Color(0xffffd54f), contentColor = Color.Black) {
                                Text("Note", Modifier.padding(4.dp), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
    }
    val position = noteAt
    if (position != null) AlertDialog(onDismissRequest = { noteAt = null }, title = { Text("Add a note") },
        text = { OutlinedTextField(note, { note = it }, label = { Text("Note") }, minLines = 3) },
        confirmButton = { TextButton(onClick = {
            state.mark(Mark(page, position.x, position.y, position.x, position.y, note.trim()))
            noteAt = null
        }, enabled = note.isNotBlank()) { Text("Add note") } },
        dismissButton = { TextButton(onClick = { noteAt = null }) { Text("Cancel") } })
}
