"""Render metadata for the Python worksheet and presentation views."""
import base64
import io
import math
import re
from datetime import datetime, timedelta
from zipfile import ZipFile

from documents import (A, P, R, X, address, attr, bounded, cell_range, children,
                       coordinates, descendants, field, first, relationships, text,
                       text_runs, xml)


def office_views(archive, fmt):
    if fmt == "xlsx":
        path, ns, item_name = "xl/workbook.xml", X, "sheet"
    else:
        path, ns, item_name = "ppt/presentation.xml", P, "sldId"
    root = xml(archive, path).documentElement
    links = relationships(archive, path)
    parts = [(attr(item, "name") or f"Slide {index + 1}", links[item.getAttributeNS(R, "id")][1])
             for index, item in enumerate(descendants(root, ns, item_name))]
    if not parts:
        raise ValueError("This Office document has no readable sheets or slides.")
    if fmt == "xlsx":
        styles = sheet_styles(archive)
        shared = descendants(xml(archive, "xl/sharedStrings.xml"), X, "si") if "xl/sharedStrings.xml" in archive.namelist() else []
        strings = [("".join(text(t) for t in descendants(item, X, "t") if t.parentNode.localName != "rPh"),
                    bool(descendants(item, X, "r"))) for item in shared]
        date1904 = attr(first(root, X, "workbookPr"), "date1904") in ("1", "true")
        return {"sections": [sheet(archive, title, part, styles, strings, date1904) for title, part in parts]}
    size = first(root, P, "sldSz")
    width, height = numeric(attr(size, "cx"), 12192000), numeric(attr(size, "cy"), 6858000)
    width, height = max(1, width), max(1, height)
    return {"aspect": max(.2, min(5, width / height)),
            "sections": [slide(archive, title, path, width, height) for title, path in parts]}


def numeric(value, default=0):
    try:
        parsed = float(value)
        return parsed if math.isfinite(parsed) else default
    except (ValueError, TypeError):
        return default


def rgb(node):
    value = attr(node, "rgb") or attr(node, "val") or attr(node, "lastClr")
    return "#" + value[-6:] if len(value) in (6, 8) and re.fullmatch(r"[A-Fa-f0-9]+", value) else ""


BUILTINS = {1: "0", 2: "0.00", 3: "#,##0", 4: "#,##0.00", 9: "0%", 10: "0.00%",
            14: "m/d/yy", 15: "d-mmm-yy", 16: "d-mmm", 17: "mmm-yy", 18: "h:mm am/pm",
            19: "h:mm:ss am/pm", 20: "h:mm", 21: "h:mm:ss", 22: "m/d/yy h:mm",
            37: "#,##0", 38: "#,##0", 39: "#,##0.00", 40: "#,##0.00"}

DATES = {"yyyy-mm-dd": "%Y-%m-%d", "m/d/yy": "%m/%d/%y", "mm/dd/yyyy": "%m/%d/%Y",
         "mm-dd-yy": "%m-%d-%y", "d-mmm-yy": "%d-%b-%y", "d-mmm": "%d-%b", "mmm-yy": "%b-%y",
         "h:mm am/pm": "%I:%M %p", "h:mm:ss am/pm": "%I:%M:%S %p",
         "h:mm": "%H:%M", "h:mm:ss": "%H:%M:%S", "m/d/yy h:mm": "%m/%d/%y %H:%M"}


def sheet_styles(archive):
    if "xl/styles.xml" not in archive.namelist():
        return []
    root = xml(archive, "xl/styles.xml")
    formats = {attr(node, "numFmtId"): attr(node, "formatCode") for node in descendants(root, X, "numFmt")}
    fonts, fills = descendants(root, X, "font"), descendants(root, X, "fill")
    xfs = descendants(root, X, "cellXfs")
    theme_names = ("lt1", "dk1", "lt2", "dk2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6")
    theme = xml(archive, "xl/theme/theme1.xml") if "xl/theme/theme1.xml" in archive.namelist() else None

    def color(node):
        direct = rgb(node)
        index = int(numeric(attr(node, "theme"), -1))
        if direct or theme is None or not 0 <= index < len(theme_names):
            return direct
        entries = descendants(theme, A, theme_names[index])
        if not entries:
            return ""
        selected = first(entries[0], A, "srgbClr") or first(entries[0], A, "sysClr")
        value = rgb(selected)
        tint = min(1, max(-1, numeric(attr(node, "tint"))))
        if not value or not tint:
            return value
        channels = [int(value[i:i + 2], 16) for i in (1, 3, 5)]
        return "#" + "".join(f"{round(c * (1 + tint) if tint < 0 else c + (255 - c) * tint):02x}" for c in channels)

    styles = []
    for style in children(xfs[0], X, "xf") if xfs else []:
        font_index = int(numeric(attr(style, "fontId")))
        fill_index = int(numeric(attr(style, "fillId")))
        font = fonts[font_index] if 0 <= font_index < len(fonts) else None
        fill = first(fills[fill_index], X, "patternFill") if 0 <= fill_index < len(fills) else None
        bold = first(font, X, "b") if font is not None else None
        format_id = attr(style, "numFmtId", "0")
        alignment = first(style, X, "alignment")
        styles.append({"format": formats.get(format_id, BUILTINS.get(int(numeric(format_id)), "")),
                       "color": color(first(font, X, "color")) if font is not None else "",
                       "background": color(first(fill, X, "fgColor")) if attr(fill, "patternType") == "solid" else "",
                       "bold": bold is not None and attr(bold, "val", "1") not in ("0", "false"),
                       "align": attr(alignment, "horizontal"), "wrap": attr(alignment, "wrapText") in ("1", "true")})
    return styles


