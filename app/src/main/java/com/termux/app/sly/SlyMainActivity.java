package com.termux.app.sly;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.R;
import com.termux.app.TermuxActivity;
import com.termux.app.TermuxService;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class SlyMainActivity extends AppCompatActivity {

    private static final String LOG_TAG = "SlyMainActivity";
    private static final int REQ_NOTIFICATIONS = 1001;
    private static final int REQ_STORAGE = 1002;

    private DrawerLayout drawer;
    private RecyclerView messagesView;
    private SlyMessageAdapter adapter;
    private EditText input;
    private TextView modelPicker;
    private TextView setupStatus;
    private ProgressBar setupProgress;
    private LinearLayout setupPanel;
    private LinearLayout chatPanel;
    private CheckBox termsCheckbox;
    private View buildApkBtn;

    private SlyPrefs prefs;
    private SlyOpenCodeManager manager;
    private String currentSessionId = null;
    private final List<SlyOpenCodeManager.ModelInfo> models = new ArrayList<>();
    private String selectedModel = "";
    private final List<String[]> history = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sly_main);

        prefs = new SlyPrefs(this);
        manager = new SlyOpenCodeManager(this);
        selectedModel = prefs.getLastModel();

        drawer = findViewById(R.id.sly_drawer);
        messagesView = findViewById(R.id.sly_messages);
        input = findViewById(R.id.sly_input);
        modelPicker = findViewById(R.id.sly_model_picker);
        setupStatus = findViewById(R.id.sly_setup_status);
        setupProgress = findViewById(R.id.sly_setup_progress);
        setupPanel = findViewById(R.id.sly_setup_panel);
        chatPanel = findViewById(R.id.sly_chat_panel);
        termsCheckbox = findViewById(R.id.sly_terms_checkbox);
        buildApkBtn = findViewById(R.id.sly_btn_build_apk);

        adapter = new SlyMessageAdapter();
        messagesView.setLayoutManager(new LinearLayoutManager(this));
        messagesView.setAdapter(adapter);

        ImageButton menu = findViewById(R.id.sly_btn_menu);
        ImageButton newChat = findViewById(R.id.sly_btn_new_chat);
        ImageButton send = findViewById(R.id.sly_btn_send);
        Button setupContinue = findViewById(R.id.sly_btn_setup_continue);
        Button setupTerminal = findViewById(R.id.sly_btn_setup_terminal);
        Button drawerNewChat = findViewById(R.id.sly_drawer_new_chat);
        Button drawerTerminal = findViewById(R.id.sly_drawer_terminal);
        Button drawerSettings = findViewById(R.id.sly_drawer_settings);
        TextView termsLink = findViewById(R.id.sly_terms_link);
        ListView historyList = findViewById(R.id.sly_history_list);

        menu.setOnClickListener(v -> drawer.open());
        newChat.setOnClickListener(v -> startNewChat());
        send.setOnClickListener(v -> sendMessage());
        setupContinue.setOnClickListener(v -> runSetup());
        setupTerminal.setOnClickListener(v -> openTerminal());
        drawerNewChat.setOnClickListener(v -> { drawer.closeDrawers(); startNewChat(); });
        drawerTerminal.setOnClickListener(v -> { drawer.closeDrawers(); openTerminal(); });
        drawerSettings.setOnClickListener(v -> { drawer.closeDrawers(); startActivity(new Intent(this, SlySettingsActivity.class)); });
        modelPicker.setOnClickListener(v -> showModelPicker());
        termsLink.setOnClickListener(v -> showTerms());
        buildApkBtn.setOnClickListener(v -> promptBuildApk());

        termsCheckbox.setChecked(prefs.isTermsAccepted());
        termsCheckbox.setOnCheckedChangeListener((b, checked) -> prefs.setTermsAccepted(checked));

        historyList.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < history.size()) {
                currentSessionId = history.get(position)[0];
                drawer.closeDrawers();
                toast("Selected session: " + history.get(position)[1]);
            }
        });

        // Start Termux service so bootstrap/files env is initialized.
        try {
            Intent serviceIntent = new Intent(this, TermuxService.class);
            startService(serviceIntent);
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Failed to start TermuxService", e);
        }

        requestNeededPermissions();
        updateUiState();
        maybeShowWelcome();
        refreshServerStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Refresh model label / status when returning from settings.
        selectedModel = prefs.getLastModel();
        updateModelLabel();
        loadHistory();
        detectProject();
    }

    private void requestNeededPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                // Don't force; show from setup action.
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
            }
        }
    }

    private void requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } catch (Exception e) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (Exception ex) {
                    toast("Unable to open storage permission settings.");
                }
            }
        } else {
            requestNeededPermissions();
        }
    }

    private void updateUiState() {
        boolean setupDone = prefs.isSetupDone() && prefs.isTermsAccepted();
        setupPanel.setVisibility(setupDone ? View.GONE : View.VISIBLE);
        chatPanel.setVisibility(setupDone ? View.VISIBLE : View.GONE);
        updateModelLabel();
    }

    private void updateModelLabel() {
        if (selectedModel == null || selectedModel.isEmpty()) modelPicker.setText("Model ▾");
        else {
            String m = selectedModel;
            int slash = m.lastIndexOf('/');
            if (slash >= 0 && slash < m.length() - 1) m = m.substring(slash + 1);
            modelPicker.setText(m + " ▾");
        }
    }

    private void maybeShowWelcome() {
        if (adapter.getItemCount() == 0) {
            adapter.add(new SlyMessageAdapter.Msg("assistant",
                "Welcome to SLY — Terminal AI.\n\n" +
                "I can help you code, debug, and run commands using OpenCode on your device. " +
                "Add an API key in Settings → API Keys & Providers, then start chatting.\n\n" +
                "Tip: Use the Terminal button for full shell access, and Build APK when you're inside an Android/Gradle project."));
        }
    }

    private void refreshServerStatus() {
        setupStatus.setText("Checking Termux environment and OpenCode server...");
        setupProgress.setVisibility(View.VISIBLE);
        manager.ensureBootstrapAndServer((msg, err) -> {
            setupProgress.setVisibility(View.GONE);
            if (err != null) {
                setupStatus.setText("Setup needs attention: " + err.getMessage() + "\n\nYou can open Terminal to finish install manually.");
                if (prefs.isSetupDone()) {
                    adapter.add(new SlyMessageAdapter.Msg("assistant", "OpenCode server is not ready yet: " + err.getMessage() + "\n\nOpen Terminal and ensure `opencode` is installed, then return here."));
                    scrollToBottom();
                }
                return;
            }
            setupStatus.setText(msg + "\nServer: " + SlyOpenCodeManager.BASE_URL);
            if (prefs.isTermsAccepted()) {
                prefs.setSetupDone(true);
                updateUiState();
            }
            loadModelsQuietly();
            loadHistory();
        });
    }

    private void runSetup() {
        if (!termsCheckbox.isChecked()) {
            toast("Please accept the Terms of Service & Privacy Notice to continue.");
            return;
        }
        prefs.setTermsAccepted(true);
        requestAllFilesAccess();
        setupProgress.setVisibility(View.VISIBLE);
        setupStatus.setText("Installing/verifying OpenCode and starting local server...");
        manager.ensureBootstrapAndServer((msg, err) -> {
            setupProgress.setVisibility(View.GONE);
            if (err != null) {
                setupStatus.setText("Setup failed: " + err.getMessage() + "\n\nYou can tap Open Terminal and run: curl -fsSL https://hope2333.github.io/repo/install.sh | sh -s -- --install opencode");
                return;
            }
            prefs.setSetupDone(true);
            setupStatus.setText(msg + "\nReady.");
            updateUiState();
            loadModelsQuietly();
            startNewChat();
        });
    }

    private void startNewChat() {
        currentSessionId = null;
        adapter.clear();
        maybeShowWelcome();
        manager.createSession("SLY chat", (id, err) -> {
            if (err == null && id != null && !id.isEmpty()) {
                currentSessionId = id;
                loadHistory();
            }
        });
    }

    private void sendMessage() {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) return;
        if (!prefs.isSetupDone()) {
            toast("Finish setup first.");
            return;
        }
        input.setText("");
        adapter.add(new SlyMessageAdapter.Msg("user", text));
        adapter.add(new SlyMessageAdapter.Msg("assistant", "Thinking..."));
        scrollToBottom();

        Runnable send = () -> manager.sendPrompt(currentSessionId, text, selectedModel, (reply, err) -> {
            // replace last assistant "Thinking..."
            List<SlyMessageAdapter.Msg> items = adapter.getItems();
            if (!items.isEmpty()) {
                int last = items.size() - 1;
                if ("assistant".equals(items.get(last).role) && "Thinking...".equals(items.get(last).text)) {
                    items.set(last, new SlyMessageAdapter.Msg("assistant", err != null ? ("Error: " + err.getMessage()) : reply));
                    adapter.notifyItemChanged(last);
                } else {
                    adapter.add(new SlyMessageAdapter.Msg("assistant", err != null ? ("Error: " + err.getMessage()) : reply));
                }
            } else {
                adapter.add(new SlyMessageAdapter.Msg("assistant", err != null ? ("Error: " + err.getMessage()) : reply));
            }
            scrollToBottom();
            detectProject();
        });

        if (currentSessionId == null || currentSessionId.isEmpty()) {
            manager.createSession("SLY chat", (id, err) -> {
                if (err == null && id != null) currentSessionId = id;
                send.run();
            });
        } else {
            send.run();
        }
    }

    private void scrollToBottom() {
        if (adapter.getItemCount() > 0) messagesView.scrollToPosition(adapter.getItemCount() - 1);
    }

    private void loadModelsQuietly() {
        manager.listModels((list, err) -> {
            if (err != null || list == null) return;
            models.clear();
            models.addAll(list);
            if ((selectedModel == null || selectedModel.isEmpty()) && !models.isEmpty()) {
                selectedModel = models.get(0).id;
                prefs.setLastModel(selectedModel);
                updateModelLabel();
            }
        });
    }

    private void showModelPicker() {
        if (models.isEmpty()) {
            toast("No models loaded yet. Configure an API key in Settings, then reopen SLY.");
            loadModelsQuietly();
            startActivity(new Intent(this, SlySettingsActivity.class));
            return;
        }
        String[] names = new String[models.size()];
        int checked = 0;
        for (int i = 0; i < models.size(); i++) {
            names[i] = models.get(i).display();
            if (models.get(i).id.equals(selectedModel)) checked = i;
        }
        final int[] selected = {checked};
        new AlertDialog.Builder(this)
            .setTitle("Select model")
            .setSingleChoiceItems(names, checked, (d, which) -> selected[0] = which)
            .setPositiveButton("Use", (d, w) -> {
                selectedModel = models.get(selected[0]).id;
                prefs.setLastModel(selectedModel);
                updateModelLabel();
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void loadHistory() {
        manager.getSessions((list, err) -> {
            if (err != null || list == null) return;
            history.clear();
            history.addAll(list);
            ListView lv = findViewById(R.id.sly_history_list);
            List<String> titles = new ArrayList<>();
            for (String[] s : history) titles.add(s[1] == null || s[1].isEmpty() ? "Untitled chat" : s[1]);
            lv.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, titles));
        });
    }

    private void openTerminal() {
        try {
            Intent i = new Intent(this, TermuxActivity.class);
            startActivity(i);
        } catch (Exception e) {
            toast("Unable to open terminal: " + e.getMessage());
        }
    }

    private void detectProject() {
        // simple heuristic: current home has gradle files or common project dirs
        boolean hasGradle = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, "build.gradle").exists()
            || new File(TermuxConstants.TERMUX_HOME_DIR_PATH, "build.gradle.kts").exists()
            || new File(TermuxConstants.TERMUX_HOME_DIR_PATH, "app/build.gradle").exists();
        buildApkBtn.setVisibility(hasGradle ? View.VISIBLE : View.GONE);
    }

    private void promptBuildApk() {
        new AlertDialog.Builder(this)
            .setTitle("Build APK")
            .setMessage("This will open Terminal and run a Gradle debug build in the current project. Make sure Java/Android SDK/Gradle are configured in Termux for your project.\n\nCommand:\n./gradlew assembleDebug")
            .setPositiveButton("Open Terminal", (d, w) -> openTerminal())
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void showTerms() {
        String terms = "SLY Terms of Service & Privacy (summary)\n\n" +
            "• SLY is provided \"as is\" under GPLv3. No warranty.\n" +
            "• You are responsible for commands you run in the terminal and for reviewing AI-generated code before use or distribution.\n" +
            "• You are responsible for your own API keys, provider accounts, and any usage costs.\n" +
            "• Privacy: SLY has zero telemetry. Your prompts/files stay on-device except data sent to the AI provider endpoints you configure, and GitHub requests when checking updates/releases.\n" +
            "• Do not use SLY for illegal activity.\n\n" +
            "Support: sneezerray@gmail.com";
        new AlertDialog.Builder(this)
            .setTitle("Terms of Service & Privacy")
            .setMessage(terms)
            .setPositiveButton("OK", null)
            .setNeutralButton("Email Support", (d, w) -> contactSupport())
            .show();
    }

    private void contactSupport() {
        Intent i = new Intent(Intent.ACTION_SENDTO);
        i.setData(Uri.parse("mailto:sneezerray@gmail.com"));
        i.putExtra(Intent.EXTRA_SUBJECT, "SLY Support / Feedback");
        i.putExtra(Intent.EXTRA_TEXT, "Hi Sneezer Ray,\n\nDevice: " + Build.MANUFACTURER + " " + Build.MODEL + " (Android " + Build.VERSION.RELEASE + ")\nSLY version: " + "SLY" + "\n\nIssue/feedback:\n");
        try { startActivity(i); } catch (ActivityNotFoundException e) { toast("No email app found."); }
    }

    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }
}
