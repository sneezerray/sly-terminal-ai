package com.termux.app.sly;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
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

/** SLY main screen: animated onboarding, welcome, and ChatGPT-style chat. */
public class SlyMainActivity extends AppCompatActivity {

    private static final String LOG_TAG = "SlyMainActivity";
    private static final int REQ_NOTIFICATIONS = 1001;
    private static final int REQ_STORAGE = 1002;
    private static final int REQ_ATTACH = 1003;

    private static final String[] FACTS = {
        "Did you know? The first computer bug was an actual moth found in 1947.",
        "Android is built on the Linux kernel.",
        "Git was created by Linus Torvalds in just 10 days.",
        "The first smartphone with a touchscreen shipped in 1994.",
        "A single teal pixel can be powered by OpenCode on your phone."
    };

    private final Handler ui = new Handler(Looper.getMainLooper());

    private DrawerLayout drawer;
    private LinearLayout onboarding, welcome, chatPanel, emptyState, quickActions;
    private ImageView logo;
    private View glow;
    private ProgressBar setupProgress;
    private TextView stepPill, factText, setupError, modelPicker, terminalDrawerButton;
    private EditText input;
    private RecyclerView messagesView;
    private SlyMessageAdapter adapter;
    private ListView historyList;
    private CheckBox termsCheckbox;
    private Button retryButton, setupButton;
    private View buildApkButton;
    private String attachedName = "";

    private SlyPrefs prefs;
    private SlyOpenCodeManager manager;
    private AppUpdateChecker updateChecker;
    private AppUpdateChecker.UpdateInfo pendingUpdate;
    private View updateBanner;
    private String currentSessionId = null;
    private final List<SlyOpenCodeManager.ModelInfo> models = new ArrayList<>();
    private final List<String[]> history = new ArrayList<>();
    private String selectedModel = "";
    private boolean animatingOnboarding = false;
    private boolean serverCheckStarted = false;
    private int factIndex = 0;
    private String lastStageLabel = "";

