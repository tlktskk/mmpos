package com.mummao.mmpos;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Insets;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.speech.tts.TextToSpeech;
import android.util.Base64;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.core.content.FileProvider;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/** mmPOS for Android: the live web app (tlktskk.github.io/mmpos) in a WebView, plus native printing. */
public class MainActivity extends Activity {
    static final String HOME = "https://tlktskk.github.io/mmpos/";
    static final String ORIGIN = "https://tlktskk.github.io";
    static final String PATH = "/mmpos/";
    /** Receipt printers must be on the shop's own network, like the Windows print helper requires. */
    static final Pattern LAN = Pattern.compile("^(192\\.168|10|172\\.(1[6-9]|2\\d|3[01]))\\.\\d{1,3}\\.\\d{1,3}(\\.\\d{1,3})?$");

    WebView web;
    String bridgeJs;
    boolean bridgeAtStart;
    volatile String pageUrl = "";
    final ExecutorService io = Executors.newCachedThreadPool();
    final Handler ui = new Handler(Looper.getMainLooper());
    ValueCallback<Uri[]> pickCb;
    WebView printView; // kept alive until the print job has been handed over
    TextToSpeech tts;
    boolean ttsReady;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        bridgeJs = readAsset("bridge.js");

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF1D1F22);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        // keep the page clear of the status bar / navigation bar / keyboard (Android 15 draws edge-to-edge)
        root.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
            } else {
                v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            }
            return in;
        });

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false); // order alert sound
        s.setAllowFileAccess(false);
        s.setSupportMultipleWindows(false);
        s.setUserAgentString(s.getUserAgentString() + " mmPOS-Android/" + BuildConfigVersion());
        if (!online()) s.setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK);

        web.addJavascriptInterface(new Bridge(), "MMAndroid");
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(web, bridgeJs, Collections.singleton(ORIGIN));
            bridgeAtStart = true;
        }
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());

        Uri deep = getIntent() != null ? getIntent().getData() : null;
        web.loadUrl(deep != null && isApp(deep) ? deep.toString() : HOME);
    }

    String BuildConfigVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return "1"; }
    }

    static boolean isApp(Uri u) {
        return "https".equals(u.getScheme()) && "tlktskk.github.io".equals(u.getHost())
                && u.getPath() != null && (u.getPath().equals("/mmpos") || u.getPath().startsWith(PATH));
    }

    boolean online() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return true;
        NetworkCapabilities c = cm.getNetworkCapabilities(cm.getActiveNetwork());
        return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            byte[] b = new byte[in.available()];
            int n = 0; while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) break; n += r; }
            return new String(b, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }

    class Client extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            if (isApp(u) && !u.getPath().endsWith(".html")) return false; // the POS itself stays in the app
            if ("about".equals(u.getScheme()) || "data".equals(u.getScheme())) return false;
            openOutside(u.toString());
            return true;
        }
        @Override public void onPageStarted(WebView v, String url, Bitmap icon) {
            pageUrl = url;
        }
        @Override public void onPageFinished(WebView v, String url) {
            pageUrl = url;
            if (!bridgeAtStart && url.startsWith(ORIGIN + "/")) v.evaluateJavascript(bridgeJs, null);
        }
        @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (!r.isForMainFrame()) return;
            if (v.getSettings().getCacheMode() != WebSettings.LOAD_CACHE_ELSE_NETWORK) {
                v.getSettings().setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK); // try the copy from last time
                v.loadUrl(HOME);
                return;
            }
            v.loadDataWithBaseURL(null, "<!DOCTYPE html><meta name=viewport content='width=device-width,initial-scale=1'>"
                    + "<body style='margin:0;display:grid;place-items:center;height:100vh;background:#1d1f22;color:#fff;font:18px sans-serif;text-align:center'>"
                    + "<div><div style='font-size:48px'>📶</div><p>เปิด mmPOS ไม่ได้<br>ตรวจสอบอินเทอร์เน็ตแล้วลองใหม่</p>"
                    + "<button onclick=\"location.href='" + HOME + "'\" style='font-size:18px;padding:12px 28px;border-radius:12px;border:0;background:#e2412b;color:#fff'>ลองใหม่</button></div>",
                    "text/html", "utf-8", null);
            v.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
        }
    }

    class Chrome extends WebChromeClient {
        @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
            if (pickCb != null) pickCb.onReceiveValue(null);
            pickCb = cb;
            try { startActivityForResult(p.createIntent(), 7); }
            catch (ActivityNotFoundException e) { pickCb = null; return false; }
            return true;
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == 7 && pickCb != null) {
            pickCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            pickCb = null;
            return;
        }
        super.onActivityResult(req, res, data);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        if (tts != null) tts.shutdown();
        io.shutdownNow();
        super.onDestroy();
    }

    void openOutside(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (ActivityNotFoundException ignored) { }
    }

    /** window.MMAndroid — called by bridge.js. Answers arrive through window.__mmCb(id, ok, value). */
    class Bridge {
        @JavascriptInterface public void call(int id, String cmd, String argsJson) {
            if (!pageUrl.startsWith(ORIGIN + PATH)) { reply(id, false, "not allowed"); return; }
            io.execute(() -> {
                try {
                    JSONObject a = new JSONObject(argsJson == null ? "{}" : argsJson);
                    reply(id, true, run(cmd, a));
                } catch (Exception e) {
                    reply(id, false, e.getMessage() == null ? e.toString() : e.getMessage());
                }
            });
        }
    }

    void reply(int id, boolean ok, String val) {
        String js = "window.__mmCb&&window.__mmCb(" + id + "," + ok + "," + JSONObject.quote(val == null ? "" : val) + ")";
        ui.post(() -> web.evaluateJavascript(js, null));
    }

    String run(String cmd, JSONObject a) throws Exception {
        switch (cmd) {
            case "print": return printRaw(a.getString("ip").trim(), a.optInt("port", 9100), a.getString("data"));
            case "printHtml": ui.post(() -> printHtml(a.optString("html"), a.optString("base", HOME))); return "";
            case "save": return save(a.optString("name", "mmpos.txt"), a.optString("mime", "application/octet-stream"), a.getString("data"));
            case "open": ui.post(() -> openOutside(a.optString("url"))); return "";
            case "speak": ui.post(() -> speak(a.optString("text"), (float) a.optDouble("rate", 1))); return "";
            case "awake": {
                boolean on = a.optBoolean("on", true);
                ui.post(() -> { if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); });
                return "";
            }
            default: throw new Exception("unknown command " + cmd);
        }
    }

    /** ESC/POS bytes straight to a network receipt printer (port 9100) — same job the Windows helper does. */
    String printRaw(String ip, int port, String b64) throws Exception {
        if (!LAN.matcher(ip).matches()) throw new Exception("IP เครื่องพิมพ์ต้องเป็นเครือข่ายในร้าน (" + ip + ")");
        if (port < 1 || port > 65535) port = 9100;
        byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
        try (Socket so = new Socket()) {
            so.connect(new InetSocketAddress(ip, port), 3000);
            so.setSoTimeout(10000);
            OutputStream out = so.getOutputStream();
            out.write(bytes);
            out.flush();
            Thread.sleep(300);
        } catch (java.net.SocketTimeoutException | java.net.ConnectException e) {
            throw new Exception("ติดต่อเครื่องพิมพ์ " + ip + ":" + port + " ไม่ได้");
        }
        return "";
    }

    /** window.print(): render the page snapshot in a hidden WebView and hand it to Android printing. */
    void printHtml(String html, String base) {
        WebView pv = new WebView(this);
        pv.getSettings().setJavaScriptEnabled(false);
        pv.setWebViewClient(new WebViewClient() {
            boolean done;
            @Override public void onPageFinished(WebView v, String url) {
                if (done) return; done = true;
                // give web fonts and QR images a moment to paint
                ui.postDelayed(() -> {
                    PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
                    String job = "mmPOS";
                    pm.print(job, v.createPrintDocumentAdapter(job), new PrintAttributes.Builder().build());
                }, 600);
            }
        });
        printView = pv;
        pv.loadDataWithBaseURL(base, html, "text/html", "utf-8", null);
    }

    /** Downloads (CSV, backups): Android 10+ → Downloads folder; older → share sheet. */
    String save(String name, String mime, String b64) throws Exception {
        name = name.replaceAll("[\\\\/:*?\"<>|]", "_");
        byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.MIME_TYPE, mime);
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/mmPOS");
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("สร้างไฟล์ไม่ได้");
            try (OutputStream o = getContentResolver().openOutputStream(uri)) { o.write(bytes); }
            return "Download/mmPOS/" + name;
        }
        File dir = new File(getCacheDir(), "share");
        dir.mkdirs();
        File f = new File(dir, name);
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(bytes); }
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", f);
        Intent i = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        final String title = name;
        ui.post(() -> startActivity(Intent.createChooser(i, title)));
        return "";
    }

    void speak(String text, float rate) {
        if (tts == null) {
            tts = new TextToSpeech(this, st -> {
                ttsReady = st == TextToSpeech.SUCCESS;
                if (ttsReady) { tts.setLanguage(new Locale("th", "TH")); speak(text, rate); }
            });
            return;
        }
        if (!ttsReady) return;
        tts.setSpeechRate(rate);
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "mm");
    }
}
