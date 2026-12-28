# DocDesk

DocDesk is an offline document viewer and editor for Android. The Python version runs CPython on the phone using Chaquopy. Python generates the screens, handles application state, and reads and writes the documents. A small Java activity hosts the screens and connects Python to Android's file picker, share sheet, and PDF page renderer.

Both builds appear as **DocDesk** on Android. Start with the Python build to try the newer interface, or choose Kotlin to work on the native Compose app. The Kotlin app includes Light, Dark, and System appearance modes, available from the top-right theme button. System mode follows the device's current appearance, and the selected mode is saved between launches.

| Build | Source | Version | Device requirements |
| --- | --- | --- | --- |
| Python + Java | [python-app](python-app/) | 2.0-python (2) | Android 9+ on arm64-v8a or x86_64 |
| Kotlin + Jetpack Compose | [app](app/) | 1.0 (1) | Android 9+ |

Both target Android 15 (API 35) and use the same application ID, `com.docdesk`. Install one at a time. A Python build signed with the same key can update the Kotlin build. Switching back to the lower version code or changing signing keys may require uninstalling first. Save your work outside the app before uninstalling.

## 1. Get the source

Run each command on a separate line in PowerShell. If you already have the project, open a terminal in the folder containing `gradlew.bat` and skip cloning.

```powershell
git clone https://github.com/SohamTodkar08/DocDesk.git
cd DocDesk
```

## 2. Set up the build

1. Install Git, JDK 17 and Android Studio. In SDK Manager, install Android SDK Platform 35, Build Tools 35.0.0 and Platform Tools.
2. Open the repository root in Android Studio and allow Gradle to sync. For command-line builds, set `ANDROID_HOME` to the SDK directory or use the `sdk.dir` entry Android Studio creates in `local.properties`.
3. For the Python build, install Python 3.14 with the Windows Python launcher. Check it with `py -3.14 --version`. On macOS or Linux, change the interpreter in [python-app/build.gradle.kts](python-app/build.gradle.kts) to `buildPython("python3.14")`.
4. Use the included Gradle 8.10.2 wrapper. The first build needs internet access to download dependencies. On macOS or Linux replace `.\gradlew.bat` with `sh ./gradlew`.

## 3. Build and install

Choose one command. The repository excludes generated APKs, so the output paths below are local to your computer.

**Python** uses Chaquopy 17.2.0 to package the interpreter, pypdf and markdown-it-py.

```powershell
.\gradlew.bat :python-app:assembleDebug
```

Output is `python-app/build/outputs/apk/debug/python-app-debug.apk`.

**Kotlin** uses Jetpack Compose, Material 3, PDFBox-Android and commonmark-java.

The Kotlin app uses this launcher icon, featuring layered document previews and an eye to represent document viewing:

![DocDesk launcher icon](app/src/main/res/drawable-nodpi/docdesk_icon_image.png)

```powershell
.\gradlew.bat :app:assembleDebug
```

Output is `app/build/outputs/apk/debug/app-debug.apk`.

1. Copy the selected debug APK and a few [sample files](samples/) to **Downloads** on your phone.
2. Open the APK in **Files**, allow installation from that source if prompted, and tap **Install**.
3. Alternatively, select the matching module and a compatible emulator or connected phone in Android Studio, then click **Run**. Copy the samples to the device separately.

## 4. Edit and verify your first copy

1. Launch **DocDesk**, tap **Open file** and choose [table.csv](samples/table.csv).
2. Enter edit mode, select a cell and change its value. Tap **Apply** if shown.
3. Choose **Save a copy**, select **Downloads** and name the file `table-edited.csv`.
4. Reopen the exported copy and check the changed cell. Open the original to confirm its value is unchanged.
5. To share the edited document, open the saved copy and tap **Share**. Choose the recipient app in Android's share sheet.

For a second walkthrough, open [sales-table.xlsx](samples/sales-table.xlsx), select **WeeklySales** and tap a formula cell to inspect its stored result. To try presentation mode, open [slides.pptx](samples/slides.pptx) and choose **Present**.

## 5. Choose a file format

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

### Kotlin format support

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

### Kotlin saving and file access

