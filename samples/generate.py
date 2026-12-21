"""Regenerate DocDesk's small round-trip fixtures using only Python's standard library."""
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parent
PACKAGE = "http://schemas.openxmlformats.org/package/2006"
OFFICE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
S = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
P = "http://schemas.openxmlformats.org/presentationml/2006/main"
A = "http://schemas.openxmlformats.org/drawingml/2006/main"


def rels(*items):
    return f'<Relationships xmlns="{PACKAGE}/relationships">' + "".join(
        f'<Relationship Id="rId{i}" Type="{OFFICE}/{kind}" Target="{target}"/>'
        for i, (kind, target) in enumerate(items, 1)
    ) + "</Relationships>"


def package(name, main, parts):
    types = (
        f'<Types xmlns="{PACKAGE}/content-types">'
        '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
        '<Default Extension="xml" ContentType="application/xml"/>'
        + "".join(
            f'<Override PartName="/{path}" ContentType="application/vnd.openxmlformats-officedocument.{kind}+xml"/>'
            for path, (kind, _) in parts.items() if kind
        ) + "</Types>"
    )
    with ZipFile(ROOT / name, "w", ZIP_DEFLATED) as archive:
        archive.writestr("[Content_Types].xml", types)
        archive.writestr("_rels/.rels", rels(("officeDocument", main)))
        for path, (_, contents) in parts.items():
            archive.writestr(path, contents)


package("word.docx", "word/document.xml", {
    "word/document.xml": ("wordprocessingml.document.main",
        f'<w:document xmlns:w="{W}"><w:body><w:p><w:r><w:rPr><w:b/>'
        '<w:color w:val="145E4C"/></w:rPr><w:t>Office hours</w:t></w:r>'
        '<w:r><w:t xml:space="preserve"> on Tuesday</w:t></w:r></w:p>'
        '<w:tbl><w:tblPr/><w:tblGrid><w:gridCol w:w="1800"/></w:tblGrid>'
        '<w:tr><w:tc><w:p><w:r><w:t>Leave this table intact</w:t></w:r></w:p></w:tc></w:tr>'
        '</w:tbl><w:sectPr/></w:body></w:document>'),
})
package("sheet.xlsx", "xl/workbook.xml", {
    "xl/workbook.xml": ("spreadsheetml.sheet.main",
        f'<workbook xmlns="{S}" xmlns:r="{OFFICE}"><sheets>'
        '<sheet name="Budget" sheetId="1" r:id="rId1"/><sheet name="Reference" sheetId="2" r:id="rId2"/>'
        '</sheets><calcPr fullCalcOnLoad="1"/></workbook>'),
    "xl/_rels/workbook.xml.rels": ("", rels(("worksheet", "worksheets/sheet1.xml"),
        ("worksheet", "worksheets/sheet2.xml"), ("styles", "styles.xml"))),
    "xl/worksheets/sheet1.xml": ("spreadsheetml.worksheet",
        f'<worksheet xmlns="{S}"><sheetData><row r="1"><c r="A1" s="1"><v>4</v></c>'
        '<c r="B1"><f>A1*2</f><v>8</v></c><c r="C1"><f>A1+1</f><v>5</v></c>'
        '</row></sheetData></worksheet>'),
    "xl/worksheets/sheet2.xml": ("spreadsheetml.worksheet",
        f'<worksheet xmlns="{S}"><sheetData><row r="1"><c r="A1" t="inlineStr">'
        '<is><t>Keep this worksheet</t></is></c></row></sheetData></worksheet>'),
    "xl/styles.xml": ("spreadsheetml.styles",
        f'<styleSheet xmlns="{S}"><fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>'
        '<fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>'
        '<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>'
        '<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>'
        '<cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>'
        '<xf numFmtId="2" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>'
        '</cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>'),
})

def sales_row(row):
    product = ["Desk lamp", "Notebook", "Travel mug"][(row - 4) % 3]
    return (
        f'<row r="{row}"><c r="A{row}" t="inlineStr"><is><t>{product}</t></is></c>'
        f'<c r="B{row}" s="2"><v>{46000 + row}</v></c><c r="C{row}" s="3"><v>0.25</v></c>'
        f'<c r="D{row}" s="4"><f>1000+250.5</f><v>1250.5</v></c></row>'
    )


