package com.termux.app.sly;

import android.app.Activity;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.system.Os;
import android.provider.OpenableColumns;

import com.termux.app.TermuxInstaller;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import okhttp3.Credentials;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Installs, configures and talks to the local OpenCode server. */
public class SlyOpenCodeManager {
    private static final String LOG_TAG = "SlyOpenCodeManager";
    public static final String HOST = "127.0.0.1";
    public static final int PORT = 4096;
    public static final String BASE_URL = "http://" + HOST + ":" + PORT;
    private static final int HEALTH_TIMEOUT_SECONDS = 15;
    private static final long HEALTH_POLL_MS = 500L;
    private static final String SERVER_USERNAME = "opencode";
    private static final String SETUP_LOG_REL = ".sly/setup.log";
    private static final String[] PROVIDER_PATHS = {
        "/api/config/providers", "/api/provider", "/api/models",
        "/config/providers", "/provider"
    };
    private static final String[] PROMPT_PATH_TEMPLATES = {
        "/api/session/{id}/prompt",
        "/session/{id}/message",
        "/session/{id}/prompt_async"
    };

    private final Context context;
    private final Activity activity;
    private final SlyPrefs prefs;
    private final SlyNotifier notifier;
    private final OkHttpClient http;
    private final ExecutorService exec = Executors.newCachedThreadPool();
    private final Handler main = new Handler(Looper.getMainLooper());
    private static volatile Process serverProcess;
    private final Map<String, String> promptRoutes = new ConcurrentHashMap<>();
    private volatile Boolean apiV2;

    public interface Callback<T> { void onResult(T result, Exception error); }
    public interface ProgressCallback { void onProgress(int stage, int percent, String message); }

    public static class ChatMessage {
        public String role;
        public String text;
        public ChatMessage(String role, String text) { this.role = role; this.text = text; }
    }

    public static class ModelInfo {
        public String id;
        public String providerId;
        public String modelId;
        public String name;
        public String provider;
        public boolean free;
        public boolean connected;
        public boolean pinned;
        public String display() {
            if (name != null && !name.isEmpty())
                return provider != null && !provider.isEmpty() ? provider + " / " + name : name;
            return id;
        }
    }

    public static class ProviderInfo {
        public String id;
        public String name;
        public boolean connected;
    }

    public static class ModelCatalog {
        public final List<ModelInfo> models = new ArrayList<>();
        public final List<ProviderInfo> providers = new ArrayList<>();
    }

    private static class ShellResult {
        final int code;
        final String output;
        ShellResult(int code, String output) { this.code = code; this.output = output; }
    }

    private static class ReleaseAsset {
        final String name;
        final String url;
        final long size;
        ReleaseAsset(String name, String url, long size) {
            this.name = name;
            this.url = url;
            this.size = size;
        }
    }

    public SlyOpenCodeManager(Context context) {
        this.context = context.getApplicationContext();
        this.activity = context instanceof Activity ? (Activity) context : null;
        this.prefs = new SlyPrefs(context);
        this.notifier = new SlyNotifier(context);
        this.http = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build();
    }

