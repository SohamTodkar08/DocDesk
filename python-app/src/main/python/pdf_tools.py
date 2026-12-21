"""PDF inspection and annotation export. Android renders the pages."""
from pypdf import PdfReader, PdfWriter
from pypdf.annotations import Highlight, Text
from pypdf.generic import ArrayObject, FloatObject, NameObject, NumberObject


def inspect(path):
    with open(path, "rb") as stream:
        reader = PdfReader(stream)
        if reader.is_encrypted and not reader.decrypt(""):
            raise ValueError("This PDF is password-protected. Open an unlocked copy.")
        signature = any(field.get("/FT") == "/Sig" and field.get("/V")
                        for field in (reader.get_fields() or {}).values())
        notes = {}
        for index, page in enumerate(reader.pages):
            comments = [str(item.get_object().get("/Contents", "")) for item in page.get("/Annots", [])
                        if item.get_object().get("/Subtype") in ("/Text", "/FreeText")]
            if any(comments):
                notes[index] = [comment for comment in comments if comment]
        return len(reader.pages), not reader.is_encrypted and not signature, notes


def annotate(source, destination, marks):
    count, writable, _ = inspect(source)
    if not writable:
        raise ValueError("Signed or encrypted PDFs cannot be annotated here.")
    with open(source, "rb") as stream:
        writer = PdfWriter(clone_from=stream)
        for mark in marks:
            index = mark["page"]
            if not 0 <= index < count:
                raise ValueError("The annotation page is unavailable.")
            page = writer.pages[index]
            crop = page.cropbox

            def point(x, y):
                rotation = page.rotation % 360
                u, v = {90: (y, x), 180: (1 - x, y), 270: (1 - y, 1 - x)}.get(rotation, (x, 1 - y))
                return float(crop.left) + u * float(crop.width), float(crop.bottom) + v * float(crop.height)

            x1, y1, x2, y2 = mark["rect"]
            points = [point(x1, y1), point(x2, y1), point(x1, y2), point(x2, y2)]
            left, right = min(x for x, _ in points), max(x for x, _ in points)
            bottom, top = min(y for _, y in points), max(y for _, y in points)
            if mark.get("note"):
                annotation = Text(rect=(left, bottom, left + 22, bottom + 22), text=mark["note"])
            else:
                quad = ArrayObject(FloatObject(coordinate) for pair in points for coordinate in pair)
                annotation = Highlight(rect=(left, bottom, right, top), quad_points=quad, highlight_color="FFD42A")
            annotation[NameObject("/F")] = NumberObject(4)
            writer.add_annotation(page_number=index, annotation=annotation)
        with open(destination, "wb") as target:
            writer.write(target)
    if inspect(destination)[0] != count:
        raise ValueError("The exported PDF could not be verified.")