**Save** and **Save a copy** both use Android's document picker to create a new file. [Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files) providers do not expose a general atomic replace operation. DocDesk stages and reopens edited output before writing to the destination. If the destination provider interrupts the write, the new copy may be incomplete. The source is accessed with a read grant. Share uses the latest saved copy when one is available.

The picker works with local and cloud document providers. Documents and edits are processed locally without an account or broad storage access. Recent files use persistent read grants where available. A temporary grant from an attachment app can expire. Use **Pick a file again** to recover a revoked grant. The local working copy is limited to 128 MB, individual parsed XML parts to 24 MB, and UTF-8 text or CSV to 12 MB. PDF rendering loads one page at a time. Office text and worksheet metadata are parsed when opening the document.

## 6. Run the tests

### Python

The host tests need their own dependencies. These PowerShell commands install them under the ignored build directory and set the import path for this terminal.

```powershell
py -3.14 -m pip install --target python-app/build/host-test-deps pypdf==6.4.2 markdown-it-py==4.0.0
$env:PYTHONPATH = "python-app/src/main/python;python-app/build/host-test-deps"
py -3.14 -m unittest discover -s python-app/tests -v
```

On macOS or Linux use `python3.14` and set `export PYTHONPATH="python-app/src/main/python:python-app/build/host-test-deps"`.

### Kotlin

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug
```

Start an emulator or connect a device with USB debugging enabled before running the instrumentation suite. Use a device without the higher-version Python build installed.

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest
```

- JVM tests exercise CSV parsing and writing and spreadsheet address conversion.
- Android instrumentation tests reopen actual DOCX, XLSX, PPTX, PDF, CSV and TXT copies. They check saved edits, existing styling, untouched slides and worksheets, unchanged PDF text and the original PDF's annotations.

### Previously recorded results

Eight Python tests passed for document round trips, table formatting, PDF annotation export, and editor state. On the Android 15 emulator, the debug APK opened an Excel table through the system picker, saved an edited text copy, presented slides, and exported and shared a PDF highlight copy. Android 9 runtime testing remains pending.

The Kotlin debug build, Android Lint, three JVM tests, and all seven instrumentation tests passed. The instrumentation run used Android 15 (API 35). There was no API 28 system image or device available for a runtime check.

On the API 35 emulator at 360 dp wide with 125% system text size, the CSV flow passed through Android's file picker, the cell editor, Save a copy, reopening the exported file, and the Android share sheet. The saved value was visible and the original file retained its contents.

## 7. Find the implementation

| Location | Responsibility |
| --- | --- |
| [Python modules](python-app/src/main/python/) | `ui.py` manages state, `screen.py` builds screens, and `documents.py`, `previews.py` and `pdf_tools.py` handle documents and previews. |
| [Java activity](python-app/src/main/java/com/docdesk/python/DocDeskActivity.java) | Hosts Python screens and connects them to Android services. |
| [Kotlin sources](app/src/main/java/com/docdesk/) | Start with `MainActivity.kt` and `DeskState.kt`. The reader, worksheet, presentation and PDF files implement format-specific behavior. |
| [Sample generator](samples/generate.py) | Run `py -3.14 samples/generate.py` to recreate the test documents. This rewrites the sample files. |

## 8. Publish changes to GitHub

The GitHub repository is [SohamTodkar08/DocDesk](https://github.com/SohamTodkar08/DocDesk). A fresh clone already has the correct remote.

Check the current folder, branch and destination before publishing.

```powershell
git status -sb
git remote -v
```

If `origin` already exists and points to the wrong repository, update it once.

```powershell
git remote set-url origin https://github.com/SohamTodkar08/DocDesk.git
```

If GitHub returns **403**, check the account named in the error. On Windows with Git Credential Manager, replace `YOUR_USERNAME` with an account that has write access. The local setting applies only to this repository. Contributors without write access can push to a fork and open a pull request.

```powershell
git credential-manager github list
git credential-manager github login --username YOUR_USERNAME --browser
git config --local credential.https://github.com.username YOUR_USERNAME
```

For a README update on `main`, review the changes and stage only the documentation.

```powershell
git diff -- README.md
git add README.md
git commit -m "Update DocDesk setup and usage guide"
git push -u origin main
```

Verify the rendered [README on GitHub](https://github.com/SohamTodkar08/DocDesk#readme). Keep local SDK settings, signing keys and generated builds out of commits.
