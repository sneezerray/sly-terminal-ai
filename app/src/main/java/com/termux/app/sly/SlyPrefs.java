package com.termux.app.sly;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import com.termux.shared.logger.Logger;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Encrypted on-device storage. No keys or prompts are ever uploaded by SLY. */
public class SlyPrefs {
    private static final String LOG_TAG = "SlyPrefs";
    private static final String PREFS = "sly_secure_prefs";
    private static final String KEY_TERMS_ACCEPTED = "terms_accepted";
    private static final String KEY_SETUP_DONE = "setup_done";
    private static final String KEY_SERVER_PASSWORD = "server_password";
    private static final String KEY_LAST_MODEL = "last_model";
    private static final String KEY_SELECTED_PROVIDER_ID = "selected_provider_id";
    private static final String KEY_SELECTED_MODEL_ID = "selected_model_id";
    private static final String KEY_OPENCODE_VERSION = "opencode_version";
    private static final String KEY_SHOW_TERMINAL = "show_terminal";
    private static final String KEY_WELCOME_SHOWN = "welcome_shown";
    private static final String KEY_ALL_FILES_PROMPTED = "all_files_prompted";
    private static final String KEY_LAST_SEEN_UPDATE = "last_seen_update";
    private static final String KEY_CHAT_SESSIONS = "chat_sessions";
    private static final String KEY_LAST_ACTIVE_SESSION = "last_active_session";

    public static final String PROVIDER_OPENAI = "OPENAI_API_KEY";
    public static final String PROVIDER_ANTHROPIC = "ANTHROPIC_API_KEY";
    public static final String PROVIDER_GEMINI = "GEMINI_API_KEY";
    public static final String PROVIDER_OPENROUTER = "OPENROUTER_API_KEY";
    public static final String PROVIDER_DEEPSEEK = "DEEPSEEK_API_KEY";
    public static final String PROVIDER_GROQ = "GROQ_API_KEY";
    public static final String PROVIDER_XAI = "XAI_API_KEY";
    public static final String PROVIDER_MISTRAL = "MISTRAL_API_KEY";
    public static final String PROVIDER_CUSTOM_URL = "SLY_CUSTOM_BASE_URL";
    public static final String PROVIDER_CUSTOM_MODEL = "SLY_CUSTOM_MODEL";
    public static final String PROVIDER_CUSTOM_KEY = "SLY_CUSTOM_API_KEY";

    private final SharedPreferences prefs;

    public static class ChatSession {
        public final String sessionId;
        public String title;
        public long updatedAt;

        public ChatSession(String sessionId, String title, long updatedAt) {
            this.sessionId = sessionId;
            this.title = title;
            this.updatedAt = updatedAt;
        }
    }

    public SlyPrefs(Context context) {
        SharedPreferences p;
        try {
            MasterKey masterKey = new MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build();
            p = EncryptedSharedPreferences.create(context, PREFS, masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "EncryptedSharedPreferences failed, falling back", e);
            p = context.getSharedPreferences(PREFS + "_fallback", Context.MODE_PRIVATE);
        }
        prefs = p;
    }

    public boolean isTermsAccepted() { return prefs.getBoolean(KEY_TERMS_ACCEPTED, false); }
    public void setTermsAccepted(boolean v) { prefs.edit().putBoolean(KEY_TERMS_ACCEPTED, v).apply(); }

    public boolean isSetupDone() { return prefs.getBoolean(KEY_SETUP_DONE, false); }
    public void setSetupDone(boolean v) { prefs.edit().putBoolean(KEY_SETUP_DONE, v).apply(); }

    public boolean isWelcomeShown() { return prefs.getBoolean(KEY_WELCOME_SHOWN, false); }
    public void setWelcomeShown(boolean v) { prefs.edit().putBoolean(KEY_WELCOME_SHOWN, v).apply(); }

    public boolean isShowTerminal() { return prefs.getBoolean(KEY_SHOW_TERMINAL, false); }
    public void setShowTerminal(boolean v) { prefs.edit().putBoolean(KEY_SHOW_TERMINAL, v).apply(); }

    public boolean isAllFilesPrompted() { return prefs.getBoolean(KEY_ALL_FILES_PROMPTED, false); }
    public void setAllFilesPrompted(boolean v) { prefs.edit().putBoolean(KEY_ALL_FILES_PROMPTED, v).apply(); }

    public String getLastSeenUpdate() { return prefs.getString(KEY_LAST_SEEN_UPDATE, ""); }
    public void setLastSeenUpdate(String v) { prefs.edit().putString(KEY_LAST_SEEN_UPDATE, v == null ? "" : v).apply(); }

    public String getServerPassword() { return prefs.getString(KEY_SERVER_PASSWORD, null); }
    public void setServerPassword(String v) { prefs.edit().putString(KEY_SERVER_PASSWORD, v).apply(); }

    public String getLastModel() {
        String providerId = getSelectedProviderId();
        String modelId = getSelectedModelId();
        return providerId.isEmpty() ? modelId : providerId + "/" + modelId;
    }

    public void setLastModel(String value) {
        String model = value == null ? "" : value;
        int slash = model.indexOf('/');
        if (slash > 0) setSelectedModel(model.substring(0, slash), model.substring(slash + 1));
        else setSelectedModel("", model);
    }

    public String getSelectedProviderId() {
        String saved = prefs.getString(KEY_SELECTED_PROVIDER_ID, "");
        if (saved != null && !saved.isEmpty()) return saved;
        String legacy = prefs.getString(KEY_LAST_MODEL, "");
        int slash = legacy == null ? -1 : legacy.indexOf('/');
        return slash > 0 ? legacy.substring(0, slash) : "";
    }

