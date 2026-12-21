package com.termux.app.sly;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import com.termux.shared.logger.Logger;

/** Encrypted on-device storage. No keys or prompts are ever uploaded by SLY. */
public class SlyPrefs {
    private static final String LOG_TAG = "SlyPrefs";
    private static final String PREFS = "sly_secure_prefs";
    private static final String KEY_TERMS_ACCEPTED = "terms_accepted";
    private static final String KEY_SETUP_DONE = "setup_done";
    private static final String KEY_SERVER_PASSWORD = "server_password";
    private static final String KEY_LAST_MODEL = "last_model";
    private static final String KEY_OPENCODE_VERSION = "opencode_version";
    private static final String KEY_SHOW_TERMINAL = "show_terminal";
    private static final String KEY_WELCOME_SHOWN = "welcome_shown";
    private static final String KEY_ALL_FILES_PROMPTED = "all_files_prompted";
    private static final String KEY_LAST_SEEN_UPDATE = "last_seen_update";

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

    public String getLastModel() { return prefs.getString(KEY_LAST_MODEL, ""); }
    public void setLastModel(String v) { prefs.edit().putString(KEY_LAST_MODEL, v).apply(); }

    public String getOpenCodeVersion() { return prefs.getString(KEY_OPENCODE_VERSION, ""); }
    public void setOpenCodeVersion(String v) { prefs.edit().putString(KEY_OPENCODE_VERSION, v).apply(); }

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
