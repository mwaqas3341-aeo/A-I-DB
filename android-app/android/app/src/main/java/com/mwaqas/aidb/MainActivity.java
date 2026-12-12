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
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import com.getcapacitor.BridgeActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

public class MainActivity extends BridgeActivity {

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WebView web = getBridge().getWebView();
        // window.print() -> Android print / "Save as PDF" screen
        web.addJavascriptInterface(new PrintBridge(), "AndroidPrint");
        // Excel / PDF downloads -> saved straight into the phone's Downloads folder
        web.addJavascriptInterface(new DownloadBridge(), "AndroidDownloads");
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
}
