# DocDesk

DocDesk is an offline document viewer and editor for Android. The Python version runs CPython on the phone using Chaquopy. Python generates the screens, handles application state, and reads and writes the documents. A small Java activity hosts the screens and connects Python to Android's file picker, share sheet, and PDF page renderer.

## Python Android app

The APK targets Android 15 and supports Android 9 (API 28) or newer on 64-bit ARM and x86 Android devices.

1. Copy the [Python APK](python-app/build/outputs/apk/debug/python-app-debug.apk) to your phone.
2. Open the APK from **Files** or **Downloads** and tap **Install**. If Android prompts you, allow installs from the app that opened the APK.
3. Launch **DocDesk** and tap **Open file**. The Python build uses the same application ID and a higher version code than the original debug APK. Android accepts an in-place update if both builds use the same signing key.

### Build and test

Use Android SDK Platform 35, JDK 17 or a JDK supported by Gradle 8.10.2, and Python 3.14. The Windows configuration invokes the Python launcher with `py -3.14`. On macOS or Linux, set `buildPython` in `python-app/build.gradle.kts` to a Python 3.14 interpreter, such as `buildPython("python3.14")`.

```powershell
.\gradlew.bat :python-app:assembleDebug
py -3.14 -m pip install pypdf==6.4.2 markdown-it-py==4.0.0
$env:PYTHONPATH = "python-app/src/main/python"
py -3.14 -m unittest discover -s python-app/tests -v
```

Use `./gradlew` and `python3.14` on macOS or Linux. The Android build downloads the Chaquopy runtime and pinned Python packages. The app processes documents locally.

### Python format support

| File | What you can do |
| --- | --- |
| DOCX | Read text and edit existing runs, bold, italic, and underline. The original ZIP parts are preserved where possible. |
| XLSX | View worksheets, merged headings, named tables, and common date and number formats. Tap cells to see formulas and saved results. Edit existing simple cells on eligible sheets. Named tables and protected cells are view-only. |
| PPTX | Browse positioned slides, tap thumbnails, use Present mode, and edit supported text runs. The preview covers basic shapes and embedded bitmap images. |
| PDF | Read, zoom, navigate, and export highlights and notes. Existing PDF page text is outside editing support. Encrypted or signed PDFs may require another app. |
| TXT, MD, CSV | Edit and save local UTF-8 files. Markdown has a formatted reading view. CSV preserves quoted commas, quotes, and line breaks. |
| ODT | Read a text preview. |
| DOC, XLS, PPT, ODS, ODP | Open in another Android app when one is available. |

The Python UI differs from the original Compose interface. Advanced Office layout, charts, and animations have limited preview support. **Apply** adds edits to the open document. **Save** and **Save a copy** create a new file through Android's file picker. Excel recalculates formulas when the exported workbook opens.

Try [sales-table.xlsx](samples/sales-table.xlsx) and [slides.pptx](samples/slides.pptx) to explore the Excel and PowerPoint screens.

### Verification

Eight Python tests passed for document round trips, table formatting, PDF annotation export, and editor state. On the Android 15 emulator, the debug APK opened an Excel table through the system picker, saved an edited text copy, presented slides, and exported and shared a PDF highlight copy. Android 9 runtime testing remains pending.

## Original Kotlin app

The original Compose version is available in the `app` module. Its setup and capabilities are documented below.

## Install the original Kotlin APK

Use a phone running Android 9 or newer. You can install the debug APK directly from your phone.

1. On your computer, find [app-debug.apk](app/build/outputs/apk/debug/app-debug.apk). If the APK is missing, build it using the steps below.
2. Transfer the APK to your phone using a USB cable, Quick Share, or Google Drive.
3. On your phone, open **Files** or **Downloads** and tap **app-debug.apk**.
4. If Android asks for permission to install from that app, tap **Settings** in the prompt and turn on **Allow from this source**. Return to the installer and tap **Install**.
5. Open **DocDesk** from your app drawer and tap **Open file** to choose a document.

The APK was tested on Android 15. Runtime testing on Android 9 is still pending.

## Build the original Kotlin app