sales_columns = ("Product", "Date", "Discount", "Revenue")
package("sales-table.xlsx", "xl/workbook.xml", {
    "xl/workbook.xml": ("spreadsheetml.sheet.main",
        f'<workbook xmlns="{S}" xmlns:r="{OFFICE}"><sheets>'
        '<sheet name="Sales" sheetId="1" r:id="rId1"/></sheets></workbook>'),
    "xl/_rels/workbook.xml.rels": ("", rels(("worksheet", "worksheets/sheet1.xml"), ("styles", "styles.xml"))),
    "xl/worksheets/_rels/sheet1.xml.rels": ("", rels(("table", "../tables/table1.xml"))),
    "xl/worksheets/sheet1.xml": ("spreadsheetml.worksheet",
        f'<worksheet xmlns="{S}" xmlns:r="{OFFICE}"><cols>'
        '<col min="1" max="1" width="22" customWidth="1"/>'
        '<col min="2" max="4" width="15" customWidth="1"/></cols><sheetData>'
        '<row r="1" ht="34" customHeight="1"><c r="A1" s="1" t="inlineStr"><is><t>Weekly sales</t></is></c></row>'
        '<row r="3">' + "".join(
            f'<c r="{column}3" t="inlineStr"><is><t>{label}</t></is></c>'
            for column, label in zip("ABCD", sales_columns)
        ) + '</row>' + "".join(sales_row(row) for row in range(4, 30))
        + '</sheetData><mergeCells count="1"><mergeCell ref="A1:D1"/></mergeCells>'
        '<tableParts count="1"><tablePart r:id="rId1"/></tableParts></worksheet>'),
    "xl/tables/table1.xml": ("spreadsheetml.table",
        f'<table xmlns="{S}" id="1" name="WeeklySales" displayName="WeeklySales" ref="A3:D29" totalsRowShown="0">'
        '<autoFilter ref="A3:D29"/><tableColumns count="4">'
        + "".join(f'<tableColumn id="{i}" name="{label}"/>' for i, label in enumerate(sales_columns, 1))
        + '</tableColumns><tableStyleInfo name="TableStyleMedium2" showRowStripes="1"/></table>'),
    "xl/styles.xml": ("spreadsheetml.styles",
        f'<styleSheet xmlns="{S}"><numFmts count="2"><numFmt numFmtId="164" formatCode="yyyy-mm-dd"/>'
        '<numFmt numFmtId="165" formatCode="$#,##0.00"/></numFmts>'
        '<fonts count="2"><font><sz val="11"/></font><font><b/><color rgb="FFFFFFFF"/><sz val="14"/></font></fonts>'
        '<fills count="3"><fill><patternFill patternType="none"/></fill>'
        '<fill><patternFill patternType="gray125"/></fill>'
        '<fill><patternFill patternType="solid"><fgColor rgb="FF145E4C"/></patternFill></fill></fills>'
        '<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>'
        '<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>'
        '<cellXfs count="5"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>'
        '<xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFill="1" applyFont="1"/>'
        '<xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>'
        '<xf numFmtId="9" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>'
        '<xf numFmtId="165" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/></cellXfs>'
        '<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>'),
})


group = '<p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>'
ns = f'xmlns:p="{P}" xmlns:a="{A}" xmlns:r="{OFFICE}"'


def slide(value):
    return (
        f'<p:sld {ns}><p:cSld><p:spTree>{group}<p:sp><p:nvSpPr>'
        '<p:cNvPr id="2" name="Text box"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr>'
        '<p:spPr><a:xfrm><a:off x="400000" y="400000"/><a:ext cx="6500000" cy="500000"/></a:xfrm>'
        '<a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr>'
        '<p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr b="1" sz="3200"/>'
        f'<a:t>{value}</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>'
    )


package("slides.pptx", "ppt/presentation.xml", {
    "ppt/presentation.xml": ("presentationml.presentation.main",
        f'<p:presentation {ns}><p:sldIdLst><p:sldId id="256" r:id="rId1"/>'
        '<p:sldId id="257" r:id="rId2"/></p:sldIdLst><p:sldSz cx="9144000" cy="6858000"/>'
        '<p:notesSz cx="6858000" cy="9144000"/></p:presentation>'),
    "ppt/_rels/presentation.xml.rels": ("", rels(("slide", "slides/slide1.xml"), ("slide", "slides/slide2.xml"))),
    "ppt/slides/slide1.xml": ("presentationml.slide", slide("Project update")),
    "ppt/slides/slide2.xml": ("presentationml.slide", slide("Keep this slide")),
})

stream = b"BT /F1 24 Tf 50 310 Td (DocDesk PDF sample) Tj ET\n"
objects = [
    b"<< /Type /Catalog /Pages 2 0 R >>",
    b"<< /Type /Pages /Count 1 /Kids [3 0 R] >>",
    b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 420 420] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
    b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
    b"<< /Length " + str(len(stream)).encode() + b" >>\nstream\n" + stream + b"endstream",
]
data = bytearray(b"%PDF-1.4\n")
offsets = []
for index, obj in enumerate(objects, 1):
    offsets.append(len(data))
    data.extend(f"{index} 0 obj\n".encode() + obj + b"\nendobj\n")
xref = len(data)
data.extend(f"xref\n0 {len(objects) + 1}\n0000000000 65535 f \n".encode())
for offset in offsets:
    data.extend(f"{offset:010} 00000 n \n".encode())
data.extend(f"trailer\n<< /Size {len(objects) + 1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode())
(ROOT / "page.pdf").write_bytes(data)
(ROOT / "table.csv").write_bytes(b'Name,Notes\r\n"River, North","Line one\r\nLine ""two"""\r\nMeadow,Keep this\r\n')
(ROOT / "notes.md").write_text("# Meeting notes\n\n- Review the **budget**.\n- Share a copy.\n", encoding="utf-8")
(ROOT / "plain.txt").write_text("DocDesk sample\n\nEdit and save a copy.\n", encoding="utf-8")