    public String getSelectedModelId() {
        String saved = prefs.getString(KEY_SELECTED_MODEL_ID, "");
        if (saved != null && !saved.isEmpty()) return saved;
        String legacy = prefs.getString(KEY_LAST_MODEL, "");
        int slash = legacy == null ? -1 : legacy.indexOf('/');
        return slash >= 0 ? legacy.substring(slash + 1) : (legacy == null ? "" : legacy);
    }

    public void setSelectedModel(String providerId, String modelId) {
        String provider = providerId == null ? "" : providerId;
        String model = modelId == null ? "" : modelId;
        prefs.edit()
            .putString(KEY_SELECTED_PROVIDER_ID, provider)
            .putString(KEY_SELECTED_MODEL_ID, model)
            .putString(KEY_LAST_MODEL, provider.isEmpty() ? model : provider + "/" + model)
            .apply();
    }

    public String getOpenCodeVersion() { return prefs.getString(KEY_OPENCODE_VERSION, ""); }
    public void setOpenCodeVersion(String v) { prefs.edit().putString(KEY_OPENCODE_VERSION, v).apply(); }

    public List<ChatSession> getChatSessions() {
        List<ChatSession> sessions = new ArrayList<>();
        try {
            JSONArray stored = new JSONArray(prefs.getString(KEY_CHAT_SESSIONS, "[]"));
            for (int i = 0; i < stored.length(); i++) {
                JSONObject item = stored.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("sessionId", "");
                if (!id.isEmpty()) sessions.add(new ChatSession(id,
                    item.optString("title", "New chat"), item.optLong("updatedAt", 0)));
            }
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not read saved chat sessions", e);
        }
        return sessions;
    }

    public void mergeServerSessions(List<ChatSession> remoteSessions) {
        Map<String, ChatSession> mergedById = new HashMap<>();
        for (ChatSession local : getChatSessions()) mergedById.put(local.sessionId, local);

        if (remoteSessions != null) {
            for (ChatSession remote : remoteSessions) {
                if (remote == null || remote.sessionId == null || remote.sessionId.isEmpty()) continue;
                ChatSession local = mergedById.get(remote.sessionId);
                String title = remote.title;
                long updatedAt = remote.updatedAt;
                if (local != null) {
                    if (!isPlaceholderTitle(local.title)) title = local.title;
                    updatedAt = Math.max(updatedAt, local.updatedAt);
                }
                mergedById.put(remote.sessionId, new ChatSession(remote.sessionId,
                    title == null || title.isEmpty() ? "Untitled chat" : title, updatedAt));
            }
        }

        List<ChatSession> merged = new ArrayList<>(mergedById.values());
        Collections.sort(merged, (a, b) -> Long.compare(b.updatedAt, a.updatedAt));
        saveChatSessions(merged);
    }

    public void recordSession(String sessionId, String title, long updatedAt) {
        if (sessionId == null || sessionId.isEmpty()) return;
        List<ChatSession> sessions = getChatSessions();
        for (ChatSession session : sessions) {
            if (sessionId.equals(session.sessionId)) {
                if (title != null && !title.isEmpty()) session.title = title;
                session.updatedAt = Math.max(session.updatedAt, updatedAt);
                saveChatSessions(sessions);
                return;
            }
        }
        sessions.add(0, new ChatSession(sessionId,
            title == null || title.isEmpty() ? "New chat" : title, updatedAt));
        saveChatSessions(sessions);
    }

    public void recordFirstMessage(String sessionId, String message) {
        List<ChatSession> sessions = getChatSessions();
        for (ChatSession session : sessions) {
            if (!sessionId.equals(session.sessionId)) continue;
            if (isPlaceholderTitle(session.title)) session.title = titleFromMessage(message);
            session.updatedAt = System.currentTimeMillis();
            saveChatSessions(sessions);
            return;
        }
        recordSession(sessionId, titleFromMessage(message), System.currentTimeMillis());
    }

    public void setLastActiveSessionId(String sessionId) {
        prefs.edit().putString(KEY_LAST_ACTIVE_SESSION, sessionId == null ? "" : sessionId).apply();
    }

    public String getLastActiveSessionId() {
        return prefs.getString(KEY_LAST_ACTIVE_SESSION, "");
    }

    private void saveChatSessions(List<ChatSession> sessions) {
        JSONArray stored = new JSONArray();
        try {
            for (ChatSession session : sessions) {
                JSONObject item = new JSONObject();
                item.put("sessionId", session.sessionId);
                item.put("title", session.title == null ? "Untitled chat" : session.title);
                item.put("updatedAt", session.updatedAt);
                stored.put(item);
            }
            prefs.edit().putString(KEY_CHAT_SESSIONS, stored.toString()).apply();
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not save chat sessions", e);
        }
    }

    private static boolean isPlaceholderTitle(String title) {
        return title == null || title.isEmpty() || "New chat".equals(title) || "SLY chat".equals(title);
    }

    private static String titleFromMessage(String message) {
        String title = message == null ? "" : message.trim().replaceAll("\\s+", " ");
        if (title.length() > 40) title = title.substring(0, 37).trim() + "...";
        return title.isEmpty() ? "New chat" : title;
    }

    public String getApiKey(String key) { return prefs.getString(key, ""); }
    public void setApiKey(String key, String value) {
        if (value == null || value.trim().isEmpty()) prefs.edit().remove(key).apply();
        else prefs.edit().putString(key, value.trim()).apply();
    }
    public boolean hasApiKey(String key) {
        String v = getApiKey(key);
        return v != null && !v.trim().isEmpty();
    }
}
