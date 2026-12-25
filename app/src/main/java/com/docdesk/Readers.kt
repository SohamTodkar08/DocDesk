@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.docdesk

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer

@Composable
internal fun TextReader(doc: DeskDocument, state: DeskState) {
    val field = doc.sections.single().fields.single()
    val text = state.changes.edits[field.id]?.value ?: field.text
    if (!landscape() && state.editing) {
        OutlinedTextField(text, { state.edit(field, Edit(it)) }, Modifier.fillMaxSize().padding(16.dp),
            label = { Text(if (doc.format == Format.MD) "Markdown source" else "Document text") })
    } else {
        val html by produceState<String?>(null, text, doc.format) {
            value = if (doc.format == Format.MD) withContext(Dispatchers.Default) {
                HtmlRenderer.builder().escapeHtml(true).sanitizeUrls(true).build()
                    .render(Parser.builder().build().parse(text))
            } else null
        }
        val reading = remember(html, text) {
            html?.let { AnnotatedString.fromHtml(it, linkInteractionListener = {}) } ?: AnnotatedString(text)
        }
        val scroll = rememberScrollState()
        ReadingSurface(vertical = scroll, state = state) {
            Text(reading, Modifier.fillMaxSize().verticalScroll(scroll).padding(8.dp),
                style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
internal fun OfficeReader(doc: DeskDocument, state: DeskState) {
    var field by remember { mutableStateOf<Field?>(null) }
    Column(Modifier.fillMaxSize()) {
        val fields = doc.sections.firstOrNull()?.fields.orEmpty()
        if (fields.isEmpty()) Text("No readable text was found.", Modifier.padding(20.dp))
        if (landscape() || !state.editing) {
            val paragraphs = remember(fields) { fields.groupBy(Field::group).values.toList() }
            val list = rememberLazyListState()
            ReadingSurface(vertical = list, state = state) {
            LazyColumn(state = list, contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(paragraphs) { paragraph ->
                    val line = buildAnnotatedString {
                        paragraph.forEach { item ->
                            val edit = state.changes.edits[item.id] ?: item.asEdit()
                            withStyle(SpanStyle(
                                fontWeight = if (edit.bold) FontWeight.Bold else FontWeight.Normal,
                                fontStyle = if (edit.italic) FontStyle.Italic else FontStyle.Normal,
                                textDecoration = if (edit.underline) TextDecoration.Underline else TextDecoration.None
                            )) { append(edit.value) }
                        }
                    }
                    Text(line, style = MaterialTheme.typography.bodyLarge)
                }
            }
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                items(fields, key = { it.id }) { item ->
                    val edit = state.changes.edits[item.id] ?: item.asEdit()
                    if (state.editing && item.editable) {
                        OutlinedCard(onClick = { field = item }, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                RunText(edit, Modifier.weight(1f))
                                Text("Edit", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    } else RunText(edit, Modifier.fillMaxWidth().padding(4.dp))
                }
            }
        }
    }
    field?.let { item -> Editor(item, state, formatting = doc.format == Format.WORD, close = { field = null }) }
}

@Composable
private fun RunText(edit: Edit, modifier: Modifier) {
    Text(edit.value.ifEmpty { " " }, modifier, style = MaterialTheme.typography.bodyLarge,
        fontWeight = if (edit.bold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (edit.italic) FontStyle.Italic else FontStyle.Normal,
        textDecoration = if (edit.underline) TextDecoration.Underline else TextDecoration.None)
}

@Composable
internal fun SheetReader(doc: DeskDocument, state: DeskState) {
    val fullscreen = landscape()
    val editing = !fullscreen && state.editing
    var sheet by remember { mutableIntStateOf(0) }
    var block by androidx.compose.runtime.saveable.rememberSaveable(sheet) { mutableIntStateOf(0) }
    var field by remember { mutableStateOf<Field?>(null) }
    val section = doc.sections[sheet]
    val csv = doc.format == Format.CSV
    val known = remember(section) { section.fields.associateBy { it.id.substringAfterLast('|') } }
    val csvExtent = remember(state.changes.edits, csv) {
        if (csv) state.changes.edits.keys.map(::coordinates) else emptyList()
    }
    val rowCount = maxOf(section.rows, (csvExtent.maxOfOrNull { it.first } ?: -1) + 1) +
        if (csv && editing) 1 else 0
    val columns = maxOf(section.columns, (csvExtent.maxOfOrNull { it.second } ?: -1) + 1) +
        if (csv && editing) 1 else 0
    val start = minOf(block, (columns - 1) / 12) * 12
    val stop = minOf(columns, start + 12)
    val scroll = rememberScrollState()
    LaunchedEffect(sheet, start) { scroll.scrollTo(0) }
    Column(Modifier.fillMaxSize()) {
        if (!csv) LazyRow(contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            items(doc.sections.size) { i ->
                FilterChip(selected = sheet == i, onClick = { sheet = i }, label = { Text(doc.sections[i].title) })
            }
        }
        if (!fullscreen && columns > 12) FlowRow(Modifier.padding(horizontal = 8.dp)) {
            TextButton(onClick = { block = start / 12 - 1 }, enabled = start > 0) { Text("Previous columns") }
            TextButton(onClick = { block = start / 12 + 1 }, enabled = stop < columns) { Text("Next columns") }
        }
        val rows = rememberLazyListState()
        GridSurface(start, scroll, rows, atEdge = { direction ->
            val move = if (direction > 0) stop < columns else start > 0
            if (move) block = start / 12 + direction
            move
        }, state = state) {
        Column(Modifier.fillMaxSize().horizontalScroll(scroll).width((52 + (stop - start) * 124).dp)) {
            Row(Modifier.background(MaterialTheme.colorScheme.primaryContainer)) {
                GridValue("#", 52)
                for (c in start until stop) GridValue(address(0, c).dropLast(1), 124)
            }
            LazyColumn(Modifier.weight(1f), state = rows) {
                items(rowCount) { r ->
                    Row {
                        Box(Modifier.background(MaterialTheme.colorScheme.surfaceVariant)) { GridValue((r + 1).toString(), 52) }
                        for (c in start until stop) {
                            val id = address(r, c)
                            val value = known[id] ?: Field(id, "", editable = csv)
                            val edit = state.changes.edits[value.id] ?: value.asEdit()
                            val canOpen = editing && value.editable || edit.value.isNotEmpty()
                            Box(Modifier.width(124.dp).then(if (canOpen) Modifier.clickable(
                                onClickLabel = if (editing && value.editable) "Edit cell $id" else "Read cell $id"
                            ) { field = value } else Modifier)) { GridValue(edit.value, 124) }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
    }
    field?.let { item ->
        val existing = state.changes.edits[item.id] ?: item.asEdit()
        if (editing && item.editable) Editor(item, state, spreadsheet = !csv, close = { field = null })
        else AlertDialog(onDismissRequest = { field = null }, title = { Text("Cell ${item.id.substringAfterLast('|')}") },
            text = { Text(existing.value) }, confirmButton = { TextButton(onClick = { field = null }) { Text("Done") } })
    }
}

@Composable
private fun GridValue(text: String, width: Int) {
    Box(Modifier.width(width.dp).heightIn(min = 50.dp).padding(8.dp), contentAlignment = Alignment.CenterStart) {
        Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun Editor(field: Field, state: DeskState, formatting: Boolean = false, spreadsheet: Boolean = false, close: () -> Unit) {
    var edit by remember(field) { mutableStateOf(state.changes.edits[field.id] ?: field.asEdit()) }
    val invalid = when (edit.kind) {
        "number" -> edit.value.toDoubleOrNull()?.isFinite() != true
        "boolean" -> edit.value !in listOf("1", "0")
        "formula" -> !edit.value.startsWith("=") || edit.value.length < 2 || '\n' in edit.value || '[' in edit.value
        else -> !spreadsheet && '|' in field.id && edit.value.any { it in "\r\n\t" }
    }
    AlertDialog(onDismissRequest = close,
        title = { Text(if (spreadsheet || state.session?.doc?.format == Format.CSV) "Edit cell ${field.id.substringAfterLast('|')}" else "Edit text") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (formatting) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(edit.bold, { edit = edit.copy(bold = !edit.bold, formattingChanged = true) }, { Text("Bold") })
                    FilterChip(edit.italic, { edit = edit.copy(italic = !edit.italic, formattingChanged = true) }, { Text("Italic") })
                    FilterChip(edit.underline, { edit = edit.copy(underline = !edit.underline, formattingChanged = true) }, { Text("Underline") })
                }
                if (spreadsheet) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("text", "number", "formula", "boolean").forEach { kind ->
                        FilterChip(edit.kind == kind, { edit = edit.copy(kind = kind) }, { Text(kind.replaceFirstChar { it.uppercase() }) })
                    }
                }
                OutlinedTextField(edit.value, { edit = edit.copy(value = it) }, Modifier.fillMaxWidth(),
                    label = { Text(when (edit.kind) {
                        "formula" -> "Formula, e.g. =SUM(A1:A3)"
                        "boolean" -> "1 for true, 0 for false"
                        else -> "Value"
                    }) }, minLines = 3, isError = invalid)
            }
        },
        confirmButton = { TextButton(onClick = { state.edit(field, edit); close() }, enabled = !invalid) { Text("Apply") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
}
