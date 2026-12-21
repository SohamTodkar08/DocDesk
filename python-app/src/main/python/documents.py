"""Local document reader and copy exporter for DocDesk."""
import csv
import io
import posixpath
import re
from pathlib import Path
from urllib.parse import unquote, urlsplit
from xml.dom import Node, minidom
from zipfile import ZipFile

W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
X = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
P = "http://schemas.openxmlformats.org/presentationml/2006/main"
A = "http://schemas.openxmlformats.org/drawingml/2006/main"
R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
ODT = "urn:oasis:names:tc:opendocument:xmlns:text:1.0"

FORMATS = {
    "docx": ("Word", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "Editable"),
    "xlsx": ("Excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "Editable"),
    "pptx": ("PowerPoint", "application/vnd.openxmlformats-officedocument.presentationml.presentation", "Editable"),
    "pdf": ("PDF", "application/pdf", "View and annotate"),
    "txt": ("Text", "text/plain", "Editable"),
    "md": ("Markdown", "text/markdown", "Editable"),
    "csv": ("CSV", "text/csv", "Editable"),
    "odt": ("OpenDocument Text", "application/vnd.oasis.opendocument.text", "Text view"),
    "doc": ("Legacy Word", "application/msword", "Open in another app"),
    "xls": ("Legacy Excel", "application/vnd.ms-excel", "Open in another app"),
    "ppt": ("Legacy PowerPoint", "application/vnd.ms-powerpoint", "Open in another app"),
    "ods": ("OpenDocument Spreadsheet", "application/vnd.oasis.opendocument.spreadsheet", "Open in another app"),
    "odp": ("OpenDocument Presentation", "application/vnd.oasis.opendocument.presentation", "Open in another app"),
}


def detect(name, mime):
    ext = Path(name).suffix.lower().lstrip(".")
    return ext if ext in FORMATS else next((k for k, (_, t, _) in FORMATS.items() if mime == t), "")


def bounded(stream, limit):
    data = stream.read(limit + 1)
    if len(data) > limit:
        raise ValueError("This file exceeds DocDesk’s size limit.")
    return data


def text_file(path):
    with open(path, "rb") as stream:
        return bounded(stream, 12 * 1024 * 1024).decode("utf-8-sig")


def xml(archive, path):
    with archive.open(path) as stream:
        data = bounded(stream, 24 * 1024 * 1024)
    if b"<!DOCTYPE" in data.replace(b"\0", b""):
        raise ValueError("This file uses an unsupported XML declaration.")
    return minidom.parseString(data)


def descendants(node, ns, name):
    return list(node.getElementsByTagNameNS(ns, name))


def children(node, ns, name):
    return [item for item in node.childNodes
            if item.nodeType == Node.ELEMENT_NODE and item.namespaceURI == ns and item.localName == name]


def first(node, ns, name):
    return next(iter(children(node, ns, name)), None)


def attr(node, name, default=""):
    return (node.getAttribute(name) or default) if node is not None else default


def text(node):
    if node is None:
        return ""
    return "".join(item.data if item.nodeType in (Node.TEXT_NODE, Node.CDATA_SECTION_NODE)
                   else text(item) if item.nodeType == Node.ELEMENT_NODE else "" for item in node.childNodes)


def replace_text(node, value):
    while node.firstChild:
        node.removeChild(node.firstChild)
    node.appendChild(node.ownerDocument.createTextNode(value))


def element(node, ns, name, value=None):
    prefix = node.prefix
    result = node.ownerDocument.createElementNS(ns, f"{prefix}:{name}" if prefix else name)
    if value is not None:
        replace_text(result, value)
    return result


def relationships(archive, path):
    directory, name = posixpath.split(path)
    rel_path = f"{directory}/_rels/{name}.rels"
    if rel_path not in archive.namelist():
        return {}
    result = {}
    for link in descendants(xml(archive, rel_path), "*", "Relationship"):
        target = urlsplit(attr(link, "Target"))
        if attr(link, "TargetMode") == "External" or target.scheme or target.netloc:
            continue
        destination = posixpath.normpath(posixpath.join(directory, unquote(target.path))).lstrip("/")
        if destination.startswith(directory.split("/")[0] + "/"):
            result[attr(link, "Id")] = (attr(link, "Type").split("/")[-1], destination)
    return result


def coordinates(address):
    match = re.fullmatch(r"([A-Z]{1,3})([1-9]\d{0,6})", address)
    if match is None:
        raise ValueError("Invalid cell address.")
    column = 0
    for character in match[1]:
        column = column * 26 + ord(character) - 64
    return int(match[2]) - 1, column - 1


def address(row, column):
    result = ""
    column += 1
    while column:
        column, remainder = divmod(column - 1, 26)
        result = chr(65 + remainder) + result
    return result + str(row + 1)


def cell_range(reference):
    try:
        start, _, end = reference.replace("$", "").upper().partition(":")
        r1, c1 = coordinates(start)
        r2, c2 = coordinates(end or start)
        if 0 <= r1 <= r2 < 1048576 and 0 <= c1 <= c2 < 16384:
            return r1, c1, r2, c2
    except ValueError:
        pass
    return None


def field(id_, value, editable=True, **kwargs):
    return {"id": id_, "value": value, "editable": editable, **kwargs}


def text_runs(part, root, fmt, protected):
    namespace = W if fmt == "docx" else A
    result = []
    for index, node in enumerate(descendants(root, namespace, "t")):
        run = node.parentNode
        style = first(run, namespace, "rPr")
        ancestors = []
        parent = node.parentNode
        while parent.nodeType == Node.ELEMENT_NODE:
            ancestors.append(parent)
            parent = parent.parentNode
        paragraph = next((parent for parent in ancestors if parent.localName == "p"), None)
        if fmt == "docx":
            editable = (not protected and run.localName == "r" and len(children(run, W, "t")) == 1
                        and not {"sdt", "ins", "del", "fldSimple"}.intersection(p.localName for p in ancestors))

            def enabled(name):
                prop = first(style, W, name) if style is not None else None
                return prop is not None and prop.getAttributeNS(W, "val") not in ("false", "0", "off", "none")

            bold, italic, underline = map(enabled, ("b", "i", "u"))
        else:
            editable = run.localName == "r" and any(p.localName == "txBody" and p.namespaceURI == P for p in ancestors)
            bold, italic, underline = attr(style, "b") in ("1", "true"), attr(style, "i") in ("1", "true"), attr(style, "u", "none") != "none"
        result.append(field(f"{part}|{index}", text(node), editable, bold=bold, italic=italic,
                            underline=underline, group=id(paragraph), points=attr(style, "sz")))
    return result


def open_document(path, fmt):
    path = Path(path)
    document = {"format": fmt, "path": path, "sections": []}
    if fmt in ("txt", "md"):
        document["sections"] = [{"title": "Document", "fields": [field("text", text_file(path))]}]
    elif fmt == "csv":
        csv.field_size_limit(12 * 1024 * 1024)
        rows = list(csv.reader(io.StringIO(text_file(path), newline=""), strict=True))
        document["sections"] = [{"title": "Table", "rows": max(1, len(rows)),
                                  "columns": max(1, max(map(len, rows), default=0)),
                                  "fields": [field(address(row, col), value)
                                             for row, values in enumerate(rows) for col, value in enumerate(values)]}]
    elif fmt in ("docx", "xlsx", "pptx", "odt"):
        with ZipFile(path) as archive:
            if fmt == "odt":
                root = xml(archive, "content.xml")
                paragraphs = [text(node) for node in descendants(root, ODT, "*") if node.localName in ("p", "h")]
                document["sections"] = [{"title": "Document", "fields": [field(str(i), value, False, group=i)
                                                                        for i, value in enumerate(paragraphs)]}]
                return document
            if "[Content_Types].xml" not in archive.namelist():
                raise ValueError("The Office document is missing its package metadata.")
            if any(name.startswith("_xmlsignatures/") for name in archive.namelist()):
                raise ValueError("Digitally signed Office files need another app.")
            if fmt == "docx":
                part = "word/document.xml"
                settings = xml(archive, "word/settings.xml") if "word/settings.xml" in archive.namelist() else None
                protected = settings is not None and bool(descendants(settings, W, "documentProtection"))
                document["sections"] = [{"title": "Document", "fields": text_runs(part, xml(archive, part), fmt, protected)}]
            else:
                from previews import office_views
                document.update(office_views(archive, fmt))
    return document


def save_copy(document, edits, destination):
    source, fmt = document["path"], document["format"]
    if not edits:
        import shutil
        shutil.copyfile(source, destination)
    elif fmt in ("txt", "md"):
        Path(destination).write_text(edits["text"]["value"], encoding="utf-8", newline="")
    elif fmt == "csv":
        with io.StringIO(text_file(source), newline="") as stream:
            rows = list(csv.reader(stream, strict=True))
        for id_, edit in edits.items():
            r, c = coordinates(id_)
            while len(rows) <= r:
                rows.append([])
            while len(rows[r]) <= c:
                rows[r].append("")
            rows[r][c] = edit["value"]
        with open(destination, "w", encoding="utf-8", newline="") as stream:
            csv.writer(stream).writerows(rows)
    elif fmt in ("docx", "xlsx", "pptx"):
        export_office(document, edits, destination)
    else:
        raise ValueError("This format cannot be edited here.")
    open_document(destination, fmt)


def export_office(document, edits, destination):
    fmt = document["format"]
    available = {item["id"]: item for section in document["sections"] for item in section["fields"] if item["editable"]}
    by_part = {}
    for id_, change in edits.items():
        if id_ not in available:
            raise ValueError("An edit targets a read-only cell or text run.")
        path, key = id_.rsplit("|", 1)
        by_part.setdefault(path, {})[key] = (change, available[id_])
    with ZipFile(document["path"]) as source, ZipFile(destination, "w") as output:
        workbook = "xl/workbook.xml"
        rel_path = "xl/_rels/workbook.xml.rels"
        chains = {id_: path for id_, (kind, path) in relationships(source, workbook).items()
                  if kind == "calcChain"} if fmt == "xlsx" else {}
        for entry in source.infolist():
            name = entry.filename
            if name in chains.values():
                continue
            if name in by_part:
                root = xml(source, name)
                if fmt == "xlsx":
                    nodes = {attr(node, "r"): node for node in descendants(root, X, "c")}
                    for key, (change, _) in by_part[name].items():
                        set_cell(nodes[key], change)
                else:
                    ns = W if fmt == "docx" else A
                    nodes = descendants(root, ns, "t")
                    for key, (change, original) in by_part[name].items():
                        node = nodes[int(key)]
                        if any(character in change["value"] for character in "\r\n\t"):
                            raise ValueError("Office text runs accept a single line.")
                        replace_text(node, change["value"])
                        node.setAttributeNS("http://www.w3.org/XML/1998/namespace", "xml:space", "preserve")
                        if fmt == "docx":
                            set_word_style(node.parentNode, original, change)
                output.writestr(entry, root.toxml(encoding="utf-8"))
            elif fmt == "xlsx" and name == workbook:
                root = xml(source, name)
                node = root.documentElement
                calc = first(node, X, "calcPr")
                if calc is None:
                    calc = element(node, X, "calcPr")
                    trailing = {"oleSize", "customWorkbookViews", "pivotCaches", "smartTagPr", "smartTagTypes",
                                "webPublishing", "fileRecoveryPr", "webPublishObjects", "extLst"}
                    node.insertBefore(calc, next((child for child in node.childNodes
                                                  if child.localName in trailing), None))
                calc.setAttribute("fullCalcOnLoad", "1")
                calc.setAttribute("forceFullCalc", "1")
                output.writestr(entry, root.toxml(encoding="utf-8"))
            elif chains and name in (rel_path, "[Content_Types].xml"):
                root = xml(source, name)
                for node in descendants(root, "*", "Relationship" if name == rel_path else "Override"):
                    if attr(node, "Id") in chains or attr(node, "PartName").lstrip("/") in chains.values():
                        node.parentNode.removeChild(node)
                output.writestr(entry, root.toxml(encoding="utf-8"))
            else:
                import shutil
                with source.open(entry) as reader, output.open(entry, "w") as writer:
                    shutil.copyfileobj(reader, writer)


def set_word_style(run, original, change):
    for key, tag in (("bold", "b"), ("italic", "i"), ("underline", "u")):
        if change.get(key, original[key]) == original[key]:
            continue
        style = first(run, W, "rPr")
        if style is None:
            style = element(run, W, "rPr")
            run.insertBefore(style, run.firstChild)
        for old in children(style, W, tag):
            style.removeChild(old)
        prop = element(style, W, tag)
        value = ("single" if change[key] else "none") if tag == "u" else ("1" if change[key] else "0")
        prefix = run.prefix or "w"
        if not run.prefix:
            prop.setAttribute("xmlns:w", W)
        prop.setAttributeNS(W, prefix + ":val", value)
        style.appendChild(prop)


def set_cell(node, change):
    kind, value = change.get("kind", "text"), change["value"]
    for tag in ("f", "v", "is"):
        for old in children(node, X, tag):
            node.removeChild(old)
    tail = first(node, X, "extLst")
    if kind == "formula":
        if not value.startswith("=") or len(value) < 2 or any(c in value for c in "\r\n["):
            raise ValueError("Enter a local formula such as =SUM(A1:A3).")
        if node.hasAttribute("t"):
            node.removeAttribute("t")
        node.insertBefore(element(node, X, "f", value[1:]), tail)
    elif kind in ("number", "boolean"):
        from math import isfinite
        try:
            valid = isfinite(float(value)) if kind == "number" else value in ("0", "1")
        except ValueError:
            valid = False
        if not valid:
            raise ValueError("Enter a number or 0 or 1 for a checkbox value.")
        node.setAttribute("t", "n" if kind == "number" else "b")
        node.insertBefore(element(node, X, "v", value), tail)
    else:
        node.setAttribute("t", "inlineStr")
        inline = element(node, X, "is")
        child = element(inline, X, "t", value)
        child.setAttributeNS("http://www.w3.org/XML/1998/namespace", "xml:space", "preserve")
        inline.appendChild(child)
        node.insertBefore(inline, tail)
