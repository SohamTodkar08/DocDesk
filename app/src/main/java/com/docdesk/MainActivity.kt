@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.docdesk

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val desk: DeskState by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        setContent {
            val preferences = remember { getSharedPreferences("appearance", MODE_PRIVATE) }
            var themeMode by remember { mutableStateOf(preferences.getString("theme", "system") ?: "system") }
            val useDarkTheme = when (themeMode) {
                "dark" -> true
                "light" -> false
                else -> isSystemInDarkTheme()
            }
            val colors = if (useDarkTheme) darkColorScheme(
                primary = Color(0xffa2dfc5), background = Color(0xff111b19), surface = Color(0xff162320)
            ) else lightColorScheme(
                primary = Color(0xff145e4c), primaryContainer = Color(0xffd1eddf),
                onPrimaryContainer = Color(0xff113d31), secondaryContainer = Color(0xffffe4b5),
                background = Color(0xfff6f8f3), surface = Color(0xfffcfdf8), surfaceVariant = Color(0xffe6ede6)
            )
            MaterialTheme(colorScheme = colors) {
                Desk(desk, themeMode) { mode ->
                    themeMode = mode
                    preferences.edit().putString("theme", mode).apply()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    @Suppress("DEPRECATION")
    private fun receive(intent: Intent) {
        desk.external = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            else -> null
        }?.takeIf { it.scheme == "content" }
    }
}

@Composable
private fun Desk(state: DeskState, themeMode: String, setThemeMode: (String) -> Unit) {
    val context = LocalContext.current
    val current = state.session
    val fullscreen = landscape() && current != null && current.doc.format.capability != "Unsupported"
    DisposableEffect(fullscreen, context) {
        val window = (context as ComponentActivity).window
        val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        val bars = androidx.core.view.WindowInsetsCompat.Type.systemBars()
        val previous = controller.systemBarsBehavior
        if (fullscreen) {
            controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(bars)
        }
        onDispose {
            if (fullscreen) {
                controller.show(bars)
                controller.systemBarsBehavior = previous
            }
        }
    }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var export by remember { mutableStateOf(false) }
    var formats by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { state.open(it, persist = true) }
    }
    val documentMimeTypes = remember { arrayOf(
        "application/pdf", "text/plain", "text/markdown", "text/csv",
        "application/msword", "application/vnd.ms-excel", "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.oasis.opendocument.presentation"
    ) }
    val copier = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) result.data?.data?.let(state::saveCopy)
    }
    fun leave(action: () -> Unit) {
        if (state.dirty) pending = action else action()
    }
    fun outside(recent: Recent, share: Boolean) {
        val uri = if (share) state.exported ?: recent.uri else recent.uri
        val intent = Intent(if (share) Intent.ACTION_SEND else Intent.ACTION_VIEW).apply {
            if (share) {
                type = recent.format.mime
                putExtra(Intent.EXTRA_STREAM, uri)
            } else setDataAndType(uri, recent.format.mime)
            clipData = ClipData.newRawUri(recent.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (!share) {
                val external = context.packageManager.queryIntentActivities(this, 0)
                    .firstOrNull { it.activityInfo.packageName != context.packageName }
                external?.let { setClassName(it.activityInfo.packageName, it.activityInfo.name) }
            }
        }
        if (!share && intent.component == null) {
            state.notify("No other app is available for this file.")
            return
        }
        try { context.startActivity(if (share) Intent.createChooser(intent, "Share file") else intent) }
        catch (_: Exception) { state.notify("The file could not be opened in another app.") }
    }
    LaunchedEffect(state.busy, state.external) {
        val uri = state.external
        if (uri != null && state.busy == null) {
            state.external = null
            leave { state.open(uri) }
        }
    }
    LaunchedEffect(state.noticeVersion) { state.message?.let { snack.showSnackbar(it) } }
    BackHandler(current != null || state.failed != null || state.busy != null) {
        if (state.busy == null) leave(state::close)
    }
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = {
        if (!fullscreen) TopAppBar(
            title = {
                Column {
                    Text(current?.recent?.name ?: "DocDesk", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (current?.doc?.format == Format.SLIDES) {
                        Text(if (state.dirty) "Unsaved changes" else "Slide preview",
                            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            },
            navigationIcon = {
                if (current != null || state.failed != null) IconButton(
                    onClick = { leave(state::close) }, enabled = state.busy == null
                ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to recent files") }
            },
            actions = {
                ThemeSelector(themeMode, setThemeMode)
                if (current == null) IconButton(onClick = { formats = true }) { Icon(Icons.Default.Info, "Supported formats") }
                if (current != null) DocumentOverflow(current, state, { export = true }, {
                    if (state.dirty) state.notify("Save a copy to share your latest changes.")
                    else outside(current.recent, true)
                })
            })
    }) { inset ->
        Column(Modifier.fillMaxSize().padding(if (fullscreen) PaddingValues(0.dp) else inset).imePadding()) {
            val busy = state.busy
            val failed = state.failed
            if (busy != null) {
                Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(16.dp))
                    Text(busy)
                }
            } else if (current == null && failed == null) {
                Home(state.recent, { picker.launch(documentMimeTypes) }, { state.open(it) })
            } else if (current == null && failed != null) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(failed.name, style = MaterialTheme.typography.headlineSmall)
                    Text(state.message ?: "This file could not be opened.")
                    Button(onClick = { picker.launch(documentMimeTypes) }) { Text("Pick a file again") }
                    OutlinedButton(onClick = { outside(failed, false) }) { Text("Open in another app") }
                }
            } else if (current != null) key(current) {
                val format = current.doc.format
                if (!fullscreen && format != Format.SLIDES) Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp)) {
                    val capability = if (format == Format.PDF && !current.annotatable) "Viewable"
                        else if (format.capability == "Editable" && format != Format.CSV &&
                            current.doc.sections.none { it.fields.any(Field::editable) }) "Viewable"
                        else format.capability
                    Text(capability + if (state.dirty) " · Unsaved changes" else "", fontWeight = FontWeight.Bold)
                    Text(format.description, style = MaterialTheme.typography.bodySmall)
                }
                if (format.capability == "Unsupported") {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { outside(current.recent, false) }) { Text("Open in another app") }
                        OutlinedButton(onClick = { picker.launch(documentMimeTypes) }) { Text("Choose another file") }
                    }
                } else {
                    if (!fullscreen) HorizontalDivider()
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (format) {
                            Format.SLIDES -> PresentationScreen(current.doc, state)
                            Format.PDF -> PdfReader(current, state)
                            Format.SHEET -> ExcelReader(current.doc, state)
                            Format.CSV -> SheetReader(current.doc, state)
                            Format.TXT, Format.MD -> TextReader(current.doc, state)
                            else -> OfficeReader(current.doc, state)
                        }
                        if (fullscreen) Row(Modifier.align(Alignment.TopEnd)) {
                            ThemeSelector(themeMode, setThemeMode)
                            DocumentOverflow(current, state, { export = true }, {
                                if (state.dirty) state.notify("Save a copy to share your latest changes.")
                                else outside(current.recent, true)
                            })
                        }
                    }
                }
            }
        }
    }
    pending?.let { action ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text("Leave with unsaved changes?") },
            text = { Text("Stay here to save your changes, or discard them and leave.") },
            confirmButton = { TextButton(onClick = { pending = null; action() }) { Text("Discard and leave") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Keep working") } })
    }
    if (export && current != null) AlertDialog(onDismissRequest = { export = false },
        title = { Text("Save a copy") },
        text = { Text(when (current.doc.format) {
            Format.WORD, Format.SHEET, Format.SLIDES -> "DocDesk keeps the original. Open the copy in Office to check layouts, charts and formula results."
            Format.PDF -> "DocDesk keeps the original. The copy includes your PDF annotations."
            else -> "Choose a name and location for the copy. DocDesk keeps the original."
        }) },
        confirmButton = { TextButton(onClick = {
            export = false
            val name = current.recent.name
            copier.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = current.doc.format.mime
                putExtra(Intent.EXTRA_TITLE, name.substringBeforeLast('.', name) + " copy.${current.doc.format.extension}")
            })
        }) { Text("Choose location") } },
        dismissButton = { TextButton(onClick = { export = false }) { Text("Cancel") } })
    if (formats) AlertDialog(onDismissRequest = { formats = false }, title = { Text("Supported formats") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(Format.entries.filter { it != Format.OTHER }) {
                    Text(".${it.extension} · ${it.capability}", fontWeight = FontWeight.Bold)
                    Text(it.description, style = MaterialTheme.typography.bodySmall)
                }
            }
        }, confirmButton = { TextButton(onClick = { formats = false }) { Text("Done") } })
}

