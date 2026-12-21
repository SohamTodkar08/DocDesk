"""DocDesk application state and actions, running on Android in CPython."""
import json
import tempfile
from pathlib import Path

from documents import FORMATS, coordinates, detect, field, open_document, save_copy
from pdf_tools import annotate, inspect
from previews import spreadsheet_display
from screen import button, editor, h, page, picture, presentation, table_view, workspace


class App:
    def __init__(self, android, files):
        self.android = android
        self.recents_path = Path(files) / "python-recent.json"
        self.cache = Path(str(android.cacheDirectory()))
        try:
            self.recents = json.loads(self.recents_path.read_text("utf-8"))
        except (OSError, ValueError):
            self.recents = []
        self.document = None
        self.mark_location = None
        self.source_uri = ""
        self.pending_uri = ""
        self.message = ""
        self.mode = ""
        self.clear_session()

    def clear_session(self):
        if self.document is not None:
            self.document["path"].unlink(missing_ok=True)
        picture.cache_clear()
        self.document = None
        self.section = self.row = self.column = 0
        self.table = -1
        self.editing = self.presenting = False
        self.edits, self.marks = {}, []
        self.undo, self.redo = [], []
        self.clean, self.exported = ({}, []), ""
        self.section_text = False
        self.selected = None
        self.zoom = 1
        self.tool = ""
        self.mark_location = None
        self.pdf_image = None
        self.mode = ""

    @property
    def dirty(self):
        return (self.edits, self.marks) != self.clean

    def _temporary(self, suffix):
        with tempfile.NamedTemporaryFile(dir=self.cache, suffix=suffix, delete=False) as temp:
            return Path(temp.name)

    def external(self, uri):
        if self.dirty:
            self.pending_uri, self.mode = uri, "leave"
        else:
            self.open_uri(uri)
        return self.render()

    def open_uri(self, uri):
        self.clear_session()
        self.source_uri = uri
        name = "Document"
        temp = None
        try:
            name = str(self.android.filename(uri))
            mime = self.android.mimeType(uri)
            fmt = detect(name, str(mime) if mime else "")
            temp = self._temporary("." + fmt)
            if fmt and FORMATS[fmt][2] != "Open in another app":
                self.android.importFile(uri, str(temp))
            self.document = open_document(temp, fmt)
            self.document["name"] = name
            self.document["mime"] = FORMATS[fmt][1] if fmt else str(mime or "application/octet-stream")
            if fmt == "pdf":
                count, writable, notes = inspect(temp)
                if not count:
                    raise ValueError("This PDF contains no pages.")
                self.document.update(pages=count, annotatable=writable, notes=notes)
            self.recents = ([{"name": name, "uri": uri, "format": fmt}]
                            + [entry for entry in self.recents if entry["uri"] != uri])[:20]
            try:
                self.recents_path.write_text(json.dumps(self.recents), encoding="utf-8")
            except OSError:
                pass
        except Exception as error:
            if temp is not None:
                temp.unlink(missing_ok=True)
            self.document = None
            self.mode = "open_error"
            self.message = f"Could not open {name}. {error}"

    def remember(self):
        self.undo = (self.undo + [(self.edits.copy(), self.marks.copy())])[-40:]
        self.redo = []

    def save(self, uri):
        if self.document is None:
            return self.render()
        temp = None
        try:
            if self.android.sameDocument(self.source_uri, uri):
                raise ValueError("Choose a different file to keep the original safe.")
            fmt = self.document["format"]
            temp = self._temporary("." + fmt)
            if fmt == "pdf" and self.marks:
                annotate(self.document["path"], temp, self.marks)
            else:
                save_copy(self.document, self.edits, temp)
            self.android.exportFile(str(temp), uri)
            self.clean = (self.edits.copy(), self.marks.copy())
            self.exported = uri
            self.message = "Copy saved."
        except Exception as error:
            self.message = f"Copy could not be saved. {error}"
        finally:
            if temp is not None:
                temp.unlink(missing_ok=True)
        return self.render()

    def get_section(self):
        if self.document is None or not self.document["sections"]:
            return {}
        return self.document["sections"][self.section]

    def find_field(self, id_):
        section = self.get_section()
        found = next((item for item in section.get("fields", []) if item["id"] == id_), None)
        if found is None and self.document["format"] == "csv":
            row, col = coordinates(id_)
            if row < 1048576 and col < 16384:
                return field(id_, "")
        return found

    def dispatch(self, action, payload):
        self.message = ""
        try:
            self.perform(action, json.loads(payload))
            return self.render()
        except Exception as error:
            self.message = str(error)
            return self.render()

    def perform(self, action, data):
        if action == "pick":
            self.android.pick()
            return
        if action == "recent":
            self.external(self.recents[int(data["index"])]["uri"])
            return
        if action == "formats":
            self.mode = "formats"
            return
        if action == "back":
            if self.mode:
                self.mode = ""
                self.pending_uri = ""
            elif self.section_text or self.presenting:
                self.section_text = self.presenting = False
            elif self.dirty:
                self.mode = "leave"
            elif self.document:
                self.clear_session()
            else:
                self.android.exit()
            return
        if action == "cancel":
            self.mode = ""
            self.selected = None
            self.pending_uri = ""
            return
        if action == "outside":
            mime = self.document["mime"] if self.document else str(self.android.mimeType(self.source_uri) or "*/*")
            self.android.openOutside(self.source_uri, mime, False)
            return
        if action == "leave":
            uri, self.pending_uri = self.pending_uri, ""
            if uri:
                self.open_uri(uri)
            else:
                self.clear_session()
            return
        if self.document is None:
            return

        fmt = self.document["format"]
        if action == "edit":
            self.editing = not self.editing
            self.tool = ""
        elif action in ("cell", "run"):
            self.selected = self.find_field(data["id"])
            if self.selected is not None:
                self.mode = "editor" if self.editing and self.selected["editable"] else "detail"
        elif action == "apply":
            if "value" not in data:
                raise ValueError("The editor could not read your text. Reopen the editor and try again.")
            id_ = data.get("id") or (self.selected["id"] if self.selected else "text")
            original = self.find_field(id_)
            if not self.editing or original is None or not original["editable"]:
                raise ValueError("This content is read-only.")
            value = data.get("value", "")
            if fmt in ("docx", "pptx") and any(ch in value for ch in "\r\n\t"):
                raise ValueError("Enter a single line of text.")
            change = {"value": value, "kind": data.get("kind", original.get("kind", "text"))}
            if fmt == "docx":
                change.update({key: key in data for key in ("bold", "italic", "underline")})
            if fmt == "xlsx":
                self.validate_cell(change)
            before = {key: original.get(key, "text" if key == "kind" else None) for key in change}
            previous = self.edits.get(original["id"], before)
            if change != previous:
                self.remember()
                if change == before:
                    self.edits.pop(original["id"], None)
                else:
                    self.edits[original["id"]] = change
            self.mode = ""
        elif action == "undo" and self.undo:
            self.redo.append((self.edits, self.marks))
            self.edits, self.marks = self.undo.pop()
        elif action == "redo" and self.redo:
            self.undo.append((self.edits, self.marks))
            self.edits, self.marks = self.redo.pop()
        elif action == "section":
            count = self.document.get("pages") if fmt == "pdf" else len(self.document["sections"])
            self.section = min(count - 1, max(0, int(data["index"])))
            self.row, self.column, self.table = 0, 0, -1
            self.mark_location = None
        elif action == "table":
            self.row, self.column, self.table = 0, 0, int(data["index"])
        elif action == "rows":
            self.row = max(0, int(data["index"]))
        elif action == "columns":
            self.column = max(0, int(data["index"]))
        elif action == "slide_text":
            self.section_text = not self.section_text
        elif action == "present":
            self.presenting = not self.presenting
        elif action == "save":
            self.mode = "confirm_save"
        elif action == "create":
            self.mode = ""
            name = Path(self.document["name"]).stem + " copy." + fmt
            self.android.createCopy(name, self.document["mime"])
        elif action == "share":
            if self.dirty:
                raise ValueError("Save a copy to share your latest changes.")
            self.android.openOutside(self.exported or self.source_uri, self.document["mime"], True)
        elif action == "zoom":
            self.zoom = max(1, min(3, float(data["zoom"])))
        elif action == "tool":
            self.tool, self.mark_location = data["name"], None
        elif action == "position" and self.editing and self.document.get("annotatable"):
            self.add_position(float(data["x"]), float(data["y"]))
        elif action == "highlight_center" and self.editing and self.document.get("annotatable"):
            self.remember()
            self.marks.append({"page": self.section, "rect": [.2, .47, .8, .53]})
            self.mark_location = None
        elif action == "note" and self.mark_location is not None:
            value = data.get("text", "").strip()
            if value:
                x, y = self.mark_location
                self.remember()
                self.marks.append({"page": self.section, "rect": [x, y, x, y], "note": value})
            self.mark_location, self.mode = None, ""

    @staticmethod
    def validate_cell(change):
        from math import isfinite
        kind, value = change["kind"], change["value"]
        if kind == "formula" and (not value.startswith("=") or len(value) < 2 or any(c in value for c in "\r\n[")):
            raise ValueError("Enter a local formula such as =SUM(A1:A3).")
        if kind == "number":
            try:
                valid = isfinite(float(value))
            except ValueError:
                valid = False
            if not valid:
                raise ValueError("Enter a valid number.")
        if kind == "boolean" and value not in ("0", "1"):
            raise ValueError("Enter 1 for true or 0 for false.")

    def add_position(self, x, y):
        x, y = min(1, max(0, x)), min(1, max(0, y))
        if self.tool == "note":
            self.mark_location = (x, y)
            self.mode = "note"
        elif self.tool == "highlight":
            if self.mark_location is None:
                self.mark_location = (x, y)
            else:
                start_x, start_y = self.mark_location
                self.mark_location = None
                if min(abs(x - start_x), abs(y - start_y)) > .003:
                    self.remember()
                    self.marks.append({"page": self.section, "rect": [
                        min(x, start_x), min(y, start_y), max(x, start_x), max(y, start_y)]})

    def render(self):
        if self.mode == "formats":
            formats = "".join(f"<p><strong>{h(name)} (.{ext})</strong><br>{h(status)}</p>"
                              for ext, (name, _, status) in FORMATS.items())
            return page("Supported formats", "DocDesk", formats, message=self.message)
        if self.mode == "leave":
            return page("Leave with unsaved changes?", "DocDesk", "<p>Save a copy to keep your changes.</p>" +
                        "<div class='bar'>" + button("Discard and leave", "leave") +
                        button("Keep working", "cancel", primary=True) + "</div>", message=self.message)
        if self.document is None:
            if self.mode == "open_error":
                return page("File unavailable", "DocDesk", "<div class='bar'>" + button("Pick a file again", "pick") +
                            button("Open in another app", "outside") + "</div>", message=self.message)
            items = "".join(button(f"{entry['name']} · {entry['format'].upper() or 'File'}", "recent", {"index": i})
                            for i, entry in enumerate(self.recents))
            return page("DocDesk", "Python for Android", "<section class='hero'><h1>Your documents</h1>"
                        "<p>Open, edit and share documents on this device.</p>" + button("Open file", "pick", primary=True) +
                        "</section><h2>Recent files</h2>" + (f"<nav class='recent'>{items}</nav>" if items else
                        "<p>Files you open will appear here.</p>") + "<p>" + button("Supported formats", "formats") +
                        "</p>", back=False, message=self.message)
        fmt = self.document["format"]
        name = self.document["name"]
        label = FORMATS.get(fmt, ("File", "", "Open in another app"))
        if label[2] == "Open in another app":
            return page(name, label[0], "<p>Open this format in another app.</p>" + button("Open in another app", "outside"))
        if self.mode == "confirm_save":
            return page(name, "Save a copy", "<p>Choose a name and location. DocDesk keeps the original file.</p>"
                        + "<div class='bar'>" + button("Choose location", "create", primary=True)
                        + button("Cancel", "cancel") + "</div>", message=self.message)
        if self.mode == "editor" and self.selected is not None:
            return page(name, label[0], editor(self.selected, self.edits.get(self.selected["id"]), fmt), message=self.message)
        if self.mode == "detail" and self.selected is not None:
            item = self.selected
            change = self.edits.get(item["id"])
            display = spreadsheet_display(item, change, self.get_section().get("date1904", False)) if fmt == "xlsx" else (change or item)["value"]
            details = f"<p class='plain'>{h(display)}</p>"
            if (change or item).get("kind") == "formula":
                details += f"<p><strong>Formula</strong><br>{h((change or item)['value'])}</p>"
                if change is None and item.get("cached") is not None:
                    details += "<p>Result last saved by Excel.</p>"
            return page("Cell " + item["id"].rsplit("|", 1)[-1], name, f"<section class='panel'>{details}</section>"
                        + "<p>" + button("Done", "cancel") + "</p>", message=self.message)
        if self.mode == "note":
            tools = "<button type='submit' class='primary'>Add note</button>" + button("Cancel", "cancel")
            content = "<section class='panel'><label>Note<textarea name='text' required></textarea></label></section>"
            return page(name, "PDF note", workspace(tools, content, "note"), message=self.message)

        sections = self.document["sections"]
        editable = self.document.get("annotatable") or fmt == "csv" or any(
            item["editable"] for section in sections for item in section["fields"])
        actions = []
        if editable:
            actions.append(button("Done" if self.editing else "Annotate" if fmt == "pdf" else "Edit",
                                  "edit", primary=self.editing))
        if self.dirty:
            actions.append(button("Save", "save", primary=True))
        actions.extend((button("Save a copy", "save"), button("Share", "share")))
        if self.undo or self.redo:
            actions.extend((button("Undo", "undo", disabled=not self.undo), button("Redo", "redo", disabled=not self.redo)))
        if fmt == "pptx":
            actions.extend((button("Edit slide text" if self.editing else "Read slide text", "slide_text"),
                            button("Present", "present")))
        elif fmt == "pdf" and self.editing:
            actions.extend((button("Highlight", "tool", {"name": "highlight"}, primary=self.tool == "highlight"),
                            button("Add note", "tool", {"name": "note"}, primary=self.tool == "note")))
            if self.tool == "note":
                actions.append(button("Note at center", "position", {"x": .5, "y": .5}))
            elif self.tool == "highlight":
                actions.append(button("Highlight center", "highlight_center"))
        tools = "".join(actions)
        section = self.get_section()
        if fmt == "pdf":
            content = self.pdf()
        elif fmt in ("xlsx", "csv"):
            tabs = ("<nav class='tabs' aria-label='Worksheets'>" + "".join(
                button(item["title"], "section", {"index": i}, primary=self.section == i)
                for i, item in enumerate(sections)) + "</nav>") if len(sections) > 1 else ""
            content = tabs + table_view(self, section)
        elif fmt == "pptx":
            content = presentation(self, sections, section)
            if self.section_text:
                content += self.runs(section)
        elif fmt in ("txt", "md"):
            item = section["fields"][0]
            value = self.edits.get("text", item)["value"]
            if self.editing:
                content = editor(item, self.edits.get("text"), fmt, tools)
            elif fmt == "md":
                from markdown_it import MarkdownIt
                content = "<article class='paper'>" + MarkdownIt("commonmark", {"html": False}).render(value) + "</article>"
            else:
                content = f"<article class='paper plain'>{h(value)}</article>"
        else:
            content = self.runs(section)
        description = "Unsaved changes" if self.dirty else label[2] if editable else "View only"
        if not (fmt in ("txt", "md") and self.editing) and not self.presenting:
            content = workspace(tools, content)
        return page(name, f"{label[0]} · {description}", content, message=self.message)

    def runs(self, section):
        all_fields = section.get("fields", [])
        start = min(self.row, max(0, len(all_fields) - 1))
        fields = all_fields[start:start + 500]
        groups = []
        current_group = None
        for item in fields:
            value = self.edits.get(item["id"], item)
            if item["group"] != current_group or self.editing:
                groups.append([])
                current_group = item["group"]
            rendered = h(value["value"])
            for key, tag in (("bold", "strong"), ("italic", "em"), ("underline", "u")):
                if value.get(key):
                    rendered = f"<{tag}>{rendered}</{tag}>"
            groups[-1].append(button(value["value"] or "Empty text", "run", {"id": item["id"]})
                              if self.editing and item["editable"] else rendered)
        nav = ""
        if len(all_fields) > 500:
            nav = "<nav class='bar'>" + button("Earlier text", "rows", {"index": max(0, start - 500)}, disabled=start == 0) +                 button("More text", "rows", {"index": start + 500}, disabled=start + 500 >= len(all_fields)) + "</nav>"
        return nav + "<article class='paper'>" + ("".join("<p>" + "".join(group) + "</p>" for group in groups)
                                                if groups else "<p>No readable text.</p>") + "</article>"

    def pdf(self):
        count = self.document["pages"]
        index = self.section
        nav = "<nav class='bar' aria-label='PDF controls'>" + button("Previous", "section", {"index": index-1}, disabled=index == 0) +             f"<span>{index + 1} / {count}</span>" + button("Next", "section", {"index": index+1}, disabled=index == count-1) +             button("Zoom out", "zoom", {"zoom": self.zoom-.5}, disabled=self.zoom == 1) +             button("Zoom in", "zoom", {"zoom": self.zoom+.5}, disabled=self.zoom == 3) + "</nav>"
        if self.editing and self.tool:
            hint = ("Choose where to place the note." if self.tool == "note" else
                    "Choose the opposite corner." if self.mark_location else "Choose the first corner.")
            nav += f"<p>{hint}</p>"
        key = (index, self.zoom)
        if self.pdf_image is None or self.pdf_image[0] != key:
            try:
                image = str(self.android.renderPdf(str(self.document["path"]), index, int(950 * self.zoom)))
                self.pdf_image = key, image
            except Exception:
                return nav + "<p>This page could not be rendered.</p>"
        overlay = []
        notes = list(self.document["notes"].get(index, []))
        for mark in self.marks:
            if mark["page"] != index:
                continue
            x1, y1, x2, y2 = mark["rect"]
            style = f"left:{x1*100:g}%;top:{y1*100:g}%;"
            if mark.get("note"):
                overlay.append(f"<span class='note' style='{style}'>Note</span>")
                notes.append(mark["note"])
            else:
                overlay.append(f"<span class='mark' style='{style}width:{(x2-x1)*100:g}%;height:{(y2-y1)*100:g}%'></span>")
        comments = ("<details><summary>Page notes</summary>" + "".join(f"<p>{h(note)}</p>" for note in notes) + "</details>") if notes else ""
        mark_mode = " data-mark" if self.editing and self.tool else ""
        return nav + comments + (f"<div class='pdf-scroll'><div class='pdf-page' style='width:{100*self.zoom:g}%'"
                                 f"{mark_mode}><img src='{self.pdf_image[1]}' alt='PDF page {index+1}'>"
                                 + "".join(overlay) + "</div></div>")