def spreadsheet_display(item, change=None, date1904=False):
    format_code = item.get("style", {}).get("format", "").split(";")[0][:80]
    kind = (change or item).get("kind", "text")
    value = (change or item)["value"]
    if kind == "formula":
        if change or item.get("cached") is None:
            return value
        value = item["cached"]
        kind = "boolean" if item.get("type") == "b" else "number" if item.get("type") in ("", "n") else "text"
    if kind == "boolean":
        return {"0": "FALSE", "1": "TRUE"}.get(value, value)
    if kind != "number":
        return value
    number = numeric(value, None)
    if number is None:
        return value
    code = format_code.lower()
    if code in DATES and 0 <= number < 2500000 and (date1904 or int(number) != 60 or code.startswith("h")):
        try:
            start = datetime(1904, 1, 1) if date1904 else datetime(1899, 12, 31)
            serial = number - (1 if not date1904 and number >= 60 else 0)
            return (start + timedelta(days=serial)).strftime(DATES[code])
        except OverflowError:
            return value
    match = re.fullmatch(r'([$€£¥])?([#,0]+)(\.[0#]{1,12})?(%)?', format_code)
    if not match:
        return value
    currency, integer, decimal, percentage = match.groups()
    digits = len(decimal) - 1 if decimal else 0
    rendered = format(abs(number) * (100 if percentage else 1), f"{',' if ',' in integer else ''}.{digits}f")
    return ("-" if number < 0 else "") + (currency or "") + rendered + (percentage or "")


def sheet(archive, title, part, styles, strings, date1904):
    root = xml(archive, part)
    table_parts = descendants(root, X, "tablePart")
    data = descendants(root, X, "sheetData")[0]
    nodes = descendants(data, X, "c")
    protected = bool(table_parts or descendants(root, X, "sheetProtection") or
                     any(attr(first(cell, X, "f"), "t", "normal") != "normal" or attr(cell, "cm") or attr(cell, "vm")
                         for cell in nodes))
    items = []
    for cell in nodes:
        ref, cell_type = attr(cell, "r"), attr(cell, "t")
        coordinates(ref)
        formula = first(cell, X, "f")
        value = text(first(cell, X, "v"))
        cached = value or None
        kind, rich = "text", False
        if formula is not None:
            kind, value = "formula", "=" + text(formula)
        elif cell_type == "s":
            value, rich = strings[int(value)]
        elif cell_type == "inlineStr":
            inline = first(cell, X, "is")
            value = "".join(text(node) for node in descendants(inline, X, "t")) if inline is not None else ""
            rich = inline is not None and bool(descendants(inline, X, "r"))
        elif cell_type == "b":
            kind = "boolean"
        elif cell_type in ("", "n") and value:
            kind = "number"
        style_id = int(numeric(attr(cell, "s")))
        items.append(field(f"{part}|{ref}", value, not protected and not rich and cell_type in
                           ("", "n", "s", "inlineStr", "b", "str"), kind=kind,
                           type=cell_type, cached=cached, style=styles[style_id] if 0 <= style_id < len(styles) else {}))
    tables = []
    links = relationships(archive, part)
    for entry in table_parts:
        link = links.get(entry.getAttributeNS(R, "id"))
        if not link or link[0] != "table":
            continue
        table = xml(archive, link[1]).documentElement
        bounds = cell_range(attr(table, "ref"))
        if bounds is not None:
            style = first(table, X, "tableStyleInfo")
            tables.append({"range": bounds, "name": attr(table, "displayName", "Table"),
                           "header": attr(table, "headerRowCount", "1") != "0",
                           "banded": attr(style, "showRowStripes") in ("1", "true"),
                           "labels": [attr(col, "name") for col in descendants(table, X, "tableColumn")]})
    merges = [bounds for node in descendants(root, X, "mergeCell")
              if (bounds := cell_range(attr(node, "ref"))) is not None]
    widths, hidden_columns = {}, set()
    for column in descendants(root, X, "col"):
        start = max(0, int(numeric(attr(column, "min"))) - 1)
        stop = min(16384, int(numeric(attr(column, "max"))))
        for index in range(start, stop):
            widths[index] = max(92, min(275, numeric(attr(column, "width"), 15) * 7 + 18))
            if attr(column, "hidden") in ("1", "true"):
                hidden_columns.add(index)
    hidden_rows = {int(numeric(attr(node, "r"))) - 1 for node in descendants(data, X, "row")
                   if attr(node, "hidden") in ("1", "true")}
    cells = [coordinates(item["id"].rsplit("|", 1)[-1]) for item in items]
    ranges = merges + [table["range"] for table in tables]
    return {"title": title, "fields": items, "tables": tables, "merges": merges, "widths": widths,
            "hidden_columns": hidden_columns, "hidden_rows": hidden_rows, "date1904": date1904,
            "rows": 1 + max([0] + [row for row, _ in cells] + [bounds[2] for bounds in ranges]),
            "columns": 1 + max([0] + [col for _, col in cells] + [bounds[3] for bounds in ranges])}


