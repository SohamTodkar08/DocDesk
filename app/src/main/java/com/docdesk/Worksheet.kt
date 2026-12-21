package com.docdesk

import java.net.URI
import java.text.DecimalFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipFile
import kotlin.math.floor
import org.w3c.dom.Element

data class CellRange(val firstRow: Int, val firstColumn: Int, val lastRow: Int, val lastColumn: Int) {
    fun contains(row: Int, col: Int) = row in firstRow..lastRow && col in firstColumn..lastColumn
    fun label() = "${address(firstRow, firstColumn)}:${address(lastRow, lastColumn)}"

    companion object {
        fun parse(ref: String): CellRange? {
            val (first, last) = ref.replace("$", "").uppercase().split(':', limit = 2)
                .let { it.first() to it.last() }
            return runCatching {
                val (r1, c1) = coordinates(first)
                val (r2, c2) = coordinates(last)
                if (r1 !in 0..r2 || c1 !in 0..c2 || r2 >= 1048576 || c2 >= 16384) null
                else CellRange(r1, c1, r2, c2)
            }.getOrNull()
        }
    }
}

data class ExcelTable(
    val name: String, val range: CellRange, val header: Boolean,
    val totals: Boolean, val banded: Boolean, val labels: List<String>
)

data class CellStyle(
    val format: String = "", val foreground: Int? = null, val background: Int? = null,
    val bold: Boolean = false, val alignment: String = "", val wrap: Boolean = false
)

data class ExcelCell(val style: CellStyle, val cached: String?, val storedType: String)
data class ExcelColumn(val first: Int, val last: Int, val width: Float?, val hidden: Boolean)
data class Worksheet(
    val cells: Map<String, ExcelCell>,
    val tables: List<ExcelTable>,
    val merges: List<CellRange>,
    val columns: List<ExcelColumn>,
    val rowHeights: Map<Int, Float>,
    val hiddenRows: List<Int>,
    val date1904: Boolean
) {
    fun display(field: Field, edit: Edit?): String {
        val cell = cells[field.id.substringAfterLast('|')]
        val value = edit?.value ?: field.text
        return when (edit?.kind ?: field.kind) {
            "formula" -> if (edit == null && cell?.cached != null) {
                formatCellValue(cell.cached, cell.storedType, cell.style.format, date1904)
            } else value
            "number" -> formatCellValue(value, "n", cell?.style?.format.orEmpty(), date1904)
            "boolean" -> formatCellValue(value, "b", "", date1904)
            else -> value
        }
    }
}

private fun formatCellValue(raw: String, type: String, format: String, date1904: Boolean): String {
    if (type == "b") return if (raw == "1") "TRUE" else if (raw == "0") "FALSE" else raw
    if (type !in listOf("", "n")) return raw
    val number = raw.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return raw
    val positive = format.substringBefore(';').take(80)
    val dateCode = positive.lowercase()
    if (dateCode in excelDates) return excelDate(number, dateCode, date1904) ?: raw
    // Format a deliberately small subset of Excel's numeric grammar.
    if (!Regex("""[\$€£¥]?[#0,]+(\.[0#]+)?(%|E\+00)?""").matches(positive)) return raw
    return runCatching {
        DecimalFormat(positive.replace("E+", "E")).format(number)
    }.getOrDefault(raw)
}

private val excelDates = mapOf(
    "m/d/yy" to "M/d/yy", "mm/dd/yy" to "MM/dd/yy", "mm-dd-yy" to "MM-dd-yy",
    "m/d/yyyy" to "M/d/uuuu", "mm/dd/yyyy" to "MM/dd/uuuu", "yyyy-mm-dd" to "uuuu-MM-dd",
    "d-mmm-yy" to "d-MMM-yy", "d-mmm" to "d-MMM", "mmm-yy" to "MMM-yy",
    "h:mm" to "H:mm", "hh:mm" to "HH:mm", "h:mm:ss" to "H:mm:ss", "hh:mm:ss" to "HH:mm:ss",
    "h:mm am/pm" to "h:mm a", "h:mm:ss am/pm" to "h:mm:ss a", "m/d/yy h:mm" to "M/d/yy H:mm"
)

