package com.docdesk

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File
import java.io.IOException
import java.util.zip.ZipException
import javax.xml.parsers.ParserConfigurationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

data class Recent(val name: String, val uri: Uri, val format: Format)
data class Session(
    val recent: Recent, val doc: DeskDocument, val pages: Int, val annotatable: Boolean,
    val pdfNotes: Map<Int, List<String>> = emptyMap()
)
data class Changes(val edits: Map<String, Edit> = emptyMap(), val marks: List<Mark> = emptyList())

class DeskState(private val app: Application) : AndroidViewModel(app) {
    private val resolver = app.contentResolver
    private val prefs = app.getSharedPreferences("recent-files", 0)
    var recent by mutableStateOf(loadRecents())
        private set
    var session by mutableStateOf<Session?>(null)
        private set
    var failed by mutableStateOf<Recent?>(null)
        private set
    var external by mutableStateOf<Uri?>(null)
    var busy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var noticeVersion by mutableStateOf(0)
        private set

    fun notify(text: String) {
        message = text
        noticeVersion++
    }

    var editing by mutableStateOf(false)
    var slideIndex by mutableStateOf(0)
    var readerCommand by mutableIntStateOf(0)
    var readerCommandDirection by mutableIntStateOf(0)
    fun commandReader(direction: Int) { readerCommandDirection = direction; readerCommand++ }
    var changes by mutableStateOf(Changes())
        private set
    private var saved by mutableStateOf(Changes())
    private var undo by mutableStateOf<List<Changes>>(emptyList())
    private var redo by mutableStateOf<List<Changes>>(emptyList())
    var exported by mutableStateOf<Uri?>(null)
        private set
    val dirty get() = changes != saved
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    init { PDFBoxResourceLoader.init(app) }

    fun open(uri: Uri, persist: Boolean = false) {
        if (busy != null) return
        if (persist) try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) { }
        close()
        busy = "Opening file…"
        viewModelScope.launch {
            var details: Recent? = null
            var local: File? = null
            try {
                val result = withContext(Dispatchers.IO) {
                    val mime = resolver.getType(uri)
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Document"
                    val info = Recent(name, uri, Format.detect(name, mime))
                    details = info
                    val file = File.createTempFile("document-", ".cache", app.cacheDir)
                    local = file
                    if (info.format.capability != "Unsupported") {
                        val input = resolver.openInputStream(uri) ?: throw IOException("File unavailable.")
                        input.use { stream ->
                            file.outputStream().use { out ->
                                val buffer = ByteArray(64 * 1024)
                                var size = 0L
                                while (true) {
                                    val read = stream.read(buffer)
                                    if (read < 0) break
                                    size += read
                                    require(size <= 128L * 1024 * 1024) { "Files larger than 128 MB need another app." }
                                    out.write(buffer, 0, read)
                                }
                            }
                        }
                    }
                    val doc = Documents.open(info.format, file)
                    val pages = if (info.format == Format.PDF) Pdf.count(file) else 0
                    val pdfInfo = if (pages > 0) runCatching {
                        PDDocument.load(file).use { pdf ->
                            val editable = !pdf.isEncrypted && pdf.signatureDictionaries.isEmpty() &&
                                pdf.currentAccessPermission.canModifyAnnotations()
                            val notes = pdf.pages.withIndex().mapNotNull { (index, page) ->
                                val comments = page.annotations.filter { it.subtype in listOf("Text", "FreeText") }
                                    .mapNotNull { it.contents?.takeIf(String::isNotBlank) }
                                if (comments.isEmpty()) null else index to comments
                            }.toMap()
                            editable to notes
                        }
                    }.getOrNull() else null
                    Session(info, doc, pages, pdfInfo?.first == true, pdfInfo?.second.orEmpty())
                }
                session = result
                recent = (listOf(result.recent) + recent.filter { it.uri != uri }).take(20)
                prefs.edit().putString("entries", JSONArray().apply {
                    recent.forEach { put(JSONArray().put(it.name).put(it.uri.toString()).put(it.format.name)) }
                }.toString()).apply()
            } catch (cancelled: CancellationException) {
                local?.delete()
                throw cancelled
            } catch (error: Exception) {
                local?.delete()
                failed = details ?: Recent("Document", uri, Format.OTHER)
                notify(error.userMessage())
            } finally {
                busy = null
            }
        }
    }

    fun close() {
        session?.doc?.source?.delete()
        session = null
        failed = null
        editing = false
        slideIndex = 0
        changes = Changes()
        saved = Changes()
        undo = emptyList()
        redo = emptyList()
        exported = null
        message = null
    }

    fun edit(field: Field, edit: Edit) {
        if (!field.editable) return
        val newEdits = if (edit.copy(formattingChanged = false) == field.asEdit()) changes.edits - field.id
        else changes.edits + (field.id to edit)
        record(changes.copy(edits = newEdits))
    }

    fun mark(mark: Mark) = record(changes.copy(marks = changes.marks + mark))

    private fun record(next: Changes) {
        if (next == changes) return
        undo = (undo + changes).takeLast(40)
        redo = emptyList()
        changes = next
    }

    fun undo() {
        val previous = undo.lastOrNull() ?: return
        redo = redo + changes
        changes = previous
        undo = undo.dropLast(1)
    }

    fun redo() {
        val next = redo.lastOrNull() ?: return
        undo = undo + changes
        changes = next
        redo = redo.dropLast(1)
    }

    fun saveCopy(uri: Uri) {
        val current = session ?: return
        if (busy != null) return
        if (uri == current.recent.uri || sameDocument(uri, current.recent.uri)) {
            notify("Choose a different name to keep the original file safe.")
            return
        }
        val snapshot = changes
        busy = "Checking and saving copy…"
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val temporary = File.createTempFile("export-", ".cache", app.cacheDir)
                    try {
                        if (snapshot == Changes()) current.doc.source.copyTo(temporary, overwrite = true)
                        else if (current.doc.format == Format.PDF) Pdf.save(current.doc.source, snapshot.marks, temporary)
                        else Documents.save(current.doc, snapshot.edits, temporary)
                        val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("The destination is unavailable.")
                        output.use { target -> temporary.inputStream().use { it.copyTo(target) } }
                    } finally { temporary.delete() }
                }
                saved = snapshot
                exported = uri
                notify("Copy saved.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                notify("Copy could not be saved. ${error.userMessage()}")
            } finally { busy = null }
        }
    }

    private fun sameDocument(a: Uri, b: Uri): Boolean = a.authority == b.authority && runCatching {
        android.provider.DocumentsContract.getDocumentId(a) == android.provider.DocumentsContract.getDocumentId(b)
    }.getOrDefault(false)

    private fun loadRecents(): List<Recent> = runCatching {
        val entries = JSONArray(prefs.getString("entries", "[]"))
        List(entries.length()) { i ->
            val row = entries.getJSONArray(i)
            Recent(row.getString(0), Uri.parse(row.getString(1)), Format.valueOf(row.getString(2)))
        }
    }.getOrDefault(emptyList())
}

private fun Exception.userMessage(): String = when (this) {
    is ZipException -> "This file may be damaged or password-protected. Try an unprotected copy or open it in another app."
    is SecurityException -> "DocDesk could not access the file. Pick it again or try an unprotected copy."
    is org.xml.sax.SAXException, is ParserConfigurationException -> "The document could not be read. Try another copy."
    is java.nio.charset.CharacterCodingException -> "This text file is not UTF-8. Convert it to UTF-8 and try again."
    is IllegalArgumentException, is IllegalStateException -> message ?: "This document uses a feature DocDesk cannot read."
    else -> "Check that the file is available and try again."
}
