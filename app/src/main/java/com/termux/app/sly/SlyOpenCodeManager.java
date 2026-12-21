package com.termux.app.sly;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.Credentials;

public class SlyOpenCodeManager {
    private static final String LOG_TAG = "SlyOpenCodeManager";
    public static final String HOST = "127.0.0.1";
    public static final int PORT = 4096;
    public static final String BASE_URL = "http://" + HOST + ":" + PORT;

    private final Context context;
    private final SlyPrefs prefs;
    private final OkHttpClient http;
    private final ExecutorService exec = Executors.newCachedThreadPool();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Process serverProcess;

    public interface Callback<T> { void onResult(T result, Exception error); }

    public static class ChatMessage {
        public String role; // user/assistant/system
        public String text;
        public ChatMessage(String role, String text) { this.role = role; this.text = text; }
    }

    public static class ModelInfo {
        public String id;
        public String name;
        public String provider;
        public String display() {
            if (name != null && !name.isEmpty()) return provider != null && !provider.isEmpty() ? provider + " / " + name : name;
            return id;
        }
    }

    public SlyOpenCodeManager(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = new SlyPrefs(context);
        this.http = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build();
    }

    public SlyPrefs getPrefs() { return prefs; }

    private String serverPassword() {
        String p = prefs.getServerPassword();
        if (p == null || p.isEmpty()) {
            p = randomToken(24);
            prefs.setServerPassword(p);
        }
        return p;
    }

    private static String randomToken(int len) {
        byte[] b = new byte[len];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(Character.forDigit((x & 0xF0) >> 4, 16)).append(Character.forDigit(x & 0x0F, 16));
        return sb.toString().substring(0, Math.min(len, sb.length()));
    }

