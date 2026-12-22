package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.system.Os;
import android.util.Pair;
import android.view.WindowManager;

import com.termux.R;
import com.termux.shared.file.FileUtils;
import com.termux.shared.termux.crash.TermuxCrashUtils;
import com.termux.shared.termux.file.TermuxFileUtils;
import com.termux.shared.interact.MessageDialogUtils;
import com.termux.shared.logger.Logger;
import com.termux.shared.markdown.MarkdownUtils;
import com.termux.shared.errors.Error;
import com.termux.shared.android.PackageUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.TermuxUtils;
import com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static com.termux.shared.termux.TermuxConstants.TERMUX_PREFIX_DIR;
import static com.termux.shared.termux.TermuxConstants.TERMUX_PREFIX_DIR_PATH;
import static com.termux.shared.termux.TermuxConstants.TERMUX_STAGING_PREFIX_DIR;
import static com.termux.shared.termux.TermuxConstants.TERMUX_STAGING_PREFIX_DIR_PATH;

/**
 * Install the Termux bootstrap packages if necessary by following the below steps:
 * <p/>
 * (1) If $PREFIX already exist, assume that it is correct and be done. Note that this relies on that we do not create a
 * broken $PREFIX directory below.
 * <p/>
 * (2) A progress dialog is shown with "Installing..." message and a spinner.
 * <p/>
 * (3) A staging directory, $STAGING_PREFIX, is cleared if left over from broken installation below.
 * <p/>
 * (4) The zip file is loaded from a shared library.
 * <p/>
 * (5) The zip, containing entries relative to the $PREFIX, is is downloaded and extracted by a zip input stream
 * continuously encountering zip file entries:
 * <p/>
 * (5.1) If the zip entry encountered is SYMLINKS.txt, go through it and remember all symlinks to setup.
 * <p/>
 * (5.2) For every other zip entry, extract it into $STAGING_PREFIX and set execute permissions if necessary.
 */
public final class TermuxInstaller {

    private static final String LOG_TAG = "TermuxInstaller";

    /** Performs bootstrap setup if necessary. */
    public static void setupBootstrapIfNeeded(final Activity activity, final Runnable whenDone) {
        String bootstrapErrorMessage;
        Error filesDirectoryAccessibleError;

        // This will also call Context.getFilesDir(), which should ensure that termux files directory
        // is created if it does not already exist
        filesDirectoryAccessibleError = TermuxFileUtils.isTermuxFilesDirectoryAccessible(activity, true, true);
        boolean isFilesDirectoryAccessible = filesDirectoryAccessibleError == null;

        // Termux can only be run as the primary user (device owner) since only that
        // account has the expected file system paths. Verify that:
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !PackageUtils.isCurrentUserThePrimaryUser(activity)) {
            bootstrapErrorMessage = activity.getString(R.string.bootstrap_error_not_primary_user_message,
                MarkdownUtils.getMarkdownCodeForString(TERMUX_PREFIX_DIR_PATH, false));
            Logger.logError(LOG_TAG, "isFilesDirectoryAccessible: " + isFilesDirectoryAccessible);
            Logger.logError(LOG_TAG, bootstrapErrorMessage);
            sendBootstrapCrashReportNotification(activity, bootstrapErrorMessage);
            MessageDialogUtils.exitAppWithErrorMessage(activity,
                activity.getString(R.string.bootstrap_error_title),
                bootstrapErrorMessage);
            return;
        }

        if (!isFilesDirectoryAccessible) {
            bootstrapErrorMessage = Error.getMinimalErrorString(filesDirectoryAccessibleError);
            //noinspection SdCardPath
            if (PackageUtils.isAppInstalledOnExternalStorage(activity) &&
                !TermuxConstants.TERMUX_FILES_DIR_PATH.equals(activity.getFilesDir().getAbsolutePath().replaceAll("^/data/user/0/", "/data/data/"))) {
                bootstrapErrorMessage += "\n\n" + activity.getString(R.string.bootstrap_error_installed_on_portable_sd,
                    MarkdownUtils.getMarkdownCodeForString(TERMUX_PREFIX_DIR_PATH, false));
            }

            Logger.logError(LOG_TAG, bootstrapErrorMessage);
            sendBootstrapCrashReportNotification(activity, bootstrapErrorMessage);
            MessageDialogUtils.showMessage(activity,
                activity.getString(R.string.bootstrap_error_title),
                bootstrapErrorMessage, null);
            return;
        }