Install Android Studio with Android SDK Platform 35 and Build Tools 35.0.0. Use JDK 17 or a JDK supported by Gradle 8.10.2. Open this directory in Android Studio and run the **app** configuration, or set `ANDROID_HOME` to your SDK location and use the Gradle wrapper.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
.\gradlew.bat :app:connectedDebugAndroidTest
```

On macOS or Linux use `./gradlew`. The Android tests require a device or emulator. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The `samples/` folder contains files to load through **Open file**. Run `python samples/generate.py` to regenerate them.

## Format support

| Format | Capability | Supported edits and limits |
| --- | --- | --- |
| DOCX | Editable in text view | Edit individual existing text runs and apply bold, italic and underline. Word styles, themes, layout, images, headers and footers are outside the preview. Files under document protection are read-only. |
| XLSX | Editable in a worksheet grid | Browse with pinned row and column labels, merged cells, and named table views with fixed headers and row striping. The viewer uses stored column widths, simple cell styles, common number and date formats, and saved formula results. Tap a cell to read the full value or formula. Edit existing simple cells as text, numbers, booleans or local formulas. Excel recalculates on open. Rich text cells and sheets with protected, table, shared, array or metadata-dependent cells are read-only. Advanced formatting and charts have limited preview support. |
| PPTX | Editable in a dedicated slide viewer | Browse visual thumbnails, swipe or use Previous and Next, and select Present for a full-screen view. Edit supported text runs using Edit text. The preview supports positioned text, basic shapes, solid RGB fills, and common embedded bitmap images. Advanced effects, charts, grouped objects, theme fidelity, and animations are outside the preview. |
| PDF | Viewable with annotations | Render pages, navigate and zoom. Add rectangular highlights and text notes, then export a PDF copy. Signed or encrypted files can only be viewed when the renderer can open them. PDF page text itself is outside editing support. |
| TXT | Editable | Read and edit UTF-8 text. |
| MD | Editable | Edit UTF-8 Markdown source and read a formatted CommonMark preview. Links and remote images are inactive. |
| CSV | Editable | Grid with editable cells and space to add rows and columns at the ends. Preserves quoted values, embedded commas, escaped quotes and embedded line breaks. Uses UTF-8 comma-separated input and CRLF row separators on export. |
| ODT | Viewable in text view | Reads text paragraphs and headings. Layout, images and formatting are outside the preview. |
| DOC, XLS, PPT, ODS, ODP | Unsupported | The app offers **Open in another app** when Android can find a handler. |

Office files use targeted ZIP and namespace-aware XML reads and writes over OOXML. DocDesk copies untouched package entries and modifies supported runs and cells within their original parts. The implementation supports Transitional OOXML and expects the usual Office part paths. Editing a worksheet invalidates Excel's calculation chain and requests recalculation. DocDesk does not implement Excel's formula engine. Signed Office packages and Office files encrypted as compound documents need another app.

PDF reading uses Android's framework [PdfRenderer](https://developer.android.com/reference/android/graphics/pdf/PdfRenderer) (available from API 21). Annotation read/write uses [PDFBox-Android 2.0.27.0](https://github.com/TomRoush/PdfBox-Android), the Android port of Apache PDFBox under Apache License 2.0. Markdown parsing uses [commonmark-java](https://github.com/commonmark/commonmark-java) under the BSD 2-Clause license. The Office and CSV engines use platform ZIP, XML and text APIs and have no separate Office library requirement.

Open [sales-table.xlsx](samples/sales-table.xlsx) to try the Excel view. Tap **WeeklySales** to focus the named table and pin its header. Scroll sideways to see all columns, and tap a formula cell to see its saved result and formula.

## Saving and file access

**Save** and **Save a copy** both use Android's document picker to create a new file. [Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files) providers do not expose a general atomic replace operation. DocDesk stages and reopens edited output before writing to the destination. If the destination provider interrupts the write, the new copy may be incomplete. The source is accessed with a read grant. Share uses the latest saved copy when one is available.

The picker works with local and cloud document providers. Documents and edits are processed locally without an account or broad storage access. Recent files use persistent read grants where available. A temporary grant from an attachment app can expire. Use **Pick a file again** to recover a revoked grant. The local working copy is limited to 128 MB, individual parsed XML parts to 24 MB, and UTF-8 text or CSV to 12 MB. PDF rendering loads one page at a time. Office text and worksheet metadata are parsed when opening the document.

## Automated checks

- JVM tests exercise CSV parsing and writing and spreadsheet address conversion.
- Android instrumentation tests reopen actual DOCX, XLSX, PPTX, PDF, CSV and TXT copies. They check saved edits, existing styling, untouched slides and worksheets, unchanged PDF text and the original PDF's annotations.

The debug build, Android Lint, three JVM tests, and all seven instrumentation tests passed. The instrumentation run used Android 15 (API 35). There was no API 28 system image or device available for a runtime check.

On the API 35 emulator at 360 dp wide with 125% system text size, the CSV flow passed through Android's file picker, the cell editor, Save a copy, reopening the exported file, and the Android share sheet. The saved value was visible and the original file retained its contents.
