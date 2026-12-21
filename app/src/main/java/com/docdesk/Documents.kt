package com.docdesk

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.w3c.dom.Document
import org.w3c.dom.Element

enum class Format(val extension: String, val mime: String, val capability: String, val description: String, val icon: String) {
    WORD("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "Editable", "Text view · edit individual text runs, bold, italic and underline.", "W"),
    SHEET("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "Editable", "Worksheet grid · tap cells for details. Formulas show results saved by Excel when available.", "X"),
    SLIDES("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", "Editable", "Slide preview · browse, present and edit supported text boxes.", "P"),
    PDF("pdf", "application/pdf", "Viewable with annotations", "Read and mark pages. Notes and highlights are annotations. PDF text stays as it is.", "PDF"),
    TXT("txt", "text/plain", "Editable", "Plain text editor · UTF-8.", "T"),
    MD("md", "text/markdown", "Editable", "Markdown reading preview and source editor · UTF-8.", "MD"),
    CSV("csv", "text/csv", "Editable", "Table grid · edit cells, including quoted values and line breaks.", "CSV"),
    DOC("doc", "application/msword", "Unsupported", "Legacy Word files need another app.", "W"),
    XLS("xls", "application/vnd.ms-excel", "Unsupported", "Legacy Excel files need another app.", "X"),
    PPT("ppt", "application/vnd.ms-powerpoint", "Unsupported", "Legacy PowerPoint files need another app.", "P"),
    ODT("odt", "application/vnd.oasis.opendocument.text", "Viewable", "Text view · OpenDocument text paragraphs.", "ODT"),
    ODS("ods", "application/vnd.oasis.opendocument.spreadsheet", "Unsupported", "OpenDocument spreadsheets need another app.", "ODS"),
    ODP("odp", "application/vnd.oasis.opendocument.presentation", "Unsupported", "OpenDocument presentations need another app.", "ODP"),
    OTHER("", "application/octet-stream", "Unsupported", "Choose a supported file or try another app.", "?");

    companion object {
        fun detect(name: String, mime: String?) = entries.firstOrNull {
            it.extension.isNotEmpty() && it.extension.equals(name.substringAfterLast('.', ""), true)
        } ?: entries.firstOrNull { it.mime == mime } ?: OTHER
    }
}

data class Field(
    val id: String, val text: String, val editable: Boolean = true,
    val bold: Boolean = false, val italic: Boolean = false, val underline: Boolean = false,
    val kind: String = "text", val group: Int = 0
)
data class Section(val title: String, val fields: List<Field>, val rows: Int = 0, val columns: Int = 0, val worksheet: Worksheet? = null)
data class DeskDocument(val format: Format, val source: File, val sections: List<Section>, val office: OfficePackage? = null)
data class Edit(
    val value: String, val bold: Boolean = false, val italic: Boolean = false,
    val underline: Boolean = false, val kind: String = "text", val formattingChanged: Boolean = false
)
fun Field.asEdit() = Edit(text, bold, italic, underline, kind)

object Csv {
    fun read(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var closed = false
        var index = 0
        fun finishCell() {
            row += cell.toString()
            cell.clear()
            closed = false
        }
        while (index < text.length) {
            val ch = text[index++]
            when {
                quoted && ch == '"' && text.getOrNull(index) == '"' -> { cell.append('"'); index++ }
                quoted && ch == '"' -> { quoted = false; closed = true }
                quoted -> cell.append(ch)
                ch == ',' -> finishCell()
                ch == '\r' || ch == '\n' -> {
                    if (ch == '\r' && text.getOrNull(index) == '\n') index++
                    finishCell()
                    rows += row.toList()
                    row.clear()
                }
                closed -> error("Unexpected text after a quoted CSV value.")
                ch == '"' -> { require(cell.isEmpty()) { "Unexpected quote in CSV." }; quoted = true }
                else -> cell.append(ch)
            }
        }
        require(!quoted) { "A quoted CSV value is incomplete." }
        if (row.isNotEmpty() || cell.isNotEmpty() || closed) {
            finishCell()
            rows += row.toList()
        }
        return rows
    }
    fun write(rows: List<List<String>>) = rows.joinToString("\r\n", postfix = if (rows.isEmpty()) "" else "\r\n") { row ->
        row.joinToString(",") { value ->
            if (value.any { it in ",\"\r\n" }) "\"${value.replace("\"", "\"\"")}\"" else value
        }
    }
}