    public void ensureBootstrapAndServer(Callback<String> cb) {
        exec.execute(() -> {
            try {
                ensureConfigFiles();
                String installMsg = ensureOpenCodeInstalled();
                ensureServerRunning();
                post(cb, "OpenCode ready. " + installMsg, null);
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "ensureBootstrapAndServer failed", e);
                post(cb, null, e);
            }
        });
    }

    private void ensureConfigFiles() throws Exception {
        File configDir = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".config/opencode");
        if (!configDir.exists()) configDir.mkdirs();
        File cliJson = new File(configDir, "cli.json");
        // Remap agent.cycle to tab for soft keyboards (as requested)
        JSONObject root = new JSONObject();
        JSONObject keybinds = new JSONObject();
        keybinds.put("agent.cycle", "tab");
        root.put("keybinds", keybinds);
        writeFile(cliJson, root.toString(2));

        // ensure base opencode.jsonc exists with safe defaults (do not overwrite user custom providers blindly)
        File opencodeJsonc = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".config/opencode/opencode.jsonc");
        if (!opencodeJsonc.exists()) {
            JSONObject cfg = new JSONObject();
            cfg.put("$schema", "https://opencode.ai/config.json");
            cfg.put("model", prefs.getLastModel() == null || prefs.getLastModel().isEmpty() ? JSONObject.NULL : prefs.getLastModel());
            writeFile(opencodeJsonc, "{\n  \"$schema\": \"https://opencode.ai/config.json\"\n}\n");
        }
    }

    private void writeFile(File f, String content) throws Exception {
        File parent = f.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    private String ensureOpenCodeInstalled() throws Exception {
        String which = runShellCapture("command -v opencode || true", false).trim();
        if (!which.isEmpty()) {
            // background update check handled separately; report version
            String v = runShellCapture("opencode --version 2>/dev/null || true", false).trim();
            if (!v.isEmpty()) prefs.setOpenCodeVersion(v);
            return "Installed (" + (v.isEmpty() ? "version unknown" : v) + ").";
        }

        // install using requested installer; fallback to pkg/npm
        String installCmd =
            "set -e; " +
            "export PATH=" + TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + ":$PATH; " +
            "if command -v curl >/dev/null 2>&1; then :; else pkg install -y curl || true; fi; " +
            "if command -v git >/dev/null 2>&1; then :; else pkg install -y git || true; fi; " +
            "if command -v rg >/dev/null 2>&1; then :; else pkg install -y ripgrep || true; fi; " +
            "(curl -fsSL https://hope2333.github.io/repo/install.sh | sh -s -- --install opencode) " +
            "|| pkg install -y opencode " +
            "|| (pkg install -y nodejs-lts || pkg install -y nodejs; npm i -g opencode-ai)";
        String out = runShellCapture(installCmd, true);
        String v = runShellCapture("opencode --version 2>/dev/null || true", false).trim();
        if (!v.isEmpty()) prefs.setOpenCodeVersion(v);
        return "Installed OpenCode. " + (v.isEmpty() ? "" : v);
    }

    public void ensureServerRunning() throws Exception {
        if (isServerHealthy()) return;
        startServer();
        // wait for health
        for (int i = 0; i < 40; i++) {
            if (isServerHealthy()) return;
            Thread.sleep(500);
        }
        if (!isServerHealthy()) throw new RuntimeException("OpenCode server did not become ready on " + BASE_URL + ". Make sure OpenCode is installed and can run on this device.");
    }

    public boolean isServerHealthy() {
        try {
            Request req = new Request.Builder().url(BASE_URL + "/global/health").get().build();
            try (Response res = http.newCall(req).execute()) {
                return res.isSuccessful();
            }
        } catch (Exception e) {
            return false;
        }
    }

    private synchronized void startServer() throws Exception {
        if (serverProcess != null) {
            try { serverProcess.exitValue(); serverProcess = null; } catch (IllegalThreadStateException ignored) { return; }
        }
        List<String> cmd = new ArrayList<>();
        cmd.add(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/bash");
        cmd.add("-lc");
        cmd.add("export PATH=" + TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + ":$PATH; " +
            "export OPENCODE_SERVER_PASSWORD=" + shellQuote(serverPassword()) + "; " +
            "export OPENCODE_SERVER_USERNAME=opencode; " +
            buildProviderEnvExports() +
            "exec opencode serve --hostname " + HOST + " --port " + PORT);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.environment().put("HOME", TermuxConstants.TERMUX_HOME_DIR_PATH);
        pb.environment().put("PREFIX", TermuxConstants.TERMUX_PREFIX_DIR_PATH);
        pb.environment().put("PATH", TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + ":/system/bin");
        serverProcess = pb.start();
        // drain output to avoid blocking
        exec.execute(() -> {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(serverProcess.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    Logger.logVerbose(LOG_TAG, "opencode: " + line);
                }
            } catch (Exception ignored) {}
        });
    }

    private String buildProviderEnvExports() {
        StringBuilder sb = new StringBuilder();
        String[] keys = {SlyPrefs.PROVIDER_OPENAI, SlyPrefs.PROVIDER_ANTHROPIC, SlyPrefs.PROVIDER_GEMINI, SlyPrefs.PROVIDER_OPENROUTER,
            SlyPrefs.PROVIDER_DEEPSEEK, SlyPrefs.PROVIDER_GROQ, SlyPrefs.PROVIDER_XAI, SlyPrefs.PROVIDER_MISTRAL, SlyPrefs.PROVIDER_CUSTOM_KEY};
        for (String k : keys) {
            String v = prefs.getApiKey(k);
            if (v != null && !v.isEmpty()) sb.append("export ").append(k).append("=").append(shellQuote(v)).append("; ");
        }
        String customUrl = prefs.getApiKey(SlyPrefs.PROVIDER_CUSTOM_URL);
        if (customUrl != null && !customUrl.isEmpty()) sb.append("export SLY_CUSTOM_BASE_URL=").append(shellQuote(customUrl)).append("; ");
        String customModel = prefs.getApiKey(SlyPrefs.PROVIDER_CUSTOM_MODEL);
        if (customModel != null && !customModel.isEmpty()) sb.append("export SLY_CUSTOM_MODEL=").append(shellQuote(customModel)).append("; ");
        return sb.toString();
    }

    private static String shellQuote(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }

    public String runShellCapture(String command, boolean login) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/bash");
        cmd.add(login ? "-lc" : "-c");
        cmd.add("export PATH=" + TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + ":$PATH; " + command);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.environment().put("HOME", TermuxConstants.TERMUX_HOME_DIR_PATH);
        pb.environment().put("PREFIX", TermuxConstants.TERMUX_PREFIX_DIR_PATH);
        pb.environment().put("PATH", TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + ":/system/bin");
        Process p = pb.start();
        StringBuilder out = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (out.length() < 20000) out.append(line).append('\n');
            }
        }
        p.waitFor(10, TimeUnit.MINUTES);
        return out.toString();
    }

    public void listModels(Callback<List<ModelInfo>> cb) {
        exec.execute(() -> {
            try {
                Request req = new Request.Builder()
                    .url(BASE_URL + "/config/providers")
                    .header("Authorization", Credentials.basic("opencode", serverPassword()))
                    .get().build();
                try (Response res = http.newCall(req).execute()) {
                    String body = res.body() != null ? res.body().string() : "";
                    if (!res.isSuccessful()) throw new RuntimeException("Model list failed: " + res.code() + " " + body);
                    List<ModelInfo> models = new ArrayList<>();
                    JSONObject json = new JSONObject(body);
                    // OpenCode returns providers with models; handle flexible shape
                    if (json.has("providers")) {
                        JSONArray providers = json.getJSONArray("providers");
                        for (int i = 0; i < providers.length(); i++) {
                            JSONObject prov = providers.getJSONObject(i);
                            String provName = prov.optString("name", prov.optString("id", ""));
                            String provId = prov.optString("id", provName);
                            JSONArray ms = prov.optJSONArray("models");
                            if (ms == null && prov.has("models") && prov.optJSONObject("models") != null) {
                                JSONObject mobj = prov.getJSONObject("models");
                                JSONArray names = mobj.names();
                                if (names != null) {
                                    for (int k = 0; k < names.length(); k++) {
                                        String mid = names.getString(k);
                                        ModelInfo mi = new ModelInfo();
                                        mi.id = provId + "/" + mid;
                                        mi.name = mid;
                                        mi.provider = provName;
                                        models.add(mi);
                                    }
                                }
                            } else if (ms != null) {
                                for (int j = 0; j < ms.length(); j++) {
                                    Object mo = ms.get(j);
                                    ModelInfo mi = new ModelInfo();
                                    if (mo instanceof JSONObject) {
                                        JSONObject m = (JSONObject) mo;
                                        String mid = m.optString("id", m.optString("name", ""));
                                        mi.id = mid.contains("/") ? mid : provId + "/" + mid;
                                        mi.name = m.optString("name", mid);
                                    } else {
                                        String mid = String.valueOf(mo);
                                        mi.id = mid.contains("/") ? mid : provId + "/" + mid;
                                        mi.name = mid;
                                    }
                                    mi.provider = provName;
                                    models.add(mi);
                                }
                            }
                        }
                    }
                    post(cb, models, null);
                }
            } catch (Exception e) {
                post(cb, null, e);
            }
        });
    }

    public void createSession(String title, Callback<String> cb) {
        exec.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                if (title != null && !title.isEmpty()) body.put("title", title);
                Request req = new Request.Builder()
                    .url(BASE_URL + "/session")
                    .header("Authorization", Credentials.basic("opencode", serverPassword()))
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json")))
                    .build();
                try (Response res = http.newCall(req).execute()) {
                    String b = res.body() != null ? res.body().string() : "";
                    if (!res.isSuccessful()) throw new RuntimeException("Create session failed: " + res.code() + " " + b);
                    JSONObject json = new JSONObject(b);
                    post(cb, json.optString("id", ""), null);
                }
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    public void sendPrompt(String sessionId, String text, String model, Callback<String> cb) {
        exec.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                JSONArray parts = new JSONArray();
                JSONObject p = new JSONObject(); p.put("type", "text"); p.put("text", text); parts.put(p);
                body.put("parts", parts);
                if (model != null && !model.isEmpty()) {
                    // model can be provider/model
                    if (model.contains("/")) {
                        String[] sp = model.split("/", 2);
                        JSONObject m = new JSONObject(); m.put("providerID", sp[0]); m.put("modelID", sp[1]);
                        body.put("model", m);
                    } else {
                        body.put("model", model);
                    }
                    prefs.setLastModel(model);
                }
                Request req = new Request.Builder()
                    .url(BASE_URL + "/session/" + sessionId + "/message")
                    .header("Authorization", Credentials.basic("opencode", serverPassword()))
                    .post(RequestBody.create(body.toString(), MediaType.parse("application/json")))
                    .build();
                try (Response res = http.newCall(req).execute()) {
                    String b = res.body() != null ? res.body().string() : "";
                    if (!res.isSuccessful()) throw new RuntimeException("Send failed: " + res.code() + " " + b);
                    // parse assistant text from response
                    String reply = extractAssistantText(b);
                    post(cb, reply, null);
                }
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    private String extractAssistantText(String body) {
        try {
            JSONObject json = new JSONObject(body);
            // response may be {info:{...}, parts:[...]} or similar
            if (json.has("parts")) return partsToText(json.getJSONArray("parts"));
            if (json.has("messages")) {
                JSONArray msgs = json.getJSONArray("messages");
                for (int i = msgs.length() - 1; i >= 0; i--) {
                    JSONObject m = msgs.getJSONObject(i);
                    if ("assistant".equals(m.optString("role"))) {
                        if (m.has("parts")) return partsToText(m.getJSONArray("parts"));
                        return m.optString("text", m.toString());
                    }
                }
            }
            // sometimes nested
            if (json.has("info") && json.has("parts")) return partsToText(json.getJSONArray("parts"));
            return body;
        } catch (Exception e) {
            return body;
        }
    }

    private String partsToText(JSONArray parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject p = parts.optJSONObject(i);
            if (p == null) continue;
            String type = p.optString("type", "");
            if ("text".equals(type) || "reasoning".equals(type) || p.has("text")) {
                String t = p.optString("text", "");
                if (!t.isEmpty()) {
                    if (sb.length() > 0) sb.append("\n\n");
                    sb.append(t);
                }
            } else if ("tool".equals(type)) {
                sb.append("\n\n[tool] ").append(p.optString("tool", "tool"));
            }
        }
        return sb.length() == 0 ? "(No text response)" : sb.toString();
    }

    public void getSessions(Callback<List<String[]>> cb) {
        exec.execute(() -> {
            try {
                Request req = new Request.Builder()
                    .url(BASE_URL + "/session")
                    .header("Authorization", Credentials.basic("opencode", serverPassword()))
                    .get().build();
                try (Response res = http.newCall(req).execute()) {
                    String b = res.body() != null ? res.body().string() : "";
                    if (!res.isSuccessful()) throw new RuntimeException("Sessions failed: " + res.code());
                    List<String[]> out = new ArrayList<>();
                    JSONArray arr = new JSONArray(b);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        out.add(new String[]{o.optString("id", ""), o.optString("title", "Untitled")});
                    }
                    post(cb, out, null);
                }
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    public void checkForUpdates(Callback<String> cb) {
        exec.execute(() -> {
            try {
                String out = runShellCapture("(pkg update >/dev/null 2>&1 || true); pkg show opencode 2>/dev/null | grep -E 'Version|Package' || opencode --version 2>/dev/null || echo 'OpenCode version check unavailable'", true);
                post(cb, out.trim(), null);
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    public void applyUpdate(Callback<String> cb) {
        exec.execute(() -> {
            try {
                String out = runShellCapture("pkg upgrade -y opencode 2>&1 || (curl -fsSL https://hope2333.github.io/repo/install.sh | sh -s -- --install opencode) 2>&1", true);
                // restart server
                try { if (serverProcess != null) serverProcess.destroy(); } catch (Exception ignored) {}
                serverProcess = null;
                ensureServerRunning();
                post(cb, out.trim() + "\n\nOpenCode updated and server restarted.", null);
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    private <T> void post(Callback<T> cb, T result, Exception error) {
        if (cb == null) return;
        main.post(() -> cb.onResult(result, error));
    }
}
