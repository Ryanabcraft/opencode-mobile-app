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
    static final String RUNTIME_VERSION = "v2.6.1";
    static final String RELEASE = "https://github.com/Ryanabcraft/opencode-for-celular/releases/download/runtime-" + RUNTIME_VERSION + "/";
    static final int PORT = 4096;
    static final int PICK_FOLDER = 42;

    private TextView logView;
    private ProgressBar progress;
    private WebView webView;
    private LinearLayout setupLayout;
    private Button startButton;
    private TextView folderLabel;
    private File projectDir;
    private volatile boolean serverStarted = false;

    File runtimeDir() { return new File(getFilesDir(), "runtime"); }
    File binFile() { return new File(runtimeDir(), "opencode.bin"); }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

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
        sub.setText("OpenCode " + RUNTIME_VERSION + " rodando nativo no celular");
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
        download(RELEASE + "opencode-shim-aarch64.so", new File(runtimeDir(), "opencode-shim.so"), false);
        download(RELEASE + "libopentui-aarch64.so", new File(runtimeDir(), "libopentui.so"), false);
        download(RELEASE + "opencode-aarch64.bin.gz", binFile(), true);
        //noinspection ResultOfMethodCallIgnored
        binFile().setExecutable(true, false);
        log("Runtime pronto.");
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
        env.put("PATH", "/system/bin:/system/xbin");
        Process process = pb.start();
        serverStarted = true;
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

    void openWebView(String url) {
        webView = new WebView(this);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedHttpAuthRequest(WebView view,
                    android.webkit.HttpAuthHandler handler, String host, String realm) {
                handler.proceed("opencode", serverPassword());
            }
        });
        webView.setWebChromeClient(new WebChromeClient());
        setContentView(webView);
        webView.loadUrl(url);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
