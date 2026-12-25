package com.docdesk

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val CanvasBackground = Color(0xff18191c)

@Composable
internal fun PresentationScreen(doc: DeskDocument, state: DeskState) {
    val deck = requireNotNull(doc.office?.presentation)
    val selected = state.slideIndex.coerceIn(deck.slides.indices)
    val section = doc.sections[selected]
    val edits = state.changes.edits
    val thumbnails = rememberLazyListState()
    var presenting by rememberSaveable { mutableStateOf(false) }
    var showText by rememberSaveable { mutableStateOf(false) }
    var field by remember { mutableStateOf<Field?>(null) }

    fun select(index: Int) { state.slideIndex = index.coerceIn(deck.slides.indices) }
    if (landscape()) {
        SlideStage(deck, selected, doc.source, edits, Modifier.fillMaxSize(), ::select, state)
        return
    }
    LaunchedEffect(state.editing) { if (state.editing) showText = true }
    LaunchedEffect(selected) {
        if (thumbnails.layoutInfo.visibleItemsInfo.none { it.index == selected }) {
            thumbnails.scrollToItem(selected)
        }
    }

    Column(Modifier.fillMaxSize()) {
        SlideStage(deck, selected, doc.source, edits, Modifier.weight(1f).fillMaxWidth(), ::select, state)
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth()) {
                SlideNavigation(selected, deck.slides.size, ::select)
                HorizontalDivider()
                LazyRow(
                    state = thumbnails, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(deck.slides.size) { index ->
                        val highlighted = index == selected
                        val shape = RoundedCornerShape(8.dp)
                        val color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        Column(
                            Modifier.width(94.dp).clip(shape).border(if (highlighted) 2.dp else 1.dp, color, shape)
                                .selectable(highlighted, role = Role.Tab, onClick = { select(index) }).padding(5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            SlideCanvas(deck, index, doc.source, edits, Modifier.fillMaxWidth()
                                .aspectRatio(deck.aspectRatio).clearAndSetSemantics {}, thumbnail = true)
                            Text("Slide ${index + 1}", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { showText = true }) {
                        Text(if (state.editing) "Edit slide text" else "Read slide text")
                    }
                    Button(onClick = { presenting = true }, modifier = Modifier.padding(end = 4.dp)) { Text("Present") }
                }
            }
        }
    }
    if (presenting) Dialog(onDismissRequest = { presenting = false },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = CanvasBackground, contentColor = Color.White) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                TextButton(onClick = { presenting = false },
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text("Exit presentation") }
                SlideStage(deck, selected, doc.source, edits, Modifier.weight(1f).fillMaxWidth(), ::select, state)
                SlideNavigation(selected, deck.slides.size, ::select, dark = true)
            }
        }
    }
    if (showText && field == null) AlertDialog(
        onDismissRequest = { showText = false }, title = { Text("Slide ${selected + 1} text") },
        text = {
            if (section.fields.isEmpty()) Text("This slide contains no readable text.")
            else LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(section.fields, key = Field::id) { item ->
                    val value = edits[item.id]?.value ?: item.text
                    if (state.editing && item.editable) OutlinedCard(
                        onClick = { field = item }, modifier = Modifier.fillMaxWidth()
                    ) { Text(value.ifBlank { "Empty text" }, Modifier.padding(12.dp)) }
                    else Text(value)
                }
            }
        },
        confirmButton = { TextButton(onClick = { showText = false }) { Text("Done") } }
    )
    field?.let { Editor(it, state, close = { field = null }) }
}

@Composable
private fun SlideNavigation(index: Int, count: Int, select: (Int) -> Unit, dark: Boolean = false) {
    val colors = if (dark) ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = Color.Gray)
        else ButtonDefaults.textButtonColors()
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { select(index - 1) }, enabled = index > 0, colors = colors,
            modifier = Modifier.weight(1f)) { Text("Previous", textAlign = TextAlign.Center) }
        Text("${index + 1} / $count", textAlign = TextAlign.Center, modifier = Modifier.weight(.85f),
            style = MaterialTheme.typography.labelLarge)
        TextButton(onClick = { select(index + 1) }, enabled = index + 1 < count, colors = colors,
            modifier = Modifier.weight(1f)) { Text("Next") }
    }
}