    public SlyPrefs getPrefs() { return prefs; }
    public String setupLogPath() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, SETUP_LOG_REL).getAbsolutePath();
    }

    /** Termux bash must never be executed until the bundled bootstrap has been extracted. */
    private boolean bashReady() {
        File bash = new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "bash");
        if (bash.canExecute()) return true;
        appendLog("usr/bin/bash is not executable; re-applying chmod 0700 to usr/bin/*");
        boolean chmodOk = chmodBinaries(new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH));
        appendLog("usr/bin chmod result: " + (chmodOk ? "success" : "failed") + "; bash canExecute=" + bash.canExecute());
        return bash.canExecute();
    }

    private boolean chmodBinaries(File dir) {
        if (dir == null || !dir.isDirectory()) return false;
        File[] files = dir.listFiles();
        if (files == null) return false;
        boolean allOk = true;
        for (File file : files) {
            if (file.isDirectory()) continue;
            try {
                //noinspection OctalInteger
                Os.chmod(file.getAbsolutePath(), 0700);
            } catch (Exception e) {
                boolean fallback = false;
                try { fallback = file.setExecutable(true, false); } catch (Exception ignored) {}
                if (!fallback) {
                    allOk = false;
                    appendLog("chmod 0700 failed for " + file.getName() + ": " + e.getMessage());
                }
            }
        }
        return allOk;
    }

    private String serverPassword() {
        String p = prefs.getServerPassword();
        if (p == null || p.isEmpty()) p = System.getenv("OPENCODE_SERVER_PASSWORD");
        if (p == null || p.isEmpty()) p = System.getenv("OPENCODE_PASSWORD");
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
        for (byte x : b) {
            sb.append(Character.forDigit((x & 0xF0) >> 4, 16));
            sb.append(Character.forDigit(x & 0x0F, 16));
        }
        return sb.toString().substring(0, Math.min(len, sb.length()));
    }

    /* ------------------------------------------------------------------ */
    /* Animated first-launch setup                                         */
    /* ------------------------------------------------------------------ */

    public void ensureBootstrapAndServer(Callback<String> cb) { setup(null, cb); }

    public void setup(ProgressCallback progress, Callback<String> cb) {
        runSetup(progress, cb, true, false);
    }

    /** Force a fresh direct GitHub download, even when OpenCode is already installed. */
    public void downloadFromGitHub(ProgressCallback progress, Callback<String> cb) {
        runSetup(progress, cb, true, true);
    }

    public void importOpenCodeArchive(Uri uri, ProgressCallback progress, Callback<String> cb) {
        exec.execute(() -> {
            File archive = null;
            File staging = null;
            try {
                if (!bashReady()) throw new RuntimeException("Linux core is not ready yet. Run Retry Setup first.");
                String displayName = archiveDisplayName(uri);
                String lowerName = displayName.toLowerCase(Locale.US);
                String extension;
                if (lowerName.endsWith(".zip")) extension = ".zip";
                else if (lowerName.endsWith(".tar.xz")) extension = ".tar.xz";
                else if (lowerName.endsWith(".tar.gz")) extension = ".tar.gz";
                else if (lowerName.endsWith(".deb")) extension = ".deb";
                else throw new RuntimeException("Choose a .zip, .tar.xz, .tar.gz, or .deb OpenCode file.");

                File tempDir = new File(TermuxConstants.TERMUX_TMP_PREFIX_DIR_PATH);
                if (!tempDir.exists() && !tempDir.mkdirs())
                    throw new RuntimeException("Could not create " + tempDir.getAbsolutePath());
                String id = UUID.randomUUID().toString();
                archive = new File(tempDir, "opencode-import-" + id + extension);
                staging = new File(tempDir, "opencode-staging-" + id);
                if (!staging.mkdirs()) throw new RuntimeException("Could not create temporary extraction folder.");

                report(progress, 2, 68, "Copying downloaded OpenCode file...");
                appendLog("Importing manual OpenCode archive: " + displayName);
                copyUriToFile(uri, archive);

                report(progress, 2, 70, "Extracting OpenCode...");
                if (extension.equals(".zip")) extractZipCandidates(archive, staging);
                else extractTarArchive(archive, staging, extension.equals(".deb"));
                if (!archive.delete()) appendLog("WARNING: could not delete imported archive immediately: " + archive);
                archive = null;

                installExtractedFiles(staging);
                report(progress, 2, 72, "Verifying OpenCode...");
                String version = openCodeVersion();
                if (version.isEmpty())
                    throw new RuntimeException("The selected file did not install a working OpenCode binary. See setup.log.");
                prefs.setOpenCodeVersion(version);
                appendLog("Imported OpenCode version verified: " + version);

                report(progress, 3, 74, "Configuring your AI workspace...");
                ensureConfigFiles();
                report(progress, 3, 84, "Starting local AI server...");
                stopServerProcess();
                startServer();
                report(progress, 3, 94, "Waiting for the local server...");
                if (!waitForServer(HEALTH_TIMEOUT_SECONDS)) {
                    String tail = tailLog(600);
                    throw new RuntimeException("OpenCode server did not become ready on " + BASE_URL +
                        " within " + HEALTH_TIMEOUT_SECONDS + " seconds." + (tail.isEmpty() ? "" : "\n" + tail));
                }

                report(progress, 4, 100, "Everything is ready");
                prefs.setSetupDone(true);
                notifier.progressDone("SLY is ready!", "OpenCode installed and local server running.");
                appendLog("=== Manual OpenCode setup completed ===");
                post(cb, "OpenCode ready. Version " + version + ". Local server: " + BASE_URL, null);
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "manual OpenCode import failed", e);
                notifier.cancelProgress();
                appendLog("MANUAL IMPORT FAILED: " + e.getMessage());
                String msg = e.getMessage() == null ? "Could not import that OpenCode file." : e.getMessage();
                post(cb, null, new RuntimeException(msg));
            } finally {
                if (archive != null && archive.exists() && !archive.delete())
                    appendLog("WARNING: could not remove temporary archive: " + archive);
                if (staging != null) deleteTree(staging, staging, new HashSet<>());
            }
        });
    }

    public String readSetupLog() {
        String log = tailLog(12000);
        return log.isEmpty() ? "No setup log is available yet." : log;
    }

    private String archiveDisplayName(Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(uri,
            new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) return cursor.getString(column);
            }
        } catch (Exception e) {
            appendLog("Could not read imported filename: " + e.getMessage());
        }
        String path = uri.getLastPathSegment();
        return path == null ? "" : path;
    }

    private void copyUriToFile(Uri uri, File destination) throws Exception {
        InputStream input = context.getContentResolver().openInputStream(uri);
        if (input == null) throw new RuntimeException("Could not open the selected download.");
        try (InputStream source = input; OutputStream output = new FileOutputStream(destination)) {
            byte[] buffer = new byte[32768];
            int count;
            while ((count = source.read(buffer)) != -1) output.write(buffer, 0, count);
        }
    }

    private void extractZipCandidates(File archive, File staging) throws Exception {
        boolean found = false;
        try (ZipInputStream zip = new ZipInputStream(new FileInputStream(archive))) {
            ZipEntry entry;
            byte[] buffer = new byte[32768];
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = new File(entry.getName()).getName();
                if (!isInstallableArchiveEntry(name)) continue;
                File target = new File(staging, name);
                try (OutputStream output = new FileOutputStream(target)) {
                    int count;
                    while ((count = zip.read(buffer)) != -1) output.write(buffer, 0, count);
                }
                found = true;
            }
        }
        if (!found) throw new RuntimeException("The ZIP does not contain OpenCode executables or libraries.");
    }

    private void extractTarArchive(File archive, File staging, boolean deb) throws Exception {
        String archivePath = shellQuote(archive.getAbsolutePath());
        String stagingPath = shellQuote(staging.getAbsolutePath());
        if (deb) {
            String command = "if command -v dpkg-deb >/dev/null 2>&1; then " +
                "dpkg-deb -x " + archivePath + " " + stagingPath + "; else " +
                "mkdir -p " + stagingPath + "/ar && cd " + stagingPath + "/ar && ar x " + archivePath + " && " +
                "for data in data.tar data.tar.gz data.tar.xz data.tar.zst; do " +
                "if [ -f \"$data\" ]; then tar -xf \"$data\" -C " + stagingPath + " && exit 0; fi; done; " +
                "echo 'No supported data archive found in Debian package' >&2; exit 1; fi";
            shell(command, false, true);
            return;
        }

        ShellResult listing = shell("tar -tf " + archivePath, false, false);
        if (listing.code != 0) throw new RuntimeException("Could not read the selected tar archive.");
        for (String entry : listing.output.split("\\r?\\n")) {
            String normalized = entry.replace('\\', '/');
            if (normalized.startsWith("/") || hasParentTraversal(normalized))
                throw new RuntimeException("The tar archive contains an unsafe file path.");
        }
        ShellResult verbose = shell("tar -tvf " + archivePath, false, false);
        if (verbose.code != 0) throw new RuntimeException("Could not inspect the selected tar archive.");
        for (String entry : verbose.output.split("\\r?\\n")) {
            if (!entry.isEmpty() && (entry.charAt(0) == 'l' || entry.charAt(0) == 'h'))
                throw new RuntimeException("The tar archive contains unsupported links.");
        }
        shell("tar -xf " + archivePath + " -C " + stagingPath, false, true);
    }

    private static boolean hasParentTraversal(String path) {
        for (String part : path.split("/")) if (part.equals("..")) return true;
        return false;
    }

    private static boolean isInstallableArchiveEntry(String name) {
        String lower = name.toLowerCase(Locale.US);
        return lower.equals("opencode") || lower.equals("opencode2") ||
            lower.equals("opencode.bin") || lower.equals("opencode2.bin") ||
            lower.matches(".*\\.so(\\..*)?$");
    }

    private void installExtractedFiles(File staging) throws Exception {
        List<File> candidates = new ArrayList<>();
        collectInstallableFiles(staging, staging, new HashSet<>(), candidates);
        boolean executableFound = false;
        for (File source : candidates) {
            String name = source.getName();
            File target;
            if (name.equalsIgnoreCase("opencode") || name.equalsIgnoreCase("opencode2")) {
                target = new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "opencode");
                executableFound = true;
            } else if (name.equalsIgnoreCase("opencode.bin") || name.equalsIgnoreCase("opencode2.bin")) {
                target = new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH, "libexec/opencode/opencode.bin");
            } else {
                target = new File(TermuxConstants.TERMUX_LIB_PREFIX_DIR_PATH, name);
            }
            File parent = target.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs())
                throw new RuntimeException("Could not create " + parent.getAbsolutePath());
            copyFile(source, target);
            if (name.equalsIgnoreCase("opencode") || name.equalsIgnoreCase("opencode2") ||
                name.equalsIgnoreCase("opencode.bin") || name.equalsIgnoreCase("opencode2.bin")) {
                try {
                    Os.chmod(target.getAbsolutePath(), 0755);
                } catch (Exception e) {
                    if (!target.setExecutable(true, false))
                        throw new RuntimeException("Could not make " + name + " executable.", e);
                }
            }
        }
        if (!executableFound) throw new RuntimeException("The selected archive does not contain an opencode executable.");
    }

    private void collectInstallableFiles(File root, File directory, Set<String> visited, List<File> found) throws Exception {
        String rootPath = root.getCanonicalPath();
        File[] children = directory.listFiles();
        if (children == null) return;
        for (File child : children) {
            File canonical = child.getCanonicalFile();
            String path = canonical.getPath();
            if (!path.equals(rootPath) && !path.startsWith(rootPath + File.separator)) continue;
            if (!visited.add(path)) continue;
            if (canonical.isDirectory()) collectInstallableFiles(root, canonical, visited, found);
            else if (canonical.isFile() && isInstallableArchiveEntry(canonical.getName())) found.add(canonical);
        }
    }

    private static void copyFile(File source, File destination) throws Exception {
        try (InputStream input = new FileInputStream(source); OutputStream output = new FileOutputStream(destination)) {
            byte[] buffer = new byte[32768];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        }
    }

    private static void deleteTree(File file, File root, Set<String> visited) {
        try {
            String rootPath = root.getCanonicalPath();
            String path = file.getCanonicalPath();
            if (!path.equals(rootPath) && !path.startsWith(rootPath + File.separator)) {
                file.delete();
                return;
            }
            if (!visited.add(path)) {
                file.delete();
                return;
            }
            if (file.isDirectory()) {
                File[] children = file.listFiles();
                if (children != null) for (File child : children) deleteTree(child, root, visited);
            }
            file.delete();
        } catch (Exception ignored) {
            file.delete();
        }
    }

    private synchronized void stopServerProcess() {
        if (serverProcess != null) {
            Process previous = serverProcess;
            serverProcess = null;
            try {
                previous.destroy();
                if (!previous.waitFor(3, TimeUnit.SECONDS)) previous.destroyForcibly();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                previous.destroyForcibly();
            } catch (Exception ignored) {}
        }
    }

    private void runSetup(ProgressCallback progress, Callback<String> cb, boolean allowBootstrap, boolean forceDownload) {
        exec.execute(() -> {
            try {
                appendLog("=== SLY setup started ===");
                final String termuxBin = TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH;
                report(progress, 1, 0, "Preparing your workspace...");
                notifier.showProgress(0, "SLY is setting up", "Preparing your workspace");

                // Extract the bundled Termux bootstrap before touching bash or pkg.
                if (!bashReady()) {
                    if (!allowBootstrap || activity == null)
                        throw new RuntimeException("Linux core is missing. Reinstall SLY and try again.");
                    report(progress, 1, 8, "Extracting Linux core...");
                    notifier.showProgress(8, "SLY is setting up", "Extracting Linux core");
                    appendLog("Bash not executable, extracting bundled bootstrap");
                    main.post(() -> {
                        try {
                            TermuxInstaller.setupBootstrapIfNeeded(activity, () -> {
                                appendLog("Bootstrap callback received");
                                exec.execute(() -> runSetup(progress, cb, false, forceDownload));
                            });
                        } catch (Exception e) {
                            Logger.logStackTraceWithMessage(LOG_TAG, "bootstrap failed", e);
                            post(cb, null, e);
                        }
                    });
                    return;
                }

                // Write apt/dpkg path overrides before any package manager script runs.
                ensureAptConfig();

                // Stage 1: package tools are optional; in-app OkHttp handles all downloads.
                report(progress, 1, 5, "Checking Linux download tools...");
                File pkg = new File(termuxBin, "pkg");
                if (pkg.isFile()) {
                    try {
                        ShellResult install = shell(termuxBin + "/bash " + shellQuote(pkg.getAbsolutePath()) +
                            " install -y git curl unzip tar", true, false);
                        if (install.code != 0)
                            appendLog("WARNING: pkg could not install git/curl/unzip/tar (exit " + install.code + "); continuing with in-app HTTP.");
                    } catch (Exception e) {
                        appendLog("WARNING: pkg installation failed; continuing with in-app HTTP: " + e.getMessage());
                    }
                } else {
                    appendLog("pkg is unavailable; using Java/OkHttp for GitHub API and archive downloads.");
                }
                boolean gitReady;
                try {
                    ShellResult gitCheck = shell(shellQuote(new File(termuxBin, "git").getAbsolutePath()) +
                        " --version", false, false);
                    gitReady = gitCheck.code == 0;
                } catch (Exception e) {
                    gitReady = false;
                }
                boolean curlAvailable = curlReady();
                appendLog("Stage 1 tools: git=" + gitReady + " (" + termuxBin + "/git), curl=" +
                    curlAvailable + " (" + termuxBin + "/curl); downloads use in-app OkHttp.");
                report(progress, 1, 35, "Linux core ready");
                notifier.showProgress(35, "SLY is setting up", "Linux core ready");

                // Stage 2: download the native Android build directly from GitHub.
                report(progress, 2, 38, "Checking for OpenCode...");
                if (forceDownload) stopServerProcess();
                if (forceDownload || !openCodeAvailable()) installLatestOpenCode(progress);
                if (!openCodeAvailable()) {
                    throw new RuntimeException("OpenCode could not be installed on this device. Check your internet connection and retry. Details: " + setupLogPath());
                }
                String version = openCodeVersion();
                if (!version.isEmpty()) prefs.setOpenCodeVersion(version);
                report(progress, 2, 70, "OpenCode engine ready");
                notifier.showProgress(70, "SLY is setting up", "OpenCode engine ready");

                // Stage 3: configuration + server (70 -> 95)
                report(progress, 3, 74, "Configuring your AI workspace...");
                ensureConfigFiles();
                report(progress, 3, 84, "Starting local AI server...");
                startServer();
                report(progress, 3, 94, "Waiting for the local server...");
                if (!waitForServer(HEALTH_TIMEOUT_SECONDS)) {
                    String tail = tailLog(600);
                    throw new RuntimeException("OpenCode server did not become ready on " + BASE_URL +
                        " within " + HEALTH_TIMEOUT_SECONDS + " seconds." + (tail.isEmpty() ? "" : "\n" + tail));
                }

                // Stage 4: welcome (100)
                report(progress, 4, 100, "Everything is ready");
                prefs.setSetupDone(true);
                notifier.progressDone("SLY is ready!", "OpenCode installed and local server running.");
                appendLog("=== SLY setup completed ===");
                post(cb, "OpenCode ready. " + (version.isEmpty() ? "" : "Version " + version + ". " ) +
                    "Local server: " + BASE_URL, null);
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "setup failed", e);
                notifier.cancelProgress();
                appendLog("SETUP FAILED: " + e.getMessage());
                String msg = e.getMessage() == null ? "Something went wrong during setup." : e.getMessage();
                post(cb, null, new RuntimeException(msg));
            }
        });
    }

    private void installLatestOpenCode(ProgressCallback progress) throws Exception {
        String[] repositories = {
            "Hope2333/opencode-termux",
            "guysoft/opencode-termux"
        };
        Exception lastError = null;
        for (int i = 0; i < repositories.length; i++) {
            ReleaseAsset asset = null;
            File archive = null;
            File staging = null;
            try {
                asset = latestOpenCodeAsset(repositories[i], i == 0);
                if (asset == null) {
                    appendLog("No matching aarch64 OpenCode asset in " + repositories[i] + " latest release.");
                    continue;
                }
                appendLog("Downloading " + asset.name + " from " + repositories[i]);
                archive = downloadAsset(asset, progress);
                staging = new File(TermuxConstants.TERMUX_TMP_PREFIX_DIR_PATH,
                    "opencode-staging-" + UUID.randomUUID());
                if (!staging.mkdirs()) throw new RuntimeException("Could not create temporary extraction folder.");

                String lower = asset.name.toLowerCase(Locale.US);
                if (lower.endsWith(".zip")) extractZipCandidates(archive, staging);
                else extractTarArchive(archive, staging, lower.endsWith(".deb"));

                if (!archive.delete()) appendLog("WARNING: could not delete downloaded archive immediately: " + archive);
                archive = null;
                installExtractedFiles(staging);
                String version = openCodeVersion();
                if (version.isEmpty()) throw new RuntimeException("Downloaded OpenCode failed `opencode --version` verification.");
                prefs.setOpenCodeVersion(version);
                appendLog("GitHub OpenCode installation verified: " + version);
                return;
            } catch (Exception e) {
                lastError = e;
                appendLog("GitHub download/install failed for " + repositories[i] + ": " + e.getMessage());
            } finally {
                if (archive != null && archive.exists() && !archive.delete())
                    appendLog("WARNING: could not remove temporary archive: " + archive);
                if (staging != null) deleteTree(staging, staging, new HashSet<>());
            }
        }
        throw new RuntimeException("Could not download and install OpenCode from either GitHub release. " +
            (lastError == null || lastError.getMessage() == null ? "" : lastError.getMessage()), lastError);
    }

    private ReleaseAsset latestOpenCodeAsset(String repository, boolean primary) throws Exception {
        Request request = new Request.Builder()
            .url("https://api.github.com/repos/" + repository + "/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SLY-Terminal-AI")
            .get().build();
        try (Response response = http.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()
            .newCall(request).execute()) {
            String body = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful())
                throw new RuntimeException("GitHub Releases API returned HTTP " + response.code() + " for " + repository);
            JSONArray assets = new JSONObject(body).optJSONArray("assets");
            if (assets == null) return null;
            List<ReleaseAsset> matches = new ArrayList<>();
            for (int i = 0; i < assets.length(); i++) {
                JSONObject item = assets.optJSONObject(i);
                if (item == null) continue;
                String name = item.optString("name", "");
                String lower = name.toLowerCase(Locale.US);
                boolean valid;
                if (primary) {
                    valid = !lower.contains("wrapper") && !lower.startsWith("opencode1") &&
                        ((lower.matches("^opencode[_-].*aarch64.*\\.deb$")) ||
                         (lower.matches("^opencode-[^/]*aarch64[^/]*\\.pkg\\.tar\\.xz$")));
                } else {
                    valid = lower.matches("^opencode2?-[^/]*-android-aarch64\\.zip$");
                }
                String url = item.optString("browser_download_url", "");
                if (!valid || !url.startsWith("https://github.com/")) continue;
                matches.add(new ReleaseAsset(name, url, item.optLong("size", -1)));
            }
            if (matches.isEmpty()) return null;
            Collections.sort(matches, (left, right) -> compareAssetVersions(right.name, left.name));
            return matches.get(0);
        }
    }

    private static int compareAssetVersions(String left, String right) {
        Matcher leftNumbers = Pattern.compile("\\d+").matcher(left);
        Matcher rightNumbers = Pattern.compile("\\d+").matcher(right);
        while (leftNumbers.find() && rightNumbers.find()) {
            int compared = new java.math.BigInteger(leftNumbers.group())
                .compareTo(new java.math.BigInteger(rightNumbers.group()));
            if (compared != 0) return compared;
        }
        return left.compareToIgnoreCase(right);
    }

    private File downloadAsset(ReleaseAsset asset, ProgressCallback progress) throws Exception {
        File tempDir = new File(TermuxConstants.TERMUX_TMP_PREFIX_DIR_PATH);
        if (!tempDir.exists() && !tempDir.mkdirs())
            throw new RuntimeException("Could not create " + tempDir.getAbsolutePath());
        String safeName = new File(asset.name).getName().replaceAll("[^A-Za-z0-9._-]", "_");
        File destination = new File(tempDir, "opencode-" + UUID.randomUUID() + "-" + safeName);
        Request request = new Request.Builder().url(asset.url)
            .header("User-Agent", "SLY-Terminal-AI").get().build();
        try (Response response = http.newBuilder().callTimeout(20, TimeUnit.MINUTES).build()
            .newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null)
                throw new RuntimeException("OpenCode download returned HTTP " + response.code());
            long total = response.body().contentLength() > 0 ? response.body().contentLength() : asset.size;
            long downloaded = 0;
            long lastReport = 0;
            byte[] buffer = new byte[64 * 1024];
            try (InputStream input = response.body().byteStream();
                 OutputStream output = new FileOutputStream(destination)) {
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    downloaded += count;
                    if (downloaded - lastReport >= 512 * 1024 || (total > 0 && downloaded == total)) {
                        int percent = total > 0 ? (int) Math.min(68, 40 + (downloaded * 28 / total)) : 40;
                        String detail = String.format(Locale.US, "Downloading %s — %d%% · %.1f / %.1f MB",
                            asset.name, total > 0 ? (int) (downloaded * 100 / total) : percent,
                            downloaded / 1048576.0, total > 0 ? total / 1048576.0 : downloaded / 1048576.0);
                        report(progress, 2, percent, detail);
                        notifier.showProgress(percent, "Downloading OpenCode", detail);
                        lastReport = downloaded;
                    }
                }
                output.flush();
            }
        } catch (Exception e) {
            if (destination.exists() && !destination.delete())
                appendLog("WARNING: could not remove partial download: " + destination);
            throw e;
        }
        return destination;
    }

    private void report(ProgressCallback cb, int stage, int percent, String message) {
        if (cb != null) main.post(() -> cb.onProgress(stage, percent, message));
    }

    private boolean openCodeAvailable() { return !openCodeVersion().isEmpty(); }

    private String openCodeVersion() {
        try {
            ShellResult r = shell("command -v opencode >/dev/null 2>&1 && opencode --version 2>/dev/null", false, false);
            return r.code == 0 ? r.output.trim() : "";
        } catch (Exception e) { return ""; }
    }

    private void ensureConfigFiles() throws Exception {
        File configDir = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".config/opencode");
        if (!configDir.exists() && !configDir.mkdirs())
            throw new RuntimeException("Could not create " + configDir.getAbsolutePath());
        JSONObject root = new JSONObject();
        JSONObject keybinds = new JSONObject();
        keybinds.put("agent.cycle", "tab");
        root.put("keybinds", keybinds);
        writeFile(new File(configDir, "cli.json"), root.toString(2));

        File opencodeJsonc = new File(configDir, "opencode.jsonc");
        if (!opencodeJsonc.exists())
            writeFile(opencodeJsonc, "{\n  \"$schema\": \"https://opencode.ai/config.json\"\n}\n");

        // Generate local password before starting the server.
        serverPassword();
    }

    private void writeFile(File f, String content) throws Exception {
        File parent = f.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    public void ensureServerRunning() throws Exception {
        ensureConfigFiles();
        if (isServerHealthy()) return;
        startServer();
        if (!waitForServer(HEALTH_TIMEOUT_SECONDS))
            throw new RuntimeException("OpenCode server did not become ready on " + BASE_URL +
                " within " + HEALTH_TIMEOUT_SECONDS + " seconds. Try Retry or check the setup log.");
    }

    private boolean waitForServer(int seconds) {
        long deadline = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            if (isServerHealthy()) return true;
            try { Thread.sleep(HEALTH_POLL_MS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }
        return isServerHealthy();
    }

    public boolean isServerHealthy() {
        try (Response res = localClient().newCall(localGet("/global/health", "application/json")).execute()) {
            return res.isSuccessful();
        } catch (Exception e) { return false; }
    }

    private static String aptConfigPath() {
        return TermuxConstants.TERMUX_PREFIX_DIR_PATH + "/etc/apt/sly-apt.conf";
    }

    /** apt/dpkg ELFs have /data/data/com.termux baked in; redirect them via config and env. */
    private static String buildAptConfig(String prefix) {
        return "Dir::State \"" + prefix + "/var/lib/apt\";\n" +
            "Dir::Cache \"" + prefix + "/var/cache/apt\";\n" +
            "Dir::Etc \"" + prefix + "/etc/apt\";\n" +
            "Dir::Etc::sourcelist \"" + prefix + "/etc/apt/sources.list\";\n" +
            "Dir::Etc::sourceparts \"" + prefix + "/etc/apt/sources.list.d\";\n" +
            "Dir::Bin::dpkg \"" + prefix + "/bin/dpkg\";\n" +
            "DPkg::Options { \"--admindir=" + prefix + "/var/lib/dpkg\"; \"--instdir=/\"; };\n";
    }

    /** Recreate the override config for installs that predate this fix. */
    private void ensureAptConfig() throws Exception {
        writeFile(new File(aptConfigPath()), buildAptConfig(TermuxConstants.TERMUX_PREFIX_DIR_PATH));
    }

    private static String aptWithConfig() {
        String apt = new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, "apt-get").exists() ? "apt-get" : "apt";
        return TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/" + apt + " -c \"" + aptConfigPath() + "\"";
    }

    /** Check usr/bin/curl directly so downloads can proceed even if pkg/apt failed. */
    private boolean curlReady() {
        try {
            ShellResult r = shell("LD_LIBRARY_PATH=" + TermuxConstants.TERMUX_LIB_PREFIX_DIR_PATH +
                " \"" + TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/curl\" --version", false, false);
            return r.code == 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Exact Termux environment required by Android's linker for Java-launched binaries. */
    private static void applyTermuxEnvironment(ProcessBuilder pb) {
        pb.environment().put("HOME", TermuxConstants.TERMUX_HOME_DIR_PATH);
        pb.environment().put("PREFIX", TermuxConstants.TERMUX_PREFIX_DIR_PATH);
        pb.environment().put("PATH", termuxPath());
        pb.environment().put("LD_LIBRARY_PATH", TermuxConstants.TERMUX_LIB_PREFIX_DIR_PATH);
        pb.environment().put("TMPDIR", TermuxConstants.TERMUX_TMP_PREFIX_DIR_PATH);
        pb.environment().put("LANG", "en_US.UTF-8");
        pb.environment().put("APT_CONFIG", aptConfigPath());
        pb.environment().put("DPKG_ADMINDIR", TermuxConstants.TERMUX_PREFIX_DIR_PATH + "/var/lib/dpkg");
        pb.environment().put("DPKG_ROOT", "/");
    }

    private static String termuxPath() {
        return TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + ":" +
            TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/applets:/system/bin";
    }

    /** Re-export inside login shells, which may otherwise drop LD_LIBRARY_PATH. */
    private static String termuxEnvCommand() {
        return "export PREFIX=" + TermuxConstants.TERMUX_PREFIX_DIR_PATH +
            "; export HOME=" + TermuxConstants.TERMUX_HOME_DIR_PATH +
            "; export PATH=" + termuxPath() +
            "; export LD_LIBRARY_PATH=" + TermuxConstants.TERMUX_LIB_PREFIX_DIR_PATH +
            "; export TMPDIR=" + TermuxConstants.TERMUX_TMP_PREFIX_DIR_PATH +
            "; export LANG=en_US.UTF-8" +
            "; export APT_CONFIG=" + aptConfigPath() +
            "; export DPKG_ADMINDIR=" + TermuxConstants.TERMUX_PREFIX_DIR_PATH + "/var/lib/dpkg" +
            "; export DPKG_ROOT=/; ";
    }

    private synchronized void startServer() throws Exception {
        if (!bashReady()) throw new RuntimeException("Linux core is not ready yet. Run setup first.");
        if (isServerHealthy()) return;
        if (serverProcess != null) {
            try { serverProcess.exitValue(); serverProcess = null; }
            catch (IllegalThreadStateException ignored) { return; }
        }
        apiV2 = null;
        List<String> cmd = new ArrayList<>();
        cmd.add(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/bash");
        cmd.add("-lc");
        cmd.add(termuxEnvCommand() +
            "export OPENCODE_SERVER_PASSWORD=" + shellQuote(serverPassword()) + "; " +
            "export OPENCODE_PASSWORD=" + shellQuote(serverPassword()) + "; " +
            "export OPENCODE_SERVER_USERNAME=" + SERVER_USERNAME + "; " +
            buildProviderEnvExports() +
            "exec opencode serve --hostname " + HOST + " --port " + PORT);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        applyTermuxEnvironment(pb);
        serverProcess = pb.start();
        final Process process = serverProcess;
        exec.execute(() -> {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    Logger.logVerbose(LOG_TAG, "opencode: " + line);
                    appendLog("opencode: " + line);
                }
            } catch (Exception ignored) {}
        });
    }

    private String buildProviderEnvExports() {
        StringBuilder sb = new StringBuilder();
        String[] keys = {SlyPrefs.PROVIDER_OPENAI, SlyPrefs.PROVIDER_ANTHROPIC, SlyPrefs.PROVIDER_GEMINI,
            SlyPrefs.PROVIDER_OPENROUTER, SlyPrefs.PROVIDER_DEEPSEEK, SlyPrefs.PROVIDER_GROQ,
            SlyPrefs.PROVIDER_XAI, SlyPrefs.PROVIDER_MISTRAL, SlyPrefs.PROVIDER_CUSTOM_KEY};
        for (String key : keys) {
            String value = prefs.getApiKey(key);
            if (!value.isEmpty()) sb.append("export ").append(key).append("=").append(shellQuote(value)).append("; ");
        }
        String customUrl = prefs.getApiKey(SlyPrefs.PROVIDER_CUSTOM_URL);
        if (!customUrl.isEmpty()) sb.append("export SLY_CUSTOM_BASE_URL=").append(shellQuote(customUrl)).append("; ");
        String customModel = prefs.getApiKey(SlyPrefs.PROVIDER_CUSTOM_MODEL);
        if (!customModel.isEmpty()) sb.append("export SLY_CUSTOM_MODEL=").append(shellQuote(customModel)).append("; ");
        return sb.toString();
    }

    private static String shellQuote(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }

    /* ------------------------------------------------------------------ */
    /* Shell execution with a real background log                          */
    /* ------------------------------------------------------------------ */

    private ShellResult shell(String command, boolean login, boolean failOnError) throws Exception {
        if (!bashReady()) throw new RuntimeException("Linux core is not ready yet. Run setup first.");
        List<String> cmd = new ArrayList<>();
        cmd.add(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH + "/bash");
        cmd.add(login ? "-lc" : "-c");
        cmd.add(termuxEnvCommand() + command);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        applyTermuxEnvironment(pb);
        Process p = pb.start();
        StringBuilder out = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (out.length() < 20000) out.append(line).append('\n');
                appendLog(line);
            }
        }
        if (!p.waitFor(10, TimeUnit.MINUTES)) { p.destroyForcibly(); throw new RuntimeException("Command timed out"); }
        int code = p.exitValue();
        ShellResult result = new ShellResult(code, out.toString());
        if (failOnError && code != 0)
            throw new RuntimeException("Step failed (exit " + code + "). Last lines:\n" + tailLog(350));
        return result;
    }

    private void runShell(String command, boolean login, String step, boolean failOnError) throws Exception {
        appendLog("--- " + step + " ---");
        shell(command, login, failOnError);
    }

    public String runShellCapture(String command, boolean login) throws Exception {
        return shell(command, login, false).output;
    }

    private synchronized void appendLog(String line) {
        try {
            File f = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, SETUP_LOG_REL);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            String stamp = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
            try (FileWriter writer = new FileWriter(f, true)) {
                writer.write("[" + stamp + "] " + line + "\n");
            }
        } catch (Exception ignored) {}
    }

    private String tailLog(int maxChars) {
        try {
            File f = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, SETUP_LOG_REL);
            if (!f.exists()) return "";
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(new java.io.FileInputStream(f), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append('\n');
                    if (sb.length() > maxChars && sb.length() > 0) sb.delete(0, sb.length() - maxChars);
                }
            }
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    private static final MediaType JSON_MEDIA = MediaType.parse("application/json");

    private OkHttpClient localClient() {
        return http.newBuilder().callTimeout(30, TimeUnit.SECONDS).build();
    }

    private Request localGet(String path, String accept) {
        return new Request.Builder()
            .url(BASE_URL + path)
            .header("Content-Type", "application/json")
            .header("Accept", accept == null ? "application/json" : accept)
            .header("Authorization", Credentials.basic(SERVER_USERNAME, serverPassword()))
            .get().build();
    }

    private Request localPost(String path, JSONObject body) {
        return new Request.Builder()
            .url(BASE_URL + path)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("Authorization", Credentials.basic(SERVER_USERNAME, serverPassword()))
            .post(RequestBody.create(body.toString(), JSON_MEDIA)).build();
    }

    private static char firstNonSpace(String s) {
        if (s == null) return '\0';
        for (int i = 0; i < s.length(); i++) if (!Character.isWhitespace(s.charAt(i))) return s.charAt(i);
        return '\0';
    }

    private static boolean isJsonObjectBody(String s) { return firstNonSpace(s) == '{'; }
    private static boolean isJsonArrayBody(String s) { return firstNonSpace(s) == '['; }
    private static boolean isHtmlBody(String s) {
        char c = firstNonSpace(s);
        return c == '<' || (s != null && s.regionMatches(true, 0, "<!doctype", 0, 9));
    }

    private String localBody(String path, String accept) throws Exception {
        try (Response res = localClient().newCall(localGet(path, accept)).execute()) {
            String body = res.body() == null ? "" : res.body().string();
            if (!res.isSuccessful()) throw new RuntimeException("HTTP " + res.code() + " from " + path);
            return body;
        }
    }

    private String localPostBody(String path, JSONObject body) throws Exception {
        try (Response res = localClient().newCall(localPost(path, body)).execute()) {
            String b = res.body() == null ? "" : res.body().string();
            if (!res.isSuccessful()) throw new RuntimeException("HTTP " + res.code() + " from " + path + ": " + b);
            return b;
        }
    }

    /** V2 responses are often wrapped in {"data": ...}. */
    private static JSONObject unwrapDataObject(JSONObject object) {
        if (object == null) return null;
        JSONObject data = object.optJSONObject("data");
        return data != null ? data : object;
    }

    /** Try candidates in order, skipping HTML/non-JSON object responses instead of crashing. */
    private JSONObject requestJsonObject(String... paths) throws Exception {
        Exception last = null;
        for (String path : paths) {
            try {
                String body = localBody(path, "application/json");
                if (!isJsonObjectBody(body)) {
                    appendLog("Ignoring non-JSON object response from " + path);
                    last = new RuntimeException("Expected JSON object from " + path);
                    continue;
                }
                return unwrapDataObject(new JSONObject(body));
            } catch (Exception e) { last = e; }
        }
        throw new RuntimeException("No valid JSON object from " + Arrays.toString(paths), last);
    }

    /** Try candidates in order, unwrapping V2 {"data": ...} and checking { or [ before parsing. */
    private JSONArray requestJsonArray(String... paths) throws Exception {
        Exception last = null;
        for (String path : paths) {
            try {
                String body = localBody(path, "application/json");
                if (isJsonArrayBody(body)) return new JSONArray(body);
                if (isJsonObjectBody(body)) {
                    JSONObject root = new JSONObject(body);
                    JSONObject container = root.optJSONObject("data");
                    if (container == null) container = root;
                    JSONArray arr = container.optJSONArray("data");
                    if (arr == null) arr = container.optJSONArray("sessions");
                    if (arr == null) arr = container.optJSONArray("messages");
                    if (arr != null) return arr;
                    if (container.has("id") || container.has("sessionID"))
                        return new JSONArray().put(container);
                }
                appendLog("Ignoring non-JSON array response from " + path);
                last = new RuntimeException("Expected JSON array from " + path);
            } catch (Exception e) { last = e; }
        }
        throw new RuntimeException("No valid JSON array from " + Arrays.toString(paths), last);
    }

    private static class RouteMismatchException extends Exception {
        RouteMismatchException(String message) { super(message); }
    }

    private static int httpStatusCode(Exception e) {
        String message = e == null ? null : e.getMessage();
        if (message == null) return 0;
        Matcher matcher = Pattern.compile("HTTP (\\d+)").matcher(message);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    /* ------------------------------------------------------------------ */
    /* OpenCode HTTP API                                                   */
    /* ------------------------------------------------------------------ */

    /** Start/reuse the local server without re-running the installer. */
    public void ensureServer(Callback<String> cb) {
        exec.execute(() -> {
            try {
                ensureConfigFiles();
                ensureServerRunning();
                post(cb, "Connected!", null);
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    public void listModels(Callback<ModelCatalog> cb) {
        exec.execute(() -> {
            try {
                ensureServerRunning();
                ModelCatalog catalog = new ModelCatalog();
                Exception lastError = null;
                for (String endpoint : PROVIDER_PATHS) {
                    try {
                        mergeProviderResponse(requestJsonObject(endpoint), catalog);
                    } catch (Exception e) {
                        lastError = e;
                        appendLog("Provider endpoint " + endpoint + " skipped: " + e.getMessage());
                    }
                }
                if (catalog.providers.isEmpty() && lastError != null)
                    throw new RuntimeException("Could not load OpenCode providers: " + lastError.getMessage(), lastError);
                catalog.models.sort((a, b) -> {
                    if (a.free != b.free) return a.free ? -1 : 1;
                    if (a.connected != b.connected) return a.connected ? -1 : 1;
                    return a.name.compareToIgnoreCase(b.name);
                });
                post(cb, catalog, null);
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    private void mergeProviderResponse(JSONObject response, ModelCatalog catalog) throws Exception {
        Set<String> connectedIds = new HashSet<>();
        JSONArray connected = response.optJSONArray("connected");
        if (connected != null) {
            for (int i = 0; i < connected.length(); i++) {
                Object item = connected.get(i);
                if (item instanceof JSONObject) connectedIds.add(((JSONObject) item).optString("id", ""));
                else connectedIds.add(String.valueOf(item));
            }
        }

        JSONArray providers = response.optJSONArray("all");
        if (providers == null) providers = response.optJSONArray("providers");
        if (providers == null) providers = response.optJSONArray("connected");
        if (providers == null && response.has("id")) {
            providers = new JSONArray();
            providers.put(response);
        }
        if (providers == null) return;

        Map<String, ProviderInfo> knownProviders = new HashMap<>();
        for (ProviderInfo provider : catalog.providers) knownProviders.put(provider.id, provider);
        Map<String, ModelInfo> knownModels = new HashMap<>();
        for (ModelInfo model : catalog.models) knownModels.put(model.id, model);

        for (int i = 0; i < providers.length(); i++) {
            JSONObject rawProvider = providers.optJSONObject(i);
            if (rawProvider == null) continue;
            String providerId = rawProvider.optString("id", "");
            if (providerId.isEmpty()) continue;
            String providerName = rawProvider.optString("name", providerId);
            ProviderInfo provider = knownProviders.get(providerId);
            if (provider == null) {
                provider = new ProviderInfo();
                provider.id = providerId;
                provider.name = providerName;
                catalog.providers.add(provider);
                knownProviders.put(providerId, provider);
            }
            provider.connected |= rawProvider.optBoolean("connected", false) || connectedIds.contains(providerId)
                || prefs.hasApiKey(providerId);
            JSONArray env = rawProvider.optJSONArray("env");
            if (env != null) {
                for (int j = 0; j < env.length(); j++) {
                    if (prefs.hasApiKey(env.optString(j, ""))) provider.connected = true;
                }
            }

            JSONObject modelObject = rawProvider.optJSONObject("models");
            JSONArray modelArray = rawProvider.optJSONArray("models");
            if (modelObject != null) {
                JSONArray names = modelObject.names();
                if (names != null) {
                    for (int j = 0; j < names.length(); j++) {
                        String modelKey = names.getString(j);
                        addCatalogModel(modelObject.optJSONObject(modelKey), modelKey, provider, catalog, knownModels);
                    }
                }
            } else if (modelArray != null) {
                for (int j = 0; j < modelArray.length(); j++) {
                    Object item = modelArray.opt(j);
                    if (item instanceof JSONObject)
                        addCatalogModel((JSONObject) item, "", provider, catalog, knownModels);
                    else addCatalogModel(null, String.valueOf(item), provider, catalog, knownModels);
                }
            }
        }
        for (ModelInfo model : catalog.models) {
            ProviderInfo provider = knownProviders.get(model.providerId);
            if (provider != null) model.connected = provider.connected;
        }
    }

    private void addCatalogModel(JSONObject rawModel, String fallbackId, ProviderInfo provider,
                                 ModelCatalog catalog, Map<String, ModelInfo> knownModels) {
        String rawId = rawModel == null ? fallbackId : rawModel.optString("id",
            rawModel.optString("modelID", rawModel.optString("name", fallbackId)));
        if (rawId == null || rawId.isEmpty()) return;
        String modelId = rawId.startsWith(provider.id + "/")
            ? rawId.substring(provider.id.length() + 1) : rawId;
        String fullId = provider.id + "/" + modelId;
        ModelInfo model = knownModels.get(fullId);
        if (model == null) {
            model = new ModelInfo();
            model.id = fullId;
            model.providerId = provider.id;
            model.modelId = modelId;
            model.name = rawModel == null ? modelId : rawModel.optString("name", modelId);
            model.provider = provider.name;
            catalogModelAdd(catalog, model, knownModels);
        }
        model.connected |= provider.connected;
        if (rawModel != null) model.free |= isFreeModel(rawModel, modelId, provider.id);
    }

    private void catalogModelAdd(ModelCatalog catalog, ModelInfo model, Map<String, ModelInfo> knownModels) {
        if (!knownModels.containsKey(model.id)) catalog.models.add(model);
        knownModels.put(model.id, model);
    }

    private static boolean isFreeModel(JSONObject rawModel, String modelId, String providerId) {
        if (rawModel.optBoolean("free", false)) return true;
        if ("free".equalsIgnoreCase(String.valueOf(rawModel.opt("cost")))) return true;
        JSONObject cost = rawModel.optJSONObject("cost");
        if (cost != null) {
            if (isZeroCost(cost.opt("input")) || isZeroCost(cost.opt("totalCost"))) return true;
            JSONObject text = cost.optJSONObject("text");
            if (text != null) {
                JSONObject input = text.optJSONObject("input");
                if (input != null && isZeroCost(input.opt("price"))) return true;
            }
        }
        return "opencode".equals(providerId) &&
            ("big-pickle".equals(modelId) || modelId.endsWith("-free"));
    }

    private static boolean isZeroCost(Object value) {
        if (value instanceof Number) return ((Number) value).doubleValue() == 0d;
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof String) {
            String str = ((String) value).trim();
            if (str.isEmpty() || "free".equalsIgnoreCase(str)) return true;
            try { return Double.parseDouble(str) == 0d; } catch (NumberFormatException ignored) { return false; }
        }
        return false;
    }

    public void connectProvider(String providerId, String apiKey, Callback<String> cb) {
        exec.execute(() -> {
            try {
                ensureServerRunning();
                if (providerId == null || providerId.trim().isEmpty())
                    throw new RuntimeException("Select a provider first.");
                if (apiKey == null || apiKey.trim().isEmpty())
                    throw new RuntimeException("Enter an API key to connect this provider.");
                String encodedId = Uri.encode(providerId);
                String[] paths = isApiV2()
                    ? new String[]{"/api/auth/" + encodedId, "/auth/" + encodedId}
                    : new String[]{"/auth/" + encodedId, "/api/auth/" + encodedId};
                JSONObject body = new JSONObject();
                body.put("type", "api");
                body.put("key", apiKey.trim());
                Exception lastError = null;
                for (String path : paths) {
                    Request req = localPost(path, body);
                    try (Response res = http.newCall(req).execute()) {
                        if (res.isSuccessful()) {
                            post(cb, "Connected " + providerId + ".", null);
                            return;
                        }
                        lastError = new RuntimeException("OpenCode auth endpoint returned HTTP " + res.code());
                    }
                }
                throw lastError == null ? new RuntimeException("Could not connect provider.") : lastError;
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    public void createSession(String title, Callback<String> cb) {
        exec.execute(() -> {
            try {
                ensureServerRunning();
                boolean v2 = isApiV2();
                JSONObject body = new JSONObject();
                if (title != null && !title.isEmpty()) body.put("title", title);
                String[] paths = v2
                    ? new String[]{"/api/session", "/session"}
                    : new String[]{"/session", "/api/session"};
                Exception last = null;
                for (String path : paths) {
                    try {
                        String responseBody = localPostBody(path, body);
                        if (!isJsonObjectBody(responseBody)) {
                            last = new RuntimeException("OpenCode returned a non-JSON session response from " + path);
                            continue;
                        }
                        JSONObject created = unwrapDataObject(new JSONObject(responseBody));
                        String id = created.optString("id", "");
                        if (id.isEmpty()) {
                            last = new RuntimeException("OpenCode returned no session ID from " + path);
                            continue;
                        }
                        prefs.recordSession(id, title == null || title.isEmpty() ? "New chat" : title,
                            System.currentTimeMillis());
                        prefs.setLastActiveSessionId(id);
                        post(cb, id, null);
                        return;
                    } catch (Exception e) { last = e; }
                }
                throw last == null ? new RuntimeException("Could not create a chat session.") : last;
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    public void resumeSession(String sessionId, Callback<String> cb) {
        exec.execute(() -> {
            try {
                ensureServerRunning();
                if (sessionId == null || sessionId.isEmpty())
                    throw new RuntimeException("Select a chat session first.");
                JSONArray sessions = requestJsonArray(isApiV2() ? "/api/session" : "/session");
                boolean found = false;
                for (int i = 0; i < sessions.length(); i++) {
                    JSONObject o = sessions.optJSONObject(i);
                    if (o != null && sessionId.equals(o.optString("id", ""))) { found = true; break; }
                }
                if (!found) throw new RuntimeException("That session is no longer on the server.");
                prefs.setLastActiveSessionId(sessionId);
                post(cb, sessionId, null);
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    private String[] promptPaths(String encodedSessionId, String cachedPath) {
        List<String> paths = new ArrayList<>();
        if (cachedPath != null && !cachedPath.isEmpty()) paths.add(cachedPath);
        for (String template : PROMPT_PATH_TEMPLATES) {
            String path = template.replace("{id}", encodedSessionId);
            if (!paths.contains(path)) paths.add(path);
        }
        return paths.toArray(new String[0]);
    }

    private String parsePromptResponse(String path, String responseBody, String sid) throws Exception {
        if (isHtmlBody(responseBody)) throw new RouteMismatchException("HTML response from " + path);
        String answer = "";
        if (isJsonObjectBody(responseBody)) {
            answer = extractAssistantTextFromObject(unwrapDataObject(new JSONObject(responseBody)));
        } else if (isJsonArrayBody(responseBody)) {
            answer = partsToText(new JSONArray(responseBody));
        } else if (responseBody.contains("data:")) {
            answer = extractSseText(responseBody, sid);
        }
        if (answer == null || answer.trim().isEmpty() || "(No text response)".equals(answer))
            answer = readApiEvents(sid);
        if (answer == null || answer.trim().isEmpty() || "(No text response)".equals(answer))
            throw new RuntimeException("OpenCode accepted the prompt at " + path + " but returned no text. Check setup.log.");
        return answer;
    }

    public void sendPrompt(String sessionId, String text, String providerId, String modelId, Callback<String> cb) {
        exec.execute(() -> {
            try {
                ensureServerRunning();
                String sid = (sessionId == null || sessionId.isEmpty()) ? "" : sessionId;
                if (sid.isEmpty()) throw new RuntimeException("Start a chat session before sending a prompt.");
                JSONObject body = new JSONObject();
                JSONArray parts = new JSONArray();
                JSONObject part = new JSONObject();
                part.put("type", "text"); part.put("text", text); parts.put(part);
                body.put("parts", parts);
                if (providerId != null && !providerId.isEmpty() && modelId != null && !modelId.isEmpty()) {
                    JSONObject model = new JSONObject();
                    model.put("providerID", providerId);
                    model.put("modelID", modelId);
                    body.put("model", model);
                    prefs.setSelectedModel(providerId, modelId);
                }
                String encoded = Uri.encode(sid);
                String[] paths = promptPaths(encoded, promptRoutes.get(sid));
                Exception last = null;
                for (String path : paths) {
                    try {
                        String responseBody = localPostBody(path, body);
                        String answer = parsePromptResponse(path, responseBody, sid);
                        promptRoutes.put(sid, path);
                        prefs.recordFirstMessage(sid, text);
                        prefs.setLastActiveSessionId(sid);
                        prefs.recordSession(sid, null, System.currentTimeMillis());
                        post(cb, answer, null);
                        return;
                    } catch (Exception e) {
                        int code = httpStatusCode(e);
                        boolean mismatch = e instanceof RouteMismatchException || code == 404 || code == 405;
                        if (mismatch) {
                            appendLog("Prompt route " + path + " unavailable (HTTP " + code + "); trying next route.");
                            promptRoutes.remove(sid);
                            last = e;
                            continue;
                        }
                        appendLog("Prompt route " + path + " failed: " + e.getMessage());
                        throw e;
                    }
                }
                throw last == null ? new RuntimeException("Send failed.") : last;
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    public void getSessionMessages(String sessionId, Callback<List<ChatMessage>> cb) {
        exec.execute(() -> {
            try {
                ensureServerRunning();
                if (sessionId == null || sessionId.isEmpty())
                    throw new RuntimeException("Select a chat session first.");
                String encoded = Uri.encode(sessionId);
                JSONArray messages = requestJsonArray(
                    "/api/session/" + encoded + "/message", "/session/" + encoded + "/message");
                List<ChatMessage> result = new ArrayList<>();
                for (int i = 0; i < messages.length(); i++) {
                    JSONObject message = messages.optJSONObject(i);
                    if (message == null) continue;
                    JSONObject info = message.optJSONObject("info");
                    if (info == null) info = message;
                    String role = info.optString("role", "");
                    if (!"user".equals(role) && !"assistant".equals(role)) continue;
                    JSONArray parts = message.optJSONArray("parts");
                    String text = parts == null ? info.optString("text", message.optString("text", ""))
                        : partsToText(parts);
                    if (!text.isEmpty() && !"(No text response)".equals(text))
                        result.add(new ChatMessage(role, text));
                }
                post(cb, result, null);
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    private synchronized boolean isApiV2() throws Exception {
        if (apiV2 != null) return apiV2;
        Exception last = null;
        // Probe V2 first, then V1. Never treat an HTML page as a valid API.
        for (String probe : new String[]{"/api/info", "/health"}) {
            try {
                String body = localBody(probe, "application/json");
                if (isHtmlBody(body)) {
                    last = new RuntimeException("HTML response from " + probe);
                    appendLog("OpenCode API probe: " + probe + " returned HTML; trying next.");
                    continue;
                }
                if ("/api/info".equals(probe) && !isJsonObjectBody(body)) {
                    last = new RuntimeException("Non-JSON info response from " + probe);
                    appendLog("OpenCode API probe: " + probe + " returned non-JSON; trying next.");
                    continue;
                }
                apiV2 = "/api/info".equals(probe);
                appendLog("OpenCode API probe: " + probe + " -> " + (apiV2 ? "V2" : "V1") + " routes.");
                return apiV2;
            } catch (Exception e) { last = e; }
        }
        throw new RuntimeException("Could not detect OpenCode API version", last);
    }

    private static String consumeSseDataLine(String line, String sessionId, StringBuilder latestText) throws Exception {
        if (!line.startsWith("data:")) return null;
        String data = line.substring(5).trim();
        if (data.isEmpty() || "[DONE]".equals(data) || !isJsonObjectBody(data)) return null;
        JSONObject event = new JSONObject(data);
        JSONObject properties = event.optJSONObject("properties");
        if (properties == null) properties = event.optJSONObject("payload");
        if (properties == null) return null;
        JSONObject eventPart = properties.optJSONObject("part");
        JSONObject info = properties.optJSONObject("info");
        String eventSession = properties.optString("sessionID",
            eventPart == null ? "" : eventPart.optString("sessionID", ""));
        if (eventSession.isEmpty() && info != null) eventSession = info.optString("sessionID", "");
        if (!eventSession.isEmpty() && !sessionId.equals(eventSession)) return null;
        if (eventPart != null && "text".equals(eventPart.optString("type"))) {
            String value = eventPart.optString("text", "");
            if (!value.isEmpty()) latestText.setLength(0);
            latestText.append(value);
        }
        String type = event.optString("type", "");
        if (type.equals("session.idle") || type.equals("session.status") &&
            "idle".equals(properties.optString("status"))) {
            if (latestText.length() > 0) return latestText.toString();
        }
        return null;
    }

    private String extractSseText(String body, String sessionId) throws Exception {
        StringBuilder latestText = new StringBuilder();
        for (String line : body.split("\\r?\\n")) {
            String done = consumeSseDataLine(line, sessionId, latestText);
            if (done != null) return done;
        }
        return latestText.toString();
    }

    private String readApiEvents(String sessionId) throws Exception {
        Exception last = null;
        for (String path : new String[]{"/api/event", "/event"}) {
            Request request = new Request.Builder().url(BASE_URL + path)
                .header("Content-Type", "application/json")
                .header("Authorization", Credentials.basic(SERVER_USERNAME, serverPassword()))
                .header("Accept", "application/json, text/event-stream")
                .get().build();
            OkHttpClient events = http.newBuilder().callTimeout(45, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS).build();
            try (Response response = events.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    last = new RuntimeException("SSE endpoint " + path + " failed: HTTP " + response.code());
                    continue;
                }
                StringBuilder latestText = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    response.body().byteStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String done = consumeSseDataLine(line, sessionId, latestText);
                        if (done != null) return done;
                    }
                }
                if (latestText.length() > 0) return latestText.toString();
            } catch (Exception e) { last = e; }
        }
        throw new RuntimeException("OpenCode event stream finished without a text response. Check setup.log.", last);
    }

    private String extractAssistantTextFromObject(JSONObject json) {
        if (json == null) return "(No text response)";
        if (json.has("parts")) return partsToText(json.optJSONArray("parts"));
        if (json.has("messages")) {
            JSONArray msgs = json.optJSONArray("messages");
            if (msgs != null) {
                for (int i = msgs.length() - 1; i >= 0; i--) {
                    JSONObject m = msgs.optJSONObject(i);
                    if (m == null) continue;
                    if ("assistant".equals(m.optString("role"))) {
                        if (m.has("parts")) return partsToText(m.optJSONArray("parts"));
                        return m.optString("text", m.toString());
                    }
                }
            }
        }
        Object content = json.opt("content");
        if (content instanceof String) return (String) content;
        if (content instanceof JSONArray) return partsToText((JSONArray) content);
        return json.optString("text", "(No text response)");
    }



    private String partsToText(JSONArray parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject p = parts.optJSONObject(i);
            if (p == null) continue;
            String type = p.optString("type", "");
            if ("text".equals(type) || "reasoning".equals(type) || p.has("text")) {
                String t = p.optString("text", "");
                if (!t.isEmpty()) { if (sb.length() > 0) sb.append("\n\n"); sb.append(t); }
            } else if ("tool".equals(type)) sb.append("\n\n[tool] ").append(p.optString("tool", "tool"));
        }
        return sb.length() == 0 ? "(No text response)" : sb.toString();
    }

    public void getSessions(Callback<List<SlyPrefs.ChatSession>> cb) {
        exec.execute(() -> {
            try {
                ensureServerRunning();
                JSONArray arr = requestJsonArray(isApiV2() ? "/api/session" : "/session");
                List<SlyPrefs.ChatSession> out = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String id = o.optString("id", "");
                    if (id.isEmpty()) continue;
                    JSONObject time = o.optJSONObject("time");
                    long updatedAt = time == null ? o.optLong("updatedAt", System.currentTimeMillis())
                        : time.optLong("updated", System.currentTimeMillis());
                    if (updatedAt > 0 && updatedAt < 100000000000L) updatedAt *= 1000;
                    out.add(new SlyPrefs.ChatSession(id, o.optString("title", "Untitled chat"), updatedAt));
                }
                prefs.mergeServerSessions(out);
                post(cb, out, null);
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    /* ------------------------------------------------------------------ */
    /* Updates and APK builds                                              */
    /* ------------------------------------------------------------------ */

    public void checkForUpdates(Callback<String> cb) {
        exec.execute(() -> {
            try {
                ReleaseAsset latest = latestOpenCodeAsset("Hope2333/opencode-termux", true);
                if (latest == null) latest = latestOpenCodeAsset("guysoft/opencode-termux", false);
                if (latest == null) throw new RuntimeException("No compatible aarch64 OpenCode release is available.");
                String installed = openCodeVersion();
                post(cb, (installed.isEmpty() ? "Installed version unavailable" : "Installed: " + installed) +
                    "\nLatest GitHub asset: " + latest.name, null);
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    public void applyUpdate(Callback<String> cb) {
        downloadFromGitHub(null, cb);
    }

    /** Restart the local server so newly saved provider keys are applied. */
    public void applyProviderChanges(Callback<String> cb) {
        exec.execute(() -> {
            try {
                try { if (serverProcess != null) serverProcess.destroy(); } catch (Exception ignored) {}
                serverProcess = null;
                ensureConfigFiles();
                ensureServerRunning();
                post(cb, "Connected!", null);
            } catch (Exception e) { post(cb, null, e); }
        });
    }

    public void buildApk(String projectDir, Callback<String> cb) {
        exec.execute(() -> {
            try {
                notifier.showProgress(0, "Building APK", "Running Gradle in " + projectDir);
                String out = shell("cd " + shellQuote(projectDir) + " && chmod +x ./gradlew && ./gradlew assembleDebug",
                    true, true).output.trim();
                notifier.apkBuild(true, "Debug APK build finished. Open SLY to review the output.");
                String tail = out.length() > 700 ? out.substring(out.length() - 700) : out;
                post(cb, "APK build finished.\n" + tail, null);
            } catch (Exception e) {
                notifier.apkBuild(false, e.getMessage() == null ? "Unknown build error" : e.getMessage());
                post(cb, null, e);
            }
        });
    }

    private <T> void post(Callback<T> cb, T result, Exception error) {
        if (cb == null) return;
        Exception finalError = error;
        main.post(() -> cb.onResult(result, finalError));
    }
}
