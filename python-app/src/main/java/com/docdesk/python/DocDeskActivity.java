package com.docdesk.python;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Android services used by the Python application. */
public class DocDeskActivity extends Activity {
    private static final int OPEN = 10;
    private static final int CREATE = 11;
    private static final long MAX_FILE_BYTES = 128L * 1024 * 1024;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private WebView web;
    private PyObject app;
    private boolean destroyed;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(250, 250, 245));
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setTextZoom(Math.round(getResources().getConfiguration().fontScale * 100));
        web.getSettings().setBlockNetworkLoads(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.addJavascriptInterface(new Commands(), "DocDesk");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true;
            }
        });
        FrameLayout content = new FrameLayout(this);
        content.addView(web);
        content.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                            insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });
        setContentView(content);
        show("<meta name='viewport' content='width=device-width,initial-scale=1'><p>Opening DocDesk…</p>");
        Intent initial = getIntent();
        enqueue(() -> {
            if (!Python.isStarted()) Python.start(new AndroidPlatform(this));
            app = Python.getInstance().getModule("ui").callAttr("App", this, getFilesDir().getAbsolutePath());
            handleIntent(initial);
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        enqueue(() -> handleIntent(intent));
    }

    @SuppressWarnings("deprecation")
    private void handleIntent(Intent intent) {
        Uri uri = Intent.ACTION_VIEW.equals(intent.getAction()) ? intent.getData()
            : Intent.ACTION_SEND.equals(intent.getAction()) ? intent.getParcelableExtra(Intent.EXTRA_STREAM) : null;
        if (uri != null && "content".equals(uri.getScheme())) {
            show(app.callAttr("external", uri.toString()).toString());
        } else {
            show(app.callAttr("render").toString());
        }
    }

    private void enqueue(Runnable action) {
        if (destroyed) return;
        worker.submit(() -> {
            try { action.run(); }
            catch (Exception error) {
                Log.e("DocDeskPython", "DocDesk operation failed", error);
                runOnUiThread(() -> Toast.makeText(this, "DocDesk could not complete that operation.", Toast.LENGTH_LONG).show());
            }
        });
    }

    private void show(String html) {
        runOnUiThread(() -> {
            if (destroyed) return;
            int nightMode = getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
            String page = nightMode == android.content.res.Configuration.UI_MODE_NIGHT_YES
                ? html.replace("<html lang='en'>", "<html lang='en' class='system-dark'>") : html;
            web.loadDataWithBaseURL("https://docdesk.invalid/", page, "text/html", "UTF-8", null);
        });
    }

    public final class Commands {
        @JavascriptInterface
        public void send(String name, String payload) {
            enqueue(() -> {
                if (app != null) show(app.callAttr("dispatch", name, payload).toString());
            });
        }
    }

    @Override
    public void onBackPressed() {
        enqueue(() -> {
            if (app != null) show(app.callAttr("dispatch", "back", "{}").toString());
        });
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (web != null) {
            web.removeJavascriptInterface("DocDesk");
            web.destroy();
        }
        worker.shutdown();
        super.onDestroy();
    }

    public void pick() {
        launchPicker(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[] {
                "application/pdf", "text/plain", "text/markdown", "text/csv",
                "application/msword", "application/vnd.ms-excel", "application/vnd.ms-powerpoint",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.spreadsheet",
                "application/vnd.oasis.opendocument.presentation"
            }).addCategory(Intent.CATEGORY_OPENABLE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), OPEN);
    }

    public void createCopy(String filename, String mime) {
        launchPicker(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(mime).addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_TITLE, filename)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION), CREATE);
    }

    private void launchPicker(Intent intent, int code) {
        runOnUiThread(() -> {
            try { startActivityForResult(intent, code); }
            catch (ActivityNotFoundException error) {
                Toast.makeText(this, "A system file picker is unavailable.", Toast.LENGTH_LONG).show();
            }
        });
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == OPEN) {
            try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException ignored) { /* Some providers supply a temporary grant. */ }
            enqueue(() -> show(app.callAttr("external", uri.toString()).toString()));
        } else if (request == CREATE) {
            enqueue(() -> show(app.callAttr("save", uri.toString()).toString()));
        }
    }

    public String cacheDirectory() { return getCacheDir().getAbsolutePath(); }

    public String filename(String contentUri) {
        Uri uri = Uri.parse(contentUri);
        try (android.database.Cursor cursor = getContentResolver().query(uri,
                new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getString(0);
        }
        String name = uri.getLastPathSegment();
        return name != null ? new File(name).getName() : "Document";
    }

    public String mimeType(String contentUri) {
        return getContentResolver().getType(Uri.parse(contentUri));
    }

    public void importFile(String contentUri, String target) throws IOException {
        try (InputStream input = getContentResolver().openInputStream(Uri.parse(contentUri));
             OutputStream output = new java.io.FileOutputStream(target)) {
            if (input == null) throw new IOException("File access is unavailable.");
            byte[] buffer = new byte[65536];
            long total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > MAX_FILE_BYTES) throw new IOException("Files larger than 128 MB need another app.");
                output.write(buffer, 0, count);
            }
        }
    }

    public boolean sameDocument(String source, String target) {
        Uri first = Uri.parse(source);
        Uri second = Uri.parse(target);
        if (first.equals(second)) return true;
        try {
            return first.getAuthority() != null && first.getAuthority().equals(second.getAuthority())
                && DocumentsContract.getDocumentId(first).equals(DocumentsContract.getDocumentId(second));
        } catch (IllegalArgumentException error) { return false; }
    }

    public void exportFile(String source, String contentUri) throws IOException {
        try (InputStream input = new java.io.FileInputStream(source);
             OutputStream output = getContentResolver().openOutputStream(Uri.parse(contentUri), "wt")) {
            if (output == null) throw new IOException("The selected destination is unavailable.");
            byte[] buffer = new byte[65536];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        }
    }

    public void openOutside(String contentUri, String mime, boolean sharing) {
        runOnUiThread(() -> {
            Uri uri = Uri.parse(contentUri);
            Intent intent = new Intent(sharing ? Intent.ACTION_SEND : Intent.ACTION_VIEW);
            if (sharing) intent.setType(mime).putExtra(Intent.EXTRA_STREAM, uri);
            else intent.setDataAndType(uri, mime);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setClipData(ClipData.newRawUri("Document", uri));
            if (!sharing) {
                for (android.content.pm.ResolveInfo info : getPackageManager().queryIntentActivities(intent, 0)) {
                    if (!getPackageName().equals(info.activityInfo.packageName)) {
                        intent.setClassName(info.activityInfo.packageName, info.activityInfo.name);
                        break;
                    }
                }
                if (intent.getComponent() == null) {
                    Toast.makeText(this, "No other app can open this file.", Toast.LENGTH_LONG).show();
                    return;
                }
            }
            try { startActivity(sharing ? Intent.createChooser(intent, "Share file") : intent); }
            catch (ActivityNotFoundException error) {
                Toast.makeText(this, "No other app can open this file.", Toast.LENGTH_LONG).show();
            }
        });
    }

    public String renderPdf(String path, int index, int requestedWidth) throws IOException {
        ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(new File(path), ParcelFileDescriptor.MODE_READ_ONLY);
        PdfRenderer renderer;
        try { renderer = new PdfRenderer(descriptor); }
        catch (Exception error) { descriptor.close(); throw error; }
        try (PdfRenderer pdf = renderer; PdfRenderer.Page page = pdf.openPage(index);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            float scale = Math.min(requestedWidth / (float) page.getWidth(),
                                   2800f / Math.max(page.getWidth(), page.getHeight()));
            Bitmap bitmap = Bitmap.createBitmap(Math.max(1, (int) (scale * page.getWidth())),
                                                Math.max(1, (int) (scale * page.getHeight())),
                                                Bitmap.Config.ARGB_8888);
            try {
                bitmap.eraseColor(Color.WHITE);
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output);
                return "data:image/jpeg;base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP);
            } finally { bitmap.recycle(); }
        }
    }

    public void exit() { runOnUiThread(this::finish); }
}
