package com.termux.app.sly;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.termux.R;

/** Expandable provider accordions, developer options, updates and legal info. */
public class SlySettingsActivity extends AppCompatActivity {
    private static final String[] DOWNLOAD_FACTS = {
        "Android apps can run Linux binaries through the Android linker.",
        "Git was created by Linus Torvalds in just 10 days.",
        "OpenCode is installed directly from its latest GitHub release.",
        "AArch64 is the 64-bit ARM architecture used by most Android phones."
    };

    private static final int[] HEADERS = {
        R.id.prov_openai, R.id.prov_anthropic, R.id.prov_gemini, R.id.prov_openrouter,
        R.id.prov_deepseek, R.id.prov_groq, R.id.prov_xai, R.id.prov_mistral, R.id.prov_custom
    };
    private static final int[] CONTENTS = {
        R.id.content_openai, R.id.content_anthropic, R.id.content_gemini, R.id.content_openrouter,
        R.id.content_deepseek, R.id.content_groq, R.id.content_xai, R.id.content_mistral, R.id.content_custom
    };
    private static final int[] DOTS = {
        R.id.dot_openai, R.id.dot_anthropic, R.id.dot_gemini, R.id.dot_openrouter,
        R.id.dot_deepseek, R.id.dot_groq, R.id.dot_xai, R.id.dot_mistral, R.id.dot_custom
    };
    private static final String[] KEYS = {
        SlyPrefs.PROVIDER_OPENAI, SlyPrefs.PROVIDER_ANTHROPIC, SlyPrefs.PROVIDER_GEMINI,
        SlyPrefs.PROVIDER_OPENROUTER, SlyPrefs.PROVIDER_DEEPSEEK, SlyPrefs.PROVIDER_GROQ,
        SlyPrefs.PROVIDER_XAI, SlyPrefs.PROVIDER_MISTRAL, SlyPrefs.PROVIDER_CUSTOM_KEY
    };

    private SlyPrefs prefs;
    private SlyOpenCodeManager manager;
    private AppUpdateChecker appUpdateChecker;
    private TextView providerStatus, updateStatus, appUpdateStatus;
    private TextView downloadFact;
    private ProgressBar opencodeProgress;
    private Button downloadGithub;
    private Switch showTerminal;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int downloadFactIndex;
    private final Runnable downloadFactRotator = new Runnable() {
        @Override public void run() {
            if (downloadFact == null || downloadFact.getVisibility() != View.VISIBLE) return;
            downloadFact.setText(DOWNLOAD_FACTS[downloadFactIndex++ % DOWNLOAD_FACTS.length]);
            handler.postDelayed(this, 4000);
        }
    };

