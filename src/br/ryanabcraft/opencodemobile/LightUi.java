package br.ryanabcraft.opencodemobile;

import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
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

/** Interface leve nativa: fala direto com a API local, sem WebView. */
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
    private String sessionId;
    private String sessionTitle = "";
    private volatile boolean sseRunning = false;
    private volatile long lastRefresh = 0;
    private volatile boolean refreshQueued = false;
    private final List<String[]> models = new ArrayList<>(); // [providerID, modelID, label]
    private String currentModelLabel = "modelo";
    private volatile boolean working = false;
    private volatile boolean pollRunning = false;
    private String lastRenderSignature = "";

    static final int BG = Color.parseColor("#0a0a0a");
    static final int CARD = Color.parseColor("#1c1c1c");
    static final int CARD2 = Color.parseColor("#262626");
    static final int TEXT = Color.WHITE;
    static final int MUTED = Color.parseColor("#9a9a9a");
    static final int ACCENT = Color.parseColor("#7cc7ff");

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
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(headerTitle, hp);
        modelBtn = button(currentModelLabel);
        modelBtn.setVisibility(View.GONE);
        modelBtn.setOnClickListener(v -> pickModel());
        header.addView(modelBtn);
        Button newBtn = button("+ Nova");
        newBtn.setOnClickListener(v -> newSession());
        header.addView(newBtn);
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

        LinearLayout bottom = new LinearLayout(act);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(12), dp(8), dp(12), dp(12));
        input = new EditText(act);
        input.setHint("Mensagem...");
        input.setHintTextColor(MUTED);
        input.setTextColor(TEXT);
        input.setBackground(round(CARD, 14));
        input.setPadding(dp(14), dp(10), dp(14), dp(10));
        input.setMaxLines(4);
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
        startSse();
        return root;
    }

    public boolean onBack() {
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
        act.runOnUiThread(() -> status.setText(s));
    }

    // ---------- HTTP ----------
    static class Resp { int code; String body; }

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
            String t = body.trim();
            if (t.startsWith("[")) return new JSONArray(t);
            JSONObject o = new JSONObject(t);
            for (String k : keys) {
                if (o.optJSONArray(k) != null) return o.optJSONArray(k);
            }
            for (String k : new String[]{"data", "sessions", "messages", "items", "models"}) {
                if (o.optJSONArray(k) != null) return o.optJSONArray(k);
            }
        } catch (Exception ignored) {}
        return new JSONArray();
    }

    // ---------- Sessões ----------
    void loadSessions() {
        setStatus("Carregando sessões...");
        new Thread(() -> {
            try {
                Resp r = api("GET", "/api/session?limit=50", null);
                JSONArray arr = asArray(r.body, "data");
                act.runOnUiThread(() -> renderSessions(arr, r));
            } catch (Exception e) {
                setStatus("Erro sessões: " + e.getMessage());
            }
        }).start();
    }

    void renderSessions(JSONArray arr, Resp r) {
        listBox.removeAllViews();
        if (arr.length() == 0) {
            TextView t = text(r.code >= 400
                    ? "Sem sessões (HTTP " + r.code + "). Toca em + Nova."
                    : "Nenhuma sessão ainda. Toca em + Nova ou manda uma mensagem.", 15, MUTED);
            t.setPadding(dp(8), dp(24), dp(8), dp(8));
            listBox.addView(t);
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject s = arr.optJSONObject(i);
            if (s == null) continue;
            if (s.optJSONObject("data") != null) s = s.optJSONObject("data");
            final String id = s.optString("id", "");
            if (id.isEmpty()) continue;
            String title = s.optString("title", "");
            if (title.isEmpty() || title.equals("null")) title = "Sessão " + id.substring(0, Math.min(8, id.length()));
            LinearLayout card = new LinearLayout(act);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(round(CARD, 14));
            card.setPadding(dp(16), dp(14), dp(16), dp(14));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(10);
            card.setLayoutParams(lp);
            TextView tt = text(title, 16, TEXT);
            tt.setMaxLines(2);
            card.addView(tt);
            String sub = s.optString("agent", "");
            JSONObject model = s.optJSONObject("model");
            if (model != null) sub += (sub.isEmpty() ? "" : " · ") + model.optString("id", model.optString("modelID", ""));
            if (!sub.isEmpty()) card.addView(text(sub, 12, MUTED));
            final String fTitle = title;
            card.setOnClickListener(v -> openSession(id, fTitle));
            listBox.addView(card);
        }
        setStatus(arr.length() + " sessões · interface leve");
        scroll.post(() -> scroll.scrollTo(0, 0));
    }

    void newSession() {
        setStatus("Criando sessão...");
        new Thread(() -> {
            try {
                String dir = act.projectDirPath();
                JSONObject body = new JSONObject();
                JSONObject loc = new JSONObject();
                loc.put("directory", dir);
                body.put("location", loc);
                Resp r = api("POST", "/api/session", body.toString());
                if (r.code >= 400) r = api("POST", "/api/session", "{}");
                String id = extractId(r.body);
                if (id != null) {
                    act.runOnUiThread(() -> openSession(id, "Nova sessão"));
                } else {
                    setStatus("Criar sessão falhou HTTP " + r.code + ": "
                            + r.body.substring(0, Math.min(200, r.body.length())));
                }
            } catch (Exception e) {
                setStatus("Erro criar sessão: " + e.getMessage());
            }
        }).start();
    }

    String extractId(String body) {
        try {
            JSONObject o = new JSONObject(body.trim());
            if (!o.optString("id", "").isEmpty()) return o.optString("id");
            JSONObject d = o.optJSONObject("data");
            if (d != null && !d.optString("id", "").isEmpty()) return d.optString("id");
            JSONObject s = o.optJSONObject("session");
            if (s != null && !s.optString("id", "").isEmpty()) return s.optString("id");
        } catch (Exception ignored) {}
        return null;
    }

    void openSession(String id, String title) {
        sessionId = id;
        working = false;
        lastRenderSignature = "";
        sessionTitle = title;
        headerTitle.setText(title);
        modelBtn.setVisibility(View.VISIBLE);
        stopBtn.setVisibility(View.VISIBLE);
        loadMessages();
        loadModels();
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
            if (n > 0 && n < 100000000000L) n *= 1000; // segundos -> ms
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
            try { // ISO-8601
                return java.time.Instant.parse(t).toEpochMilli();
            } catch (Exception ignored) {}
            try {
                return java.time.OffsetDateTime.parse(t).toInstant().toEpochMilli();
            } catch (Exception ignored) {}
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

    /**
     * Servidor devolve da mais nova pra mais antiga (print do Ryan: ordem
     * invertida). Dedupe por id (fica a versao mais recente) e ordena
     * crescente por time.created; empate/sem timestamp usa id do OpenCode
     * (msg_... e ordenavel por tempo). Sem id ordenavel, preserva a
     * ordem original do servidor.
     */
    List<JSONObject> normalizeMessages(JSONArray arr) {
        Map<String, JSONObject> byId = new LinkedHashMap<>();
        List<JSONObject> noId = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject m = unwrap(arr.optJSONObject(i));
            if (m == null) continue;
            String id = msgId(m);
            if (id.isEmpty()) noId.add(m);
            else byId.put(id, m); // duplicado: ultima versao vence
        }
        List<JSONObject> out = new ArrayList<>(byId.values());
        out.addAll(noId);
        final boolean sortableIds = !out.isEmpty() && out.stream()
                .allMatch(m -> msgId(m).startsWith("msg"));
        Collections.sort(out, (a, b) -> {
            long ta = msgCreated(a), tb = msgCreated(b);
            if (ta > 0 && tb > 0 && ta != tb) return Long.compare(ta, tb);
            if (sortableIds) return msgId(a).compareTo(msgId(b));
            return 0; // estavel: preserva ordem do servidor
        });
        return out;
    }

    void setWorking(boolean w, String label) {
        working = w;
        setStatus(label);
        if (w) startActivePoll();
    }

    /** Fallback: enquanto trabalha, confere /api/session/active. */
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
        // Formatos possiveis: [id,...], [{id},...], {data:[...]},
        // {active:[...]}, {sessionID: {...}} (mapa por id).
        try {
            String t = body.trim();
            if (t.startsWith("{")) {
                JSONObject o = new JSONObject(t);
                if (o.has(id)) return true;
                JSONArray arr = asArray(body, "data", "active", "sessions");
                return arrayContainsSession(arr, id);
            }
            return arrayContainsSession(new JSONArray(t), id);
        } catch (Exception e) {
            return true; // na duvida, nao marca pronto errado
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
        if (id == null) return;
        new Thread(() -> {
            try {
                Resp r = api("GET", "/api/session/" + URLEncoder.encode(id, "UTF-8") + "/message", null);
                JSONArray arr = asArray(r.body, "data", "messages");
                act.runOnUiThread(() -> {
                    if (id.equals(sessionId)) renderMessages(arr);
                });
            } catch (Exception e) {
                setStatus("Erro mensagens: " + e.getMessage());
            }
        }).start();
    }

    void renderMessages(JSONArray arr) {
        List<JSONObject> msgs = normalizeMessages(arr);
        if (msgs.size() > 100) msgs = msgs.subList(msgs.size() - 100, msgs.size());

        // Evita re-render igual (SSE dispara muito): assinatura ids+tamanhos.
        StringBuilder sig = new StringBuilder();
        for (JSONObject m : msgs) {
            sig.append(msgId(m)).append(':').append(m.toString().length()).append(';');
        }
        boolean same = sig.toString().equals(lastRenderSignature);
        lastRenderSignature = sig.toString();

        // Status: ultima mensagem assistente finalizada => pronto.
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
            String role = msgRole(m);
            boolean user = role.contains("user");
            StringBuilder sb = new StringBuilder();
            List<String> tools = new ArrayList<>();
            JSONArray parts = m.optJSONArray("parts");
            if (parts == null) parts = m.optJSONArray("content");
            if (parts != null) {
                for (int j = 0; j < parts.length(); j++) {
                    JSONObject p = parts.optJSONObject(j);
                    if (p == null) continue;
                    String type = p.optString("type", "");
                    if (type.equals("text") || type.isEmpty()) {
                        String t = p.optString("text", "");
                        if (!t.isEmpty()) sb.append(t).append('\n');
                    } else if (type.contains("tool")) {
                        String name = p.optString("tool", p.optString("name", "tool"));
                        JSONObject state = p.optJSONObject("state");
                        String st = state != null ? state.optString("status", "") : p.optString("status", "");
                        tools.add("⚙ " + name + (st.isEmpty() ? "" : " · " + st));
                    }
                }
            }
            String direct = m.optString("text", "");
            if (sb.length() == 0 && !direct.isEmpty()) sb.append(direct);
            String body = sb.toString().trim();
            if (body.isEmpty() && tools.isEmpty()) continue;

            LinearLayout wrap = new LinearLayout(act);
            wrap.setOrientation(LinearLayout.VERTICAL);
            wrap.setGravity(user ? Gravity.END : Gravity.START);
            LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            wp.bottomMargin = dp(10);
            wrap.setLayoutParams(wp);
            if (!body.isEmpty()) {
                TextView bubble = text(body, 15, TEXT);
                bubble.setTextIsSelectable(true);
                bubble.setPadding(dp(14), dp(10), dp(14), dp(10));
                if (user) bubble.setBackground(round(CARD2, 16));
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                bp.leftMargin = user ? dp(48) : 0;
                bp.rightMargin = user ? 0 : dp(24);
                wrap.addView(bubble, bp);
            }
            for (String tool : tools) {
                TextView tv = text(tool, 12, MUTED);
                tv.setPadding(dp(14), dp(2), dp(14), dp(2));
                wrap.addView(tv);
            }
            listBox.addView(wrap);
        }
        if (listBox.getChildCount() == 0) {
            TextView t = text("Sessão vazia. Manda a primeira mensagem.", 15, MUTED);
            t.setPadding(dp(8), dp(24), dp(8), dp(8));
            listBox.addView(t);
        }
        if (nearBottom) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    void send() {
        String msg = input.getText().toString().trim();
        if (msg.isEmpty()) return;
        input.setText("");
        if (sessionId == null) {
            setStatus("Criando sessão...");
            new Thread(() -> {
                try {
                    JSONObject body = new JSONObject();
                    JSONObject loc = new JSONObject();
                    loc.put("directory", act.projectDirPath());
                    body.put("location", loc);
                    Resp r = api("POST", "/api/session", body.toString());
                    if (r.code >= 400) r = api("POST", "/api/session", "{}");
                    String id = extractId(r.body);
                    if (id == null) {
                        setStatus("Criar sessão falhou HTTP " + r.code);
                        return;
                    }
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
                String path = "/api/session/" + URLEncoder.encode(id, "UTF-8") + "/prompt";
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
                Resp r = api("POST", "/api/session/" + URLEncoder.encode(id, "UTF-8") + "/interrupt", "{}");
                if (r.code < 400) { working = false; setStatus("Interrompido."); loadMessages(); }
            } catch (Exception e) {
                setStatus("Erro parar: " + e.getMessage());
            }
        }).start();
    }

    // ---------- Modelos ----------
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
                        String provider = m.optString("providerID", m.optString("providerId", ""));
                        String id = m.optString("id", m.optString("modelID", ""));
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
        String[] labels = new String[models.size()];
        for (int i = 0; i < models.size(); i++) labels[i] = models.get(i)[2];
        new AlertDialog.Builder(act)
                .setTitle("Modelo")
                .setItems(labels, (d, which) -> selectModel(models.get(which)))
                .show();
    }

    void selectModel(String[] model) {
        final String id = sessionId;
        currentModelLabel = model[2];
        modelBtn.setText(currentModelLabel);
        if (id == null) return;
        new Thread(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("providerID", model[0]);
                body.put("id", model[1]);
                body.put("modelID", model[1]);
                Resp r = api("POST", "/api/session/" + URLEncoder.encode(id, "UTF-8") + "/model",
                        body.toString());
                if (r.code < 400) setStatus("Modelo: " + model[2]);
            } catch (Exception e) {
                setStatus("Erro modelo: " + e.getMessage());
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
        if (sessionId != null) loadMessages();
    }
}
