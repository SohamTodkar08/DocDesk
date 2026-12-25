@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.docdesk

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

private const val ColumnPage = 12
private val RowNumberWidth = 58.dp

@Composable
internal fun ExcelReader(doc: DeskDocument, state: DeskState) {
    val fullscreen = landscape()
    var sheet by rememberSaveable { mutableIntStateOf(0) }
    val section = doc.sections[sheet]
    val worksheet = requireNotNull(section.worksheet)
    var tableIndex by rememberSaveable(sheet) { mutableIntStateOf(-1) }
    var page by rememberSaveable(sheet, tableIndex) { mutableIntStateOf(0) }
    var selected by remember(sheet, tableIndex) { mutableStateOf<Field?>(null) }
    val edits = state.changes.edits
    val cells = remember(section) { section.fields.associateBy { it.id.substringAfterLast('|') } }
    val plainHeader = remember(section) {
        val top = section.fields.filter { coordinates(it.id.substringAfterLast('|')).first == 0 && it.text.isNotBlank() }
        top.size >= 2 && top.all { it.kind == "text" && !it.text.startsWith('#') } &&
            section.fields.any { it.kind in listOf("number", "boolean", "formula") }
    }
    val table = worksheet.tables.getOrNull(tableIndex)
    val bounds = table?.range ?: CellRange(0, 0, section.rows - 1, section.columns - 1)
    val pane = remember(worksheet, bounds) {
        val widths = arrayOfNulls<Float>(bounds.lastColumn - bounds.firstColumn + 1)
        val hidden = BooleanArray(widths.size)
        worksheet.columns.forEach { col ->
            for (index in maxOf(col.first, bounds.firstColumn)..minOf(col.last, bounds.lastColumn)) {
                val position = index - bounds.firstColumn
                widths[position] = col.width
                hidden[position] = col.hidden
            }
        }
        widths.indices.filter { !hidden[it] }.map { index ->
            val value = widths[index]
            GridColumn(index + bounds.firstColumn, (value?.let { (it * 7 + 18).coerceIn(92f, 280f) } ?: 128f).dp)
        }
    }
    val frozen = when {
        table?.header == true && bounds.firstRow !in worksheet.hiddenRows -> bounds.firstRow
        table == null && plainHeader && 0 !in worksheet.hiddenRows -> 0
        else -> null
    }
    val rows = remember(worksheet, bounds, frozen) {
        val start = bounds.firstRow + if (frozen == bounds.firstRow) 1 else 0
        VisibleRows(start, bounds.lastRow, worksheet.hiddenRows.filter { it in start..bounds.lastRow })
    }
    val maxPage = ((pane.size - 1).coerceAtLeast(0)) / ColumnPage
    val activePage = page.coerceIn(0, maxPage)
    val columns = pane.drop(activePage * ColumnPage).take(ColumnPage)
    val width = columns.fold(RowNumberWidth) { total, column -> total + column.width }
    val scroll = rememberScrollState()
    LaunchedEffect(sheet, tableIndex, activePage) { scroll.scrollTo(0) }
    val selectCell: (Field) -> Unit = { selected = it }

    Column(Modifier.fillMaxSize()) {
        if (!fullscreen && doc.sections.size > 1) LazyRow(
            contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(doc.sections.size) { index ->
                FilterChip(selected = sheet == index, onClick = { sheet = index },
                    label = { Text(doc.sections[index].title) })
            }
        }
        if (!fullscreen && worksheet.tables.isNotEmpty()) LazyRow(
            contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item { FilterChip(tableIndex == -1, onClick = { tableIndex = -1 }, label = { Text("Whole sheet") }) }
            items(worksheet.tables.size) { index ->
                val choice = worksheet.tables[index]
                FilterChip(tableIndex == index, onClick = { tableIndex = index }, label = { Text(choice.name) })
            }
        }
        if (!fullscreen && table != null) {
            Text(table.range.label(), Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium)
        }
        if (!fullscreen && maxPage > 0) FlowRow(Modifier.padding(horizontal = 6.dp)) {
            TextButton(onClick = { page = activePage - 1 }, enabled = activePage > 0) { Text("Previous columns") }
            TextButton(onClick = { page = activePage + 1 }, enabled = activePage < maxPage) { Text("Next columns") }
        }
        val list = key(sheet, tableIndex) { androidx.compose.foundation.lazy.rememberLazyListState() }
        GridSurface(Triple(sheet, tableIndex, activePage), scroll, list, atEdge = { direction ->
            when {
                activePage + direction in 0..maxPage -> page = activePage + direction
                sheet + direction in doc.sections.indices -> sheet += direction
                else -> return@GridSurface false
            }
            true
        }, state = state) {
        if (columns.isEmpty() || rows.count == 0 && frozen == null) {
            Text("This view has no visible cells.", Modifier.padding(16.dp))
        } else {
            val headerHeight = (34 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp
            val horizontalOffset = { scroll.value }
            Column(Modifier.fillMaxSize().horizontalScroll(scroll).width(width)) {
                Row {
                    RowNumber("", headerHeight, horizontalOffset, header = true)
                    columns.forEach { column ->
                        val letter = address(0, column.index).dropLast(1)
                        ExcelGridCell(letter, column.width, headerHeight,
                            MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant,
                            bold = true, alignment = TextAlign.Center)
                    }
                }
                frozen?.let { row ->
                    ExcelRow(row, columns, worksheet, cells, edits, plainHeader, !fullscreen && state.editing, horizontalOffset, selectCell)
                }
                key(sheet, tableIndex) {
                    LazyColumn(Modifier.weight(1f), state = list) {
                        items(rows.count, key = { rows.at(it) }) { position ->
                            ExcelRow(rows.at(position), columns, worksheet, cells, edits, plainHeader, !fullscreen && state.editing,
                                horizontalOffset, selectCell)
                        }
                    }
                }
            }
        }
    }

    }
    selected?.let { field ->
        val edit = edits[field.id]
        if (!fullscreen && state.editing && field.editable) Editor(field, state, spreadsheet = true, close = { selected = null })
        else AlertDialog(onDismissRequest = { selected = null },
            title = { Text("Cell ${field.id.substringAfterLast('|')}") },
            text = {
                val value = worksheet.display(field, edit)
                val formula = (edit?.kind ?: field.kind) == "formula"
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!formula || value != (edit?.value ?: field.text)) Text(value.ifBlank { "Blank" })
                    if (formula) {
                        Text("Formula", fontWeight = FontWeight.SemiBold)
                        Text(edit?.value ?: field.text)
                        if (value == (edit?.value ?: field.text)) Text("No saved result")
                        else Text("Result last saved by Excel", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }, confirmButton = { TextButton(onClick = { selected = null }) { Text("Done") } })
    }
}

private data class GridColumn(val index: Int, val width: Dp)

private class VisibleRows(private val start: Int, private val stop: Int, private val hidden: List<Int>) {
    val count = (stop - start + 1 - hidden.size).coerceAtLeast(0)

    fun at(index: Int): Int {
        if (hidden.isEmpty()) return start + index
        var low = start + index
        var high = minOf(stop, low + hidden.size)
        while (low < high) {
            val middle = (low + high) / 2
            val search = hidden.binarySearch(middle)
            val hiddenThrough = if (search < 0) -search - 1 else search + 1
            if (middle - start + 1 - hiddenThrough <= index) low = middle + 1 else high = middle
        }
        return low
    }
}

@Composable
private fun ExcelRow(
    row: Int, columns: List<GridColumn>, worksheet: Worksheet, cells: Map<String, Field>, edits: Map<String, Edit>,
    plainHeader: Boolean, editing: Boolean, horizontalOffset: () -> Int, select: (Field) -> Unit
) {
    val merges = worksheet.merges.filter { row in it.firstRow..it.lastRow &&
        it.lastColumn >= columns.first().index && it.firstColumn <= columns.last().index }
    val tables = worksheet.tables.filter { row in it.range.firstRow..it.range.lastRow }
    val wraps = columns.any { column -> worksheet.cells[address(row, column.index)]?.style?.wrap == true }
    val minimumHeight = if (wraps) 68f else 44f
    val height = (maxOf(minimumHeight, (worksheet.rowHeights[row] ?: 0f) * 1.33f).coerceAtMost(160f) *
        LocalDensity.current.fontScale.coerceAtLeast(1f)).dp
    Row {
        RowNumber((row + 1).toString(), height, horizontalOffset)
        var position = 0
        while (position < columns.size) {
            val column = columns[position]
            val merge = merges.firstOrNull { column.index in it.firstColumn..it.lastColumn }
            val firstRow = merge?.firstRow ?: row
            val firstColumn = merge?.firstColumn ?: column.index
            val id = address(firstRow, firstColumn)
            val field = cells[id]
            val cell = worksheet.cells[id]
            val style = cell?.style ?: CellStyle()
            val table = tables.firstOrNull { it.range.contains(row, column.index) }
            val header = table?.let { it.header && row == it.range.firstRow } ?: (plainHeader && row == 0)
            val totals = table?.let { it.totals && row == it.range.lastRow } == true
            var width = column.width
            position++
            if (merge != null) {
                while (position < columns.size && columns[position].index <= merge.lastColumn) {
                    width += columns[position++].width
                }
            }
            val display = when {
                row != firstRow -> ""
                field != null -> worksheet.display(field, edits[field.id])
                header && table != null -> table.labels.getOrNull(firstColumn - table.range.firstColumn).orEmpty()
                else -> ""
            }
            val number = field?.let { (edits[it.id]?.kind ?: it.kind) in listOf("number", "formula") } == true
            val background = style.background?.let { Color(it) } ?: when {
                header -> MaterialTheme.colorScheme.primaryContainer
                totals -> MaterialTheme.colorScheme.secondaryContainer
                table?.banded == true && (row - table.range.firstRow) % 2 == 1 -> MaterialTheme.colorScheme.surfaceVariant
                else -> MaterialTheme.colorScheme.surface
            }
            val foreground = style.foreground?.let { Color(it) }?.takeIf { color ->
                style.background != null || kotlin.math.abs(color.luminance() - background.luminance()) >= .35f
            } ?: if (background.luminance() > .45f) Color(0xff192320) else Color(0xfff2f7f3)
            val click = if (field != null && (field.text.isNotEmpty() || editing && field.editable)) {
                Modifier.clickable(onClickLabel = if (editing && field.editable) "Edit cell $id" else "Read cell $id") { select(field) }
            } else Modifier
            ExcelGridCell(display, width, height, background, foreground, header || totals || style.bold,
                when (style.alignment) {
                    "left" -> TextAlign.Start
                    "right" -> TextAlign.End
                    "center", "centerContinuous" -> TextAlign.Center
                    else -> if (number) TextAlign.End else TextAlign.Start
                }, click, bottom = merge == null || row == merge.lastRow, wrap = style.wrap)
        }
    }
}

@Composable
private fun RowNumber(value: String, height: Dp, offset: () -> Int, header: Boolean = false) {
    val background = if (header) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.secondaryContainer
    val foreground = if (header) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSecondaryContainer
    ExcelGridCell(value, RowNumberWidth, height, background, foreground, true, TextAlign.Center,
        Modifier.zIndex(1f).absoluteOffset { IntOffset(offset(), 0) }
            .then(if (value.isEmpty()) Modifier else Modifier.semantics { contentDescription = "Row $value" }))
}

@Composable
private fun ExcelGridCell(
    text: String, width: Dp, height: Dp, background: Color, foreground: Color, bold: Boolean,
    alignment: TextAlign, modifier: Modifier = Modifier, bottom: Boolean = true, wrap: Boolean = false
) {
    val border = MaterialTheme.colorScheme.outlineVariant
    Box(modifier.size(width, height).background(background).drawBehind {
        val edge = size.width - .5.dp.toPx()
        drawLine(border, Offset(edge, 0f), Offset(edge, size.height), 1.dp.toPx())
        if (bottom) {
            val baseline = size.height - .5.dp.toPx()
            drawLine(border, Offset(0f, baseline), Offset(size.width, baseline), 1.dp.toPx())
        }
    }.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, Modifier.fillMaxWidth(), color = foreground, textAlign = alignment,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, maxLines = if (wrap) 3 else 2,
            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    }
}
