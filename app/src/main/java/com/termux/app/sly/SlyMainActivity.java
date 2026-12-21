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
import android.view.Gravity;
import android.view.View;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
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
    private static final int REQ_OPENCODE_IMPORT = 1004;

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
    private Button retryButton, setupButton, manualDownloadButton;
    private View buildApkButton;
    private String attachedName = "";

    private SlyPrefs prefs;
    private SlyOpenCodeManager manager;
    private AppUpdateChecker updateChecker;
    private AppUpdateChecker.UpdateInfo pendingUpdate;
    private View updateBanner;
    private String currentSessionId = null;
    private final List<SlyOpenCodeManager.ModelInfo> models = new ArrayList<>();
    private final List<SlyPrefs.ChatSession> history = new ArrayList<>();
    private String selectedModel = "";
    private boolean animatingOnboarding = false;
    private boolean serverCheckStarted = false;
    private boolean startupRestorePending = true;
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
        manualDownloadButton = findViewById(R.id.sly_btn_manual_download);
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
        manualDownloadButton.setOnClickListener(v -> tapAnd(v, this::startGitHubDownload));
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
                resumeSession(history.get(position));
            }
        });
        drawer.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override public void onDrawerOpened(@NonNull View drawerView) {
                if (prefs.isSetupDone()) loadHistory();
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
            manualDownloadButton.setVisibility(View.VISIBLE);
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
        beginSetup(false);
    }

    private void startGitHubDownload() {
        if (!termsCheckbox.isChecked()) {
            toast("Please accept the Terms of Service & Privacy Notice first.");
            return;
        }
        prefs.setTermsAccepted(true);
        requestAllFilesAccess();
        beginSetup(true);
    }

    private void beginSetup(boolean forceGitHubDownload) {
        setupButton.setVisibility(View.GONE);
        retryButton.setVisibility(View.GONE);
        manualDownloadButton.setVisibility(View.GONE);
        setupError.setVisibility(View.GONE);
        setupProgress.setProgress(0);
        stepPill.setText(forceGitHubDownload ? "Downloading OpenCode from GitHub..." : "Setting up Linux core...");
        SlyOpenCodeManager.ProgressCallback progress =
            (stage, percent, message) -> onSetupProgress(stage, percent, message);
        SlyOpenCodeManager.Callback<String> callback = (msg, err) -> {
            if (err != null) {
                String human = err.getMessage() == null ? "Setup failed. Please retry." : err.getMessage();
                setupError.setVisibility(View.VISIBLE);
                setupError.setText(human);
                stepPill.setText("Setup needs another try");
                retryButton.setVisibility(View.VISIBLE);
                manualDownloadButton.setVisibility(View.VISIBLE);
                toast("Setup failed — tap Retry");
            } else {
                showWelcome();
            }
        };
        if (forceGitHubDownload) manager.downloadFromGitHub(progress, callback);
        else manager.setup(progress, callback);
    }

    private void onSetupProgress(int stage, int percent, String message) {
        setupProgress.setProgress(percent);
        if (message.startsWith("Downloading "))
            stepPill.setText(message);
        else if (!lastStageLabel.isEmpty() && stage > 1)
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
        loadModelsQuietly();
        ensureServerQuietly();
    }

    private void ensureServerQuietly() {
        if (serverCheckStarted || !prefs.isSetupDone()) return;
        serverCheckStarted = true;
        manager.ensureServer((msg, err) -> {
            serverCheckStarted = false;
            if (err == null) {
                loadHistory();
                toast(getString(R.string.sly_connected));
            } else {
                startupRestorePending = false;
                toast("OpenCode could not start: " + friendly(err));
            }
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
        if (!prefs.isSetupDone()) { toast("Finish setup first."); return; }
        manager.ensureServer((msg, serverError) -> {
            if (serverError != null) {
                toast("OpenCode could not start: " + friendly(serverError));
                return;
            }
            manager.createSession("New chat", (id, err) -> {
                if (err != null || id == null || id.isEmpty()) {
                    toast("Could not create a chat: " + (err == null ? "OpenCode returned no session ID." : friendly(err)));
                    return;
                }
                currentSessionId = id;
                prefs.recordSession(id, "New chat", System.currentTimeMillis());
                prefs.setLastActiveSessionId(id);
                adapter.clear();
                updateEmptyState();
                loadHistory();
            });
        });
    }

    private void resumeSession(SlyPrefs.ChatSession session) {
        drawer.closeDrawers();
        manager.ensureServer((msg, err) -> {
            if (err != null) {
                toast("OpenCode could not start: " + friendly(err));
                return;
            }
            currentSessionId = session.sessionId;
            prefs.setLastActiveSessionId(session.sessionId);
            loadSessionMessages(session.sessionId, true);
        });
    }

    private void loadSessionMessages(String sessionId, boolean showOpenedToast) {
        manager.getSessionMessages(sessionId, (messages, err) -> {
            if (err != null) {
                toast("Could not resume chat: " + friendly(err));
                return;
            }
            if (!sessionId.equals(currentSessionId)) return;
            adapter.clear();
            for (SlyOpenCodeManager.ChatMessage message : messages)
                adapter.add(new SlyMessageAdapter.Msg(message.role, message.text));
            updateEmptyState();
            scrollToBottom();
            detectProject();
            if (showOpenedToast) {
                for (SlyPrefs.ChatSession item : history) {
                    if (sessionId.equals(item.sessionId)) {
                        toast("Opened: " + item.title);
                        break;
                    }
                }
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

        Runnable send = () -> {
            final String sessionId = currentSessionId;
            if (sessionId == null || sessionId.isEmpty()) {
                adapter.replaceLast("assistant", "Error: Could not create a chat session.");
                return;
            }
            prefs.recordFirstMessage(sessionId, promptText);
            prefs.setLastActiveSessionId(sessionId);
            manager.sendPrompt(sessionId, promptText, selectedModel, (reply, err) -> {
                String answer = err != null ? ("Error: " + friendly(err)) :
                    (reply == null || reply.isEmpty() ? "(No response)" : reply);
                prefs.recordSession(sessionId, null, System.currentTimeMillis());
                adapter.replaceLast("assistant", "");
                streamAnswer(typingIndex, answer);
                loadHistory();
                detectProject();
            });
        };

        if (currentSessionId == null || currentSessionId.isEmpty()) {
            manager.ensureServer((msg, serverError) -> {
                if (serverError != null) {
                    adapter.replaceLast("assistant", "Error: " + friendly(serverError));
                    return;
                }
                manager.createSession("New chat", (id, err) -> {
                    if (err != null || id == null || id.isEmpty()) {
                        adapter.replaceLast("assistant", "Error: " +
                            (err == null ? "Could not create a chat session." : friendly(err)));
                        return;
                    }
                    currentSessionId = id;
                    prefs.recordSession(id, "New chat", System.currentTimeMillis());
                    send.run();
                });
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
        if (requestCode == REQ_OPENCODE_IMPORT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            importOpenCodeArchive(data.getData());
            return;
        }
        if (requestCode == REQ_ATTACH && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            String name = uri.getLastPathSegment();
            attachedName = name == null ? "file" : name;
            input.setHint("Add a note for " + attachedName + "...");
            toast("Attached: " + attachedName);
        }
    }

    private void showManualDownloadSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(24);
        content.setPadding(pad, dp(18), pad, dp(28));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.argb(238, 24, 35, 45));
        background.setCornerRadii(new float[]{dp(24), dp(24), dp(24), dp(24), 0, 0, 0, 0});
        background.setStroke(dp(1), Color.argb(90, 255, 255, 255));
        content.setBackground(background);
        content.setElevation(dp(8));

        TextView title = new TextView(this);
        title.setText("Install OpenCode manually");
        title.setTextColor(Color.WHITE);
        title.setTextSize(20);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        content.addView(title);

        TextView instructions = new TextView(this);
        instructions.setText("1. Download the latest Android aarch64 OpenCode file in your browser.\n" +
            "2. Tap “Select File” below — SLY will install and configure everything automatically.");
        instructions.setTextColor(Color.rgb(205, 218, 226));
        instructions.setTextSize(14);
        instructions.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        textParams.topMargin = dp(12);
        content.addView(instructions, textParams);

        Button hopeLink = sheetButton("Hope2333 latest · aarch64 .deb / .tar.xz");
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        buttonParams.topMargin = dp(16);
        content.addView(hopeLink, buttonParams);
        hopeLink.setOnClickListener(v -> openReleasePage(
            "https://github.com/Hope2333/opencode-termux/releases/latest"));

        Button fallbackLink = sheetButton("Fallback mirror · Android ZIP / .deb");
        buttonParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        buttonParams.topMargin = dp(8);
        content.addView(fallbackLink, buttonParams);
        fallbackLink.setOnClickListener(v -> openReleasePage(
            "https://github.com/guysoft/opencode-termux/releases/latest"));

        Button selectFile = sheetButton("Select Downloaded File");
        selectFile.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(28, 153, 143)));
        buttonParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        buttonParams.topMargin = dp(16);
        content.addView(selectFile, buttonParams);
        selectFile.setOnClickListener(v -> {
            dialog.dismiss();
            launchOpenCodePicker();
        });

        Button logToggle = sheetButton("View setup.log");
        buttonParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        buttonParams.topMargin = dp(8);
        content.addView(logToggle, buttonParams);

        ScrollView logScroll = new ScrollView(this);
        TextView logText = new TextView(this);
        logText.setTextColor(Color.rgb(205, 218, 226));
        logText.setTextSize(11);
        logText.setTextIsSelectable(true);
        logText.setPadding(dp(12), dp(10), dp(12), dp(10));
        logScroll.addView(logText);
        logScroll.setVisibility(View.GONE);
        LinearLayout.LayoutParams logParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(180));
        logParams.topMargin = dp(8);
        content.addView(logScroll, logParams);
        logToggle.setOnClickListener(v -> {
            boolean show = logScroll.getVisibility() != View.VISIBLE;
            if (show) logText.setText(manager.readSetupLog());
            logScroll.setVisibility(show ? View.VISIBLE : View.GONE);
            logToggle.setText(show ? "Hide setup.log" : "View setup.log");
        });

        dialog.setContentView(content);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.BOTTOM);
        }
    }

    private Button sheetButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14);
        return button;
    }

    private void openReleasePage(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            toast("No browser available to open the release page.");
        }
    }

    private void launchOpenCodePicker() {
        try {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            picker.addCategory(Intent.CATEGORY_OPENABLE);
            picker.setType("*/*");
            picker.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/zip", "application/x-xz", "application/x-tar",
                "application/gzip", "application/vnd.debian.binary-package", "application/octet-stream"
            });
            startActivityForResult(picker, REQ_OPENCODE_IMPORT);
        } catch (ActivityNotFoundException e) {
            toast("No system file picker is available.");
        }
    }

    private void importOpenCodeArchive(Uri uri) {
        setupButton.setVisibility(View.GONE);
        retryButton.setVisibility(View.GONE);
        manualDownloadButton.setVisibility(View.GONE);
        setupError.setVisibility(View.GONE);
        setupProgress.setProgress(68);
        stepPill.setText("Preparing downloaded OpenCode...");
        lastStageLabel = "";
        manager.importOpenCodeArchive(uri, this::onSetupProgress, (message, error) -> {
            if (error != null) {
                setupError.setText(error.getMessage() == null ? "Could not import that file." : error.getMessage());
                setupError.setVisibility(View.VISIBLE);
                stepPill.setText("Setup needs another try");
                retryButton.setVisibility(View.VISIBLE);
                manualDownloadButton.setVisibility(View.VISIBLE);
                toast("OpenCode import failed — check setup.log");
            } else {
                showWelcome();
            }
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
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
            prefs.mergeServerSessions(list);
            history.clear();
            history.addAll(prefs.getChatSessions());
            List<String> titles = new ArrayList<>();
            for (SlyPrefs.ChatSession session : history)
                titles.add(session.title == null || session.title.isEmpty() ? "Untitled chat" : session.title);
            historyList.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, titles));

            if (startupRestorePending) {
                startupRestorePending = false;
                String lastActiveId = prefs.getLastActiveSessionId();
                for (SlyPrefs.ChatSession session : history) {
                    if (session.sessionId.equals(lastActiveId)) {
                        currentSessionId = session.sessionId;
                        loadSessionMessages(session.sessionId, false);
                        return;
                    }
                }
                if (!lastActiveId.isEmpty()) prefs.setLastActiveSessionId("");
                currentSessionId = null;
                adapter.clear();
                updateEmptyState();
            }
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
