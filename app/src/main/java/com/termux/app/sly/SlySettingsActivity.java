package com.termux.app.sly;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.termux.R;

public class SlySettingsActivity extends AppCompatActivity {

    private SlyPrefs prefs;
    private SlyOpenCodeManager manager;
    private TextView providerStatus;
    private TextView updateStatus;

    private EditText openai, anthropic, gemini, openrouter, deepseek, groq, xai, mistral, customUrl, customModel, customKey;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sly_settings);
        prefs = new SlyPrefs(this);
        manager = new SlyOpenCodeManager(this);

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

        load();

        Button save = findViewById(R.id.sly_save_keys);
        Button clear = findViewById(R.id.sly_clear_keys);
        Button checkUpdates = findViewById(R.id.sly_check_updates);
        Button applyUpdate = findViewById(R.id.sly_apply_update);
        Button support = findViewById(R.id.sly_contact_support);
        Button terms = findViewById(R.id.sly_view_terms);

        save.setOnClickListener(v -> save());
        clear.setOnClickListener(v -> clearKeys());
        checkUpdates.setOnClickListener(v -> checkUpdates());
        applyUpdate.setOnClickListener(v -> applyUpdate());
        support.setOnClickListener(v -> contactSupport());
        terms.setOnClickListener(v -> showTerms());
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
        String[] keys = {SlyPrefs.PROVIDER_OPENAI, SlyPrefs.PROVIDER_ANTHROPIC, SlyPrefs.PROVIDER_GEMINI, SlyPrefs.PROVIDER_OPENROUTER,
            SlyPrefs.PROVIDER_DEEPSEEK, SlyPrefs.PROVIDER_GROQ, SlyPrefs.PROVIDER_XAI, SlyPrefs.PROVIDER_MISTRAL, SlyPrefs.PROVIDER_CUSTOM_KEY};
        for (String k : keys) if (prefs.hasApiKey(k)) count++;
        if (count == 0) providerStatus.setText("Status: Not configured. Add an API key to connect a model provider.");
        else providerStatus.setText("Status: Connected (" + count + " provider key(s) saved). Restarting OpenCode server to apply...");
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
        Toast.makeText(this, "Saved. Restarting OpenCode server...", Toast.LENGTH_SHORT).show();
        manager.ensureBootstrapAndServer((msg, err) -> {
            if (err != null) providerStatus.setText("Status: Saved, but server restart failed: " + err.getMessage());
            else providerStatus.setText("Status: Connected. " + msg);
        });
    }

    private void clearKeys() {
        new AlertDialog.Builder(this)
            .setTitle("Remove API keys")
            .setMessage("Remove all saved API keys from this device?")
            .setPositiveButton("Remove", (d, w) -> {
                for (String k : new String[]{SlyPrefs.PROVIDER_OPENAI, SlyPrefs.PROVIDER_ANTHROPIC, SlyPrefs.PROVIDER_GEMINI, SlyPrefs.PROVIDER_OPENROUTER,
                    SlyPrefs.PROVIDER_DEEPSEEK, SlyPrefs.PROVIDER_GROQ, SlyPrefs.PROVIDER_XAI, SlyPrefs.PROVIDER_MISTRAL,
                    SlyPrefs.PROVIDER_CUSTOM_URL, SlyPrefs.PROVIDER_CUSTOM_MODEL, SlyPrefs.PROVIDER_CUSTOM_KEY}) {
                    prefs.setApiKey(k, "");
                }
                load();
                Toast.makeText(this, "Keys removed.", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void checkUpdates() {
        updateStatus.setText("Checking for OpenCode updates...");
        manager.checkForUpdates((msg, err) -> {
            if (err != null) updateStatus.setText("Update check failed: " + err.getMessage());
            else updateStatus.setText(msg);
        });
    }

    private void applyUpdate() {
        updateStatus.setText("Updating OpenCode...");
        manager.applyUpdate((msg, err) -> {
            if (err != null) updateStatus.setText("Update failed: " + err.getMessage());
            else updateStatus.setText(msg);
        });
    }

    private void contactSupport() {
        Intent i = new Intent(Intent.ACTION_SENDTO);
        i.setData(Uri.parse("mailto:sneezerray@gmail.com"));
        i.putExtra(Intent.EXTRA_SUBJECT, "SLY Support / Feedback");
        i.putExtra(Intent.EXTRA_TEXT, "Hi Sneezer Ray,\n\nDevice: " + Build.MANUFACTURER + " " + Build.MODEL + " (Android " + Build.VERSION.RELEASE + ")\n\nIssue/feedback:\n");
        try { startActivity(i); } catch (ActivityNotFoundException e) { Toast.makeText(this, "No email app found. Email: sneezerray@gmail.com", Toast.LENGTH_LONG).show(); }
    }

    private void showTerms() {
        String terms = "SLY is provided \"as is\" under GPLv3. No warranty.\n\n" +
            "• You are responsible for your own API keys, provider costs, and commands executed in the terminal.\n" +
            "• Review AI-generated code/APKs before distribution or production use.\n" +
            "• Privacy: Zero telemetry. Data stays on-device except requests to AI providers you configure and GitHub update checks.\n" +
            "• Source code: https://github.com/sneezerray/sly-terminal-ai\n\n" +
            "Support: sneezerray@gmail.com";
        new AlertDialog.Builder(this).setTitle("Terms of Service & Privacy").setMessage(terms).setPositiveButton("OK", null).show();
    }
}