        // If prefix directory exists, even if its a symlink to a valid directory and symlink is not broken/dangling
        if (FileUtils.directoryFileExists(TERMUX_PREFIX_DIR_PATH, true)) {
            if (TermuxFileUtils.isTermuxPrefixDirectoryEmpty()) {
                Logger.logInfo(LOG_TAG, "The termux prefix directory \"" + TERMUX_PREFIX_DIR_PATH + "\" exists but is empty or only contains specific unimportant files.");
            } else {
                whenDone.run();
                return;
            }
        } else if (FileUtils.fileExists(TERMUX_PREFIX_DIR_PATH, false)) {
            Logger.logInfo(LOG_TAG, "The termux prefix directory \"" + TERMUX_PREFIX_DIR_PATH + "\" does not exist but another file exists at its destination.");
        }

        final ProgressDialog progress = ProgressDialog.show(activity, null, activity.getString(R.string.bootstrap_installer_body), true, false);
        new Thread() {
            @Override
            public void run() {
                try {
                    Logger.logInfo(LOG_TAG, "Installing " + TermuxConstants.TERMUX_APP_NAME + " bootstrap packages.");

                    Error error;

                    // Delete prefix staging directory or any file at its destination
                    error = FileUtils.deleteFile("termux prefix staging directory", TERMUX_STAGING_PREFIX_DIR_PATH, true);
                    if (error != null) {
                        showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error));
                        return;
                    }

                    // Delete prefix directory or any file at its destination
                    error = FileUtils.deleteFile("termux prefix directory", TERMUX_PREFIX_DIR_PATH, true);
                    if (error != null) {
                        showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error));
                        return;
                    }

                    // Create prefix staging directory if it does not already exist and set required permissions
                    error = TermuxFileUtils.isTermuxPrefixStagingDirectoryAccessible(true, true);
                    if (error != null) {
                        showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error));
                        return;
                    }

                    // Create prefix directory if it does not already exist and set required permissions
                    error = TermuxFileUtils.isTermuxPrefixDirectoryAccessible(true, true);
                    if (error != null) {
                        showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error));
                        return;
                    }

                    Logger.logInfo(LOG_TAG, "Extracting bootstrap zip to prefix staging directory \"" + TERMUX_STAGING_PREFIX_DIR_PATH + "\".");

                    final byte[] buffer = new byte[8096];
                    final List<Pair<String, String>> symlinks = new ArrayList<>(50);

                    final byte[] zipBytes = loadZipBytes();
                    try (ZipInputStream zipInput = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
                        ZipEntry zipEntry;
                        while ((zipEntry = zipInput.getNextEntry()) != null) {
                            if (zipEntry.getName().equals("SYMLINKS.txt")) {
                                BufferedReader symlinksReader = new BufferedReader(new InputStreamReader(zipInput));
                                String line;
                                while ((line = symlinksReader.readLine()) != null) {
                                    String[] parts = line.split("←");
                                    if (parts.length != 2)
                                        throw new RuntimeException("Malformed symlink line: " + line);
                                    String oldPath = parts[0];
                                    // Rewrite hardcoded bootstrap prefix paths for renamed app package IDs.
                                    String termuxPrefix = "/data/data/com.termux/files/usr";
                                    if (oldPath.startsWith(termuxPrefix)) {
                                        oldPath = TERMUX_PREFIX_DIR_PATH + oldPath.substring(termuxPrefix.length());
                                    }
                                    String newPath = TERMUX_STAGING_PREFIX_DIR_PATH + "/" + parts[1];
                                    symlinks.add(Pair.create(oldPath, newPath));

                                    error = ensureDirectoryExists(new File(newPath).getParentFile());
                                    if (error != null) {
                                        showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error));
                                        return;
                                    }
                                }
                            } else {
                                String zipEntryName = zipEntry.getName();
                                File targetFile = new File(TERMUX_STAGING_PREFIX_DIR_PATH, zipEntryName);
                                boolean isDirectory = zipEntry.isDirectory();

                                error = ensureDirectoryExists(isDirectory ? targetFile : targetFile.getParentFile());
                                if (error != null) {
                                    showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error));
                                    return;
                                }

                                if (!isDirectory) {
                                    try (FileOutputStream outStream = new FileOutputStream(targetFile)) {
                                        int readBytes;
                                        while ((readBytes = zipInput.read(buffer)) != -1)
                                            outStream.write(buffer, 0, readBytes);
                                    }
                                    if (zipEntryName.startsWith("bin/") || zipEntryName.startsWith("libexec") ||
                                        zipEntryName.startsWith("lib/apt/apt-helper") || zipEntryName.startsWith("lib/apt/methods")) {
                                        //noinspection OctalInteger
                                        Os.chmod(targetFile.getAbsolutePath(), 0700);
                                    }
                                }
                            }
                        }
                    }

                    // Rewrite Termux's hardcoded package path before any script or symlink runs.
                    patchBootstrapScriptPaths();

                    // Write apt/dpkg overrides using the final SLY prefix path.
                    writeSlyAptConfig();

                    // Explicitly set executable bits before anything under $PREFIX is executed.
                    ensureBootstrapExecutablePermissions();

                    if (symlinks.isEmpty())
                        throw new RuntimeException("No SYMLINKS.txt encountered");
                    int symlinksCreated = 0;
                    int symlinksFailed = 0;
                    for (Pair<String, String> symlink : symlinks) {
                        try {
                            Os.symlink(symlink.first, symlink.second);
                            Os.lstat(symlink.second); // confirms the symlink entry itself exists
                            symlinksCreated++;
                        } catch (Exception e) {
                            symlinksFailed++;
                            Logger.logError(LOG_TAG, "Failed to create symlink " + symlink.second + " -> " + symlink.first + ": " + e.getMessage());
                        }
                    }
                    Logger.logInfo(LOG_TAG, "Bootstrap symlinks: " + symlinksCreated + " created, " + symlinksFailed + " failed.");
                    if (symlinksFailed > 0)
                        throw new RuntimeException(symlinksFailed + " bootstrap symlinks could not be created. Check logcat for details.");

                    Logger.logInfo(LOG_TAG, "Moving termux prefix staging to prefix directory.");

                    if (!TERMUX_STAGING_PREFIX_DIR.renameTo(TERMUX_PREFIX_DIR)) {
                        throw new RuntimeException("Moving termux prefix staging to prefix directory failed");
                    }

                    // Symlink targets now resolve; verify and fix $PREFIX/lib before bash runs.
                    ensureInstalledLibraryPermissions();
                    verifyPatchedBootstrapScripts();
                    warnOnRemainingPostinstPaths();

                    Logger.logInfo(LOG_TAG, "Bootstrap packages installed successfully.");

                    // Recreate env file since termux prefix was wiped earlier
                    TermuxShellEnvironment.writeEnvironmentToFile(activity);

                    activity.runOnUiThread(whenDone);

                } catch (final Exception e) {
                    showBootstrapErrorDialog(activity, whenDone, Logger.getStackTracesMarkdownString(null, Logger.getStackTracesStringArray(e)));

                } finally {
                    activity.runOnUiThread(() -> {
                        try {
                            progress.dismiss();
                        } catch (RuntimeException e) {
                            // Activity already dismissed - ignore.
                        }
                    });
                }
            }
        }.start();
    }

    /** Write an apt config that points compiled apt/dpkg binaries at SLY's prefix. */
    private static void writeSlyAptConfig() throws IOException {
        File dir = new File(TERMUX_STAGING_PREFIX_DIR_PATH, "etc/apt");
        if (!dir.isDirectory() && !dir.mkdirs())
            throw new IOException("Cannot create SLY apt config directory " + dir.getAbsolutePath());
        File config = new File(dir, "sly-apt.conf");
        try (FileOutputStream out = new FileOutputStream(config)) {
            out.write(buildSlyAptConfig(TERMUX_PREFIX_DIR_PATH).getBytes(StandardCharsets.UTF_8));
        }
        Logger.logInfo(LOG_TAG, "Wrote SLY apt config to " + config.getAbsolutePath());
    }

    private static String buildSlyAptConfig(String prefix) {
        return "Dir::State \"" + prefix + "/var/lib/apt\";\n" +
            "Dir::Cache \"" + prefix + "/var/cache/apt\";\n" +
            "Dir::Etc \"" + prefix + "/etc/apt\";\n" +
            "Dir::Etc::sourcelist \"" + prefix + "/etc/apt/sources.list\";\n" +
            "Dir::Etc::sourceparts \"" + prefix + "/etc/apt/sources.list.d\";\n" +
            "Dir::Bin::dpkg \"" + prefix + "/bin/dpkg\";\n" +
            "DPkg::Options { \"--admindir=" + prefix + "/var/lib/dpkg\"; \"--instdir=/\"; };\n";
    }

    private static final String HARDCODED_TERMUX_DATA_PATH = "/data/data/com.termux";
    private static final String SLY_DATA_PATH = "/data/data/com.sneezerray.sly";

    /** Rewrite /data/data/com.termux in extracted text scripts before anything is executed. */
    private static void patchBootstrapScriptPaths() {
        int patched = 0;
        int scanned = 0;
        String[] dirs = {"bin", "etc", "libexec", "share", "var/lib/dpkg/info"};
        for (String dir : dirs) {
            int[] counts = patchTermuxPathTree(new File(TERMUX_STAGING_PREFIX_DIR_PATH, dir));
            patched += counts[0];
            scanned += counts[1];
        }
        Logger.logInfo(LOG_TAG, "Rewrote hardcoded com.termux paths in " + patched +
            " bootstrap text files (scanned " + scanned + ").");
    }

    private static int[] patchTermuxPathTree(File dir) {
        int patched = 0;
        int scanned = 0;
        if (dir == null || !dir.isDirectory()) return new int[]{patched, scanned};
        File[] entries = dir.listFiles();
        if (entries == null) return new int[]{patched, scanned};
        for (File file : entries) {
            if (file.isDirectory()) {
                int[] nested = patchTermuxPathTree(file);
                patched += nested[0];
                scanned += nested[1];
            } else if (isPatchableTextFile(file)) {
                scanned++;
                if (replaceTermuxPathInFile(file)) patched++;
            }
        }
        return new int[]{patched, scanned};
    }

    /** Skip ELF binaries and any other files containing NUL bytes. */
    private static boolean isPatchableTextFile(File file) {
        if (file == null || !file.isFile() || file.length() > 2000000L) return false;
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] head = new byte[512];
            int count = in.read(head);
            if (count <= 0) return false;
            if (count >= 4 && head[0] == 0x7f && head[1] == 'E' && head[2] == 'L' && head[3] == 'F') return false;
            for (int i = 0; i < count; i++) if (head[i] == 0) return false;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean replaceTermuxPathInFile(File file) {
        try {
            String original = readTextFile(file);
            if (!original.contains(HARDCODED_TERMUX_DATA_PATH)) return false;
            String patched = original.replace(HARDCODED_TERMUX_DATA_PATH, SLY_DATA_PATH);
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(patched.getBytes(StandardCharsets.UTF_8));
            }
            return true;
        } catch (Exception e) {
            Logger.logError(LOG_TAG, "Failed to rewrite paths in " + file.getAbsolutePath() + ": " + e.getMessage());
            return false;
        }
    }

    private static String readTextFile(File file) throws Exception {
        try (FileInputStream in = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            return out.toString("UTF-8");
        }
    }

    /** Fail fast if a known bootstrap script still points at the upstream Termux data path. */
    private static void verifyPatchedBootstrapScripts() {
        String[] known = {"bin/pkg", "bin/apt", "etc/apt/sources.list"};
        for (String relative : known) {
            File file = new File(TERMUX_PREFIX_DIR_PATH, relative);
            if (file.exists() && isPatchableTextFile(file) && containsHardcodedPath(file))
                throw new RuntimeException("Bootstrap script still points at " + HARDCODED_TERMUX_DATA_PATH + ": " + relative);
        }
        File bin = new File(TERMUX_PREFIX_DIR_PATH, "bin");
        File[] scripts = bin.listFiles((dir, name) -> name.startsWith("termux-"));
        if (scripts != null) {
            for (File file : scripts) {
                if (file.isFile() && isPatchableTextFile(file) && containsHardcodedPath(file))
                    throw new RuntimeException("Bootstrap script still points at " + HARDCODED_TERMUX_DATA_PATH + ": " + file.getName());
            }
        }
    }

    private static boolean containsHardcodedPath(File file) {
        try { return readTextFile(file).contains(HARDCODED_TERMUX_DATA_PATH); }
        catch (Exception e) { return false; }
    }

    /** Log (but do not fail on) postinst scripts that still carry upstream dpkg paths. */
    private static void warnOnRemainingPostinstPaths() {
        File infoDir = new File(TERMUX_PREFIX_DIR_PATH, "var/lib/dpkg/info");
        File[] scripts = infoDir.listFiles((dir, name) -> name.endsWith(".postinst"));
        if (scripts == null) return;
        for (File script : scripts) {
            if (script.isFile() && isPatchableTextFile(script) && containsHardcodedPath(script))
                appendBootstrapWarning("dpkg postinst still references " + HARDCODED_TERMUX_DATA_PATH + ": " + script.getName());
        }
    }

    /** Append a non-fatal bootstrap warning to ~/.sly/setup.log. */
    private static void appendBootstrapWarning(String message) {
        File log = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".sly/setup.log");
        try {
            File parent = log.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            try (FileOutputStream out = new FileOutputStream(log, true)) {
                out.write(("WARN " + message + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            Logger.logWarn(LOG_TAG, "Could not write bootstrap warning to setup.log: " + e.getMessage());
        }
    }

    /** Recursively chmod $PREFIX/bin, $PREFIX/libexec and $PREFIX/lib/*.so* after extraction. */
    private static void ensureBootstrapExecutablePermissions() {
        chmodExecutableTree(new File(TERMUX_STAGING_PREFIX_DIR_PATH, "bin"), false, "usr/bin");
        chmodExecutableTree(new File(TERMUX_STAGING_PREFIX_DIR_PATH, "libexec"), true, "usr/libexec");
        int[] libs = chmodSharedLibraries(new File(TERMUX_STAGING_PREFIX_DIR_PATH, "lib"));
        Logger.logInfo(LOG_TAG, "chmod 0755/0700 on usr/lib/*.so*: " + libs[0] + " successful, " + libs[1] + " failed.");
    }

    private static void chmodExecutableTree(File dir, boolean recursive, String label) {
        if (dir == null || !dir.isDirectory()) {
            Logger.logError(LOG_TAG, "Cannot chmod " + label + ": directory missing " + (dir == null ? "" : dir.getAbsolutePath()));
            return;
        }
        File[] entries = dir.listFiles();
        if (entries == null) {
            Logger.logError(LOG_TAG, "Cannot chmod " + label + ": listFiles() returned null");
            return;
        }
        int ok = 0;
        int failed = 0;
        for (File file : entries) {
            if (file.isDirectory()) {
                if (recursive) chmodExecutableTree(file, true, label + "/" + file.getName());
                continue;
            }
            if (chmod0700(file)) ok++; else failed++;
        }
        Logger.logInfo(LOG_TAG, "chmod 0700 on " + label + "/*: " + ok + " successful, " + failed + " failed.");
    }

    private static int[] chmodSharedLibraries(File dir) {
        int ok = 0;
        int failed = 0;
        if (dir == null || !dir.isDirectory()) return new int[]{ok, failed};
        File[] entries = dir.listFiles();
        if (entries == null) return new int[]{ok, failed};
        for (File file : entries) {
            if (file.isDirectory()) {
                int[] nested = chmodSharedLibraries(file);
                ok += nested[0];
                failed += nested[1];
            } else if (file.getName().contains(".so")) {
                if (chmodLibrary(file)) ok++; else failed++;
            }
        }
        return new int[]{ok, failed};
    }

    private static boolean chmod0700(File file) {
        try {
            //noinspection OctalInteger
            Os.chmod(file.getAbsolutePath(), 0700);
            return true;
        } catch (Exception e) {
            try { return file.setExecutable(true, false); }
            catch (Exception ignored) {
                Logger.logError(LOG_TAG, "chmod 0700 failed for " + file.getAbsolutePath() + ": " + e.getMessage());
                return false;
            }
        }
    }

    /** Verify $PREFIX/lib/libandroid-support.so and fix permissions after symlinks are in place. */
    private static void ensureInstalledLibraryPermissions() {
        File libDir = new File(TERMUX_PREFIX_DIR_PATH, "lib");
        int[] libs = chmodSharedLibraries(libDir);
        Logger.logInfo(LOG_TAG, "chmod 0755/0700 on installed usr/lib/*.so*: " + libs[0] + " successful, " + libs[1] + " failed.");

        File androidSupport = new File(libDir, "libandroid-support.so");
        if (!androidSupport.exists())
            throw new RuntimeException("Bootstrap is missing " + androidSupport.getAbsolutePath());
        if (!androidSupport.canRead() || !androidSupport.canExecute()) {
            chmodLibrary(androidSupport);
            if (!androidSupport.canRead() || !androidSupport.canExecute())
                throw new RuntimeException("Bootstrap library " + androidSupport.getAbsolutePath() + " is not readable and executable");
        }
    }

    /** Prefer 0755 for shared libraries, falling back to 0700 and Java setters. */
    private static boolean chmodLibrary(File file) {
        try {
            //noinspection OctalInteger
            Os.chmod(file.getAbsolutePath(), 0755);
            return true;
        } catch (Exception e) {
            try {
                //noinspection OctalInteger
                Os.chmod(file.getAbsolutePath(), 0700);
                return true;
            } catch (Exception ignored) {}
            try {
                return file.setReadable(true, false) && file.setExecutable(true, false);
            } catch (Exception ignored) {
                Logger.logError(LOG_TAG, "chmod 0755/0700 failed for " + file.getAbsolutePath() + ": " + e.getMessage());
                return false;
            }
        }
    }

    public static void showBootstrapErrorDialog(Activity activity, Runnable whenDone, String message) {
        Logger.logErrorExtended(LOG_TAG, "Bootstrap Error:\n" + message);

        // Send a notification with the exception so that the user knows why bootstrap setup failed
        sendBootstrapCrashReportNotification(activity, message);

        activity.runOnUiThread(() -> {
            try {
                new AlertDialog.Builder(activity).setTitle(R.string.bootstrap_error_title).setMessage(R.string.bootstrap_error_body)
                    .setNegativeButton(R.string.bootstrap_error_abort, (dialog, which) -> {
                        dialog.dismiss();
                        activity.finish();
                    })
                    .setPositiveButton(R.string.bootstrap_error_try_again, (dialog, which) -> {
                        dialog.dismiss();
                        FileUtils.deleteFile("termux prefix directory", TERMUX_PREFIX_DIR_PATH, true);
                        TermuxInstaller.setupBootstrapIfNeeded(activity, whenDone);
                    }).show();
            } catch (WindowManager.BadTokenException e1) {
                // Activity already dismissed - ignore.
            }
        });
    }

    private static void sendBootstrapCrashReportNotification(Activity activity, String message) {
        final String title = TermuxConstants.TERMUX_APP_NAME + " Bootstrap Error";

        // Add info of all install Termux plugin apps as well since their target sdk or installation
        // on external/portable sd card can affect Termux app files directory access or exec.
        TermuxCrashUtils.sendCrashReportNotification(activity, LOG_TAG,
            title, null, "## " + title + "\n\n" + message + "\n\n" +
                TermuxUtils.getTermuxDebugMarkdownString(activity),
            true, false, TermuxUtils.AppInfoMode.TERMUX_AND_PLUGIN_PACKAGES, true);
    }

    static void setupStorageSymlinks(final Context context) {
        final String LOG_TAG = "termux-storage";
        final String title = TermuxConstants.TERMUX_APP_NAME + " Setup Storage Error";

        Logger.logInfo(LOG_TAG, "Setting up storage symlinks.");

        new Thread() {
            public void run() {
                try {
                    Error error;
                    File storageDir = TermuxConstants.TERMUX_STORAGE_HOME_DIR;

                    error = FileUtils.clearDirectory("~/storage", storageDir.getAbsolutePath());
                    if (error != null) {
                        Logger.logErrorAndShowToast(context, LOG_TAG, error.getMessage());
                        Logger.logErrorExtended(LOG_TAG, "Setup Storage Error\n" + error.toString());
                        TermuxCrashUtils.sendCrashReportNotification(context, LOG_TAG, title, null,
                            "## " + title + "\n\n" + Error.getErrorMarkdownString(error),
                            true, false, TermuxUtils.AppInfoMode.TERMUX_PACKAGE, true);
                        return;
                    }

                    Logger.logInfo(LOG_TAG, "Setting up storage symlinks at ~/storage/shared, ~/storage/downloads, ~/storage/dcim, ~/storage/pictures, ~/storage/music and ~/storage/movies for directories in \"" + Environment.getExternalStorageDirectory().getAbsolutePath() + "\".");

                    // Get primary storage root "/storage/emulated/0" symlink
                    File sharedDir = Environment.getExternalStorageDirectory();
                    Os.symlink(sharedDir.getAbsolutePath(), new File(storageDir, "shared").getAbsolutePath());

                    File documentsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS);
                    Os.symlink(documentsDir.getAbsolutePath(), new File(storageDir, "documents").getAbsolutePath());

                    File downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                    Os.symlink(downloadsDir.getAbsolutePath(), new File(storageDir, "downloads").getAbsolutePath());

                    File dcimDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM);
                    Os.symlink(dcimDir.getAbsolutePath(), new File(storageDir, "dcim").getAbsolutePath());

                    File picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
                    Os.symlink(picturesDir.getAbsolutePath(), new File(storageDir, "pictures").getAbsolutePath());

                    File musicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC);
                    Os.symlink(musicDir.getAbsolutePath(), new File(storageDir, "music").getAbsolutePath());

                    File moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES);
                    Os.symlink(moviesDir.getAbsolutePath(), new File(storageDir, "movies").getAbsolutePath());

                    File podcastsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PODCASTS);
                    Os.symlink(podcastsDir.getAbsolutePath(), new File(storageDir, "podcasts").getAbsolutePath());

                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        File audiobooksDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_AUDIOBOOKS);
                        Os.symlink(audiobooksDir.getAbsolutePath(), new File(storageDir, "audiobooks").getAbsolutePath());
                    }

                    // Dir 0 should ideally be for primary storage
                    // https://cs.android.com/android/platform/superproject/+/android-12.0.0_r32:frameworks/base/core/java/android/app/ContextImpl.java;l=818
                    // https://cs.android.com/android/platform/superproject/+/android-12.0.0_r32:frameworks/base/core/java/android/os/Environment.java;l=219
                    // https://cs.android.com/android/platform/superproject/+/android-12.0.0_r32:frameworks/base/core/java/android/os/Environment.java;l=181
                    // https://cs.android.com/android/platform/superproject/+/android-12.0.0_r32:frameworks/base/services/core/java/com/android/server/StorageManagerService.java;l=3796
                    // https://cs.android.com/android/platform/superproject/+/android-7.0.0_r36:frameworks/base/services/core/java/com/android/server/MountService.java;l=3053

                    // Create "Android/data/com.termux" symlinks
                    File[] dirs = context.getExternalFilesDirs(null);
                    if (dirs != null && dirs.length > 0) {
                        for (int i = 0; i < dirs.length; i++) {
                            File dir = dirs[i];
                            if (dir == null) continue;
                            String symlinkName = "external-" + i;
                            Logger.logInfo(LOG_TAG, "Setting up storage symlinks at ~/storage/" + symlinkName + " for \"" + dir.getAbsolutePath() + "\".");
                            Os.symlink(dir.getAbsolutePath(), new File(storageDir, symlinkName).getAbsolutePath());
                        }
                    }

                    // Create "Android/media/com.termux" symlinks
                    dirs = context.getExternalMediaDirs();
                    if (dirs != null && dirs.length > 0) {
                        for (int i = 0; i < dirs.length; i++) {
                            File dir = dirs[i];
                            if (dir == null) continue;
                            String symlinkName = "media-" + i;
                            Logger.logInfo(LOG_TAG, "Setting up storage symlinks at ~/storage/" + symlinkName + " for \"" + dir.getAbsolutePath() + "\".");
                            Os.symlink(dir.getAbsolutePath(), new File(storageDir, symlinkName).getAbsolutePath());
                        }
                    }

                    Logger.logInfo(LOG_TAG, "Storage symlinks created successfully.");
                } catch (Exception e) {
                    Logger.logErrorAndShowToast(context, LOG_TAG, e.getMessage());
                    Logger.logStackTraceWithMessage(LOG_TAG, "Setup Storage Error: Error setting up link", e);
                    TermuxCrashUtils.sendCrashReportNotification(context, LOG_TAG, title, null,
                        "## " + title + "\n\n" + Logger.getStackTracesMarkdownString(null, Logger.getStackTracesStringArray(e)),
                        true, false, TermuxUtils.AppInfoMode.TERMUX_PACKAGE, true);
                }
            }
        }.start();
    }

    private static Error ensureDirectoryExists(File directory) {
        return FileUtils.createDirectoryFile(directory.getAbsolutePath());
    }

    public static byte[] loadZipBytes() {
        // Only load the shared library when necessary to save memory usage.
        System.loadLibrary("termux-bootstrap");
        return getZip();
    }

    public static native byte[] getZip();

}
