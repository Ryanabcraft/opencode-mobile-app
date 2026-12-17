package br.ryanabcraft.opencodemobile;

import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Interface leve nativa completa: fala direto com a API local do OpenCode,
 * sem WebView. Sessões, chat, modelos, agentes, comandos, arquivos, diff,
 * terminal, MCP, config e permissões/perguntas (forms).
 * Parsing sempre defensivo: formato inesperado vira erro visível, nunca crash.
 */
public class LightUi {
    private final MainActivity act;
    private LinearLayout root;
    private LinearLayout listBox;
    private ScrollView scroll;
    private TextView status;
    private TextView headerTitle;
    private EditText input;
    private Button sendBtn;
    private Button stopBtn;
    private Button modelBtn;
    private LinearLayout slashBar;
    private HorizontalScrollView slashScroll;

    private String sessionId;
    private String sessionTitle = "";
    private String currentAgent = "";
    private boolean inPanel = false;
    private String panelTitle = "";
    private String filesPath = null;

    private volatile boolean sseRunning = false;
    private volatile long lastRefresh = 0;
    private volatile boolean refreshQueued = false;
    private final List<String[]> models = new ArrayList<>(); // [providerID, modelID, label]
    private final List<String[]> commands = new ArrayList<>(); // [name, description]
    private volatile boolean commandsLoaded = false;
    private String currentModelLabel = "modelo";
    private volatile boolean working = false;
    private volatile boolean pollRunning = false;
    private volatile boolean formPollRunning = false;
    private volatile boolean formDialogOpen = false;
    private String lastFormKey = "";
    private String lastRenderSignature = "";
    private JSONArray lastSessions = new JSONArray();
    private String sessionFilter = "";

    static final int BG = Color.parseColor("#0a0a0a");
    static final int CARD = Color.parseColor("#1c1c1c");
    static final int CARD2 = Color.parseColor("#262626");
    static final int TEXT = Color.WHITE;
    static final int MUTED = Color.parseColor("#9a9a9a");
    static final int ACCENT = Color.parseColor("#7cc7ff");
    static final int GREEN = Color.parseColor("#7ee787");
    static final int RED = Color.parseColor("#ff7b72");

    public LightUi(MainActivity act) { this.act = act; }

    int dp(int v) { return act.dp(v); }

    GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    TextView text(String s, int size, int color) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    Button button(String s) {
        Button b = new Button(act);
        b.setText(s);
        b.setTextColor(TEXT);
        b.setBackground(round(CARD2, 10));
        b.setAllCaps(false);
        return b;
    }

    LinearLayout.LayoutParams matchWrap(int bottomMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(bottomMarginDp);
        return lp;
    }