    private EditText openai, anthropic, gemini, openrouter, deepseek, groq, xai, mistral;
    private EditText customUrl, customModel, customKey;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sly_settings);
        prefs = new SlyPrefs(this);
        manager = new SlyOpenCodeManager(this);
        appUpdateChecker = new AppUpdateChecker(this);

        openai = findViewById(R.id.key_openai);
        anthropic = findViewById(R.id.key_anthropic);
        gemini = findViewById(R.id.key_gemini);
        openrouter = findViewById(R.id.key_openrouter);
        deepseek = findViewById(R.id.key_deepseek);
        groq = findViewById(R.id.key_groq);
        xai = findViewById(R.id.key_xai);
        mistral = findViewById(R.id.key_mistral);
        customUrl = findViewById(R.id.key_custom_url);
        customModel = findViewById(R.id.key_custom_model);
        customKey = findViewById(R.id.key_custom_key);
        providerStatus = findViewById(R.id.sly_provider_status);
        updateStatus = findViewById(R.id.sly_update_status);
        appUpdateStatus = findViewById(R.id.sly_app_update_status);
        showTerminal = findViewById(R.id.sly_show_terminal);

        for (int i = 0; i < HEADERS.length; i++) {
            final int index = i;
            findViewById(HEADERS[i]).setOnClickListener(v -> {
                View content = findViewById(CONTENTS[index]);
                content.setVisibility(content.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            });
        }

        showTerminal.setChecked(prefs.isShowTerminal());
        showTerminal.setOnCheckedChangeListener((b, checked) -> {
            prefs.setShowTerminal(checked);
            toast(checked ? "Terminal shown in drawer" : "Terminal hidden");
        });

        Button save = findViewById(R.id.sly_save_keys);
        Button clear = findViewById(R.id.sly_clear_keys);
        Button checkUpdates = findViewById(R.id.sly_check_updates);
        Button applyUpdate = findViewById(R.id.sly_apply_update);
        downloadGithub = findViewById(R.id.sly_download_github);
        opencodeProgress = findViewById(R.id.sly_opencode_progress);
        downloadFact = findViewById(R.id.sly_download_fact);
        Button support = findViewById(R.id.sly_contact_support);
        Button terms = findViewById(R.id.sly_view_terms);
        Button checkAppUpdate = findViewById(R.id.sly_check_app_update);

        save.setOnClickListener(v -> save());
        clear.setOnClickListener(v -> clearKeys());
        checkUpdates.setOnClickListener(v -> checkUpdates());
        applyUpdate.setOnClickListener(v -> applyUpdate());
        downloadGithub.setOnClickListener(v -> downloadFromGitHub());
        support.setOnClickListener(v -> contactSupport());
        terms.setOnClickListener(v -> showTerms());
        checkAppUpdate.setOnClickListener(v -> checkAppUpdate());

        load();
    }

    @Override protected void onResume() {
        super.onResume();
        AppUpdateChecker.setForeground(true);
    }

    @Override protected void onPause() {
        AppUpdateChecker.setForeground(false);
        super.onPause();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(downloadFactRotator);
        super.onDestroy();
    }

    private void downloadFromGitHub() {
        downloadGithub.setEnabled(false);
        opencodeProgress.setVisibility(View.VISIBLE);
        opencodeProgress.setProgress(0);
        downloadFact.setVisibility(View.VISIBLE);
        downloadFactIndex = 0;
        handler.removeCallbacks(downloadFactRotator);
        handler.post(downloadFactRotator);
        updateStatus.setText("Finding the latest aarch64 release on GitHub...");
        manager.downloadFromGitHub((stage, percent, message) -> {
            opencodeProgress.setProgress(percent);
            updateStatus.setText(message);
        }, (message, error) -> {
            downloadGithub.setEnabled(true);
            handler.removeCallbacks(downloadFactRotator);
            downloadFact.setVisibility(View.GONE);
            if (error != null) {
                updateStatus.setText("GitHub download failed: " +
                    (error.getMessage() == null ? "Unknown error" : error.getMessage()));
            } else {
                opencodeProgress.setProgress(100);
                updateStatus.setText(message);
                toast("OpenCode downloaded and configured.");
            }
        });
    }

    private void checkAppUpdate() {
        appUpdateStatus.setText("Checking GitHub for a newer SLY APK...");
        appUpdateChecker.check((info, err) -> {
            if (err != null) {
                String detail = err.getMessage() == null ? "Unknown error" : err.getMessage();
                appUpdateStatus.setText("Update check failed: " + detail);
            } else if (info == null) {
                appUpdateStatus.setText("You're on the latest SLY build.");
            } else {
                appUpdateStatus.setText("Available: " + info.tag + " (" + info.assetName + ")");
                appUpdateChecker.prompt(this, info);
            }
        });
    }

    private void load() {
        openai.setText(prefs.getApiKey(SlyPrefs.PROVIDER_OPENAI));
        anthropic.setText(prefs.getApiKey(SlyPrefs.PROVIDER_ANTHROPIC));
        gemini.setText(prefs.getApiKey(SlyPrefs.PROVIDER_GEMINI));
        openrouter.setText(prefs.getApiKey(SlyPrefs.PROVIDER_OPENROUTER));
        deepseek.setText(prefs.getApiKey(SlyPrefs.PROVIDER_DEEPSEEK));
        groq.setText(prefs.getApiKey(SlyPrefs.PROVIDER_GROQ));
        xai.setText(prefs.getApiKey(SlyPrefs.PROVIDER_XAI));
        mistral.setText(prefs.getApiKey(SlyPrefs.PROVIDER_MISTRAL));
        customUrl.setText(prefs.getApiKey(SlyPrefs.PROVIDER_CUSTOM_URL));
        customModel.setText(prefs.getApiKey(SlyPrefs.PROVIDER_CUSTOM_MODEL));
        customKey.setText(prefs.getApiKey(SlyPrefs.PROVIDER_CUSTOM_KEY));
        refreshStatus();
    }

    private void refreshStatus() {
        int count = 0;
        for (int i = 0; i < KEYS.length; i++) {
            boolean connected;
            if (i == KEYS.length - 1)
                connected = prefs.hasApiKey(SlyPrefs.PROVIDER_CUSTOM_KEY) || prefs.hasApiKey(SlyPrefs.PROVIDER_CUSTOM_URL);
            else connected = prefs.hasApiKey(KEYS[i]);
            findViewById(DOTS[i]).setBackgroundResource(connected ? R.drawable.sly_dot_green : R.drawable.sly_dot_gray);
            if (connected) count++;
        }
        providerStatus.setText(count == 0
            ? "Status: Not configured. Expand a provider and add a key."
            : "Status: Connected (" + count + " provider(s) saved). Keys are encrypted on this device.");
    }

    private void save() {
        prefs.setApiKey(SlyPrefs.PROVIDER_OPENAI, openai.getText().toString());
        prefs.setApiKey(SlyPrefs.PROVIDER_ANTHROPIC, anthropic.getText().toString());
        prefs.setApiKey(SlyPrefs.PROVIDER_GEMINI, gemini.getText().toString());
        prefs.setApiKey(SlyPrefs.PROVIDER_OPENROUTER, openrouter.getText().toString());
        prefs.setApiKey(SlyPrefs.PROVIDER_DEEPSEEK, deepseek.getText().toString());
        prefs.setApiKey(SlyPrefs.PROVIDER_GROQ, groq.getText().toString());
        prefs.setApiKey(SlyPrefs.PROVIDER_XAI, xai.getText().toString());
        prefs.setApiKey(SlyPrefs.PROVIDER_MISTRAL, mistral.getText().toString());
        prefs.setApiKey(SlyPrefs.PROVIDER_CUSTOM_URL, customUrl.getText().toString());
        prefs.setApiKey(SlyPrefs.PROVIDER_CUSTOM_MODEL, customModel.getText().toString());
        prefs.setApiKey(SlyPrefs.PROVIDER_CUSTOM_KEY, customKey.getText().toString());
        refreshStatus();
        toast("Saved. Restarting local server...");
        manager.applyProviderChanges((msg, err) -> providerStatus.setText(err != null
            ? "Saved, but server restart failed: " + err.getMessage()
            : "Connected. Keys applied to the local server."));
    }

    private void clearKeys() {
        new AlertDialog.Builder(this)
            .setTitle("Remove API keys")
            .setMessage("Remove all saved provider keys from this device?")
            .setPositiveButton("Remove", (d, w) -> {
                String[] all = {SlyPrefs.PROVIDER_OPENAI, SlyPrefs.PROVIDER_ANTHROPIC, SlyPrefs.PROVIDER_GEMINI,
                    SlyPrefs.PROVIDER_OPENROUTER, SlyPrefs.PROVIDER_DEEPSEEK, SlyPrefs.PROVIDER_GROQ,
                    SlyPrefs.PROVIDER_XAI, SlyPrefs.PROVIDER_MISTRAL, SlyPrefs.PROVIDER_CUSTOM_URL,
                    SlyPrefs.PROVIDER_CUSTOM_MODEL, SlyPrefs.PROVIDER_CUSTOM_KEY};
                for (String key : all) prefs.setApiKey(key, "");
                load();
                toast("All keys removed.");
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void checkUpdates() {
        updateStatus.setText("Checking for OpenCode updates...");
        manager.checkForUpdates((msg, err) -> updateStatus.setText(err != null
            ? "Update check failed: " + err.getMessage() : msg));
    }

    private void applyUpdate() {
        updateStatus.setText("Updating OpenCode...");
        manager.applyUpdate((msg, err) -> updateStatus.setText(err != null
            ? "Update failed: " + err.getMessage() : msg));
    }

    private void contactSupport() {
        Intent i = new Intent(Intent.ACTION_SENDTO);
        i.setData(Uri.parse("mailto:sneezerray@gmail.com"));
        i.putExtra(Intent.EXTRA_SUBJECT, "SLY Support / Feedback");
        i.putExtra(Intent.EXTRA_TEXT, "Device: " + Build.MANUFACTURER + " " + Build.MODEL +
            " (Android " + Build.VERSION.RELEASE + ")\n\nIssue:\n");
        try { startActivity(i); }
        catch (ActivityNotFoundException e) { toast("No email app. Email sneezerray@gmail.com"); }
    }

    private void showTerms() {
        new AlertDialog.Builder(this)
            .setTitle("Terms of Service & Privacy")
            .setMessage("SLY is GPLv3 software. No warranty.\n\n" +
                "• You are responsible for your API keys, provider costs and terminal commands.\n" +
                "• Review AI-generated code and APKs before distribution.\n" +
                "• Zero telemetry. Data stays on-device except requests to your configured providers and GitHub update checks.\n" +
                "• Source: https://github.com/sneezerray/sly-terminal-ai\n\nSupport: sneezerray@gmail.com")
            .setPositiveButton("OK", null)
            .show();
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