private fun excelDate(number: Double, code: String, date1904: Boolean): String? {
    if (number < 0 || number > 3_000_000 || (!date1904 && floor(number) == 60.0 && !code.startsWith("h"))) return null
    val serial = floor(number).toLong()
    val base = if (date1904) LocalDate.of(1904, 1, 1) else LocalDate.of(1899, 12, 31)
    val date = base.plusDays(serial - if (!date1904 && serial >= 60) 1 else 0)
    val time = LocalTime.ofSecondOfDay(((number - serial) * 86400 + .00001).toLong().coerceAtMost(86399))
    val formatter = DateTimeFormatter.ofPattern(excelDates.getValue(code))
    return if (code.startsWith("h")) time.format(formatter) else date.atTime(time).format(formatter)
}

internal class WorksheetReader(private val zip: ZipFile) {
    private val date1904 = xml("xl/workbook.xml")?.children("workbookPr", X)?.firstOrNull()
        ?.getAttribute("date1904") in listOf("1", "true")
    private val theme = xml("xl/theme/theme1.xml")?.elements("clrScheme", A)?.firstOrNull()
    private val styles = readStyles()

    fun read(sheet: Element, path: String): Worksheet {
        val data = sheet.children("sheetData", X).single()
        val cells = data.elements("c", X).associate { cell ->
            val style = styles.getOrNull(cell.getAttribute("s").toIntOrNull() ?: 0) ?: CellStyle()
            val raw = cell.children("v", X).firstOrNull()?.textContent?.takeIf(String::isNotEmpty)
            cell.getAttribute("r") to ExcelCell(style, raw, cell.getAttribute("t"))
        }
        val merges = sheet.elements("mergeCell", X).mapNotNull { CellRange.parse(it.getAttribute("ref")) }
        val columns = sheet.elements("col", X).mapNotNull { col ->
            val first = col.getAttribute("min").toIntOrNull()?.minus(1) ?: return@mapNotNull null
            val last = col.getAttribute("max").toIntOrNull()?.minus(1) ?: return@mapNotNull null
            if (first !in 0..last || last >= 16384) return@mapNotNull null
            ExcelColumn(first, last, col.getAttribute("width").toFloatOrNull()?.takeIf { it.isFinite() },
                col.getAttribute("hidden") in listOf("1", "true"))
        }
        val index = data.children("row", X).mapNotNull { row ->
            val number = row.getAttribute("r").toIntOrNull()?.minus(1)?.takeIf { it in 0 until 1048576 }
            number?.let { it to row }
        }
        return Worksheet(cells, readTables(sheet, path), merges, columns,
            index.mapNotNull { (r, element) ->
                element.getAttribute("ht").toFloatOrNull()?.takeIf { it.isFinite() }?.let { r to it }
            }.toMap(),
            index.filter { (_, element) -> element.getAttribute("hidden") in listOf("1", "true") }
                .map { it.first }.distinct().sorted(), date1904)
    }

    private fun xml(path: String): Element? = zip.getEntry(path)?.let { entry ->
        zip.getInputStream(entry).use { parseXml(it.readBounded()).documentElement }
    }

    private fun readTables(sheet: Element, path: String): List<ExcelTable> {
        val entries = sheet.elements("tablePart", X)
        if (entries.isEmpty()) return emptyList()
        val relPath = "${path.substringBeforeLast('/')}/_rels/${path.substringAfterLast('/')}.rels"
        val relationships = xml(relPath)?.elements("Relationship", "*").orEmpty().associateBy { it.getAttribute("Id") }
        return entries.mapNotNull { part ->
            val relationship = relationships[part.getAttributeNS(R, "id")] ?: return@mapNotNull null
            if (relationship.getAttribute("TargetMode") == "External" ||
                !relationship.getAttribute("Type").endsWith("/table")) return@mapNotNull null
            val target = runCatching { URI("/$path").resolve(relationship.getAttribute("Target")).normalize() }
                .getOrNull() ?: return@mapNotNull null
            val local = target.path ?: return@mapNotNull null
            if (target.scheme != null || target.authority != null || !local.startsWith("/xl/")) return@mapNotNull null
            val table = xml(local.removePrefix("/")) ?: return@mapNotNull null
            val range = CellRange.parse(table.getAttribute("ref")) ?: return@mapNotNull null
            ExcelTable(table.getAttribute("displayName").ifBlank { table.getAttribute("name").ifBlank { range.label() } },
                range, table.getAttribute("headerRowCount") != "0",
                table.getAttribute("totalsRowCount").toIntOrNull()?.let { it > 0 } == true ||
                    table.getAttribute("totalsRowShown") == "1",
                table.children("tableStyleInfo", X).firstOrNull()?.getAttribute("showRowStripes") in listOf("1", "true"),
                table.elements("tableColumn", X).map { it.getAttribute("name") })
        }
    }