    public View build() {
        root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout header = new LinearLayout(act);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(10), dp(12), dp(10));
        Button back = button("‹");
        back.setTextSize(20);
        back.setOnClickListener(v -> onBack());
        header.addView(back);
        headerTitle = text("opencode", 18, TEXT);
        headerTitle.setTypeface(Typeface.DEFAULT_BOLD);
        headerTitle.setPadding(dp(12), 0, 0, 0);
        headerTitle.setMaxLines(1);
        header.addView(headerTitle, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        modelBtn = button(currentModelLabel);
        modelBtn.setVisibility(View.GONE);
        modelBtn.setOnClickListener(v -> pickModel());
        header.addView(modelBtn);
        Button newBtn = button("+ Nova");
        newBtn.setOnClickListener(v -> newSession());
        header.addView(newBtn);
        Button menuBtn = button("⋯");
        menuBtn.setTextSize(20);
        menuBtn.setOnClickListener(v -> showMenu());
        header.addView(menuBtn);
        root.addView(header);

        status = text("", 12, MUTED);
        status.setPadding(dp(16), 0, dp(16), dp(4));
        root.addView(status);

        scroll = new ScrollView(act);
        listBox = new LinearLayout(act);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(dp(12), dp(4), dp(12), dp(12));
        scroll.addView(listBox);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        slashScroll = new HorizontalScrollView(act);
        slashBar = new LinearLayout(act);
        slashBar.setOrientation(LinearLayout.HORIZONTAL);
        slashBar.setPadding(dp(12), dp(4), dp(12), dp(4));
        slashScroll.addView(slashBar);
        slashScroll.setVisibility(View.GONE);
        root.addView(slashScroll);

        LinearLayout bottom = new LinearLayout(act);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(12), dp(8), dp(12), dp(12));
        input = new EditText(act);
        input.setHint("Mensagem... (/ para comandos)");
        input.setHintTextColor(MUTED);
        input.setTextColor(TEXT);
        input.setBackground(round(CARD, 14));
        input.setPadding(dp(14), dp(10), dp(14), dp(10));
        input.setMaxLines(4);
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { updateSlashBar(); }
            public void afterTextChanged(Editable s) {}
        });
        bottom.addView(input, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        stopBtn = button("Parar");
        stopBtn.setVisibility(View.GONE);
        stopBtn.setOnClickListener(v -> interrupt());
        bottom.addView(stopBtn);
        sendBtn = button("Enviar");
        sendBtn.setBackground(round(Color.parseColor("#f5f5f5"), 14));
        sendBtn.setTextColor(Color.BLACK);
        sendBtn.setOnClickListener(v -> send());
        bottom.addView(sendBtn);
        root.addView(bottom);

        loadSessions();
        loadCommands();
        startSse();
        startFormPoll();
        return root;
    }

    public boolean onBack() {
        if (inPanel) {
            inPanel = false;
            if (sessionId != null) {
                headerTitle.setText(sessionTitle);
                lastRenderSignature = "";
                loadMessages();
            } else {
                headerTitle.setText("opencode");
                renderSessions(lastSessions, null);
            }
            return true;
        }
        if (sessionId != null) {
            sessionId = null;
            working = false;
            lastRenderSignature = "";
            modelBtn.setVisibility(View.GONE);
            stopBtn.setVisibility(View.GONE);
            headerTitle.setText("opencode");
            loadSessions();
            return true;
        }
        return false;
    }

    void setStatus(String s) {
        act.runOnUiThread(() -> { try { status.setText(s); } catch (Exception ignored) {} });
    }

    void showMenu() {
        final String[] items = {
                "Sessões", "Nova sessão", "Modelo", "Agente", "Comandos", "Skills",
                "Arquivos", "Diff da sessão", "Diff do git (vcs)", "Terminal (shell)",
                "Compactar sessão", "Renomear sessão", "Fork da sessão", "Excluir sessão",
                "Status", "Providers", "MCPs", "Configurações do servidor"};
        new AlertDialog.Builder(act)
                .setTitle("OpenCode")
                .setItems(items, (d, which) -> {
                    try { menuAction(items[which]); }
                    catch (Exception e) { setStatus("Erro menu: " + e.getMessage()); }
                })
                .show();
    }

    void menuAction(String item) {
        switch (item) {
            case "Sessões": inPanel = false; sessionId = null; headerTitle.setText("opencode");
                modelBtn.setVisibility(View.GONE); stopBtn.setVisibility(View.GONE); loadSessions(); break;
            case "Nova sessão": newSession(); break;
            case "Modelo": pickModel(); break;
            case "Agente": pickAgent(); break;
            case "Comandos": showCommandsPanel(); break;
            case "Skills": showListPanel("Skills", "/api/skill", "skills"); break;
            case "Arquivos": showFiles(filesPath != null ? filesPath : act.projectDirPath()); break;
            case "Diff da sessão": showDiff(false); break;
            case "Diff do git (vcs)": showDiff(true); break;
            case "Terminal (shell)": terminalDialog(); break;
            case "Compactar sessão": compactSession(); break;
            case "Renomear sessão": renameSessionDialog(sessionId, sessionTitle); break;
            case "Fork da sessão": forkSession(sessionId); break;
            case "Excluir sessão": deleteSessionDialog(sessionId, sessionTitle); break;
            case "Status": showStatusPanel(); break;
            case "Providers": showListPanel("Providers", "/api/provider", "providers"); break;
            case "MCPs": showListPanel("MCPs", "/api/mcp", "mcp"); break;
            case "Configurações do servidor": showConfigPanel(); break;
        }
    }

    boolean needSession() {
        if (sessionId == null) { setStatus("Abre ou cria uma sessão primeiro."); return true; }
        return false;
    }

    void openPanel(String title) {
        inPanel = true;
        panelTitle = title;
        headerTitle.setText(title);
        listBox.removeAllViews();
        scroll.post(() -> scroll.scrollTo(0, 0));
    }

    // ---------- HTTP ----------
    static class Resp { int code; String body = ""; }

    Resp api(String method, String path, String jsonBody) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(
                "http://127.0.0.1:" + MainActivity.PORT + path).openConnection();
        c.setRequestMethod(method);
        String basic = android.util.Base64.encodeToString(
                ("opencode:" + act.serverPassword()).getBytes("UTF-8"),
                android.util.Base64.NO_WRAP);
        c.setRequestProperty("Authorization", "Basic " + basic);
        c.setRequestProperty("Content-Type", "application/json");
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        if (jsonBody != null) {
            c.setDoOutput(true);
            c.getOutputStream().write(jsonBody.getBytes("UTF-8"));
        }
        Resp r = new Resp();
        r.code = c.getResponseCode();
        InputStream in = r.code < 400 ? c.getInputStream() : c.getErrorStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
            }
        }
        r.body = sb.toString();
        if (r.code >= 400) {
            String err = r.body.length() > 200 ? r.body.substring(0, 200) : r.body;
            setStatus(method + " " + path + " → HTTP " + r.code + " " + err);
            act.log(method + " " + path + " HTTP " + r.code + " " + err);
        }
        return r;
    }

    JSONArray asArray(String body, String... keys) {
        try {
            if (body == null) return new JSONArray();
            String t = body.trim();
            if (t.startsWith("[")) return new JSONArray(t);
            JSONObject o = new JSONObject(t);
            for (String k : keys) {
                if (o.optJSONArray(k) != null) return o.optJSONArray(k);
            }
            for (String k : new String[]{"data", "sessions", "messages", "items",
                    "models", "providers", "agents", "commands", "skills", "files",
                    "entries", "forms", "mcp", "servers"}) {
                if (o.optJSONArray(k) != null) return o.optJSONArray(k);
            }
            // mapa id -> objeto vira lista de objetos com id
            JSONArray out = new JSONArray();
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                Object v = o.opt(k);
                if (v instanceof JSONObject) {
                    JSONObject copy = new JSONObject(v.toString());
                    if (copy.optString("id", "").isEmpty()) copy.put("id", k);
                    out.put(copy);
                }
            }
            return out;
        } catch (Exception ignored) {}
        return new JSONArray();
    }

    String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    String prettyJson(String body) {
        try {
            String t = body.trim();
            if (t.startsWith("{")) return new JSONObject(t).toString(2);
            if (t.startsWith("[")) return new JSONArray(t).toString(2);
        } catch (Exception ignored) {}
        return body;
    }

    String firstString(JSONObject o, String... keys) {
        for (String k : keys) {
            String v = o.optString(k, "");
            if (!v.isEmpty() && !v.equals("null")) return v;
        }
        return "";
    }

    // ---------- Sessões ----------
    void loadSessions() {
        setStatus("Carregando sessões...");
        new Thread(() -> {
            try {
                Resp r = api("GET", "/api/session?limit=50", null);
                JSONArray arr = asArray(r.body, "data");
                lastSessions = arr;
                act.runOnUiThread(() -> { if (!inPanel && sessionId == null) renderSessions(arr, r); });
            } catch (Exception e) {
                setStatus("Erro sessões: " + e.getMessage());
            }
        }).start();
    }

    void renderSessions(JSONArray arr, Resp r) {
        listBox.removeAllViews();
        EditText search = new EditText(act);
        search.setHint("Buscar sessão...");
        search.setHintTextColor(MUTED);
        search.setTextColor(TEXT);
        search.setText(sessionFilter);
        search.setSelection(search.getText().length());
        search.setBackground(round(CARD, 12));
        search.setPadding(dp(14), dp(8), dp(14), dp(8));
        search.setLayoutParams(matchWrap(10));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                String f = s.toString();
                if (!f.equals(sessionFilter)) {
                    sessionFilter = f;
                    renderSessions(lastSessions, null);
                    // devolve foco pra busca
                    if (listBox.getChildCount() > 0) {
                        View first = listBox.getChildAt(0);
                        first.requestFocus();
                        if (first instanceof EditText) {
                            ((EditText) first).setSelection(((EditText) first).getText().length());
                        }
                    }
                }
            }
            public void afterTextChanged(Editable s) {}
        });
        listBox.addView(search);

        int shown = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject s = arr.optJSONObject(i);
            if (s == null) continue;
            if (s.optJSONObject("data") != null && s.optString("id", "").isEmpty())
                s = s.optJSONObject("data");
            final String id = s.optString("id", "");
            if (id.isEmpty()) continue;
            String title = s.optString("title", "");
            if (title.isEmpty() || title.equals("null"))
                title = "Sessão " + id.substring(0, Math.min(8, id.length()));
            if (!sessionFilter.isEmpty()
                    && !title.toLowerCase().contains(sessionFilter.toLowerCase())) continue;
            shown++;
            LinearLayout card = new LinearLayout(act);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(round(CARD, 14));
            card.setPadding(dp(16), dp(14), dp(16), dp(14));
            card.setLayoutParams(matchWrap(10));
            TextView tt = text(title, 16, TEXT);
            tt.setMaxLines(2);
            card.addView(tt);
            String sub = s.optString("agent", "");
            JSONObject model = s.optJSONObject("model");
            if (model != null) sub += (sub.isEmpty() ? "" : " · ")
                    + firstString(model, "id", "modelID");
            if (!sub.isEmpty()) card.addView(text(sub, 12, MUTED));
            final String fTitle = title;
            card.setOnClickListener(v -> openSession(id, fTitle));
            card.setOnLongClickListener(v -> {
                new AlertDialog.Builder(act).setTitle(fTitle)
                        .setItems(new String[]{"Abrir", "Renomear", "Fork", "Excluir"},
                                (d, which) -> {
                                    if (which == 0) openSession(id, fTitle);
                                    else if (which == 1) renameSessionDialog(id, fTitle);
                                    else if (which == 2) forkSession(id);
                                    else deleteSessionDialog(id, fTitle);
                                }).show();
                return true;
            });
            listBox.addView(card);
        }
        if (shown == 0) {
            TextView t = text(r != null && r.code >= 400
                    ? "Sem sessões (HTTP " + r.code + "). Toca em + Nova."
                    : "Nenhuma sessão. Toca em + Nova ou manda uma mensagem.", 15, MUTED);
            t.setPadding(dp(8), dp(24), dp(8), dp(8));
            listBox.addView(t);
        }
        setStatus(shown + " sessões · interface leve · segura pra opções");
    }

    void newSession() {
        setStatus("Criando sessão...");
        new Thread(() -> {
            try {
                String id = createSession();
                if (id != null) act.runOnUiThread(() -> openSession(id, "Nova sessão"));
            } catch (Exception e) {
                setStatus("Erro criar sessão: " + e.getMessage());
            }
        }).start();
    }

    String createSession() throws Exception {
        JSONObject body = new JSONObject();
        JSONObject loc = new JSONObject();
        loc.put("directory", act.projectDirPath());
        body.put("location", loc);
        Resp r = api("POST", "/api/session", body.toString());
        if (r.code >= 400) r = api("POST", "/api/session", "{}");
        String id = extractId(r.body);
        if (id == null) setStatus("Criar sessão falhou HTTP " + r.code + ": "
                + r.body.substring(0, Math.min(200, r.body.length())));
        return id;
    }

    String extractId(String body) {
        try {
            JSONObject o = new JSONObject(body.trim());
            if (!o.optString("id", "").isEmpty()) return o.optString("id");
            for (String k : new String[]{"data", "session"}) {
                JSONObject d = o.optJSONObject(k);
                if (d != null && !d.optString("id", "").isEmpty()) return d.optString("id");
            }
        } catch (Exception ignored) {}
        return null;
    }

    void openSession(String id, String title) {
        sessionId = id;
        inPanel = false;
        working = false;
        lastRenderSignature = "";
        sessionTitle = title;
        headerTitle.setText(title);
        modelBtn.setVisibility(View.VISIBLE);
        stopBtn.setVisibility(View.VISIBLE);
        loadMessages();
        loadModels();
    }

    void renameSessionDialog(String id, String current) {
        if (id == null) { setStatus("Abre ou cria uma sessão primeiro."); return; }
        EditText edit = new EditText(act);
        edit.setText(current);
        edit.setSelection(edit.getText().length());
        new AlertDialog.Builder(act).setTitle("Renomear sessão").setView(edit)
                .setPositiveButton("Salvar", (d, w) -> {
                    String title = edit.getText().toString().trim();
                    if (title.isEmpty()) return;
                    new Thread(() -> {
                        try {
                            JSONObject b = new JSONObject();
                            b.put("title", title);
                            Resp r = api("PATCH", "/api/session/" + enc(id), b.toString());
                            if (r.code >= 400) r = api("POST", "/api/session/" + enc(id), b.toString());
                            if (r.code < 400) {
                                setStatus("Renomeada: " + title);
                                if (id.equals(sessionId)) {
                                    sessionTitle = title;
                                    act.runOnUiThread(() -> headerTitle.setText(title));
                                }
                                loadSessions();
                            }
                        } catch (Exception e) { setStatus("Erro renomear: " + e.getMessage()); }
                    }).start();
                })
                .setNegativeButton("Cancelar", null).show();
    }

    void forkSession(String id) {
        if (id == null) { setStatus("Abre ou cria uma sessão primeiro."); return; }
        setStatus("Fazendo fork...");
        new Thread(() -> {
            try {
                Resp r = api("POST", "/api/session/" + enc(id) + "/fork", "{}");
                String newId = extractId(r.body);
                if (r.code < 400 && newId != null) {
                    act.runOnUiThread(() -> openSession(newId, sessionTitle + " (fork)"));
                } else if (r.code < 400) {
                    setStatus("Fork criado."); loadSessions();
                }
            } catch (Exception e) { setStatus("Erro fork: " + e.getMessage()); }
        }).start();
    }

    void deleteSessionDialog(String id, String title) {
        if (id == null) { setStatus("Abre ou cria uma sessão primeiro."); return; }
        new AlertDialog.Builder(act).setTitle("Excluir sessão?")
                .setMessage(title)
                .setPositiveButton("Excluir", (d, w) -> new Thread(() -> {
                    try {
                        Resp r = api("DELETE", "/api/session/" + enc(id), null);
                        if (r.code < 400) {
                            setStatus("Sessão excluída.");
                            if (id.equals(sessionId)) act.runOnUiThread(() -> onBack());
                            loadSessions();
                        }
                    } catch (Exception e) { setStatus("Erro excluir: " + e.getMessage()); }
                }).start())
                .setNegativeButton("Cancelar", null).show();
    }

    void compactSession() {
        if (needSession()) return;
        setStatus("Compactando...");
        new Thread(() -> {
            try {
                Resp r = api("POST", "/api/session/" + enc(sessionId) + "/compact", "{}");
                if (r.code < 400) { setWorking(true, "Compactando..."); loadMessages(); }
            } catch (Exception e) { setStatus("Erro compactar: " + e.getMessage()); }
        }).start();
    }

    // ---------- Parsing defensivo de mensagens ----------
    JSONObject unwrap(JSONObject m) {
        if (m == null) return null;
        JSONObject d = m.optJSONObject("data");
        if (d != null && m.optJSONArray("parts") == null
                && m.optString("type", "").isEmpty()
                && m.optString("role", "").isEmpty()) return d;
        return m;
    }

    String msgId(JSONObject m) {
        String id = m.optString("id", "");
        if (id.isEmpty()) id = m.optString("messageID", "");
        JSONObject info = m.optJSONObject("info");
        if (id.isEmpty() && info != null) id = info.optString("id", "");
        return id;
    }

    long parseTimeValue(Object v) {
        if (v instanceof Number) {
            long n = ((Number) v).longValue();
            if (n > 0 && n < 100000000000L) n *= 1000;
            return n;
        }
        if (v instanceof String) {
            String t = ((String) v).trim();
            if (t.isEmpty()) return 0;
            try {
                long n = Long.parseLong(t);
                if (n > 0 && n < 100000000000L) n *= 1000;
                return n;
            } catch (NumberFormatException ignored) {}
            try { return java.time.Instant.parse(t).toEpochMilli(); }
            catch (Exception ignored) {}
            try { return java.time.OffsetDateTime.parse(t).toInstant().toEpochMilli(); }
            catch (Exception ignored) {}
        }
        return 0;
    }

    long msgCreated(JSONObject m) {
        long t = parseTimeValue(m.opt("createdAt"));
        if (t > 0) return t;
        t = parseTimeValue(m.opt("created"));
        if (t > 0) return t;
        JSONObject time = m.optJSONObject("time");
        if (time != null) {
            t = parseTimeValue(time.opt("created"));
            if (t > 0) return t;
        }
        JSONObject info = m.optJSONObject("info");
        if (info != null) {
            t = parseTimeValue(info.opt("createdAt"));
            if (t > 0) return t;
            JSONObject it = info.optJSONObject("time");
            if (it != null) {
                t = parseTimeValue(it.opt("created"));
                if (t > 0) return t;
            }
        }
        return 0;
    }

    boolean msgFinished(JSONObject m) {
        JSONObject info = m.optJSONObject("info");
        String finish = m.optString("finish", "");
        if (finish.isEmpty() && info != null) finish = info.optString("finish", "");
        if (!finish.isEmpty() && !finish.equals("null")) return true;
        if (parseTimeValue(m.opt("completedAt")) > 0) return true;
        JSONObject time = m.optJSONObject("time");
        if (time != null && parseTimeValue(time.opt("completed")) > 0) return true;
        if (info != null) {
            JSONObject it = info.optJSONObject("time");
            if (it != null && parseTimeValue(it.opt("completed")) > 0) return true;
        }
        String st = m.optString("status", "");
        return st.equals("completed") || st.equals("complete") || st.equals("idle")
                || st.equals("finished") || st.equals("done");
    }

    String msgRole(JSONObject m) {
        String role = m.optString("role", "");
        if (role.isEmpty()) role = m.optString("type", "");
        JSONObject info = m.optJSONObject("info");
        if (role.isEmpty() && info != null) role = info.optString("role", "");
        return role;
    }

    List<JSONObject> normalizeMessages(JSONArray arr) {
        Map<String, JSONObject> byId = new LinkedHashMap<>();
        List<JSONObject> noId = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject m = unwrap(arr.optJSONObject(i));
            if (m == null) continue;
            String id = msgId(m);
            if (id.isEmpty()) noId.add(m);
            else byId.put(id, m);
        }
        List<JSONObject> out = new ArrayList<>(byId.values());
        out.addAll(noId);
        final boolean sortableIds = !out.isEmpty() && out.stream()
                .allMatch(m -> msgId(m).startsWith("msg"));
        Collections.sort(out, (a, b) -> {
            long ta = msgCreated(a), tb = msgCreated(b);
            if (ta > 0 && tb > 0 && ta != tb) return Long.compare(ta, tb);
            if (sortableIds) return msgId(a).compareTo(msgId(b));
            return 0;
        });
        return out;
    }

    void setWorking(boolean w, String label) {
        working = w;
        setStatus(label);
        if (w) startActivePoll();
    }

    void startActivePoll() {
        if (pollRunning) return;
        pollRunning = true;
        new Thread(() -> {
            try {
                while (working && sessionId != null) {
                    Thread.sleep(3000);
                    if (!working || sessionId == null) break;
                    try {
                        Resp r = api("GET", "/api/session/active", null);
                        if (r.code < 400 && !isSessionActive(r.body, sessionId)) {
                            working = false;
                            setStatus("Pronto.");
                            loadMessages();
                        }
                    } catch (Exception ignored) {}
                }
            } catch (InterruptedException ignored) {
            } finally {
                pollRunning = false;
            }
        }).start();
    }

    boolean isSessionActive(String body, String id) {
        try {
            String t = body.trim();
            if (t.startsWith("{")) {
                JSONObject o = new JSONObject(t);
                if (o.has(id)) return true;
                return arrayContainsSession(asArray(body, "data", "active", "sessions"), id);
            }
            return arrayContainsSession(new JSONArray(t), id);
        } catch (Exception e) {
            return true;
        }
    }

    boolean arrayContainsSession(JSONArray arr, String id) {
        for (int i = 0; i < arr.length(); i++) {
            Object v = arr.opt(i);
            if (v instanceof String && id.equals(v)) return true;
            if (v instanceof JSONObject) {
                JSONObject o = (JSONObject) v;
                if (id.equals(o.optString("id", ""))
                        || id.equals(o.optString("sessionID", ""))) return true;
            }
        }
        return false;
    }

    // ---------- Mensagens ----------
    void loadMessages() {
        final String id = sessionId;
        if (id == null || inPanel) return;
        new Thread(() -> {
            try {
                Resp r = api("GET", "/api/session/" + enc(id) + "/message", null);
                JSONArray arr = asArray(r.body, "data", "messages");
                act.runOnUiThread(() -> {
                    if (id.equals(sessionId) && !inPanel) renderMessages(arr);
                });
            } catch (Exception e) {
                setStatus("Erro mensagens: " + e.getMessage());
            }
        }).start();
    }

    void renderMessages(JSONArray arr) {
        try { renderMessagesInner(arr); }
        catch (Exception e) { setStatus("Erro renderizar: " + e.getMessage()); }
    }

    void renderMessagesInner(JSONArray arr) {
        List<JSONObject> msgs = normalizeMessages(arr);
        if (msgs.size() > 100) msgs = msgs.subList(msgs.size() - 100, msgs.size());

        StringBuilder sig = new StringBuilder();
        for (JSONObject m : msgs) sig.append(msgId(m)).append(':').append(m.toString().length()).append(';');
        boolean same = sig.toString().equals(lastRenderSignature);
        lastRenderSignature = sig.toString();

        if (working && !msgs.isEmpty()) {
            JSONObject last = msgs.get(msgs.size() - 1);
            if (!msgRole(last).contains("user") && msgFinished(last)) {
                working = false;
                setStatus("Pronto.");
            }
        }
        if (same && listBox.getChildCount() > 0) return;

        boolean nearBottom = scroll.getChildAt(0) != null
                && scroll.getScrollY() + scroll.getHeight()
                        >= scroll.getChildAt(0).getHeight() - dp(120);
        listBox.removeAllViews();
        for (JSONObject m : msgs) {
            boolean user = msgRole(m).contains("user");
            LinearLayout wrap = new LinearLayout(act);
            wrap.setOrientation(LinearLayout.VERTICAL);
            wrap.setGravity(user ? Gravity.END : Gravity.START);
            wrap.setLayoutParams(matchWrap(10));

            JSONArray parts = m.optJSONArray("parts");
            if (parts == null) parts = m.optJSONArray("content");
            boolean added = false;
            if (parts != null) {
                for (int j = 0; j < parts.length(); j++) {
                    JSONObject p = parts.optJSONObject(j);
                    if (p == null) continue;
                    if (addPart(wrap, p, user)) added = true;
                }
            }
            String direct = m.optString("text", "");
            if (!added && !direct.isEmpty()) {
                wrap.addView(bubble(direct, user));
                added = true;
            }
            if (added) listBox.addView(wrap);
        }
        if (listBox.getChildCount() == 0) {
            TextView t = text("Sessão vazia. Manda a primeira mensagem.", 15, MUTED);
            t.setPadding(dp(8), dp(24), dp(8), dp(8));
            listBox.addView(t);
        }
        if (nearBottom) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    View bubble(String body, boolean user) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(10), dp(14), dp(10));
        if (user) box.setBackground(round(CARD2, 16));
        addMarkdown(box, body);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.leftMargin = user ? dp(48) : 0;
        bp.rightMargin = user ? 0 : dp(24);
        box.setLayoutParams(bp);
        return box;
    }

    /** Markdown-lite: cercas de código, títulos, listas, negrito e código inline. */
    void addMarkdown(LinearLayout box, String body) {
        String[] lines = body.split("\n", -1);
        StringBuilder para = new StringBuilder();
        boolean inCode = false;
        StringBuilder code = new StringBuilder();
        for (String line : lines) {
            if (line.trim().startsWith("```")) {
                if (inCode) {
                    box.addView(codeBlock(code.toString()));
                    code.setLength(0);
                    inCode = false;
                } else {
                    flushPara(box, para);
                    inCode = true;
                }
                continue;
            }
            if (inCode) { code.append(line).append('\n'); continue; }
            String t = line.trim();
            if (t.startsWith("#")) {
                flushPara(box, para);
                String h = t.replaceFirst("^#+\\s*", "");
                TextView hv = text(h, t.startsWith("##") ? 16 : 18, TEXT);
                hv.setTypeface(Typeface.DEFAULT_BOLD);
                hv.setPadding(0, dp(6), 0, dp(2));
                box.addView(hv);
            } else if (t.startsWith("- ") || t.startsWith("* ") || t.matches("^\\d+[.)]\\s.*")) {
                flushPara(box, para);
                TextView lv = new TextView(act);
                lv.setText(inline("• " + t.replaceFirst("^(-|\\*|\\d+[.)])\\s*", "")));
                lv.setTextSize(15);
                lv.setTextColor(TEXT);
                lv.setPadding(dp(10), dp(1), 0, dp(1));
                lv.setTextIsSelectable(true);
                box.addView(lv);
            } else if (t.isEmpty()) {
                flushPara(box, para);
            } else {
                if (para.length() > 0) para.append('\n');
                para.append(line);
            }
        }
        if (inCode && code.length() > 0) box.addView(codeBlock(code.toString()));
        flushPara(box, para);
        if (box.getChildCount() == 0) {
            TextView tv = text(body, 15, TEXT);
            tv.setTextIsSelectable(true);
            box.addView(tv);
        }
    }

    void flushPara(LinearLayout box, StringBuilder para) {
        if (para.length() == 0) return;
        TextView tv = new TextView(act);
        tv.setText(inline(para.toString()));
        tv.setTextSize(15);
        tv.setTextColor(TEXT);
        tv.setTextIsSelectable(true);
        box.addView(tv);
        para.setLength(0);
    }

    TextView codeBlock(String code) {
        TextView tv = text(code.trim(), 12, Color.parseColor("#d6deeb"));
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setBackground(round(Color.parseColor("#111318"), 10));
        tv.setPadding(dp(12), dp(10), dp(12), dp(10));
        tv.setTextIsSelectable(true);
        tv.setLayoutParams(matchWrap(6));
        return tv;
    }

    /** **negrito** e `código` inline. */
    CharSequence inline(String s) {
        try {
            SpannableStringBuilder out = new SpannableStringBuilder();
            int i = 0;
            while (i < s.length()) {
                if (s.startsWith("**", i)) {
                    int end = s.indexOf("**", i + 2);
                    if (end > i + 2) {
                        int start = out.length();
                        out.append(s.substring(i + 2, end));
                        out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(),
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        i = end + 2;
                        continue;
                    }
                }
                if (s.charAt(i) == '`') {
                    int end = s.indexOf('`', i + 1);
                    if (end > i + 1) {
                        int start = out.length();
                        out.append(s.substring(i + 1, end));
                        out.setSpan(new TypefaceSpan("monospace"), start, out.length(),
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        out.setSpan(new BackgroundColorSpan(CARD2), start, out.length(),
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        i = end + 1;
                        continue;
                    }
                }
                out.append(s.charAt(i));
                i++;
            }
            return out;
        } catch (Exception e) {
            return s;
        }
    }

    boolean addPart(LinearLayout wrap, JSONObject p, boolean user) {
        String type = p.optString("type", "");
        try {
            if (type.equals("text") || type.isEmpty()) {
                String t = p.optString("text", "");
                if (t.trim().isEmpty()) return false;
                wrap.addView(bubble(t.trim(), user));
                return true;
            }
            if (type.contains("reasoning") || type.contains("thinking")) {
                String t = firstString(p, "text", "reasoning");
                if (t.trim().isEmpty()) return false;
                TextView head = text("💭 raciocínio (toca pra ver)", 12, MUTED);
                head.setTypeface(null, Typeface.ITALIC);
                head.setPadding(dp(14), dp(2), dp(14), dp(2));
                TextView body = text(t.trim(), 13, MUTED);
                body.setTypeface(null, Typeface.ITALIC);
                body.setPadding(dp(14), dp(2), dp(14), dp(6));
                body.setVisibility(View.GONE);
                body.setTextIsSelectable(true);
                head.setOnClickListener(v -> body.setVisibility(
                        body.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
                wrap.addView(head);
                wrap.addView(body);
                return true;
            }
            if (type.contains("tool")) {
                String name = firstString(p, "tool", "name");
                if (name.isEmpty()) name = "tool";
                JSONObject state = p.optJSONObject("state");
                String st = state != null ? state.optString("status", "") : p.optString("status", "");
                TextView head = text("⚙ " + name + (st.isEmpty() ? "" : " · " + st) + "  ›", 12, MUTED);
                head.setPadding(dp(14), dp(3), dp(14), dp(3));
                StringBuilder detail = new StringBuilder();
                JSONObject in = state != null ? state.optJSONObject("input") : p.optJSONObject("input");
                if (in != null) detail.append("entrada: ").append(truncate(prettyJson(in.toString()), 1500)).append('\n');
                String out = state != null ? firstString(state, "output", "error") : firstString(p, "output", "error");
                if (!out.isEmpty()) detail.append(truncate(out, 3000));
                TextView body = text(detail.toString().trim(), 11, MUTED);
                body.setTypeface(Typeface.MONOSPACE);
                body.setBackground(round(CARD, 10));
                body.setPadding(dp(12), dp(8), dp(12), dp(8));
                body.setVisibility(View.GONE);
                body.setTextIsSelectable(true);
                if (detail.length() > 0) {
                    head.setOnClickListener(v -> body.setVisibility(
                            body.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
                }
                wrap.addView(head);
                if (detail.length() > 0) wrap.addView(body);
                return true;
            }
            if (type.contains("file")) {
                String name = firstString(p, "filename", "name", "path", "url");
                if (name.isEmpty()) name = "arquivo";
                TextView chip = text("📎 " + name, 12, ACCENT);
                chip.setBackground(round(CARD, 12));
                chip.setPadding(dp(12), dp(6), dp(12), dp(6));
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                cp.leftMargin = dp(14);
                cp.bottomMargin = dp(4);
                chip.setLayoutParams(cp);
                wrap.addView(chip);
                return true;
            }
            if (type.equals("step-start") || type.equals("step-finish")
                    || type.equals("snapshot") || type.equals("patch")) {
                return false; // ruído interno
            }
            String t = p.optString("text", "");
            if (!t.trim().isEmpty()) {
                wrap.addView(bubble(t.trim(), user));
                return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    String truncate(String s, int max) {
        return s.length() > max ? s.substring(0, max) + "\n…(cortado)" : s;
    }

    void send() {
        String msg = input.getText().toString().trim();
        if (msg.isEmpty()) return;
        input.setText("");
        slashScroll.setVisibility(View.GONE);
        if (msg.startsWith("/") && msg.length() > 1 && !msg.contains("\n")) {
            String[] split = msg.substring(1).split("\\s+", 2);
            runCommand(split[0], split.length > 1 ? split[1] : "");
            return;
        }
        if (sessionId == null) {
            setStatus("Criando sessão...");
            new Thread(() -> {
                try {
                    String id = createSession();
                    if (id == null) return;
                    act.runOnUiThread(() -> {
                        openSession(id, "Nova sessão");
                        doPrompt(id, msg);
                    });
                } catch (Exception e) {
                    setStatus("Erro: " + e.getMessage());
                }
            }).start();
        } else {
            doPrompt(sessionId, msg);
        }
    }

    void doPrompt(String id, String msg) {
        setStatus("Enviando...");
        new Thread(() -> {
            try {
                String path = "/api/session/" + enc(id) + "/prompt";
                JSONObject b1 = new JSONObject();
                b1.put("text", msg);
                Resp r = api("POST", path, b1.toString());
                if (r.code >= 400) {
                    JSONObject part = new JSONObject();
                    part.put("type", "text");
                    part.put("text", msg);
                    JSONObject b2 = new JSONObject();
                    b2.put("parts", new JSONArray().put(part));
                    r = api("POST", path, b2.toString());
                }
                if (r.code < 400) {
                    setWorking(true, "Trabalhando...");
                    loadMessages();
                }
            } catch (Exception e) {
                setStatus("Erro enviar: " + e.getMessage());
            }
        }).start();
    }

    void interrupt() {
        final String id = sessionId;
        if (id == null) return;
        new Thread(() -> {
            try {
                Resp r = api("POST", "/api/session/" + enc(id) + "/interrupt", "{}");
                if (r.code < 400) { working = false; setStatus("Interrompido."); loadMessages(); }
            } catch (Exception e) {
                setStatus("Erro parar: " + e.getMessage());
            }
        }).start();
    }

    // ---------- Comandos slash ----------
    void loadCommands() {
        if (commandsLoaded) return;
        new Thread(() -> {
            try {
                Resp r = api("GET", "/api/command", null);
                JSONArray arr = asArray(r.body, "data", "commands");
                synchronized (commands) {
                    commands.clear();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject c = arr.optJSONObject(i);
                        if (c == null) continue;
                        String name = firstString(c, "name", "id", "command");
                        if (name.isEmpty()) continue;
                        commands.add(new String[]{name, c.optString("description", "")});
                    }
                }
                commandsLoaded = true;
                act.runOnUiThread(this::updateSlashBar);
            } catch (Exception ignored) {}
        }).start();
    }

    void updateSlashBar() {
        try {
            String t = input.getText().toString();
            if (!t.startsWith("/") || t.contains(" ") || t.contains("\n")) {
                slashScroll.setVisibility(View.GONE);
                return;
            }
            String filter = t.substring(1).toLowerCase();
            slashBar.removeAllViews();
            int shown = 0;
            synchronized (commands) {
                for (String[] c : commands) {
                    if (!filter.isEmpty() && !c[0].toLowerCase().contains(filter)) continue;
                    Button b = button("/" + c[0]);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    lp.rightMargin = dp(8);
                    b.setLayoutParams(lp);
                    final String name = c[0];
                    b.setOnClickListener(v -> {
                        input.setText("/" + name + " ");
                        input.setSelection(input.getText().length());
                        slashScroll.setVisibility(View.GONE);
                    });
                    slashBar.addView(b);
                    if (++shown >= 20) break;
                }
            }
            slashScroll.setVisibility(shown > 0 ? View.VISIBLE : View.GONE);
            if (!commandsLoaded) loadCommands();
        } catch (Exception ignored) {}
    }

    void runCommand(String name, String arguments) {
        if (sessionId == null) {
            setStatus("Criando sessão pro comando...");
            new Thread(() -> {
                try {
                    String id = createSession();
                    if (id == null) return;
                    act.runOnUiThread(() -> {
                        openSession(id, "Nova sessão");
                        doCommand(id, name, arguments);
                    });
                } catch (Exception e) { setStatus("Erro: " + e.getMessage()); }
            }).start();
        } else {
            doCommand(sessionId, name, arguments);
        }
    }

    void doCommand(String id, String name, String arguments) {
        setStatus("Comando /" + name + "...");
        new Thread(() -> {
            try {
                String path = "/api/session/" + enc(id) + "/command";
                JSONObject b1 = new JSONObject();
                b1.put("command", name);
                b1.put("arguments", arguments);
                Resp r = api("POST", path, b1.toString());
                if (r.code >= 400) {
                    JSONObject b2 = new JSONObject();
                    b2.put("name", name);
                    b2.put("args", arguments);
                    r = api("POST", path, b2.toString());
                }
                if (r.code < 400) {
                    setWorking(true, "Trabalhando (/" + name + ")...");
                    loadMessages();
                }
            } catch (Exception e) {
                setStatus("Erro comando: " + e.getMessage());
            }
        }).start();
    }

    void showCommandsPanel() {
        openPanel("Comandos");
        loadCommands();
        new Thread(() -> {
            try {
                Resp r = api("GET", "/api/command", null);
                JSONArray arr = asArray(r.body, "data", "commands");
                act.runOnUiThread(() -> {
                    if (!inPanel) return;
                    listBox.removeAllViews();
                    if (arr.length() == 0) listBox.addView(text("Nenhum comando (HTTP " + r.code + ").", 14, MUTED));
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject c = arr.optJSONObject(i);
                        if (c == null) continue;
                        String name = firstString(c, "name", "id", "command");
                        if (name.isEmpty()) continue;
                        LinearLayout card = new LinearLayout(act);
                        card.setOrientation(LinearLayout.VERTICAL);
                        card.setBackground(round(CARD, 12));
                        card.setPadding(dp(14), dp(10), dp(14), dp(10));
                        card.setLayoutParams(matchWrap(8));
                        card.addView(text("/" + name, 15, TEXT));
                        String desc = c.optString("description", "");
                        if (!desc.isEmpty()) card.addView(text(desc, 12, MUTED));
                        card.setOnClickListener(v -> {
                            onBack();
                            input.setText("/" + name + " ");
                            input.setSelection(input.getText().length());
                            input.requestFocus();
                        });
                        listBox.addView(card);
                    }
                });
            } catch (Exception e) { setStatus("Erro comandos: " + e.getMessage()); }
        }).start();
    }

    // ---------- Modelos e agentes ----------
    void loadModels() {
        if (!models.isEmpty()) return;
        new Thread(() -> {
            try {
                Resp r = api("GET", "/api/model", null);
                JSONArray arr = asArray(r.body, "data", "models");
                synchronized (models) {
                    models.clear();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject m = arr.optJSONObject(i);
                        if (m == null) continue;
                        String provider = firstString(m, "providerID", "providerId", "provider");
                        String id = firstString(m, "id", "modelID");
                        if (id.isEmpty()) continue;
                        String label = m.optString("name", id);
                        models.add(new String[]{provider, id, label});
                    }
                }
                if (!models.isEmpty()) {
                    currentModelLabel = models.get(0)[2];
                    act.runOnUiThread(() -> modelBtn.setText(currentModelLabel));
                }
            } catch (Exception ignored) {}
        }).start();
    }

    void pickModel() {
        if (models.isEmpty()) {
            setStatus("Modelos ainda carregando...");
            loadModels();
            return;
        }
        EditText search = new EditText(act);
        search.setHint("Buscar modelo...");
        final List<String[]> shown = new ArrayList<>(models);
        String[] labels = modelLabels(shown);
        AlertDialog dialog = new AlertDialog.Builder(act)
                .setTitle("Modelo")
                .setView(search)
                .setItems(labels, (d, which) -> selectModel(shown.get(which)))
                .setNegativeButton("Fechar", null)
                .create();
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                String f = s.toString().toLowerCase();
                shown.clear();
                for (String[] m : models) {
                    if (f.isEmpty() || (m[0] + "/" + m[1] + " " + m[2]).toLowerCase().contains(f))
                        shown.add(m);
                }
                dialog.getListView().setAdapter(new android.widget.ArrayAdapter<>(act,
                        android.R.layout.simple_list_item_1, modelLabels(shown)));
            }
            public void afterTextChanged(Editable s) {}
        });
        dialog.show();
    }

    String[] modelLabels(List<String[]> list) {
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            String[] m = list.get(i);
            labels[i] = (m[0].isEmpty() ? "" : m[0] + "/") + m[2];
        }
        return labels;
    }

    void selectModel(String[] model) {
        final String id = sessionId;
        currentModelLabel = model[2];
        modelBtn.setText(currentModelLabel);
        if (id == null) { setStatus("Modelo escolhido: " + model[2] + " (vale na próxima sessão aberta)"); return; }
        new Thread(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("providerID", model[0]);
                body.put("id", model[1]);
                body.put("modelID", model[1]);
                Resp r = api("POST", "/api/session/" + enc(id) + "/model", body.toString());
                if (r.code < 400) setStatus("Modelo: " + model[2]);
            } catch (Exception e) {
                setStatus("Erro modelo: " + e.getMessage());
            }
        }).start();
    }

    void pickAgent() {
        setStatus("Carregando agentes...");
        new Thread(() -> {
            try {
                Resp r = api("GET", "/api/agent", null);
                JSONArray arr = asArray(r.body, "data", "agents");
                List<String[]> agents = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject a = arr.optJSONObject(i);
                    if (a == null) continue;
                    String name = firstString(a, "name", "id");
                    if (name.isEmpty()) continue;
                    agents.add(new String[]{name, a.optString("description", "")});
                }
                act.runOnUiThread(() -> {
                    if (agents.isEmpty()) {
                        setStatus("Nenhum agente (HTTP " + r.code + ").");
                        return;
                    }
                    String[] labels = new String[agents.size()];
                    for (int i = 0; i < agents.size(); i++) {
                        labels[i] = agents.get(i)[0]
                                + (agents.get(i)[1].isEmpty() ? "" : " — " + agents.get(i)[1]);
                    }
                    new AlertDialog.Builder(act).setTitle("Agente")
                            .setItems(labels, (d, which) -> selectAgent(agents.get(which)[0]))
                            .show();
                });
            } catch (Exception e) { setStatus("Erro agentes: " + e.getMessage()); }
        }).start();
    }

    void selectAgent(String agent) {
        currentAgent = agent;
        final String id = sessionId;
        if (id == null) { setStatus("Agente: " + agent); return; }
        new Thread(() -> {
            try {
                JSONObject b = new JSONObject();
                b.put("agent", agent);
                b.put("name", agent);
                b.put("id", agent);
                Resp r = api("POST", "/api/session/" + enc(id) + "/agent", b.toString());
                if (r.code < 400) setStatus("Agente: " + agent);
            } catch (Exception e) { setStatus("Erro agente: " + e.getMessage()); }
        }).start();
    }

    // ---------- Arquivos ----------
    void showFiles(String path) {
        filesPath = path;
        openPanel("Arquivos");
        setStatus(path);
        new Thread(() -> {
            try {
                Resp r = api("GET", "/api/fs/list?path=" + enc(path), null);
                if (r.code >= 400) r = api("GET", "/api/fs/list?directory=" + enc(path), null);
                JSONArray arr = asArray(r.body, "data", "files", "entries");
                final Resp fr = r;
                act.runOnUiThread(() -> renderFiles(path, arr, fr));
            } catch (Exception e) { setStatus("Erro arquivos: " + e.getMessage()); }
        }).start();
    }

    void renderFiles(String path, JSONArray arr, Resp r) {
        if (!inPanel) return;
        listBox.removeAllViews();
        TextView here = text(path, 12, MUTED);
        here.setPadding(dp(4), dp(2), dp(4), dp(8));
        listBox.addView(here);
        String parent = parentPath(path);
        if (parent != null) {
            Button up = button("⬆  .. (pasta acima)");
            up.setLayoutParams(matchWrap(8));
            up.setGravity(Gravity.START);
            up.setOnClickListener(v -> showFiles(parent));
            listBox.addView(up);
        }
        if (arr.length() == 0) {
            listBox.addView(text("Pasta vazia ou sem acesso (HTTP " + r.code + ").\n"
                    + truncate(r.body, 300), 13, MUTED));
            return;
        }
        List<JSONObject> entries = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e != null) entries.add(e);
            else {
                String name = arr.optString(i, "");
                if (!name.isEmpty()) {
                    JSONObject o = new JSONObject();
                    try { o.put("name", name); } catch (Exception ignored) {}
                    entries.add(o);
                }
            }
        }
        Collections.sort(entries, (a, b) -> {
            boolean da = isDir(a), db = isDir(b);
            if (da != db) return da ? -1 : 1;
            return entryName(a).compareToIgnoreCase(entryName(b));
        });
        for (JSONObject e : entries) {
            String name = entryName(e);
            if (name.isEmpty()) continue;
            boolean dir = isDir(e);
            String full = firstString(e, "path", "absolutePath");
            if (full.isEmpty()) full = path.endsWith("/") ? path + name : path + "/" + name;
            Button row = button((dir ? "📁 " : "📄 ") + name);
            row.setGravity(Gravity.START);
            row.setLayoutParams(matchWrap(6));
            final String fFull = full;
            row.setOnClickListener(v -> {
                if (dir) showFiles(fFull);
                else showFile(fFull);
            });
            listBox.addView(row);
        }
        setStatus(entries.size() + " itens");
    }

    String entryName(JSONObject e) {
        String n = firstString(e, "name", "fileName");
        if (!n.isEmpty()) return n;
        String p = e.optString("path", "");
        int slash = p.lastIndexOf('/');
        return slash >= 0 ? p.substring(slash + 1) : p;
    }

    boolean isDir(JSONObject e) {
        String t = firstString(e, "type", "kind");
        return t.equals("directory") || t.equals("dir") || t.equals("folder")
                || e.optBoolean("isDirectory", false) || e.optBoolean("directory", false);
    }

    String parentPath(String path) {
        if (path == null || path.equals("/")) return null;
        String p = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        int slash = p.lastIndexOf('/');
        if (slash <= 0) return "/";
        return p.substring(0, slash);
    }

    void showFile(String path) {
        openPanel(entryNameFromPath(path));
        setStatus(path);
        new Thread(() -> {
            try {
                String encoded = path.replace("%", "%25").replace(" ", "%20").replace("#", "%23");
                Resp r = api("GET", "/api/fs/read" + (encoded.startsWith("/") ? encoded : "/" + encoded), null);
                if (r.code >= 400) r = api("GET", "/api/fs/read?path=" + enc(path), null);
                String content = extractText(r.body);
                final Resp fr = r;
                act.runOnUiThread(() -> {
                    if (!inPanel) return;
                    listBox.removeAllViews();
                    if (fr.code >= 400) {
                        listBox.addView(text("HTTP " + fr.code + "\n" + truncate(fr.body, 500), 13, RED));
                        return;
                    }
                    TextView tv = text(truncate(content, 60000), 12, TEXT);
                    tv.setTypeface(Typeface.MONOSPACE);
                    tv.setTextIsSelectable(true);
                    listBox.addView(tv);
                });
            } catch (Exception e) { setStatus("Erro arquivo: " + e.getMessage()); }
        }).start();
    }

    String entryNameFromPath(String path) {
        int slash = path.lastIndexOf('/');
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    String extractText(String body) {
        try {
            String t = body.trim();
            if (t.startsWith("{")) {
                JSONObject o = new JSONObject(t);
                String v = firstString(o, "content", "text", "data");
                if (!v.isEmpty()) return v;
                JSONObject d = o.optJSONObject("data");
                if (d != null) {
                    v = firstString(d, "content", "text");
                    if (!v.isEmpty()) return v;
                }
                return prettyJson(body);
            }
        } catch (Exception ignored) {}
        return body;
    }

    // ---------- Diff ----------
    void showDiff(boolean vcs) {
        if (!vcs && needSession()) return;
        openPanel(vcs ? "Diff do git" : "Diff da sessão");
        setStatus("Carregando diff...");
        new Thread(() -> {
            try {
                Resp r = vcs
                        ? api("GET", "/api/vcs/diff", null)
                        : api("GET", "/api/session/" + enc(sessionId) + "/diff", null);
                act.runOnUiThread(() -> renderDiff(r));
            } catch (Exception e) { setStatus("Erro diff: " + e.getMessage()); }
        }).start();
    }

    void renderDiff(Resp r) {
        if (!inPanel) return;
        listBox.removeAllViews();
        if (r.code >= 400) {
            listBox.addView(text("HTTP " + r.code + "\n" + truncate(r.body, 500), 13, RED));
            return;
        }
        String diffText = extractDiff(r.body);
        if (diffText.trim().isEmpty()) {
            listBox.addView(text("Sem alterações.", 14, MUTED));
            setStatus("Sem diff.");
            return;
        }
        String[] lines = diffText.split("\n", -1);
        int shown = 0;
        for (String line : lines) {
            if (++shown > 2000) {
                listBox.addView(text("…diff cortado em 2000 linhas", 12, MUTED));
                break;
            }
            int color = TEXT;
            if (line.startsWith("+") && !line.startsWith("+++")) color = GREEN;
            else if (line.startsWith("-") && !line.startsWith("---")) color = RED;
            else if (line.startsWith("@@")) color = ACCENT;
            else if (line.startsWith("diff ") || line.startsWith("+++") || line.startsWith("---"))
                color = MUTED;
            TextView tv = text(line.isEmpty() ? " " : line, 11, color);
            tv.setTypeface(Typeface.MONOSPACE);
            tv.setTextIsSelectable(true);
            listBox.addView(tv);
        }
        setStatus(lines.length + " linhas de diff");
    }

    String extractDiff(String body) {
        try {
            String t = body.trim();
            if (t.startsWith("{")) {
                JSONObject o = new JSONObject(t);
                String v = firstString(o, "diff", "patch", "text", "content");
                if (!v.isEmpty()) return v;
                JSONArray arr = asArray(body, "data", "files", "diffs");
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject f = arr.optJSONObject(i);
                    if (f == null) continue;
                    String file = firstString(f, "file", "path", "name");
                    if (!file.isEmpty()) sb.append("diff ").append(file).append('\n');
                    String patch = firstString(f, "patch", "diff", "content");
                    if (!patch.isEmpty()) sb.append(patch).append('\n');
                    else {
                        String before = f.optString("before", "");
                        String after = f.optString("after", "");
                        if (!before.isEmpty() || !after.isEmpty()) {
                            for (String l : before.split("\n")) sb.append("-").append(l).append('\n');
                            for (String l : after.split("\n")) sb.append("+").append(l).append('\n');
                        }
                    }
                }
                if (sb.length() > 0) return sb.toString();
                return prettyJson(body);
            }
            if (t.startsWith("[")) {
                JSONObject wrap = new JSONObject();
                wrap.put("data", new JSONArray(t));
                return extractDiff(wrap.toString());
            }
        } catch (Exception ignored) {}
        return body;
    }

    // ---------- Terminal ----------
    void terminalDialog() {
        if (needSession()) return;
        EditText edit = new EditText(act);
        edit.setHint("ls -la");
        edit.setTypeface(Typeface.MONOSPACE);
        new AlertDialog.Builder(act).setTitle("Terminal (shell da sessão)").setView(edit)
                .setPositiveButton("Rodar", (d, w) -> {
                    String cmd = edit.getText().toString().trim();
                    if (!cmd.isEmpty()) runShell(cmd);
                })
                .setNegativeButton("Cancelar", null).show();
    }

    void runShell(String cmd) {
        setStatus("$ " + cmd);
        new Thread(() -> {
            try {
                String path = "/api/session/" + enc(sessionId) + "/shell";
                JSONObject b1 = new JSONObject();
                b1.put("command", cmd);
                Resp r = api("POST", path, b1.toString());
                if (r.code >= 400) {
                    JSONObject b2 = new JSONObject();
                    b2.put("cmd", cmd);
                    r = api("POST", path, b2.toString());
                }
                if (r.code < 400) {
                    String out = extractText(r.body);
                    if (!out.trim().isEmpty() && out.length() < 4000
                            && !out.trim().startsWith("{")) {
                        act.runOnUiThread(() -> showTextPanel("$ " + cmd, out));
                    } else {
                        setWorking(true, "Rodando: " + cmd);
                        loadMessages();
                    }
                }
            } catch (Exception e) { setStatus("Erro terminal: " + e.getMessage()); }
        }).start();
    }

    void showTextPanel(String title, String content) {
        openPanel(title);
        TextView tv = text(truncate(content, 60000), 12, TEXT);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        listBox.addView(tv);
    }

    // ---------- Painéis genéricos ----------
    void showListPanel(String title, String path, String key) {
        openPanel(title);
        setStatus("Carregando " + title.toLowerCase() + "...");
        new Thread(() -> {
            try {
                Resp r = api("GET", path, null);
                JSONArray arr = asArray(r.body, "data", key);
                act.runOnUiThread(() -> {
                    if (!inPanel) return;
                    listBox.removeAllViews();
                    if (r.code >= 400) {
                        listBox.addView(text("HTTP " + r.code + "\n" + truncate(r.body, 500), 13, RED));
                        return;
                    }
                    if (arr.length() == 0) {
                        listBox.addView(text("Nada aqui.\n" + truncate(prettyJson(r.body), 1000), 13, MUTED));
                        return;
                    }
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        String name = firstString(o, "name", "id", "title");
                        if (name.isEmpty()) name = "(sem nome)";
                        LinearLayout card = new LinearLayout(act);
                        card.setOrientation(LinearLayout.VERTICAL);
                        card.setBackground(round(CARD, 12));
                        card.setPadding(dp(14), dp(10), dp(14), dp(10));
                        card.setLayoutParams(matchWrap(8));
                        card.addView(text(name, 15, TEXT));
                        String desc = firstString(o, "description", "status", "type", "mode");
                        if (!desc.isEmpty()) card.addView(text(desc, 12, MUTED));
                        final String detail = truncate(prettyJson(o.toString()), 4000);
                        final String fName = name;
                        card.setOnClickListener(v -> showTextPanel(fName, detail));
                        listBox.addView(card);
                    }
                    setStatus(arr.length() + " itens · toca pra detalhe");
                });
            } catch (Exception e) { setStatus("Erro " + title + ": " + e.getMessage()); }
        }).start();
    }

    void showConfigPanel() {
        openPanel("Configurações do servidor");
        setStatus("Carregando config...");
        new Thread(() -> {
            try {
                Resp r = api("GET", "/api/config", null);
                act.runOnUiThread(() -> {
                    if (!inPanel) return;
                    listBox.removeAllViews();
                    TextView tv = text(r.code >= 400
                            ? "HTTP " + r.code + "\n" + truncate(r.body, 500)
                            : truncate(prettyJson(r.body), 30000), 12, TEXT);
                    tv.setTypeface(Typeface.MONOSPACE);
                    tv.setTextIsSelectable(true);
                    listBox.addView(tv);
                    setStatus("Somente leitura");
                });
            } catch (Exception e) { setStatus("Erro config: " + e.getMessage()); }
        }).start();
    }

    void showStatusPanel() {
        openPanel("Status");
        setStatus("Carregando status...");
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            sb.append("Pasta: ").append(act.projectDirPath()).append('\n');
            sb.append("Sessão: ").append(sessionId != null ? sessionTitle + " (" + sessionId + ")" : "nenhuma").append('\n');
            sb.append("Modelo: ").append(currentModelLabel).append('\n');
            sb.append("Agente: ").append(currentAgent.isEmpty() ? "(padrão)" : currentAgent).append('\n');
            sb.append("Estado: ").append(working ? "trabalhando" : "pronto").append("\n\n");
            try {
                Resp info = api("GET", "/api/info", null);
                sb.append("Servidor /api/info (HTTP ").append(info.code).append("):\n")
                        .append(truncate(prettyJson(info.body), 3000)).append("\n\n");
            } catch (Exception e) { sb.append("Servidor: erro ").append(e.getMessage()).append("\n\n"); }
            try {
                Resp def = api("GET", "/api/model/default", null);
                sb.append("Modelo padrão (HTTP ").append(def.code).append("):\n")
                        .append(truncate(prettyJson(def.body), 1500)).append("\n\n");
            } catch (Exception ignored) {}
            try {
                Resp vcs = api("GET", "/api/vcs/status", null);
                sb.append("Git /api/vcs/status (HTTP ").append(vcs.code).append("):\n")
                        .append(truncate(prettyJson(vcs.body), 3000)).append('\n');
            } catch (Exception ignored) {}
            if (sessionId != null) {
                try {
                    Resp ctx = api("GET", "/api/session/" + enc(sessionId) + "/context", null);
                    sb.append("\nContexto da sessão (HTTP ").append(ctx.code).append("):\n")
                            .append(truncate(prettyJson(ctx.body), 3000)).append('\n');
                } catch (Exception ignored) {}
            }
            act.runOnUiThread(() -> {
                if (!inPanel) return;
                listBox.removeAllViews();
                TextView tv = text(sb.toString(), 13, TEXT);
                tv.setTextIsSelectable(true);
                listBox.addView(tv);
                setStatus("Status");
            });
        }).start();
    }

    // ---------- Permissões / perguntas (forms) ----------
    void startFormPoll() {
        if (formPollRunning) return;
        formPollRunning = true;
        new Thread(() -> {
            while (formPollRunning) {
                try {
                    Thread.sleep(5000);
                    checkForms();
                } catch (InterruptedException ignored) {
                    break;
                } catch (Exception ignored) {}
            }
        }).start();
    }

    void checkForms() {
        if (formDialogOpen) return;
        try {
            Resp r = api("GET", "/api/form", null);
            if (r.code >= 400) return;
            JSONArray arr = asArray(r.body, "data", "forms");
            for (int i = 0; i < arr.length(); i++) {
                JSONObject f = arr.optJSONObject(i);
                if (f == null) continue;
                String st = f.optString("status", "");
                if (st.equals("answered") || st.equals("resolved") || st.equals("done")
                        || st.equals("cancelled") || st.equals("rejected")) continue;
                String key = f.toString();
                if (key.equals(lastFormKey)) return;
                lastFormKey = key;
                act.runOnUiThread(() -> showFormDialog(f));
                return;
            }
        } catch (Exception ignored) {}
    }

    void showFormDialog(JSONObject form) {
        if (formDialogOpen) return;
        formDialogOpen = true;
        try {
            String title = firstString(form, "title", "question", "message", "prompt");
            if (title.isEmpty()) title = "O OpenCode precisa de você";
            String detail = firstString(form, "description", "detail", "command", "pattern");
            List<String> options = new ArrayList<>();
            JSONArray opts = form.optJSONArray("options");
            if (opts == null) opts = form.optJSONArray("choices");
            if (opts != null) {
                for (int i = 0; i < opts.length(); i++) {
                    JSONObject o = opts.optJSONObject(i);
                    if (o != null) {
                        String label = firstString(o, "label", "name", "value", "id");
                        if (!label.isEmpty()) options.add(label);
                    } else {
                        String v = opts.optString(i, "");
                        if (!v.isEmpty()) options.add(v);
                    }
                }
            }
            if (options.isEmpty()) {
                options.add("Permitir");
                options.add("Permitir sempre");
                options.add("Negar");
            }
            String message = (detail.isEmpty() ? "" : detail + "\n\n")
                    + truncate(prettyJson(form.toString()), 1200);
            new AlertDialog.Builder(act)
                    .setTitle(title)
                    .setMessage(message)
                    .setItems(options.toArray(new String[0]), (d, which) -> {
                        formDialogOpen = false;
                        answerForm(form, options.get(which));
                    })
                    .setNegativeButton("Depois", (d, w) -> formDialogOpen = false)
                    .setOnCancelListener(d -> formDialogOpen = false)
                    .show();
        } catch (Exception e) {
            formDialogOpen = false;
            setStatus("Erro form: " + e.getMessage());
        }
    }

    void answerForm(JSONObject form, String choice) {
        String formId = firstString(form, "id", "formID", "requestID");
        setStatus("Respondendo: " + choice + "...");
        new Thread(() -> {
            try {
                String lower = choice.toLowerCase();
                String reply = lower.contains("sempre") || lower.contains("always") ? "always"
                        : (lower.contains("negar") || lower.contains("reject")
                                || lower.contains("deny") || lower.contains("não")) ? "reject"
                        : "once";
                boolean ok = false;
                if (!formId.isEmpty()) {
                    String[][] tries = {
                            {"/api/form/" + enc(formId) + "/reply", "{\"reply\":\"" + reply + "\"}"},
                            {"/api/form/" + enc(formId) + "/answer",
                                    "{\"answer\":" + JSONObject.quote(choice) + "}"},
                            {"/api/form/" + enc(formId),
                                    "{\"reply\":\"" + reply + "\",\"answer\":" + JSONObject.quote(choice) + "}"},
                    };
                    for (String[] t : tries) {
                        Resp r = api("POST", t[0], t[1]);
                        if (r.code < 400) { ok = true; break; }
                    }
                }
                if (ok) {
                    setStatus("Respondido: " + choice);
                    lastFormKey = "";
                    loadMessages();
                } else {
                    setStatus("Não consegui responder o form (formato desconhecido). "
                            + "Usa a interface original pra responder essa.");
                }
            } catch (Exception e) {
                setStatus("Erro responder form: " + e.getMessage());
            }
        }).start();
    }

    // ---------- SSE ----------
    void startSse() {
        if (sseRunning) return;
        sseRunning = true;
        new Thread(() -> {
            while (sseRunning) {
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(
                            "http://127.0.0.1:" + MainActivity.PORT + "/api/event").openConnection();
                    String basic = android.util.Base64.encodeToString(
                            ("opencode:" + act.serverPassword()).getBytes("UTF-8"),
                            android.util.Base64.NO_WRAP);
                    c.setRequestProperty("Authorization", "Basic " + basic);
                    c.setRequestProperty("Accept", "text/event-stream");
                    c.setConnectTimeout(10000);
                    c.setReadTimeout(0);
                    int code = c.getResponseCode();
                    if (code >= 400) {
                        setStatus("SSE HTTP " + code);
                        Thread.sleep(5000);
                        continue;
                    }
                    try (BufferedReader br = new BufferedReader(
                            new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            if (!line.startsWith("data:")) continue;
                            String data = line.substring(5);
                            if (data.contains("permission") || data.contains("question")
                                    || data.contains("form")) {
                                new Thread(this::checkForms).start();
                            }
                            if (data.contains("idle")) {
                                if (working) {
                                    working = false;
                                    setStatus("Pronto.");
                                }
                                scheduleRefresh();
                            } else if (data.contains("message") || data.contains("part")
                                    || data.contains("session")) {
                                scheduleRefresh();
                            }
                        }
                    }
                } catch (Exception e) {
                    try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
                }
            }
        }).start();
    }

    void scheduleRefresh() {
        long now = System.currentTimeMillis();
        if (now - lastRefresh >= 500) {
            lastRefresh = now;
            refresh();
        } else if (!refreshQueued) {
            refreshQueued = true;
            new Thread(() -> {
                try { Thread.sleep(500); } catch (InterruptedException ignored) {}
                refreshQueued = false;
                lastRefresh = System.currentTimeMillis();
                refresh();
            }).start();
        }
    }

    void refresh() {
        if (sessionId != null && !inPanel) loadMessages();
    }
}