def slide(archive, title, part, width, height):
    root = xml(archive, part).documentElement
    runs = text_runs(part, root, "pptx", False)
    fields = dict(zip(descendants(root, A, "t"), runs))
    links = relationships(archive, part)
    layout_path = next((path for kind, path in links.values() if kind == "slideLayout"), "")
    layout = xml(archive, layout_path).documentElement if layout_path else None
    master_path = next((path for kind, path in relationships(archive, layout_path).values()
                        if kind == "slideMaster"), "") if layout_path else ""
    master = xml(archive, master_path).documentElement if master_path else None

    def properties(shape):
        return first(shape, P, "spPr")

    def fill(node):
        solid = first(node, A, "solidFill") if node is not None else None
        return rgb(first(solid, A, "srgbClr")) if solid is not None else ""

    def position(shape):
        style = properties(shape)
        transform = first(style, A, "xfrm") if style is not None else None
        offset = first(transform, A, "off") if transform is not None else None
        extent = first(transform, A, "ext") if transform is not None else None
        if offset is not None and extent is not None:
            return [max(-200, min(200, numeric(attr(node, key)) * 100 / limit))
                    for node, key, limit in ((offset, "x", width), (offset, "y", height),
                                             (extent, "cx", width), (extent, "cy", height))]
        return None

    common = first(root, P, "cSld")
    background = ""
    for layer in (root, layout, master):
        if layer is None:
            continue
        scene = first(layer, P, "cSld")
        bg = first(scene, P, "bg") if scene is not None else None
        background = fill(first(bg, P, "bgPr")) if bg is not None else ""
        if background:
            break
    tree = first(common, P, "spTree") if common is not None else None
    elements = []
    for shape in tree.childNodes if tree is not None else []:
        if shape.nodeType != shape.ELEMENT_NODE or shape.namespaceURI != P or shape.localName not in ("sp", "pic"):
            continue
        placeholder = next(iter(descendants(shape, P, "ph")), None)
        bounds = position(shape)
        if not bounds and placeholder is not None:
            for layer in (layout, master):
                if layer is None:
                    continue
                for candidate in descendants(layer, P, "sp"):
                    ph = next(iter(descendants(candidate, P, "ph")), None)
                    if ph is not None and (attr(ph, "idx") == attr(placeholder, "idx") and attr(ph, "idx")
                                           or attr(ph, "type", "body") == attr(placeholder, "type", "body")):
                        bounds = position(candidate)
                        if bounds:
                            break
                if bounds:
                    break
        if not bounds or min(bounds[2:]) <= 0:
            continue
        prop = properties(shape)
        blip = next(iter(descendants(shape, A, "blip")), None)
        image = links.get(blip.getAttributeNS(R, "embed")) if blip is not None else None
        paragraphs = []
        for paragraph in descendants(shape, A, "p"):
            style = first(paragraph, A, "pPr")
            list_item = first(style, A, "buChar") if style is not None else None
            paragraphs.append({"align": attr(style, "algn"), "bullet": attr(list_item, "char"),
                               "runs": [fields[node] for node in descendants(paragraph, A, "t") if node in fields]})
        geometry = first(prop, A, "prstGeom") if prop is not None else None
        elements.append({"bounds": bounds, "fill": fill(prop), "ellipse": attr(geometry, "prst") == "ellipse",
                         "image": image[1] if image and image[0] == "image" else "",
                         "paragraphs": paragraphs, "width": width})
    return {"title": title, "fields": runs, "elements": elements, "background": background}


def slide_image(path, name):
    extension = name.rsplit(".", 1)[-1].lower()
    mime = {"png": "png", "jpg": "jpeg", "jpeg": "jpeg", "webp": "webp", "gif": "gif"}.get(extension)
    if not mime:
        return ""
    with ZipFile(path) as archive, archive.open(name) as stream:
        return f"data:image/{mime};base64," + base64.b64encode(bounded(stream, 5 * 1024 * 1024)).decode("ascii")
