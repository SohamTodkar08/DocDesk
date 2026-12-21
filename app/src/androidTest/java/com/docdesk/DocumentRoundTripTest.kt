package com.docdesk

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DocumentRoundTripTest {
    @get:Rule val temp = TemporaryFolder()
    private val testContext get() = InstrumentationRegistry.getInstrumentation().context

    private fun sample(name: String): File = temp.newFile(name).also { file ->
        testContext.assets.open(name).use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
    }

    private fun part(file: File, path: String): String = ZipFile(file).use { zip ->
        zip.getInputStream(zip.getEntry(path)).bufferedReader().use { it.readText() }
    }

    @Test fun wordPreservesTableAndRunColor() {
        val source = sample("word.docx")
        val output = temp.newFile()
        val doc = Documents.open(Format.WORD, source)
        val fields = doc.sections.single().fields
        assertTrue(fields[0].bold)
        Documents.save(doc, mapOf(fields[0].id to Edit("New office hours", italic = true, formattingChanged = true)), output)
        val reopened = Documents.open(Format.WORD, output).sections.single().fields
        assertEquals(listOf("New office hours", " on Tuesday", "Leave this table intact"), reopened.map { it.text })
        assertFalse(reopened[0].bold)
        assertTrue(reopened[0].italic)
        val xml = part(output, "word/document.xml")
        assertTrue(xml.contains("145E4C"))
        assertTrue(xml.contains("tblGrid"))
    }

    @Test fun workbookPreservesStyleOtherFormulaAndWorksheet() {
        val source = sample("sheet.xlsx")
        val output = temp.newFile()
        val doc = Documents.open(Format.SHEET, source)
        val fields = doc.sections.first().fields
        Documents.save(doc, mapOf(fields[0].id to Edit("12", kind = "number"),
            fields[1].id to Edit("=A1*3", kind = "formula")), output)
        val reopened = Documents.open(Format.SHEET, output)
        assertEquals(listOf("12", "=A1*3", "=A1+1"), reopened.sections.first().fields.map { it.text })
        assertEquals("Keep this worksheet", reopened.sections[1].fields.single().text)
        assertEquals(part(source, "xl/worksheets/sheet2.xml"), part(output, "xl/worksheets/sheet2.xml"))
        assertEquals(part(source, "xl/styles.xml"), part(output, "xl/styles.xml"))
        assertTrue(part(output, "xl/worksheets/sheet1.xml").contains("s=\"1\""))
    }

    @Test fun workbookShowsMergedTitlesTablesAndFormattedValues() {
        val doc = Documents.open(Format.SHEET, sample("sales-table.xlsx"))
        val section = doc.sections.single()
        val view = requireNotNull(section.worksheet)
        val cells = section.fields.associateBy { it.id.substringAfterLast('|') }
        val table = view.tables.single()
        assertEquals(CellRange(2, 0, 28, 3), table.range)
        assertEquals(listOf("Product", "Date", "Discount", "Revenue"), table.labels)
        assertTrue(table.header && table.banded)
        assertEquals(CellRange(0, 0, 0, 3), view.merges.single())
        assertEquals(22f, view.columns.first().width!!, .01f)
        assertTrue(view.cells.getValue("A1").style.bold)
        assertEquals(0xff145e4c.toInt(), view.cells.getValue("A1").style.background)
        assertEquals("2025-12-13", view.display(cells.getValue("B4"), null))
        assertTrue(view.display(cells.getValue("C4"), null).contains("25"))
        assertTrue(view.display(cells.getValue("D4"), null).startsWith("$"))
        assertEquals("=1000+250.5", cells.getValue("D4").text)
        assertEquals("=1+2", view.display(cells.getValue("D4"), Edit("=1+2", kind = "formula")))
    }

    @Test fun presentationPreservesSlideOrderAndFormatting() {
        val source = sample("slides.pptx")
        val output = temp.newFile()
        val doc = Documents.open(Format.SLIDES, source)
        val deck = requireNotNull(doc.office?.presentation)
        assertEquals(4f / 3f, deck.aspectRatio, .001f)
        assertEquals(2, deck.slides.size)
        val textBox = deck.slides.first().elements.single()
        assertEquals(SlideBounds(400000, 400000, 6500000, 500000), textBox.bounds)
        assertEquals("Project update", textBox.paragraphs.single().runs.single().field.text)
        val field = doc.sections.first().fields.single()
        Documents.save(doc, mapOf(field.id to Edit("Updated project")), output)
        val reopened = Documents.open(Format.SLIDES, output)
        assertEquals(listOf("Updated project", "Keep this slide"), reopened.sections.map { it.fields.single().text })
        val reopenedBox = requireNotNull(reopened.office?.presentation).slides.first().elements.single()
        assertEquals(textBox.bounds, reopenedBox.bounds)
        assertEquals("Updated project", reopenedBox.paragraphs.single().runs.single().field.text)
        assertEquals(part(source, "ppt/slides/slide2.xml"), part(output, "ppt/slides/slide2.xml"))
        assertTrue(part(output, "ppt/slides/slide1.xml").contains("sz=\"3200\""))
    }

    @Test fun pdfReopensWithHighlightsNotesAndOriginalText() {
        PDFBoxResourceLoader.init(InstrumentationRegistry.getInstrumentation().targetContext)
        val source = sample("page.pdf")
        val output = temp.newFile()
        val marks = listOf(Mark(0, .1f, .19f, .7f, .27f), Mark(0, .5f, .5f, .5f, .5f, "Review this"))
        Pdf.save(source, marks, output)
        Pdf.render(output, 0, 1f).recycle()
        PDDocument.load(output).use { reopened ->
            val annotations = reopened.getPage(0).annotations
            assertEquals(listOf("Highlight", "Text"), annotations.map { it.subtype })
            assertEquals("Review this", annotations[1].contents)
            assertTrue(PDFTextStripper().getText(reopened).contains("DocDesk PDF sample"))
        }
        PDDocument.load(source).use { assertTrue(it.getPage(0).annotations.isEmpty()) }
    }

    @Test fun csvRetainsCommasQuotesAndNewlines() {
        val source = sample("table.csv")
        val output = temp.newFile()
        val doc = Documents.open(Format.CSV, source)
        Documents.save(doc, mapOf("A3" to Edit("Meadow, South")), output)
        val rows = Csv.read(output.readText())
        assertEquals(listOf("River, North", "Line one\r\nLine \"two\""), rows[1])
        assertEquals(listOf("Meadow, South", "Keep this"), rows[2])
        assertEquals(3, Documents.open(Format.CSV, output).sections.single().rows)
    }

    @Test fun plainTextKeepsUnicodeAfterReopen() {
        val source = sample("plain.txt")
        val output = temp.newFile()
        val doc = Documents.open(Format.TXT, source)
        Documents.save(doc, mapOf("text" to Edit("Meeting notes\nRésumé")), output)
        assertEquals("Meeting notes\nRésumé", Documents.open(Format.TXT, output).sections.single().fields.single().text)
    }
}