object Documents {
    fun open(format: Format, file: File): DeskDocument = when (format) {
        Format.WORD, Format.SHEET, Format.SLIDES -> OfficePackage(file, format).let {
            DeskDocument(format, file, it.sections, it)
        }
        Format.TXT, Format.MD -> DeskDocument(format, file, listOf(Section("Document", listOf(Field("text", readText(file))))))
        Format.CSV -> {
            val rows = Csv.read(readText(file))
            DeskDocument(format, file, listOf(Section("Table", rows.flatMapIndexed { r, cells ->
                cells.mapIndexed { c, value -> Field(address(r, c), value) }
            }, rows.size.coerceAtLeast(1), (rows.maxOfOrNull { it.size } ?: 1))))
        }
        Format.ODT -> {
            val paragraphs = ZipFile(file).use { zip ->
                val entry = requireNotNull(zip.getEntry("content.xml")) { "OpenDocument content is missing." }
                zip.getInputStream(entry).use { parseXml(it.readBounded()).documentElement.elements("*", ODT) }
            }.filter { it.localName == "p" || it.localName == "h" }
            DeskDocument(format, file, listOf(Section("Document", paragraphs.mapIndexed { i, e ->
                Field(i.toString(), e.textContent, editable = false, group = i)
            })))
        }
        else -> DeskDocument(format, file, emptyList())
    }

    fun save(doc: DeskDocument, edits: Map<String, Edit>, destination: File) {
        when (doc.format) {
            Format.TXT, Format.MD -> destination.writeText(edits["text"]?.value ?: doc.sections.single().fields.single().text)
            Format.CSV -> {
                val rows = Csv.read(readText(doc.source)).map { it.toMutableList() }.toMutableList()
                for ((id, edit) in edits) {
                    val (r, c) = coordinates(id)
                    while (rows.size <= r) rows.add(mutableListOf())
                    while (rows[r].size <= c) rows[r].add("")
                    rows[r][c] = edit.value
                }
                destination.writeText(Csv.write(rows))
            }
            else -> requireNotNull(doc.office).save(edits, destination)
        }
        open(doc.format, destination)
    }

    private fun readText(file: File): String = file.inputStream().use {
        Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(it.readBounded(12 * 1024 * 1024)))
            .toString().removePrefix("\uFEFF")
    }
}

fun java.io.InputStream.readBounded(limit: Int = 24 * 1024 * 1024): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16384)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        require(out.size() + count <= limit) { "This document exceeds DocDesk’s size limit." }
        out.write(buffer, 0, count)
    }
    return out.toByteArray()
}

private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
internal const val X = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
internal const val P = "http://schemas.openxmlformats.org/presentationml/2006/main"
internal const val A = "http://schemas.openxmlformats.org/drawingml/2006/main"
internal const val R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val ODT = "urn:oasis:names:tc:opendocument:xmlns:text:1.0"

internal fun parseXml(bytes: ByteArray): Document {
    val structure = bytes.toString(Charsets.ISO_8859_1).replace("\u0000", "")
    require("<!DOCTYPE" !in structure) { "This XML file contains an unsupported document type declaration." }
    val builder = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
    }.newDocumentBuilder()
    builder.setEntityResolver { _, _ -> throw org.xml.sax.SAXException("External entities are unsupported.") }
    return builder.parse(bytes.inputStream()).also { require(it.doctype == null) }
}
internal fun Element.elements(name: String, ns: String): List<Element> =
    getElementsByTagNameNS(ns, name).let { nodes -> List(nodes.length) { nodes.item(it) as Element } }

