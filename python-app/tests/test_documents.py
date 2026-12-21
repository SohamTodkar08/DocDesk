import json
import tempfile
import unittest
from pathlib import Path

from documents import open_document, save_copy
from pdf_tools import annotate, inspect
from previews import spreadsheet_display
from pypdf import PdfReader
from ui import App

SAMPLES = Path(__file__).resolve().parents[2] / "samples"


class DocumentsTest(unittest.TestCase):
    def roundtrip(self, name, fmt, make_edits):
        source = open_document(SAMPLES / name, fmt)
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder) / name
            save_copy(source, make_edits(source), output)
            return open_document(output, fmt)

    def test_word(self):
        doc = self.roundtrip("word.docx", "docx", lambda doc: {
            doc["sections"][0]["fields"][0]["id"]: {"value": "Office hours changed", "italic": True, "bold": True}
        })
        fields = doc["sections"][0]["fields"]
        self.assertEqual(fields[0]["value"], "Office hours changed")
        self.assertTrue(fields[0]["bold"] and fields[0]["italic"])
        self.assertEqual(fields[-1]["value"], "Leave this table intact")

    def test_excel(self):
        source = open_document(SAMPLES / "sheet.xlsx", "xlsx")
        cells = source["sections"][0]["fields"]
        self.assertEqual(spreadsheet_display(cells[0]), "4.00")
        self.assertEqual(spreadsheet_display(cells[1]), "8")
        self.assertEqual(cells[1]["value"], "=A1*2")
        doc = self.roundtrip("sheet.xlsx", "xlsx", lambda doc: {
            cells[0]["id"]: {"value": "12", "kind": "number"},
            cells[1]["id"]: {"value": "=A1*3", "kind": "formula"},
        })
        self.assertEqual([item["value"] for item in doc["sections"][0]["fields"]], ["12", "=A1*3", "=A1+1"])
        self.assertEqual(doc["sections"][1]["fields"][0]["value"], "Keep this worksheet")

    def test_excel_named_table(self):
        section = open_document(SAMPLES / "sales-table.xlsx", "xlsx")["sections"][0]
        self.assertEqual(section["tables"][0]["range"], (2, 0, 28, 3))
        self.assertTrue(section["tables"][0]["banded"])
        self.assertEqual(section["merges"], [(0, 0, 0, 3)])
        cells = {item["id"].split("|")[1]: item for item in section["fields"]}
        self.assertEqual(spreadsheet_display(cells["B4"]), "2025-12-13")
        self.assertEqual(spreadsheet_display(cells["C4"]), "25%")
        self.assertEqual(spreadsheet_display(cells["D4"]), "$1,250.50")

    def test_powerpoint(self):
        doc = self.roundtrip("slides.pptx", "pptx", lambda doc: {
            doc["sections"][0]["fields"][0]["id"]: {"value": "Updated project"},
        })
        self.assertAlmostEqual(doc["aspect"], 4 / 3)
        self.assertEqual([slide["fields"][0]["value"] for slide in doc["sections"]],
                         ["Updated project", "Keep this slide"])
        self.assertTrue(doc["sections"][0]["elements"])

    def test_csv(self):
        doc = self.roundtrip("table.csv", "csv", lambda _: {"A3": {"value": "Meadow, South"}})
        items = {item["id"]: item["value"] for item in doc["sections"][0]["fields"]}
        self.assertEqual(items["A3"], "Meadow, South")
        self.assertEqual(items["A2"], "River, North")
        self.assertEqual(items["B2"], 'Line one\r\nLine "two"')

    def test_text_and_markdown(self):
        for extension in ("txt", "md"):
            name = "plain.txt" if extension == "txt" else "notes.md"
            doc = self.roundtrip(name, extension, lambda _: {"text": {"value": "# Résumé\nNew line"}})
            self.assertEqual(doc["sections"][0]["fields"][0]["value"], "# Résumé\nNew line")

    def test_pdf(self):
        source = SAMPLES / "page.pdf"
        self.assertEqual(inspect(source)[:2], (1, True))
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder) / "copy.pdf"
            annotate(source, output, [{"page": 0, "rect": [.1, .2, .7, .3]},
                                      {"page": 0, "rect": [.5, .5, .5, .5], "note": "Testing"}])
            self.assertEqual(inspect(output)[2], {0: ["Testing"]})
            reader = PdfReader(output)
            self.assertEqual(reader.pages[0].get("/Annots")[0].get_object()["/Subtype"], "/Highlight")
            self.assertEqual(reader.pages[0].extract_text(), PdfReader(source).pages[0].extract_text())

    def test_python_screen_and_edit_state(self):
        import shutil
        class FakeAndroid:
            def __init__(self, cache):
                self.cache = cache
            def cacheDirectory(self):
                return self.cache
            def filename(self, uri):
                return Path(uri).name
            def mimeType(self, uri):
                return ""
            def importFile(self, uri, target):
                shutil.copyfile(uri, target)
        with tempfile.TemporaryDirectory() as folder:
            app = App(FakeAndroid(folder), folder)
            self.assertIn("Open file", app.render())
            app.external(str(SAMPLES / "sales-table.xlsx"))
            self.assertIn("Weekly sales", app.render())
            self.assertIn("Revenue", app.dispatch("table", json.dumps({"index": 0})))
            app.external(str(SAMPLES / "plain.txt"))
            app.dispatch("edit", "{}")
            app.dispatch("apply", json.dumps({"id": "text", "value": "<script>alert(1)</script>"}))
            self.assertTrue(app.dirty)
            self.assertIn("&lt;script&gt;", app.render())
            app.dispatch("undo", "{}")
            self.assertFalse(app.dirty)


if __name__ == "__main__":
    unittest.main()
