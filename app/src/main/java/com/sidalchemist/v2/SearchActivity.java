package com.sidalchemist.v2;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.sidalchemist.v2.core.Midi;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * A small browser for finding MIDI files. The user picks the download; the app
 * only keeps it if it really is a MIDI file (directly or inside a zip).
 */
public class SearchActivity extends Activity {
    static final String QUERY = "query", NAME = "name", DOWNLOAD = "download.mid";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private WebView web;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(Ui.CASE);
        getWindow().getDecorView().setSystemUiVisibility(
                android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                        | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        root.addView(new BadgeView(this), new LinearLayout.LayoutParams(-1, Ui.dp(this, 34)));
        TextView hint = new TextView(this);
        hint.setText("Open a result and tap its MIDI download. Back returns to the app.");
        hint.setTextColor(Ui.INK);
        hint.setTypeface(Ui.font(this));
        hint.setTextSize(18);
        hint.setPadding(24, 16, 24, 16);
        root.addView(hint);

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);              // most MIDI sites need it; no app bridge is exposed
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                return !"https".equals(scheme) && !"http".equals(scheme);     // no app launches from web pages
            }
        });
        web.setDownloadListener((url, agent, disposition, mime, length) ->
                download(url, agent, URLUtil.guessFileName(url, disposition, mime)));
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        web.loadUrl("https://duckduckgo.com/?q=" + Uri.encode(getIntent().getStringExtra(QUERY) + " midi download"));
    }

    private void download(String url, String agent, String fileName) {
        if (!URLUtil.isNetworkUrl(url)) {
            toast("This site hides its download. Try another, or save it in Chrome and use Open a file.");
            return;
        }
        String cookies = CookieManager.getInstance().getCookie(url);
        String referer = web.getUrl();
        toast("Downloading " + fileName);
        new Thread(() -> {
            try {
                byte[] midi = extract(fetch(url, agent, cookies, referer));
                try (FileOutputStream out = new FileOutputStream(new File(getCacheDir(), DOWNLOAD))) {
                    out.write(midi);
                }
                ui.post(() -> {
                    setResult(RESULT_OK, new Intent().putExtra(NAME, fileName));
                    finish();
                });
            } catch (Exception e) {
                ui.post(() -> toast(e.getMessage() != null ? e.getMessage() : "Download failed"));
            }
        }).start();
    }

    private static byte[] fetch(String url, String agent, String cookies, String referer) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", agent);
        if (cookies != null) c.setRequestProperty("Cookie", cookies);
        if (referer != null) c.setRequestProperty("Referer", referer);
        try (InputStream in = c.getInputStream()) {
            return read(in);
        } finally {
            c.disconnect();
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        for (int n; (n = in.read(buffer)) > 0; ) {
            out.write(buffer, 0, n);
            if (out.size() > Midi.MAX_BYTES) throw new IOException("That download is too large to be a MIDI song");
        }
        return out.toByteArray();
    }

    /** The MIDI bytes themselves, or the first MIDI file inside a zip. */
    private static byte[] extract(byte[] data) throws IOException {
        if (Midi.looksLikeMidi(data)) return data;
        if (data.length > 4 && data[0] == 'P' && data[1] == 'K') {
            try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(data))) {
                ZipEntry entry;
                for (int i = 0; i < 100 && (entry = zip.getNextEntry()) != null; i++) {
                    if (entry.isDirectory()) continue;
                    byte[] content = read(zip);                  // read() enforces the size limit
                    if (Midi.looksLikeMidi(content)) return content;
                }
            }
        }
        throw new IOException("That download is not a MIDI file");
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }
}
