package br.ryanabcraft.opencodemobile;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.zip.GZIPInputStream;

public class MainActivity extends Activity {
    // Sem versão fixa: o app descobre o runtime mais novo no GitHub.
    String latestRuntimeVersion() throws Exception {
        String json = httpGet("https://api.github.com/repos/Ryanabcraft/opencode-for-celular/releases?per_page=10");
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"tag_name\"\\s*:\\s*\"runtime-(v[0-9.]+)\"").matcher(json);
        if (m.find()) return m.group(1);
        throw new Exception("nenhum runtime publicado");
    }
    static final int PORT = 4096;
    static final int PICK_FOLDER = 42;

    private TextView logView;
    private ProgressBar progress;
    private WebView webView;
    private LinearLayout setupLayout;
    private Button startButton;
    private Button updateButton;
    private String updateApkUrl;
    private String newRuntimeVersion;
    private TextView folderLabel;
    private File projectDir;
    private volatile boolean serverStarted = false;

    String projectDirPath() { return projectDir.getAbsolutePath(); }

    File runtimeDir() { return new File(getFilesDir(), "runtime"); }
    File binFile() { return new File(runtimeDir(), "opencode.bin"); }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);

        SharedPreferences prefs = getSharedPreferences("app", MODE_PRIVATE);
        String saved = prefs.getString("projectDir", null);
        projectDir = saved != null ? new File(saved)
                : new File(getExternalFilesDir(null), "projetos");
        //noinspection ResultOfMethodCallIgnored
        projectDir.mkdirs();

        setupLayout = new LinearLayout(this);
        setupLayout.setOrientation(LinearLayout.VERTICAL);
        setupLayout.setBackgroundColor(Color.parseColor("#0a0a0a"));
        int pad = dp(20);
        setupLayout.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("opencode");
        title.setTextColor(Color.WHITE);
        title.setTextSize(34);
        title.setGravity(Gravity.CENTER);
        setupLayout.addView(title);

        TextView sub = new TextView(this);
        sub.setText("OpenCode rodando nativo no celular");
        sub.setTextColor(Color.parseColor("#9a9a9a"));
        sub.setGravity(Gravity.CENTER);
        setupLayout.addView(sub);

        folderLabel = new TextView(this);
        folderLabel.setTextColor(Color.parseColor("#cccccc"));
        folderLabel.setPadding(0, dp(24), 0, dp(8));
        updateFolderLabel();
        setupLayout.addView(folderLabel);

        Button pick = new Button(this);
        pick.setText("Escolher pasta do projeto");
        pick.setOnClickListener(v -> pickFolder());
        setupLayout.addView(pick);

        startButton = new Button(this);
        startButton.setText(binFile().exists() ? "Abrir OpenCode" : "Baixar runtime e abrir");
        startButton.setOnClickListener(v -> start());
        setupLayout.addView(startButton);

        updateButton = new Button(this);
        updateButton.setVisibility(View.GONE);
        updateButton.setOnClickListener(v -> applyUpdate());
        setupLayout.addView(updateButton);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setVisibility(View.GONE);
        setupLayout.addView(progress);

        ScrollView scroll = new ScrollView(this);
        logView = new TextView(this);
        logView.setTextColor(Color.parseColor("#8f8f8f"));
        logView.setTextSize(12);
        scroll.addView(logView);
        setupLayout.addView(scroll);

        setContentView(setupLayout);
        checkUpdates();
        // Warm-up: cria a WebView escondida já, Chromium inicializa
        // enquanto o servidor sobe, em vez de travar na abertura.
        try { webView = new WebView(this); } catch (Exception ignored) {}
    }

    String httpGet(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setRequestProperty("User-Agent", "opencode-mobile-app");
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    void checkUpdates() {
        new Thread(() -> {
            try {
                String json = httpGet("https://api.github.com/repos/Ryanabcraft/opencode-mobile-app/releases/latest");
                java.util.regex.Matcher tag = java.util.regex.Pattern
                        .compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
                java.util.regex.Matcher apk = java.util.regex.Pattern
                        .compile("\"browser_download_url\"\\s*:\\s*\"([^\"]+\\.apk)\"").matcher(json);
                if (tag.find() && apk.find()) {
                    String t = tag.group(1);
                    String mine = BuildInfo.SHA.length() >= 7 ? BuildInfo.SHA.substring(0, 7) : BuildInfo.SHA;
                    if (!t.endsWith(mine)) {
                        updateApkUrl = apk.group(1);
                        runOnUiThread(() -> {
                            updateButton.setText("Atualizar app (" + t + ")");
                            updateButton.setVisibility(View.VISIBLE);
                        });
                        log("Nova versão do app: " + t);
                    }
                }
            } catch (Exception e) {
                log("Checagem de update do app falhou: " + e.getMessage());
            }
            try {
                String json = httpGet("https://api.github.com/repos/Ryanabcraft/opencode-for-celular/releases?per_page=10");
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("\"tag_name\"\\s*:\\s*\"runtime-(v[0-9.]+)\"").matcher(json);
                String installed = getSharedPreferences("app", MODE_PRIVATE)
                        .getString("runtimeVersion", "");
                if (m.find() && !m.group(1).equals(installed) && binFile().exists()) {
                    newRuntimeVersion = m.group(1);
                    runOnUiThread(() -> {
                        updateButton.setText("Atualizar OpenCode para " + newRuntimeVersion);
                        updateButton.setVisibility(View.VISIBLE);
                    });
                    log("Novo runtime: " + newRuntimeVersion);
                }
            } catch (Exception e) {
                log("Checagem de update do runtime falhou: " + e.getMessage());
            }
        }).start();
    }

    void applyUpdate() {
        updateButton.setEnabled(false);
        new Thread(() -> {
            try {
                if (updateApkUrl != null) {
                    File apk = new File(getExternalCacheDir(), "update.apk");
                    download(updateApkUrl, apk, false);
                    runOnUiThread(() -> installApk(apk));
                } else if (newRuntimeVersion != null) {
                    String base = "https://github.com/Ryanabcraft/opencode-for-celular/releases/download/runtime-"
                            + newRuntimeVersion + "/";
                    download(base + "opencode-shim-aarch64.so", new File(runtimeDir(), "opencode-shim.so"), false);
                    download(base + "libopentui-aarch64.so", new File(runtimeDir(), "libopentui.so"), false);
                    download(base + "opencode-aarch64.bin.gz", binFile(), true);
                    binFile().setExecutable(true, false);
                    getSharedPreferences("app", MODE_PRIVATE).edit()
                            .putString("runtimeVersion", newRuntimeVersion).apply();
                    log("Runtime atualizado para " + newRuntimeVersion + ". Fecha e abre o app.");
                    runOnUiThread(() -> updateButton.setVisibility(View.GONE));
                }
            } catch (Exception e) {
                log("Update falhou: " + e.getMessage());
                runOnUiThread(() -> updateButton.setEnabled(true));
            }
        }).start();
    }

    void installApk(File apk) {
        new Thread(() -> {
            try {
                android.content.pm.PackageInstaller installer =
                        getPackageManager().getPackageInstaller();
                android.content.pm.PackageInstaller.SessionParams params =
                        new android.content.pm.PackageInstaller.SessionParams(
                                android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setAppPackageName(getPackageName());
                int sessionId = installer.createSession(params);
                android.content.pm.PackageInstaller.Session session =
                        installer.openSession(sessionId);
                try (java.io.OutputStream out = session.openWrite("update.apk", 0, apk.length());
                     java.io.FileInputStream in = new java.io.FileInputStream(apk)) {
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    session.fsync(out);
                }
                Intent intent = new Intent(this, InstallReceiver.class);
                android.app.PendingIntent pending = android.app.PendingIntent.getBroadcast(
                        this, sessionId, intent,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT
                                | android.app.PendingIntent.FLAG_MUTABLE);
                session.commit(pending.getIntentSender());
                session.close();
                log("Instalador aberto, confirma aí.");
            } catch (Exception e) {
                log("Instalação falhou: " + e.getMessage());
            }
        }).start();
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    void updateFolderLabel() {
        folderLabel.setText("Pasta: " + projectDir.getAbsolutePath());
    }

    void log(String s) {
        runOnUiThread(() -> logView.append(s + "\n"));
    }

    void pickFolder() {
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
                log("Conceda acesso a todos os arquivos e escolha a pasta de novo.");
                return;
            } catch (Exception ignored) {}
        }
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        startActivityForResult(i, PICK_FOLDER);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_FOLDER || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        String path = treeUriToPath(uri);
        if (path == null) {
            log("Não consegui converter essa pasta para caminho real.");
            return;
        }
        projectDir = new File(path);
        getSharedPreferences("app", MODE_PRIVATE).edit()
                .putString("projectDir", path).apply();
        updateFolderLabel();
        log("Pasta escolhida: " + path);
    }

    String treeUriToPath(Uri uri) {
        try {
            String docId = android.provider.DocumentsContract.getTreeDocumentId(uri);
            String[] parts = docId.split(":", 2);
            if (parts.length < 2) return null;
            if ("primary".equals(parts[0])) {
                return Environment.getExternalStorageDirectory().getAbsolutePath() + "/" + parts[1];
            }
            return "/storage/" + parts[0] + "/" + parts[1];
        } catch (Exception e) {
            return null;
        }
    }

    void start() {
        startButton.setEnabled(false);
        new Thread(() -> {
            try {
                if (!binFile().exists()) downloadRuntime();
                startServer();
                waitForServer();
                String url = pairingUrl();
                runOnUiThread(() -> openWebView(url));
            } catch (Exception e) {
                log("Erro: " + e.getMessage());
                runOnUiThread(() -> startButton.setEnabled(true));
            }
        }).start();
    }

    void downloadRuntime() throws Exception {
        runtimeDir().mkdirs();
        String version = latestRuntimeVersion();
        String base = "https://github.com/Ryanabcraft/opencode-for-celular/releases/download/runtime-"
                + version + "/";
        log("Baixando OpenCode " + version + "...");
        download(base + "opencode-shim-aarch64.so", new File(runtimeDir(), "opencode-shim.so"), false);
        download(base + "libopentui-aarch64.so", new File(runtimeDir(), "libopentui.so"), false);
        download(base + "opencode-aarch64.bin.gz", binFile(), true);
        binFile().setExecutable(true, false);
        getSharedPreferences("app", MODE_PRIVATE).edit()
                .putString("runtimeVersion", version).apply();
        log("Runtime " + version + " pronto.");
    }

    void download(String url, File dest, boolean gunzip) throws Exception {
        log("Baixando " + dest.getName() + "...");
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setInstanceFollowRedirects(true);
        int total = conn.getContentLength();
        InputStream in = conn.getInputStream();
        if (gunzip) in = new GZIPInputStream(in);
        File tmp = new File(dest.getAbsolutePath() + ".part");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[1 << 16];
            long done = 0;
            int n;
            runOnUiThread(() -> {
                progress.setVisibility(View.VISIBLE);
                progress.setMax(100);
            });
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                done += n;
                if (total > 0 && !gunzip) {
                    int pct = (int) (done * 100 / total);
                    runOnUiThread(() -> progress.setProgress(pct));
                } else if (total > 0) {
                    // total é do .gz; progresso aproximado pelo lido bruto não é
                    // acessível aqui, então mostra indeterminado
                    runOnUiThread(() -> progress.setIndeterminate(true));
                }
            }
        }
        in.close();
        if (!tmp.renameTo(dest)) throw new Exception("falha ao salvar " + dest.getName());
        runOnUiThread(() -> progress.setVisibility(View.GONE));
    }

    void startServer() throws Exception {
        if (serverStarted) return;
        File home = new File(getFilesDir(), "home");
        File tmp = new File(getCacheDir(), "tmp");
        home.mkdirs();
        tmp.mkdirs();
        projectDir.mkdirs();

        ProcessBuilder pb = new ProcessBuilder(
                binFile().getAbsolutePath(), "serve",
                "--hostname", "127.0.0.1", "--port", String.valueOf(PORT));
        pb.directory(projectDir);
        pb.redirectErrorStream(true);
        java.util.Map<String, String> env = pb.environment();
        env.put("HOME", home.getAbsolutePath());
        env.put("TMPDIR", tmp.getAbsolutePath());
        env.put("LD_PRELOAD", new File(runtimeDir(), "opencode-shim.so").getAbsolutePath());
        env.put("OPENTUI_LIB_PATH", new File(runtimeDir(), "libopentui.so").getAbsolutePath());
        env.put("OPENCODE_DISABLE_FILEWATCHER", "1");
        env.put("OPENCODE_DISABLE_FFF", "1");
        env.put("OPENCODE_DISABLE_AUTOUPDATE", "1");
        env.put("OPENCODE_SERVER_PASSWORD", serverPassword());
        env.put("SHELL", "/system/bin/sh");
        env.put("OPENCODE_DISABLE_MODELS_FETCH", "1");
        env.put("BUN_OPTIONS", "--smol");
        env.put("OPENCODE_DISABLE_CLAUDE_CODE", "1");
        env.put("DO_NOT_TRACK", "1");
        env.put("OPENCODE_DISABLE_TELEMETRY", "1");
        env.put("OPENCODE_DISABLE_SHARE", "1");
        env.put("BUN_CONFIG_MAX_HTTP_REQUESTS", "8");
        env.put("UV_THREADPOOL_SIZE", "2");
        env.put("MALLOC_ARENA_MAX", "2");
        // config leve: sem LSP/formatador/watcher pesando no celular
        env.put("OPENCODE_CONFIG_CONTENT",
            "{\"lsp\":false,\"formatter\":false,\"snapshot\":false,\"plugin\":[],\"mcp\":{},\"share\":\"disabled\",\"autoupdate\":false,\"compaction\":{\"auto\":false}}");
        env.put("PATH", "/system/bin:/system/xbin");
        Process process = pb.start();
        serverStarted = true;
        // Prioridade maior pro servidor (se o Android deixar).
        try {
            Object pid = process.getClass().getMethod("pid").invoke(process);
            Runtime.getRuntime().exec(new String[]{"renice", "-5", String.valueOf(pid)});
        } catch (Exception ignored) {}
        ServerService.process = process;
        startService(new Intent(this, ServerService.class));
        new Thread(() -> {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) log(line);
            } catch (Exception ignored) {}
        }).start();
        log("Servidor iniciando na pasta " + projectDir.getAbsolutePath());
    }

    void waitForServer() throws Exception {
        long deadline = System.currentTimeMillis() + 120_000;
        while (System.currentTimeMillis() < deadline) {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(
                        "http://127.0.0.1:" + PORT + "/").openConnection();
                c.setConnectTimeout(2000);
                c.setReadTimeout(2000);
                int code = c.getResponseCode();
                if (code > 0) {
                    log("Servidor respondeu (HTTP " + code + ").");
                    return;
                }
            } catch (Exception ignored) {
                Thread.sleep(1000);
            }
        }
        throw new Exception("servidor não respondeu em 2 minutos");
    }

    String pairingUrl() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(
                    "http://127.0.0.1:" + PORT + "/api/pair").openConnection();
            c.setRequestMethod("POST");
            String basic = android.util.Base64.encodeToString(
                    ("opencode:" + serverPassword()).getBytes("UTF-8"),
                    android.util.Base64.NO_WRAP);
            c.setRequestProperty("Authorization", "Basic " + basic);
            c.setRequestProperty("Content-Type", "application/json");
            c.setDoOutput(true);
            c.getOutputStream().write("{}".getBytes("UTF-8"));
            int code = c.getResponseCode();
            InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            log("Pair HTTP " + code);
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\"code\"\\s*:\\s*\"([^\"]+)\"").matcher(sb.toString());
            if (m.find()) return "http://127.0.0.1:" + PORT + "/auth/connect/" + m.group(1);
            log("Resposta pair: " + sb);
        } catch (Exception e) {
            log("Pair falhou: " + e.getMessage());
        }
        return "http://127.0.0.1:" + PORT + "/";
    }

    String serverPassword() {
        SharedPreferences prefs = getSharedPreferences("app", MODE_PRIVATE);
        String pw = prefs.getString("serverPassword", null);
        if (pw == null) {
            byte[] b = new byte[24];
            new java.security.SecureRandom().nextBytes(b);
            pw = android.util.Base64.encodeToString(b,
                    android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP);
            prefs.edit().putString("serverPassword", pw).apply();
        }
        return pw;
    }

    android.webkit.WebResourceResponse cachedAsset(String url, String path) throws Exception {
        File dir = new File(getFilesDir(), "uicache");
        dir.mkdirs();
        String name = path.replaceAll("[^A-Za-z0-9._-]", "_");
        File f = new File(dir, name);
        if (!f.exists() || f.length() == 0) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(15000);
            if (c.getResponseCode() != 200) return null;
            File tmp = new File(dir, name + ".part");
            try (InputStream in = c.getInputStream();
                 FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            if (!tmp.renameTo(f)) return null;
        }
        String mime = "application/octet-stream";
        if (path.endsWith(".js") || path.endsWith(".mjs")) mime = "text/javascript";
        else if (path.endsWith(".css")) mime = "text/css";
        else if (path.endsWith(".json")) mime = "application/json";
        else if (path.endsWith(".svg")) mime = "image/svg+xml";
        else if (path.endsWith(".png")) mime = "image/png";
        else if (path.endsWith(".jpg") || path.endsWith(".jpeg")) mime = "image/jpeg";
        else if (path.endsWith(".webp")) mime = "image/webp";
        else if (path.endsWith(".ico")) mime = "image/x-icon";
        else if (path.endsWith(".html")) mime = "text/html";
        java.util.Map<String, String> headers = new java.util.HashMap<>();
        headers.put("Cache-Control", "public, max-age=31536000, immutable");
        return new android.webkit.WebResourceResponse(mime, "utf-8", 200, "OK",
                headers, new java.io.FileInputStream(f));
    }

    void openWebView(String url) {
        if (webView == null) webView = new WebView(this);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setRenderPriority(WebSettings.RenderPriority.HIGH);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setTextZoom(100);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setGeolocationEnabled(false);
        s.setSaveFormData(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        if (Build.VERSION.SDK_INT >= 26) s.setSafeBrowsingEnabled(false);
        webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true);
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setInitialScale(75);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                // Limita a interface a ~15 FPS: streaming de tokens nao precisa de 90.
                view.evaluateJavascript(
                    "(function(){if(window.__ocThrottle)return;window.__ocThrottle=1;"
                    + "var raf=window.requestAnimationFrame.bind(window),last=0,queue=[];"
                    + "window.requestAnimationFrame=function(cb){queue.push(cb);"
                    + "if(queue.length>1)return 0;"
                    + "var run=function(t){if(t-last<66){raf(run);return}last=t;"
                    + "var q=queue;queue=[];q.forEach(function(c){try{c(t)}catch(e){}})};"
                    + "raf(run);return 0};"
                    + "if(navigator.serviceWorker){navigator.serviceWorker.register="
                    + "function(){return Promise.reject(new Error('off'))}}"
                    + "})();", null);
            }
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view, android.webkit.WebResourceRequest request) {
                String u = request.getUrl().toString();
                if (u.endsWith("/sw.js") || u.endsWith("/registerSW.js")
                        || u.contains(".woff2") || u.contains(".woff")) {
                    return new android.webkit.WebResourceResponse(
                            "text/plain", "utf-8", new java.io.ByteArrayInputStream(new byte[0]));
                }
                // Cache em disco dos assets da UI: nas próximas aberturas
                // o servidor nem acorda pra servir JS/CSS.
                String path = request.getUrl().getPath();
                if (path != null && (path.startsWith("/_assets/") || path.startsWith("/icons/"))) {
                    try {
                        return cachedAsset(u, path);
                    } catch (Exception ignored) {
                        return null;
                    }
                }
                return null;
            }
            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(
                    "(function(){var st=document.createElement('style');"
                    + "st.textContent='*{animation:none !important;transition:none !important;"
                    + "backdrop-filter:none !important;-webkit-backdrop-filter:none !important;"
                    + "filter:none !important;box-shadow:none !important;text-shadow:none !important;"
                    + "scroll-behavior:auto !important;will-change:auto !important;"
                    + "text-rendering:optimizeSpeed !important}"
                    + "html{font-size:15px}canvas{display:none !important}"
                    + "*::before,*::after{animation:none !important;transition:none !important}"
                    + "img,video,canvas{max-width:100%}"
                    + "[class*=message],[class*=session],[class*=part]{content-visibility:auto;"
                    + "contain-intrinsic-size:auto 80px}';"
                    + "document.head.appendChild(st);})();", null);
            }
            @Override
            public void onReceivedHttpAuthRequest(WebView view,
                    android.webkit.HttpAuthHandler handler, String host, String realm) {
                handler.proceed("opencode", serverPassword());
            }
        });
        webView.setWebChromeClient(new WebChromeClient());
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(webView);
        webView.loadUrl(url);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