@Composable
private fun SlideStage(
    deck: Presentation, index: Int, source: File, edits: Map<String, Edit>, modifier: Modifier, select: (Int) -> Unit, state: DeskState
) {
    ReadingSurface(modifier.background(CanvasBackground), index,
        turn = { direction, _ -> select(index + direction) }, state = state) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val width = minOf(maxWidth, maxHeight * deck.aspectRatio)
            SlideCanvas(deck, index, source, edits, Modifier.size(width, width / deck.aspectRatio))
        }
    }
}

@Composable
private fun SlideCanvas(
    deck: Presentation, index: Int, source: File, edits: Map<String, Edit>, modifier: Modifier, thumbnail: Boolean = false
) {
    val slide = deck.slides[index]
    BoxWithConstraints(modifier.background(slide.background?.let { Color(it) } ?: Color.White).clipToBounds()) {
        val density = LocalDensity.current
        val width = maxWidth
        val height = maxHeight
        for ((elementIndex, element) in slide.elements.withIndex()) {
            val bounds = element.bounds
            val left = (bounds.x.toDouble() / deck.width).toFloat()
            val top = (bounds.y.toDouble() / deck.height).toFloat()
            val boxWidth = (bounds.width.toDouble() / deck.width).toFloat()
            val boxHeight = (bounds.height.toDouble() / deck.height).toFloat()
            if (left >= 1f || top >= 1f || left + boxWidth <= 0f || top + boxHeight <= 0f) continue
            key(index, elementIndex) {
                val shape = if (element.ellipse) CircleShape else RectangleShape
                Box(Modifier.absoluteOffset(width * left, height * top)
                    .size(width * boxWidth.coerceAtMost(2f), height * boxHeight.coerceAtMost(2f))
                    .clip(shape)
                    .then(element.fill?.let { Modifier.background(Color(it), shape) } ?: Modifier)
                    .then(element.outline?.let { Modifier.border(1.dp, Color(it), shape) } ?: Modifier)) {
                    if (element.image != null) SlidePicture(source, element.image, thumbnail)
                    val inset = width * (element.textInset.toDouble() / deck.width).toFloat()
                    Column(Modifier.fillMaxSize().padding(horizontal = inset)) {
                        for (paragraph in element.paragraphs) {
                            val text = buildAnnotatedString {
                                paragraph.bullet?.let { append("$it ") }
                                paragraph.runs.forEach { run ->
                                    val field = run.field
                                    val size = with(density) { (width * (run.points * 12700f / deck.width)).toSp() }
                                    withStyle(SpanStyle(fontSize = size, color = run.color?.let { Color(it) } ?: Color.Unspecified,
                                        fontWeight = if (field.bold) FontWeight.Bold else FontWeight.Normal,
                                        fontStyle = if (field.italic) FontStyle.Italic else FontStyle.Normal)) {
                                        append(edits[field.id]?.value ?: field.text)
                                    }
                                }
                            }
                            Text(text, Modifier.fillMaxWidth(), color = Color(0xff151515),
                                fontSize = with(density) { (width * (254000f / deck.width)).toSp() }.value.coerceAtLeast(.5f).sp,
                                textAlign = when (paragraph.alignment) {
                                    "ctr" -> TextAlign.Center
                                    "r" -> TextAlign.Right
                                    else -> TextAlign.Left
                                },
                                style = androidx.compose.ui.text.TextStyle.Default)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SlidePicture(source: File, path: String, thumbnail: Boolean) {
    val bitmap by produceState<android.graphics.Bitmap?>(null, source, path, thumbnail) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching {
                ZipFile(source).use { zip ->
                    val entry = zip.getEntry(path) ?: return@use null
                    val bytes = zip.getInputStream(entry).use { it.readBounded(12 * 1024 * 1024) }
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    if (options.outWidth <= 0 || options.outHeight <= 0) return@use null
                    val limit = if (thumbnail) 280 else 1600
                    options.inSampleSize = 1
                    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > limit) {
                        options.inSampleSize *= 2
                    }
                    options.inJustDecodeBounds = false
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                }
            }.getOrNull()
        }
    }
    bitmap?.let {
        Image(it.asImageBitmap(), if (thumbnail) null else "Slide image", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
    }
}
