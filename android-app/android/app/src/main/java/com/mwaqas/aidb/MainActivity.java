package com.mwaqas.aidb;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import androidx.core.content.FileProvider;

import com.getcapacitor.BridgeActivity;
import com.mwaqas.aidb.shell.NativeShellActivity;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

public class MainActivity extends BridgeActivity {

    /** Route asked for by the native shell ("hr", "visit-planner"...). The web portal picks it up once signed in. */
    private static volatile String pendingRoute = "";
    /** CNIC of the user signed in natively; only used to pre-fill the web sign-in box (never a password). */
    private static volatile String pendingCnic = "";

    private static void captureRoute(Intent i) {
        if (i != null && i.hasExtra("route")) {
            String r = i.getStringExtra("route");
            pendingRoute = (r == null) ? "" : r;
        }
        if (i != null && i.hasExtra("cnic")) {
            String c = i.getStringExtra("cnic");
            pendingCnic = (c == null) ? "" : c;
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        captureRoute(intent);
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        captureRoute(getIntent());
        WebView web = getBridge().getWebView();
        // window.print() -> Android print / "Save as PDF" screen
        web.addJavascriptInterface(new PrintBridge(), "AndroidPrint");
        // Excel / PDF downloads -> saved straight into the phone's Downloads folder
        web.addJavascriptInterface(new DownloadBridge(), "AndroidDownloads");
        // In-app update: download + SHA-256 check + hand-off to the Android installer
        web.addJavascriptInterface(new UpdateBridge(), "AndroidUpdater");
        // Hand-over between the web portal and the native Kotlin shell (Phase 2 preview)
        web.addJavascriptInterface(new ShellBridge(), "AndroidShell");
    }

    private class PrintBridge {
        @JavascriptInterface
        public void print(final String jobName) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        WebView web = getBridge().getWebView();
                        String name = (jobName == null || jobName.length() == 0) ? "A-I-DB" : jobName;
                        PrintManager pm = (PrintManager) getSystemService(PRINT_SERVICE);
                        PrintDocumentAdapter adapter = web.createPrintDocumentAdapter(name);
                        pm.print(name, adapter, new PrintAttributes.Builder().build());
                    } catch (Exception ignored) {
                    }
                }
            });
        }
    }

    private class DownloadBridge {

        /** Saves a file into Downloads under the given name. Returns "name\nuri" or "ERR:...". */
        @JavascriptInterface
        public String saveToDownloads(String fileName, String mime, String base64) {
            try {
                byte[] data = Base64.decode(base64, Base64.DEFAULT);
                if (mime == null || mime.length() == 0) mime = "application/octet-stream";

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentResolver resolver = getContentResolver();
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                    values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                    values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                    Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (uri == null) return "ERR:insert failed";
                    OutputStream os = resolver.openOutputStream(uri);
                    if (os == null) return "ERR:no stream";
                    try {
                        os.write(data);
                    } finally {
                        os.close();
                    }
                    values.clear();
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    resolver.update(uri, values, null, null);

                    String shown = fileName;
                    Cursor c = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
                    if (c != null) {
                        try {
                            if (c.moveToFirst()) shown = c.getString(0);
                        } finally {
                            c.close();
                        }
                    }
                    return shown + "\n" + uri.toString();
                } else {
                    // Android 9 and older: plain file in the Downloads folder
                    File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                    if (!dir.exists() && !dir.mkdirs()) return "ERR:no downloads folder";
                    File f = new File(dir, fileName);
                    int n = 1;
                    String base = fileName, ext = "";
                    int dot = fileName.lastIndexOf('.');
                    if (dot > 0) {
                        base = fileName.substring(0, dot);
                        ext = fileName.substring(dot);
                    }
                    while (f.exists()) {
                        f = new File(dir, base + " (" + n + ")" + ext);
                        n++;
                    }
                    FileOutputStream fos = new FileOutputStream(f);
                    try {
                        fos.write(data);
                    } finally {
                        fos.close();
                    }
                    return f.getName() + "\n" + Uri.fromFile(f).toString();
                }
            } catch (Exception e) {
                return "ERR:" + e.getMessage();
            }
        }

        @JavascriptInterface
        public boolean openFile(final String uri, final String mime) {
            try {
                final Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(Uri.parse(uri), (mime == null || mime.length() == 0) ? "*/*" : mime);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            startActivity(i);
                        } catch (Exception ignored) {
                        }
                    }
                });
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public boolean shareFile(final String uri, final String mime) {
            try {
                final Intent i = new Intent(Intent.ACTION_SEND);
                i.setType((mime == null || mime.length() == 0) ? "*/*" : mime);
                i.putExtra(Intent.EXTRA_STREAM, Uri.parse(uri));
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            startActivity(Intent.createChooser(i, "Share"));
                        } catch (Exception ignored) {
                        }
                    }
                });
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }

    /**
     * In-app APK update. The web layer passes the APK URL and the expected SHA-256 from the
     * update manifest. This class downloads the file, verifies the checksum, and then opens
     * Android's own package installer. Android always asks the user to confirm; nothing is
     * installed silently, and only an APK signed with the same key can replace this app.
     */
    private class UpdateBridge {
        private volatile boolean cancelled = false;
        private volatile boolean running = false;
        private File apkFile;

        private void emit(final String status, final int pct, final String msg) {
            try {
                final JSONObject o = new JSONObject();
                o.put("status", status);
                o.put("pct", pct);
                o.put("msg", msg == null ? "" : msg);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            getBridge().getWebView().evaluateJavascript("window.__aidbUpd && window.__aidbUpd(" + o.toString() + ")", null);
                        } catch (Exception ignored) {
                        }
                    }
                });
            } catch (Exception ignored) {
            }
        }

        private boolean trustedHost(String url) {
            try {
                URL u = new URL(url);
                String h = u.getHost().toLowerCase();
                return "https".equals(u.getProtocol())
                        && (h.equals("github.com") || h.endsWith(".github.com") || h.endsWith(".githubusercontent.com"));
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public boolean canInstall() {
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || getPackageManager().canRequestPackageInstalls();
        }

        @JavascriptInterface
        public void openInstallSettings() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
                        Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()));
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                    } catch (Exception ignored) {
                    }
                }
            });
        }

        @JavascriptInterface
        public void cancel() {
            cancelled = true;
        }

        /** Start (or restart) the download. */
        @JavascriptInterface
        public void start(final String url, final String sha256) {
            if (running) return;
            if (url == null || !trustedHost(url)) {
                emit("error", 0, "The update address is not trusted.");
                return;
            }
            if (sha256 == null || !sha256.toLowerCase().matches("[0-9a-f]{64}")) {
                emit("error", 0, "The update checksum is missing or invalid.");
                return;
            }
            cancelled = false;
            running = true;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        download(url, sha256.toLowerCase());
                    } finally {
                        running = false;
                    }
                }
            }).start();
        }

        /** Open the installer for an already downloaded and verified file. */
        @JavascriptInterface
        public void install() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    installApk();
                }
            });
        }

        private HttpURLConnection open(String url) throws Exception {
            String current = url;
            for (int hop = 0; hop < 6; hop++) {
                if (!trustedHost(current)) throw new Exception("Redirected to an untrusted address.");
                HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setInstanceFollowRedirects(false);
                int code = c.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null) throw new Exception("Bad redirect.");
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                if (code != 200) {
                    c.disconnect();
                    throw new Exception("Download failed (HTTP " + code + ").");
                }
                return c;
            }
            throw new Exception("Too many redirects.");
        }

        private void download(String url, String expectedSha) {
            File dir = new File(getCacheDir(), "updates");
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, "A-I-DB-update.apk");
            if (out.exists()) out.delete();
            HttpURLConnection conn = null;
            try {
                emit("downloading", 0, "Starting download...");
                conn = open(url);
                long total = conn.getContentLength();
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                InputStream in = conn.getInputStream();
                FileOutputStream fos = new FileOutputStream(out);
                try {
                    byte[] buf = new byte[16384];
                    long done = 0;
                    long lastEmit = 0;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (cancelled) {
                            fos.close();
                            out.delete();
                            emit("canceled", 0, "Download canceled.");
                            return;
                        }
                        fos.write(buf, 0, n);
                        md.update(buf, 0, n);
                        done += n;
                        long now = System.currentTimeMillis();
                        if (now - lastEmit > 250) {
                            lastEmit = now;
                            int pct = total > 0 ? (int) (done * 100 / total) : 0;
                            emit("downloading", pct, done + "/" + total);
                        }
                    }
                    if (total > 0 && done != total) throw new Exception("The download was incomplete.");
                } finally {
                    try {
                        fos.close();
                    } catch (Exception ignored) {
                    }
                    try {
                        in.close();
                    } catch (Exception ignored) {
                    }
                }
                emit("verifying", 100, "Checking the file...");
                byte[] digest = md.digest();
                StringBuilder hex = new StringBuilder();
                for (byte b : digest) hex.append(String.format("%02x", b));
                if (!hex.toString().equals(expectedSha)) {
                    out.delete();
                    emit("error", 0, "The downloaded file did not match its checksum, so it was not installed.");
                    return;
                }
                apkFile = out;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        installApk();
                    }
                });
            } catch (Exception e) {
                out.delete();
                emit("error", 0, "Download failed: " + (e.getMessage() == null ? "network error" : e.getMessage()));
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        private void installApk() {
            try {
                if (apkFile == null || !apkFile.exists()) {
                    emit("error", 0, "The update file is missing. Please download it again.");
                    return;
                }
                if (!canInstall()) {
                    emit("need_permission", 100, "Allow this app to install updates.");
                    return;
                }
                Uri uri = FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".fileprovider", apkFile);
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(uri, "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                emit("installing", 100, "Confirm the installation on the next screen.");
            } catch (Exception e) {
                emit("error", 0, "Could not open the installer: " + (e.getMessage() == null ? "unknown error" : e.getMessage()));
            }
        }
    }

    private class ShellBridge {
        /** Returns the route the native shell asked for (once), or "". */
        @JavascriptInterface
        public String getPendingRoute() {
            String r = pendingRoute;
            pendingRoute = "";
            return r == null ? "" : r;
        }

        /** The CNIC to pre-fill on the web sign-in screen (once), or "". */
        @JavascriptInterface
        public String getPendingCnic() {
            String c = pendingCnic;
            pendingCnic = "";
            return c == null ? "" : c;
        }

        /** Opens the native Kotlin shell preview. */
        @JavascriptInterface
        public void openNativeShell() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        startActivity(new Intent(MainActivity.this, NativeShellActivity.class));
                    } catch (Exception ignored) {
                    }
                }
            });
        }
    }
}