    private final Runnable factRotator = new Runnable() {
        @Override public void run() {
            if (onboarding.getVisibility() != View.VISIBLE) return;
            factText.setText(FACTS[factIndex % FACTS.length]);
            factIndex++;
            ui.postDelayed(this, 4000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sly_main);

        prefs = new SlyPrefs(this);
        manager = new SlyOpenCodeManager(this);
        updateChecker = new AppUpdateChecker(this);
        selectedModel = prefs.getLastModel();

        drawer = findViewById(R.id.sly_drawer);
        onboarding = findViewById(R.id.sly_onboarding);
        welcome = findViewById(R.id.sly_welcome);
        chatPanel = findViewById(R.id.sly_chat_panel);
        emptyState = findViewById(R.id.sly_empty);
        quickActions = findViewById(R.id.sly_quick_actions);
        logo = findViewById(R.id.sly_logo);
        glow = findViewById(R.id.sly_glow);
        setupProgress = findViewById(R.id.sly_setup_progress);
        stepPill = findViewById(R.id.sly_step_pill);
        factText = findViewById(R.id.sly_fact);
        setupError = findViewById(R.id.sly_setup_error);
        modelPicker = findViewById(R.id.sly_model_picker);
        input = findViewById(R.id.sly_input);
        messagesView = findViewById(R.id.sly_messages);
        historyList = findViewById(R.id.sly_history_list);
        termsCheckbox = findViewById(R.id.sly_terms_checkbox);
        retryButton = findViewById(R.id.sly_btn_retry);
        setupButton = findViewById(R.id.sly_btn_setup);
        buildApkButton = findViewById(R.id.sly_btn_build_apk);
        terminalDrawerButton = findViewById(R.id.sly_drawer_terminal);
        updateBanner = findViewById(R.id.sly_update_banner);

        adapter = new SlyMessageAdapter();
        adapter.setCopyListener(text -> copyText(text));
        messagesView.setLayoutManager(new LinearLayoutManager(this));
        messagesView.setAdapter(adapter);

        ImageButton menu = findViewById(R.id.sly_btn_menu);
        ImageButton newChat = findViewById(R.id.sly_btn_new_chat);
        ImageButton send = findViewById(R.id.sly_btn_send);
        ImageButton attach = findViewById(R.id.sly_btn_attach);
        Button startChatting = findViewById(R.id.sly_btn_start);
        Button drawerNewChat = findViewById(R.id.sly_drawer_new_chat);
        Button drawerSettings = findViewById(R.id.sly_drawer_settings);
        TextView termsLink = findViewById(R.id.sly_terms_link);
        TextView chip1 = findViewById(R.id.sly_chip_1);
        TextView chip2 = findViewById(R.id.sly_chip_2);
        TextView chip3 = findViewById(R.id.sly_chip_3);
        TextView chip4 = findViewById(R.id.sly_chip_4);

        menu.setOnClickListener(this::tap);
        menu.setOnClickListener(v -> drawer.open());
        newChat.setOnClickListener(v -> tapAnd(v, this::startNewChat));
        send.setOnClickListener(v -> tapAnd(v, this::sendMessage));
        attach.setOnClickListener(v -> tapAnd(v, this::pickFile));
        setupButton.setOnClickListener(v -> tapAnd(v, this::startSetupFlow));
        retryButton.setOnClickListener(v -> tapAnd(v, this::startSetupFlow));
        startChatting.setOnClickListener(v -> tapAnd(v, this::enterChat));
        drawerNewChat.setOnClickListener(v -> { drawer.closeDrawers(); startNewChat(); });
        drawerSettings.setOnClickListener(v -> { drawer.closeDrawers(); tap(v); startActivity(new Intent(this, SlySettingsActivity.class)); });
        terminalDrawerButton.setOnClickListener(v -> { drawer.closeDrawers(); openTerminal(); });
        modelPicker.setOnClickListener(v -> tapAnd(v, this::showModelPicker));
        termsLink.setOnClickListener(v -> showTerms());
        buildApkButton.setOnClickListener(v -> tapAnd(v, this::promptBuildApk));
        chip1.setOnClickListener(v -> tapAnd(v, () -> useStarter(getString(R.string.sly_chip_1))));
        chip2.setOnClickListener(v -> tapAnd(v, () -> useStarter(getString(R.string.sly_chip_2))));
        chip3.setOnClickListener(v -> tapAnd(v, () -> useStarter(getString(R.string.sly_chip_3))));
        chip4.setOnClickListener(v -> tapAnd(v, () -> useStarter(getString(R.string.sly_chip_4))));
        updateBanner.setOnClickListener(v -> tapAnd(v, () -> {
            if (pendingUpdate != null) updateChecker.prompt(this, pendingUpdate);
        }));

        termsCheckbox.setChecked(prefs.isTermsAccepted());
        termsCheckbox.setOnCheckedChangeListener((button, checked) -> prefs.setTermsAccepted(checked));

        historyList.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < history.size()) {
                currentSessionId = history.get(position)[0];
                drawer.closeDrawers();
                toast("Opened: " + history.get(position)[1]);
            }
        });

        try { startService(new Intent(this, TermuxService.class)); }
        catch (Exception e) { Logger.logStackTraceWithMessage(LOG_TAG, "Failed to start TermuxService", e); }

        requestNeededPermissions();
        applyUiState();
        checkAppUpdate(false);
    }

    @Override protected void onResume() {
        super.onResume();
        AppUpdateChecker.setForeground(true);
        selectedModel = prefs.getLastModel();
        updateModelLabel();
        terminalDrawerButton.setVisibility(prefs.isShowTerminal() ? View.VISIBLE : View.GONE);
        if (prefs.isSetupDone()) enterChat();
        else { loadHistory(); }
    }

    @Override protected void onPause() {
        AppUpdateChecker.setForeground(false);
        super.onPause();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacks(factRotator);
        super.onDestroy();
    }

    /** Automatic on launch; manual calls always show the prompt. */
    private void checkAppUpdate(final boolean manual) {
        updateChecker.check((info, err) -> {
            if (err != null || info == null) {
                if (manual) toast(err != null ? ("Update check failed: " + friendly(err)) : "You're on the latest SLY build.");
                updateBanner.setVisibility(View.GONE);
                return;
            }
            pendingUpdate = info;
            updateBanner.setVisibility(View.VISIBLE);
            String key = info.tag + "|" + info.updatedAt;
            if (manual || !key.equals(prefs.getLastSeenUpdate())) updateChecker.prompt(this, info);
        });
    }

    /* -------------------- permissions -------------------- */

    private void requestNeededPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
        }
    }

    private void requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            requestNeededPermissions();
            return;
        }
        if (Environment.isExternalStorageManager() || prefs.isAllFilesPrompted()) return;
        prefs.setAllFilesPrompted(true);
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
            catch (Exception ignored) { toast("Enable file access in Settings to use project files."); }
        }
    }

    /* -------------------- onboarding -------------------- */

    private void applyUiState() {
        boolean done = prefs.isSetupDone() && prefs.isTermsAccepted();
        onboarding.setVisibility(done ? View.GONE : View.VISIBLE);
        welcome.setVisibility(View.GONE);
        chatPanel.setVisibility(done ? View.VISIBLE : View.GONE);
        if (done) enterChat();
        else {
            setupError.setVisibility(View.GONE);
            retryButton.setVisibility(View.GONE);
            setupButton.setVisibility(View.VISIBLE);
            setupProgress.setProgress(0);
            stepPill.setText("Ready when you are");
            startOnboardingAnimations();
            ui.post(factRotator);
        }
    }

    private void startOnboardingAnimations() {
        if (animatingOnboarding) return;
        animatingOnboarding = true;
        ObjectAnimator glowPulse = ObjectAnimator.ofFloat(glow, "alpha", 0.25f, 0.85f);
        glowPulse.setDuration(1400);
        glowPulse.setRepeatCount(ValueAnimator.INFINITE);
        glowPulse.setRepeatMode(ValueAnimator.REVERSE);
        glowPulse.start();

        ObjectAnimator logoPulse = ObjectAnimator.ofFloat(logo, "scaleX", 0.98f, 1.04f);
        logoPulse.setDuration(1600);
        logoPulse.setRepeatCount(ValueAnimator.INFINITE);
        logoPulse.setRepeatMode(ValueAnimator.REVERSE);
        logoPulse.start();

        ObjectAnimator logoPulseY = ObjectAnimator.ofFloat(logo, "scaleY", 0.98f, 1.04f);
        logoPulseY.setDuration(1600);
        logoPulseY.setRepeatCount(ValueAnimator.INFINITE);
        logoPulseY.setRepeatMode(ValueAnimator.REVERSE);
        logoPulseY.start();

        ObjectAnimator shimmer = ObjectAnimator.ofFloat(setupProgress, "alpha", 0.65f, 1f);
        shimmer.setDuration(900);
        shimmer.setRepeatCount(ValueAnimator.INFINITE);
        shimmer.setRepeatMode(ValueAnimator.REVERSE);
        shimmer.start();
    }

    private void startSetupFlow() {
        if (!termsCheckbox.isChecked()) {
            toast("Please accept the Terms of Service & Privacy Notice first.");
            return;
        }
        prefs.setTermsAccepted(true);
        requestAllFilesAccess();
        setupButton.setVisibility(View.GONE);
        retryButton.setVisibility(View.GONE);
        setupError.setVisibility(View.GONE);
        setupProgress.setProgress(0);
        stepPill.setText("Setting up Linux core...");
        manager.setup((stage, percent, message) -> onSetupProgress(stage, percent, message), (msg, err) -> {
            if (err != null) {
                String human = err.getMessage() == null ? "Setup failed. Please retry." : err.getMessage();
                setupError.setVisibility(View.VISIBLE);
                setupError.setText(human);
                stepPill.setText("Setup needs another try");
                retryButton.setVisibility(View.VISIBLE);
                toast("Setup failed — tap Retry");
            } else {
                showWelcome();
            }
        });
    }

    private void onSetupProgress(int stage, int percent, String message) {
        setupProgress.setProgress(percent);
        if (!lastStageLabel.isEmpty() && stage > 1)
            stepPill.setText("✓ " + lastStageLabel);
        else stepPill.setText(message);
        lastStageLabel = message;
        if (stage == 4) {
            setupProgress.setProgress(100);
            stepPill.setText("✓ Everything is ready");
            ObjectAnimator burst = ObjectAnimator.ofFloat(logo, "scaleX", 1f, 1.2f, 1f);
            burst.setDuration(450);
            burst.start();
            ObjectAnimator burstY = ObjectAnimator.ofFloat(logo, "scaleY", 1f, 1.2f, 1f);
            burstY.setDuration(450);
            burstY.start();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.HONEYCOMB)
                logo.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        }
    }

    private void showWelcome() {
        ui.removeCallbacks(factRotator);
        onboarding.setVisibility(View.GONE);
        welcome.setVisibility(View.VISIBLE);
        chatPanel.setVisibility(View.GONE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.HONEYCOMB)
            welcome.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        toast("SLY is ready!");
        ui.postDelayed(this::enterChat, 2000);
    }

    private void enterChat() {
        if (welcome.getVisibility() == View.VISIBLE || onboarding.getVisibility() == View.VISIBLE) {
            welcome.setVisibility(View.GONE);
            onboarding.setVisibility(View.GONE);
            chatPanel.setVisibility(View.VISIBLE);
        } else chatPanel.setVisibility(View.VISIBLE);
        updateEmptyState();
        updateModelLabel();
        terminalDrawerButton.setVisibility(prefs.isShowTerminal() ? View.VISIBLE : View.GONE);
        detectProject();
        loadHistory();
        loadModelsQuietly();
        ensureServerQuietly();
    }

    private void ensureServerQuietly() {
        if (serverCheckStarted || !prefs.isSetupDone()) return;
        serverCheckStarted = true;
        manager.ensureServer((msg, err) -> {
            serverCheckStarted = false;
            if (err == null) toast(getString(R.string.sly_connected));
        });
    }

    /* -------------------- chat -------------------- */

    private void updateEmptyState() {
        boolean empty = adapter.size() == 0;
        emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        quickActions.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void useStarter(String text) {
        input.setText(text);
        sendMessage();
    }

    private void startNewChat() {
        currentSessionId = null;
        adapter.clear();
        updateEmptyState();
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
        if (!prefs.isSetupDone()) { toast("Finish setup first."); return; }
        if (!attachedName.isEmpty()) { text = "[Attached: " + attachedName + "]\n" + text; attachedName = ""; }
        final String promptText = text;
        input.setText("");
        input.setHint(getString(R.string.sly_message_hint));
        emptyState.setVisibility(View.GONE);
        quickActions.setVisibility(View.VISIBLE);
        adapter.add(new SlyMessageAdapter.Msg("user", promptText));
        adapter.add(new SlyMessageAdapter.Msg("typing", "•  "));
        final int typingIndex = adapter.size() - 1;
        animateTyping(typingIndex);
        scrollToBottom();

        Runnable send = () -> manager.sendPrompt(currentSessionId, promptText, selectedModel, (reply, err) -> {
            String answer = err != null ? ("Error: " + friendly(err)) :
                (reply == null || reply.isEmpty() ? "(No response)" : reply);
            adapter.replaceLast("assistant", "");
            streamAnswer(typingIndex, answer);
            detectProject();
        });

        if (currentSessionId == null || currentSessionId.isEmpty()) {
            manager.createSession("SLY chat", (id, err) -> {
                if (err == null && id != null) currentSessionId = id;
                send.run();
            });
        } else send.run();
    }

    private void animateTyping(final int index) {
        final String[] frames = {"•  ", "•• ", "•••", " ••"};
        ui.postDelayed(new Runnable() {
            int i = 0;
            @Override public void run() {
                if (index >= adapter.size()) return;
                if (!"typing".equals(adapter.getItems().get(index).role)) return;
                adapter.updateAt(index, frames[i % frames.length]);
                i++;
                ui.postDelayed(this, 240);
            }
        }, 100);
    }

    private void streamAnswer(final int index, final String answer) {
        final String[] words = answer.split("(?<=\\s)|(?<=\\n)");
        final StringBuilder sb = new StringBuilder();
        ui.postDelayed(new Runnable() {
            int i = 0;
            @Override public void run() {
                if (i >= words.length) { scrollToBottom(); return; }
                sb.append(words[i]);
                i++;
                adapter.updateAt(index, sb.toString());
                scrollToBottom();
                ui.postDelayed(this, 28);
            }
        }, 60);
    }

    private void scrollToBottom() {
        if (adapter.size() > 0) messagesView.scrollToPosition(adapter.size() - 1);
    }

    private void copyText(String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("SLY", text));
            toast(getString(R.string.sly_copied));
        } catch (Exception e) { toast("Copy failed."); }
    }

    private void pickFile() {
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("*/*");
            startActivityForResult(Intent.createChooser(i, "Attach a file"), REQ_ATTACH);
        } catch (ActivityNotFoundException e) { toast("No file picker available."); }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ATTACH && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            String name = uri.getLastPathSegment();
            attachedName = name == null ? "file" : name;
            input.setHint("Add a note for " + attachedName + "...");
            toast("Attached: " + attachedName);
        }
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
            toast("No models yet. Add a provider key in Settings.");
            loadModelsQuietly();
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
                manager.ensureServer((msg, err) -> toast(err == null ? "Connected!" : "Server restart needed"));
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void loadHistory() {
        manager.getSessions((list, err) -> {
            if (err != null || list == null) return;
            history.clear();
            history.addAll(list);
            List<String> titles = new ArrayList<>();
            for (String[] s : history) titles.add(s[1] == null || s[1].isEmpty() ? "Untitled chat" : s[1]);
            historyList.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, titles));
        });
    }

    private void detectProject() {
        boolean hasGradle = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, "build.gradle").exists()
            || new File(TermuxConstants.TERMUX_HOME_DIR_PATH, "build.gradle.kts").exists()
            || new File(TermuxConstants.TERMUX_HOME_DIR_PATH, "app/build.gradle").exists();
        buildApkButton.setVisibility(hasGradle ? View.VISIBLE : View.GONE);
        quickActions.setVisibility(adapter.size() == 0 ? View.GONE : View.VISIBLE);
    }

    private void promptBuildApk() {
        new AlertDialog.Builder(this)
            .setTitle("Build APK")
            .setMessage("SLY will run ./gradlew assembleDebug in your Termux home in the background. You'll get a notification when it finishes or fails.")
            .setPositiveButton("Build now", (d, w) -> {
                toast("APK build started. Check notifications.");
                manager.buildApk(TermuxConstants.TERMUX_HOME_DIR_PATH, (msg, err) ->
                    toast(err == null ? "APK build finished" : "APK build failed: " + friendly(err)));
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void openTerminal() {
        if (!prefs.isShowTerminal()) { toast("Enable Show Terminal in Settings → Developer Options."); return; }
        try { startActivity(new Intent(this, TermuxActivity.class)); }
        catch (Exception e) { toast("Unable to open terminal: " + friendly(e)); }
    }

    private void showTerms() {
        new AlertDialog.Builder(this)
            .setTitle("Terms of Service & Privacy")
            .setMessage("SLY is provided \"as is\" under GPLv3.\n\n" +
                "• You are responsible for commands you run and for reviewing AI-generated code before use or distribution.\n" +
                "• You own your API keys and any usage costs.\n" +
                "• Zero telemetry: prompts and files stay on-device except data sent to the AI providers you configure and GitHub update checks.\n" +
                "• Do not use SLY for illegal activity.\n\nSupport: sneezerray@gmail.com")
            .setPositiveButton("OK", null)
            .setNeutralButton("Email Support", (d, w) -> contactSupport())
            .show();
    }

    private void contactSupport() {
        Intent i = new Intent(Intent.ACTION_SENDTO);
        i.setData(Uri.parse("mailto:sneezerray@gmail.com"));
        i.putExtra(Intent.EXTRA_SUBJECT, "SLY Support / Feedback");
        i.putExtra(Intent.EXTRA_TEXT, "Device: " + Build.MANUFACTURER + " " + Build.MODEL +
            " (Android " + Build.VERSION.RELEASE + ")\n\nIssue:\n");
        try { startActivity(i); } catch (ActivityNotFoundException e) { toast("No email app found."); }
    }

    private String friendly(Exception e) {
        if (e == null) return "Unknown error";
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    private void tap(View v) {
        if (v != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.HONEYCOMB)
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }

    private void tapAnd(View v, Runnable r) { tap(v); r.run(); }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