internal fun Element.children(name: String, ns: String): List<Element> =
    (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
        .filter { it.localName == name && it.namespaceURI == ns }

private fun Document.create(ns: String, prefix: String?, name: String) =
    createElementNS(ns, if (prefix.isNullOrEmpty()) name else "$prefix:$name")

fun address(row: Int, column: Int): String {
    var number = column + 1
    var label = ""
    while (number > 0) {
        number--
        label = ('A' + number % 26) + label
        number /= 26
    }
    return label + (row + 1)
}

fun coordinates(address: String): Pair<Int, Int> {
    require(Regex("[A-Z]{1,3}[1-9][0-9]{0,6}").matches(address)) { "Unsupported cell address." }
    val letters = address.takeWhile { it.isLetter() }
    return address.drop(letters.length).toInt() - 1 to letters.fold(0) { n, ch -> n * 26 + (ch - 'A') + 1 } - 1
}

class OfficePackage(private val source: File, private val format: Format) {
    private data class Part(val title: String, val path: String)
    private val parts: List<Part>
    private val shared: List<String>
    val sections: List<Section>
    val presentation: Presentation?

    private val richShared = mutableSetOf<Int>()

    init {
        ZipFile(source).use { zip ->
            require(zip.getEntry("[Content_Types].xml") != null) { "Missing Office package metadata." }
            val signed = zip.entries().asSequence().any { it.name.startsWith("_xmlsignatures/") }
            require(!signed) { "Digitally signed Office files need another app." }
            shared = if (format == Format.SHEET && zip.getEntry("xl/sharedStrings.xml") != null) {
                xml(zip, "xl/sharedStrings.xml").documentElement.elements("si", X).mapIndexed { index, item ->
                    if (item.elements("r", X).isNotEmpty()) richShared += index
                    text(item, X)
                }
            } else emptyList()
            parts = when (format) {
                Format.WORD -> listOf(Part("Document", "word/document.xml"))
                Format.SHEET -> related(zip, "xl/workbook.xml", "sheet", X)
                else -> related(zip, "ppt/presentation.xml", "sldId", P)
            }
            require(parts.isNotEmpty()) { "This Office file contains no readable pages or worksheets." }
            val worksheets = if (format == Format.SHEET) WorksheetReader(zip) else null
            sections = parts.map { part ->
                val document = xml(zip, part.path)
                section(part, document, worksheets?.read(document.documentElement, part.path))
            }
            presentation = if (format == Format.SLIDES) PresentationReader.read(zip, parts.map(Part::path), sections) else null
        }
    }

    private fun xml(zip: ZipFile, path: String): Document {
        val entry = requireNotNull(zip.getEntry(path)) { "Missing Office document part: $path" }
        return zip.getInputStream(entry).use { parseXml(it.readBounded()) }
    }

    private fun related(zip: ZipFile, path: String, element: String, ns: String): List<Part> {
        val directory = path.substringBeforeLast('/')
        val rels = xml(zip, "$directory/_rels/${path.substringAfterLast('/')}.rels")
            .documentElement.elements("Relationship", "*").associateBy { it.getAttribute("Id") }
        return xml(zip, path).documentElement.elements(element, ns).mapIndexed { i, node ->
            val relation = requireNotNull(rels[node.getAttributeNS(R, "id")]) { "An Office relationship is missing." }
            val target = relation.getAttribute("Target")
            val uri = URI("/$path").resolve(target).normalize()
            require(uri.scheme == null && uri.authority == null && uri.path.startsWith("/$directory/"))
            Part(node.getAttribute("name").ifBlank { "Slide ${i + 1}" }, uri.path.removePrefix("/"))
        }
    }

    private fun text(node: Element, ns: String): String = node.elements("t", ns)
        .filter { (it.parentNode as? Element)?.localName != "rPh" }.joinToString("") { it.textContent }

    private fun section(part: Part, doc: Document, worksheet: Worksheet?): Section {
        val root = doc.documentElement
        if (format == Format.SHEET) {
            val cells = root.elements("sheetData", X).single().elements("c", X)
            val restricted = root.elements("sheetProtection", X).isNotEmpty() ||
                root.elements("tablePart", X).isNotEmpty() ||
                cells.any { cell ->
                    cell.children("f", X).any { it.hasAttribute("t") && it.getAttribute("t") != "normal" } ||
                        cell.hasAttribute("cm") || cell.hasAttribute("vm")
                }
            val fields = cells.map { cell ->
                val type = cell.getAttribute("t")
                val formula = cell.children("f", X).firstOrNull()
                val raw = cell.children("v", X).firstOrNull()?.textContent.orEmpty()
                val inline = cell.children("is", X).firstOrNull()
                val value = when {
                    formula != null -> "=${formula.textContent}"
                    type == "s" -> shared[raw.toInt()]
                    type == "inlineStr" -> text(requireNotNull(inline), X)
                    else -> raw
                }
                val rich = (inline?.elements("r", X)?.isNotEmpty() == true) || type == "s" &&
                    raw.toIntOrNull() in richShared
                Field("${part.path}|${cell.getAttribute("r")}", value,
                    !restricted && !rich && type in listOf("", "s", "inlineStr", "str", "n", "b"),
                    kind = when { formula != null -> "formula"; type == "b" -> "boolean"; type in listOf("", "n") && value.isNotEmpty() -> "number"; else -> "text" })
            }
            val positions = fields.map { coordinates(it.id.substringAfterLast('|')) }
            val layout = requireNotNull(worksheet)
            val ranges = layout.merges + layout.tables.map(ExcelTable::range)
            return Section(part.title, fields,
                maxOf(positions.maxOfOrNull { it.first } ?: 0, ranges.maxOfOrNull { it.lastRow } ?: 0) + 1,
                maxOf(positions.maxOfOrNull { it.second } ?: 0, ranges.maxOfOrNull { it.lastColumn } ?: 0) + 1, layout)
        }
        val ns = if (format == Format.WORD) W else A
        val protected = format == Format.WORD && ZipFile(source).use { zip ->
            zip.getEntry("word/settings.xml") != null && xml(zip, "word/settings.xml")
                .documentElement.elements("documentProtection", W).isNotEmpty()
        }
        val paragraphs = root.elements("p", ns).withIndex().associate { it.value to it.index }
        return Section(part.title, root.elements("t", ns).mapIndexed { index, node ->
            val run = node.parentNode as Element
            val style = run.children("rPr", ns).firstOrNull()
            fun enabled(name: String) = style?.children(name, ns)?.firstOrNull()?.let {
                it.getAttributeNS(ns, "val") !in listOf("false", "0", "off", "none")
            } == true
            val editable = if (format == Format.WORD) !protected && run.localName == "r" &&
                run.children("t", W).size == 1 && !node.hasAncestor("sdt", W) &&
                !node.hasAncestor("ins", W) && !node.hasAncestor("del", W) &&
                !node.hasAncestor("fldSimple", W)
            else run.localName == "r" && node.hasAncestor("txBody", P)
            val paragraph = generateSequence(run as org.w3c.dom.Node?) { it.parentNode }
                .firstOrNull { it.localName == "p" && it.namespaceURI == ns }
            val bold = if (ns == W) enabled("b") else style?.getAttribute("b") in listOf("1", "true")
            val italic = if (ns == W) enabled("i") else style?.getAttribute("i") in listOf("1", "true")
            val underline = if (ns == W) enabled("u") else style?.getAttribute("u").orEmpty() !in listOf("", "none")
            Field("${part.path}|$index", node.textContent, editable, bold, italic, underline,
                group = paragraphs[paragraph] ?: index)
        })
    }

    fun save(edits: Map<String, Edit>, destination: File) {
        val allowed = sections.flatMap { it.fields }.filter { it.editable }.associateBy { it.id }
        require(edits.keys.all { it in allowed }) { "An edit targets protected or unsupported content." }
        val byPart = edits.entries.groupBy { it.key.substringBeforeLast('|') }
        ZipFile(source).use { zip ->
            val spreadsheetChanged = format == Format.SHEET && edits.isNotEmpty()
            val workbookRels = "xl/_rels/workbook.xml.rels"
            val chain = if (spreadsheetChanged) xml(zip, workbookRels).documentElement
                .elements("Relationship", "*").firstOrNull { it.getAttribute("Type").endsWith("/calcChain") } else null
            val chainPath = chain?.getAttribute("Target")?.let { URI("/xl/workbook.xml").resolve(it).normalize().path.removePrefix("/") }
            ZipOutputStream(destination.outputStream().buffered()).use { out ->
                for (entry in zip.entries()) {
                    if (entry.name == chainPath) continue
                    out.putNextEntry(ZipEntry(entry.name))
                    val changes = byPart[entry.name]
                    if (spreadsheetChanged && entry.name == "xl/workbook.xml") {
                        val doc = xml(zip, entry.name)
                        val root = doc.documentElement
                        val calc = root.children("calcPr", X).firstOrNull() ?: doc.create(X, root.prefix, "calcPr").also {
                            val following = listOf("oleSize", "customWorkbookViews", "pivotCaches", "smartTagPr",
                                "smartTagTypes", "webPublishing", "fileRecoveryPr", "webPublishObjects", "extLst")
                            val next = (0 until root.childNodes.length).map { root.childNodes.item(it) }
                                .firstOrNull { it.namespaceURI == X && it.localName in following }
                            root.insertBefore(it, next)
                        }
                        calc.setAttribute("fullCalcOnLoad", "1")
                        calc.setAttribute("forceFullCalc", "1")
                        writeXml(doc, out)
                    } else if (chain != null && entry.name in listOf("[Content_Types].xml", workbookRels)) {
                        val doc = xml(zip, entry.name)
                        val root = doc.documentElement
                        val obsolete = if (entry.name == workbookRels) root.elements("Relationship", "*")
                            .filter { it.getAttribute("Id") == chain.getAttribute("Id") }
                        else root.elements("Override", "*").filter { it.getAttribute("PartName") == "/$chainPath" }
                        obsolete.forEach { root.removeChild(it) }
                        writeXml(doc, out)
                    } else if (changes == null) zip.getInputStream(entry).use { it.copyTo(out) }
                    else {
                        val doc = xml(zip, entry.name)
                        val root = doc.documentElement
                        val nodes = when (format) {
                            Format.SHEET -> root.elements("c", X).associateBy { it.getAttribute("r") }
                            Format.WORD -> root.elements("t", W).mapIndexed { i, e -> i.toString() to e }.toMap()
                            else -> root.elements("t", A).mapIndexed { i, e -> i.toString() to e }.toMap()
                        }
                        for ((id, edit) in changes) {
                            val node = nodes.getValue(id.substringAfterLast('|'))
                            if (format == Format.SHEET) updateCell(doc, node, edit)
                            else {
                                require(edit.value.none { it == '\r' || it == '\n' || it == '\t' }) { "Office text runs accept one line." }
                                node.textContent = edit.value
                                node.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve")
                                if (format == Format.WORD && edit.formattingChanged) updateStyle(doc, node.parentNode as Element, edit, allowed.getValue(id))
                            }
                        }
                        writeXml(doc, out)
                    }
                    out.closeEntry()
                }
            }
        }
    }

    private fun writeXml(doc: Document, out: ZipOutputStream) {
        TransformerFactory.newInstance().newTransformer().transform(DOMSource(doc), StreamResult(out))
    }

    private fun updateStyle(doc: Document, run: Element, edit: Edit, before: Field) {
        val style = run.children("rPr", W).firstOrNull() ?: doc.create(W, run.prefix, "rPr").also {
            run.insertBefore(it, run.firstChild)
        }
        for ((name, old, next) in listOf(Triple("b", before.bold, edit.bold), Triple("i", before.italic, edit.italic), Triple("u", before.underline, edit.underline))) {
            if (old == next) continue
            style.children(name, W).forEach { style.removeChild(it) }
            val property = doc.create(W, run.prefix, name)
            val prefix = run.prefix ?: "w"
            property.setAttributeNS(W, "$prefix:val", if (name == "u") if (next) "single" else "none" else if (next) "1" else "0")
            style.appendChild(property)
        }
    }

    private fun updateCell(doc: Document, cell: Element, edit: Edit) {
        for (name in listOf("f", "v", "is")) cell.children(name, X).forEach { cell.removeChild(it) }
        fun element(name: String, value: String) = doc.create(X, cell.prefix, name).apply { textContent = value }
        val tail = cell.children("extLst", X).firstOrNull()
        fun add(node: Element) { cell.insertBefore(node, tail) }
        when (edit.kind) {
            "formula" -> {
                require(edit.value.startsWith("=") && edit.value.length > 1 && '\n' !in edit.value && '[' !in edit.value) {
                    "Enter a local formula such as =SUM(A1:A3)."
                }
                cell.removeAttribute("t")
                add(element("f", edit.value.drop(1)))
            }
            "number" -> {
                require(edit.value.toDoubleOrNull()?.isFinite() == true) { "Enter a valid number." }
                cell.setAttribute("t", "n")
                add(element("v", edit.value))
            }
            "boolean" -> {
                require(edit.value in listOf("0", "1")) { "Enter 1 for true or 0 for false." }
                cell.setAttribute("t", "b")
                add(element("v", edit.value))
            }
            else -> {
                cell.setAttribute("t", "inlineStr")
                add(doc.create(X, cell.prefix, "is").apply {
                    appendChild(element("t", edit.value).apply {
                        setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve")
                    })
                })
            }
        }
    }
}

private fun Element.hasAncestor(name: String, ns: String): Boolean =
    generateSequence(parentNode) { it.parentNode }.any { it.localName == name && it.namespaceURI == ns }