    private fun readStyles(): List<CellStyle> {
        val root = xml("xl/styles.xml") ?: return emptyList()
        val custom = root.elements("numFmt", X).mapNotNull { node ->
            node.getAttribute("numFmtId").toIntOrNull()?.let { it to node.getAttribute("formatCode") }
        }.toMap()
        val fonts = root.children("fonts", X).firstOrNull()?.children("font", X).orEmpty()
        val fills = root.children("fills", X).firstOrNull()?.children("fill", X).orEmpty()
        return root.children("cellXfs", X).firstOrNull()?.children("xf", X).orEmpty().map { entry ->
            val id = entry.getAttribute("numFmtId").toIntOrNull() ?: 0
            val font = fonts.getOrNull(entry.getAttribute("fontId").toIntOrNull() ?: 0)
            val fill = fills.getOrNull(entry.getAttribute("fillId").toIntOrNull() ?: 0)
                ?.children("patternFill", X)?.firstOrNull()?.takeIf { it.getAttribute("patternType") == "solid" }
            val alignment = entry.children("alignment", X).firstOrNull()
            val bold = font?.children("b", X)?.firstOrNull()?.getAttribute("val")?.let { it !in listOf("0", "false") }
            CellStyle(custom[id] ?: builtInFormats[id].orEmpty(), color(font?.children("color", X)?.firstOrNull()),
                color(fill?.children("fgColor", X)?.firstOrNull()), bold == true,
                alignment?.getAttribute("horizontal").orEmpty(),
                alignment?.getAttribute("wrapText") in listOf("1", "true"))
        }
    }

    private fun color(node: Element?): Int? {
        if (node == null) return null
        val keys = listOf("lt1", "dk1", "lt2", "dk2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6", "hlink", "folHlink")
        val key = node.getAttribute("theme").toIntOrNull()?.let { keys.getOrNull(it) }
        val themed = key?.let { theme?.children(it, A)?.firstOrNull() }
        val hex = node.getAttribute("rgb").ifBlank {
            themed?.children("srgbClr", A)?.firstOrNull()?.getAttribute("val")
                ?: themed?.children("sysClr", A)?.firstOrNull()?.getAttribute("lastClr")
                ?: ""
        }
        if (hex.length !in listOf(6, 8)) return null
        val value = hex.takeLast(6).toIntOrNull(16) ?: return null
        val tint = node.getAttribute("tint").toDoubleOrNull()?.takeIf { it in -1.0..1.0 } ?: 0.0
        fun channel(shift: Int): Int {
            val valueAtChannel = (value shr shift) and 255
            return if (tint < 0) (valueAtChannel * (1 + tint)).toInt()
            else (valueAtChannel + (255 - valueAtChannel) * tint).toInt()
        }
        return (0xff shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private companion object {
        val builtInFormats = mapOf(
            1 to "0", 2 to "0.00", 3 to "#,##0", 4 to "#,##0.00", 9 to "0%",
            10 to "0.00%", 11 to "0.00E+00", 14 to "m/d/yy", 15 to "d-mmm-yy",
            16 to "d-mmm", 17 to "mmm-yy", 18 to "h:mm am/pm", 19 to "h:mm:ss am/pm",
            20 to "h:mm", 21 to "h:mm:ss", 22 to "m/d/yy h:mm", 37 to "#,##0", 38 to "#,##0",
            39 to "#,##0.00", 40 to "#,##0.00"
        )
    }
}