@Composable
private fun ThemeSelector(themeMode: String, setThemeMode: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            val icon = when (themeMode) {
                "dark" -> Icons.Default.DarkMode
                "light" -> Icons.Default.LightMode
                else -> Icons.Default.BrightnessAuto
            }
            Icon(icon, "Theme: ${themeMode.replaceFirstChar(Char::uppercase)}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("System") }, leadingIcon = { Icon(Icons.Default.BrightnessAuto, null) },
                trailingIcon = { if (themeMode == "system") Text("✓") },
                onClick = { expanded = false; setThemeMode("system") })
            DropdownMenuItem(text = { Text("Light") }, leadingIcon = { Icon(Icons.Default.LightMode, null) },
                trailingIcon = { if (themeMode == "light") Text("✓") },
                onClick = { expanded = false; setThemeMode("light") })
            DropdownMenuItem(text = { Text("Dark") }, leadingIcon = { Icon(Icons.Default.DarkMode, null) },
                trailingIcon = { if (themeMode == "dark") Text("✓") },
                onClick = { expanded = false; setThemeMode("dark") })
        }
    }
}

@Composable
private fun DocumentOverflow(
    current: Session,
    state: DeskState,
    save: () -> Unit,
    share: () -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember(current) { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { expanded = true }, enabled = state.busy == null) {
            Icon(Icons.Default.MoreVert, "Document options")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (state.dirty) DropdownMenuItem(text = { Text("Save") }, onClick = { expanded = false; save() })
            DropdownMenuItem(text = { Text("Save a copy") }, onClick = { expanded = false; save() })
            if (current.annotatable || current.doc.sections.any { it.fields.any(Field::editable) } || current.doc.format == Format.CSV) {
                DropdownMenuItem(text = {
                    Text(if (state.editing) "Done editing" else if (current.annotatable) "Annotate / Edit" else "Edit")
                }, onClick = { expanded = false; state.editing = !state.editing })
            }
            DropdownMenuItem(text = { Text("Zoom in") }, onClick = { expanded = false; state.commandReader(2) })
            DropdownMenuItem(text = { Text("Zoom out") }, onClick = { expanded = false; state.commandReader(-2) })
            DropdownMenuItem(text = { Text("Previous") }, onClick = { expanded = false; state.commandReader(-1) })
            DropdownMenuItem(text = { Text("Next") }, onClick = { expanded = false; state.commandReader(1) })
            if (state.canUndo || state.canRedo) {
                DropdownMenuItem(text = { Text("Undo") }, enabled = state.canUndo, onClick = { expanded = false; state.undo() })
                DropdownMenuItem(text = { Text("Redo") }, enabled = state.canRedo, onClick = { expanded = false; state.redo() })
            }
            DropdownMenuItem(text = { Text("Share") }, onClick = { expanded = false; share() })
        }
    }
}

@Composable
private fun Home(recents: List<Recent>, open: () -> Unit, reopen: (Uri) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Your documents", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text("Read, edit and share files on this device.")
                    Button(onClick = open, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                        Icon(Icons.Default.Add, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Open file")
                    }
                }
            }
        }
        item {
            Text("Recent files", Modifier.padding(top = 15.dp), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold)
        }
        if (recents.isEmpty()) item { Text("Files you open will appear here.") }
        items(recents, key = { it.uri.toString() }) { entry ->
            Card(onClick = { reopen(entry.uri) }, modifier = Modifier.fillMaxWidth()) {
                ListItem(headlineContent = { Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(entry.format.capability) },
                    leadingContent = {
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                Text(entry.format.icon, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    })
            }
        }
    }
}
