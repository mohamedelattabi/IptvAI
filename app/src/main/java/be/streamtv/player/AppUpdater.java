package be.streamtv.player;

import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Sideload updater for the public STREAM TV GitHub releases. No background installs. */
final class AppUpdater {
    private static final String RELEASE_API =
            "https://api.github.com/repos/mohamedelattabi/IptvAI/releases/latest";
    private static final String ASSET_PATH = "/mohamedelattabi/iptvai/releases/download/";
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final long MAX_APK = 256L * 1024L * 1024L;
    private static final int BUFFER = 64 * 1024;

    private final MainActivity host;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private boolean resumed, closed, checking, waitingSettings, returningInstaller;
    private int session;
    private AlertDialog popup;
    private Release permissionRelease;
    private DownloadJob job;

    AppUpdater(MainActivity host, SharedPreferences prefs) {
        this.host = host;
        this.prefs = prefs;
    }

    private static final class Release {
        final String version, url, digest;
        final long size;
        Release(String version, String url, String digest, long size) {
            this.version = version; this.url = url; this.digest = digest; this.size = size;
        }
    }

    private static final class DownloadJob {
        final Release release;
        final int session;
        volatile boolean cancelled;
        ProgressDialog progress;
        DownloadJob(Release release, int session) {
            this.release = release; this.session = session;
        }
    }

    void onResume() {
        if (closed) return;
        resumed = true;
        session++;
        if (waitingSettings) {
            waitingSettings = false;
            Release requested = permissionRelease;
            permissionRelease = null;
            if (canInstall()) {
                if (requested != null) download(requested);
                else showMessage("Toestemming ingesteld",
                        "STREAM TV kan voortaan updates aanbieden. Android vraagt indien nodig om installatiebevestiging.");
            } else if (requested != null) {
                showMessage("Installatie niet toegestaan",
                        "Geef STREAM TV toestemming in de Android-instellingen of installeer de APK handmatig.");
            }
            return;
        }
        if (returningInstaller) {
            returningInstaller = false;
            return;
        }
        // Never interrupt a film, episode, live channel, or active TV preview.
        if (!canShow() || host.previewPlayer != null) return;
        if (Build.VERSION.SDK_INT >= 26 && !canInstall()
                && !prefs.getBoolean("update_permission_explained", false)) {
            showPermission(null);
            return;
        }
        check(false);
    }

    void onPause() {
        resumed = false;
        session++;
        checking = false;
        // Don't continue an install flow if the user leaves for another activity.
        if (job != null) job.cancelled = true;
    }

    void close() {
        closed = true;
        resumed = false;
        if (job != null) job.cancelled = true;
        if (job != null && job.progress != null) job.progress.dismiss();
        if (popup != null) popup.dismiss();
        worker.shutdownNow();
        ui.removeCallbacksAndMessages(null);
    }

    void checkManually() {
        if (host.playing || closed) return;
        // The user explicitly chose the update menu; stop any background TV preview.
        host.stopPreview();
        check(true);
    }

    void configurePermission() {
        if (!canShow()) return;
        if (canInstall()) {
            showMessage("Update-instellingen", "Toestemming voor app-updates is ingeschakeld.");
        } else {
            showPermission(null);
        }
    }

    private boolean canShow() {
        return resumed && !closed && !host.isFinishing() && !host.isDestroyed() && !host.playing;
    }

    private boolean canInstall() {
        if (Build.VERSION.SDK_INT < 26) return true; // Older Android checks global setting at install.
        try {
            return host.getPackageManager().canRequestPackageInstalls();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void display(AlertDialog dialog) {
        if (!canShow()) return;
        if (popup != null && popup.isShowing()) popup.dismiss();
        popup = dialog;
        dialog.setOnDismissListener(d -> { if (popup == dialog) popup = null; });
        dialog.show();
    }

    private void showMessage(String title, String text) {
        if (!canShow()) return;
        display(new AlertDialog.Builder(host)
                .setTitle(title).setMessage(text)
                .setPositiveButton("OK", null).create());
    }

    private void showPermission(Release release) {
        if (!canShow()) return;
        prefs.edit().putBoolean("update_permission_explained", true).apply();
        display(new AlertDialog.Builder(host)
                .setTitle(release == null ? "Toekomstige updates instellen" : "Toestemming voor update")
                .setMessage("Geef STREAM TV toestemming om APK-updates te installeren. "
                        + "Je kiest zelf 'Toestaan vanuit deze bron' in de Android-instellingen. "
                        + "Je kunt deze toestemming op elk moment terug uitschakelen.")
                .setPositiveButton("Instellingen openen", (d, w) -> openPermissionSettings(release))
                .setNegativeButton("Later", null).create());
    }

    private void openPermissionSettings(Release release) {
        if (!canShow()) return;
        if (canInstall()) {
            if (release != null) download(release);
            return;
        }
        permissionRelease = release;
        waitingSettings = true;
        try {
            host.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + host.getPackageName())));
        } catch (ActivityNotFoundException | SecurityException e) {
            try {
                host.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
            } catch (ActivityNotFoundException | SecurityException ignored) {
                waitingSettings = false;
                permissionRelease = null;
                showMessage("Instellingen niet beschikbaar",
                        "Open zelf Instellingen > Apps > Onbekende apps installeren en kies STREAM TV. "
                                + "Als je toestel dit niet toestaat, is handmatige installatie nodig.");
            }
        }
    }

    private void check(boolean manual) {
        if (!canShow() || job != null) return;
        if (!manual && host.previewPlayer != null) return;
        if (checking) {
            if (manual) {
                // Supersede an automatic in-flight result; this check returns an explicit result.
                session++;
            } else return;
        }
        checking = true;
        final int request = session;
        if (manual) android.widget.Toast.makeText(host,
                "Controleren op updates…", android.widget.Toast.LENGTH_SHORT).show();
        worker.execute(() -> {
            Release newer = null;
            String error = null;
            try {
                newer = latestRelease();
            } catch (Exception e) {
                error = "Kan de GitHub-release niet controleren. Kijk je internetverbinding en release na.";
            }
            final Release result = newer;
            final String failure = error;
            ui.post(() -> {
                if (closed || request != session) return;
                checking = false;
                if (!canShow() || (!manual && host.previewPlayer != null)) return;
                if (result != null) {
                    if (!manual && popup != null && popup.isShowing()) return;
                    offer(result);
                } else if (manual) {
                    showMessage("STREAM TV v" + MainActivity.VERSION,
                            failure == null ? "Je gebruikt de nieuwste gepubliceerde versie." : failure);
                }
            });
        });
    }

    private void offer(Release release) {
        display(new AlertDialog.Builder(host)
                .setTitle("Nieuwe update beschikbaar")
                .setMessage("STREAM TV v" + release.version
                        + "\n\nJe gebruikt v" + MainActivity.VERSION
                        + ".\n\nDe app downloadt de nieuwe versie en vraagt alleen om de Android-installatie te bevestigen.")
                .setPositiveButton("Nu updaten", (d, w) -> {
                    if (canInstall()) download(release);
                    else showPermission(release);
                })
                .setNegativeButton("Later", null)
                .create());
    }

    private Release latestRelease() throws Exception {
        HttpURLConnection conn = connect(RELEASE_API, true);
        String json;
        try (InputStream input = conn.getInputStream();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = input.read(buf)) != -1) {
                if (out.size() + n > 1024 * 1024) throw new IOException("Release metadata too large");
                out.write(buf, 0, n);
            }
            json = new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
        JSONObject release = new JSONObject(json);
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null;
        String tag = release.optString("tag_name", "");
        String version = UpdateVersion.normalize(tag);
        if (version == null) throw new IOException("Release tag must be numeric");
        if (UpdateVersion.compare(version, MainActivity.VERSION) <= 0) return null;
        JSONArray assets = release.optJSONArray("assets");
        if (assets == null) throw new IOException("Missing release files");
        Release result = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null || !"uploaded".equals(asset.optString("state"))) continue;
            String name = asset.optString("name", "");
            boolean preferred = "STREAM-TV.apk".equals(name);
            if (!preferred && !name.equalsIgnoreCase("STREAM-TV-v" + version + ".apk")
                    && !name.equalsIgnoreCase("STREAM-TV-" + version + ".apk")) continue;
            String url = asset.optString("browser_download_url", "");
            URL u = new URL(url);
            // Only a release asset belonging to this exact public repository and tag.
            if (!"https".equals(u.getProtocol()) || !"github.com".equalsIgnoreCase(u.getHost())
                    || !u.getPath().toLowerCase(Locale.ROOT).startsWith(ASSET_PATH)
                    || !u.getPath().substring(ASSET_PATH.length()).equals(tag + "/" + name)) continue;
            long size = asset.optLong("size", -1);
            if (size <= 0 || size > MAX_APK) continue;
            String digest = asset.optString("digest", "");
            if (!digest.matches("sha256:[0-9a-fA-F]{64}")) digest = "";
            result = new Release(version, url, digest, size);
            if (preferred) return result;
        }
        if (result == null) throw new IOException("No compatible STREAM-TV.apk found");
        return result;
    }

    private static boolean trustedHost(URL u, boolean metadata) {
        if (!"https".equalsIgnoreCase(u.getProtocol())
                || u.getUserInfo() != null || (u.getPort() != -1 && u.getPort() != 443))
            return false;
        String h = u.getHost().toLowerCase(Locale.ROOT);
        if (metadata) return h.equals("api.github.com");
        return h.equals("github.com") || h.equals("release-assets.githubusercontent.com")
                || h.equals("objects.githubusercontent.com") || h.equals("github-releases.githubusercontent.com");
    }

    private static HttpURLConnection connect(String address, boolean metadata) throws IOException {
        URL u = new URL(address);
        for (int i = 0; i <= 5; i++) {
            if (!trustedHost(u, metadata)) throw new IOException("Untrusted update host");
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(25000);
            c.setRequestProperty("User-Agent", "STREAM-TV/" + MainActivity.VERSION);
            c.setRequestProperty("Accept", metadata ? "application/vnd.github+json" : "application/octet-stream");
            c.setRequestProperty("Accept-Encoding", "identity");
            int status;
            try {
                status = c.getResponseCode();
            } catch (IOException e) {
                c.disconnect();
                throw e;
            }
            if (status >= 300 && status < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("Empty redirect");
                u = new URL(u, loc);
                continue;
            }
            if (status != 200) {
                c.disconnect();
                throw new IOException("HTTP " + status);
            }
            return c;
        }
        throw new IOException("Too many redirects");
    }

    private void download(Release release) {
        if (!canShow() || job != null) return;
        if (!canInstall()) {
            showPermission(release);
            return;
        }
        final DownloadJob current = new DownloadJob(release, session);
        job = current;
        ProgressDialog progress = new ProgressDialog(host);
        progress.setTitle("STREAM TV v" + release.version);
        progress.setMessage("APK downloaden en controleren…");
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(100);
        progress.setCancelable(true);
        progress.setCanceledOnTouchOutside(false);
        progress.setOnCancelListener(d -> current.cancelled = true);
        progress.setButton(DialogInterface.BUTTON_NEGATIVE, "Annuleren", (d, w) -> current.cancelled = true);
        current.progress = progress;
        progress.show();

        worker.execute(() -> {
            File apk = null;
            String failure = null;
            try {
                apk = downloadFile(current);
                if (current.cancelled) throw new IOException("Cancelled");
                verifyApk(apk, release);
            } catch (Exception e) {
                if (apk != null) apk.delete();
                apk = null;
                if (!current.cancelled) failure = e instanceof SecurityException
                        ? "De APK is geweigerd: pakket, versie of digitale ondertekening komt niet overeen."
                        : "Download of controle mislukt. Probeer opnieuw.";
            }
            final File ready = apk;
            final String error = failure;
            ui.post(() -> {
                if (job == current) job = null;
                if (!closed && current.progress != null) current.progress.dismiss();
                if (closed || current.cancelled || current.session != session || !canShow()) {
                    if (ready != null) ready.delete();
                    return;
                }
                if (ready != null) launchInstaller(ready);
                else if (error != null) showMessage("Update niet geïnstalleerd", error);
            });
        });
    }

    private File downloadFile(DownloadJob current) throws Exception {
        File dir = new File(host.getCacheDir(), "updates");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("Cannot create update cache");
        File part = new File(dir, "stream-tv.part");
        File apk = new File(dir, "STREAM-TV.apk");
        if (part.exists() && !part.delete()) throw new IOException("Cannot clear cache");
        HttpURLConnection conn = connect(current.release.url, false);
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        long count = 0;
        int previous = 0;
        try {
            try (InputStream input = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[BUFFER];
                int n;
                while ((n = input.read(buf)) != -1) {
                    if (current.cancelled || Thread.currentThread().isInterrupted())
                        throw new IOException("Cancelled");
                    count += n;
                    if (count > MAX_APK || count > current.release.size)
                        throw new IOException("Unexpected file size");
                    out.write(buf, 0, n);
                    sha.update(buf, 0, n);
                    int percent = (int) (count * 100 / current.release.size);
                    if (percent > previous) {
                        previous = percent;
                        final int value = percent;
                        ui.post(() -> {
                            if (!closed && job == current && current.progress != null)
                                current.progress.setProgress(value);
                        });
                    }
                }
            }
            if (current.cancelled) throw new IOException("Cancelled");
            if (count != current.release.size) throw new IOException("Incomplete APK");
            StringBuilder hex = new StringBuilder("sha256:");
            for (byte b : sha.digest()) hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            if (!current.release.digest.isEmpty()
                    && !hex.toString().equalsIgnoreCase(current.release.digest))
                throw new SecurityException("APK checksum mismatch");
            if (apk.exists() && !apk.delete()) throw new IOException("Cannot replace old APK");
            if (!part.renameTo(apk)) throw new IOException("Cannot finish APK");
            return apk;
        } finally {
            conn.disconnect();
            if (part.exists()) part.delete();
        }
    }

    @SuppressWarnings("deprecation")
    private void verifyApk(File apk, Release release) throws Exception {
        PackageManager pm = host.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28
                ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo installed = pm.getPackageInfo(host.getPackageName(), flags);
        PackageInfo candidate = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
        if (candidate == null || !host.getPackageName().equals(candidate.packageName))
            throw new SecurityException("Wrong APK package");
        long before = Build.VERSION.SDK_INT >= 28 ? installed.getLongVersionCode() : installed.versionCode;
        long after = Build.VERSION.SDK_INT >= 28 ? candidate.getLongVersionCode() : candidate.versionCode;
        if (after <= before || UpdateVersion.normalize(candidate.versionName) == null
                || UpdateVersion.compare(candidate.versionName, release.version) != 0)
            throw new SecurityException("Wrong APK version");
        Signature[] a = Build.VERSION.SDK_INT >= 28
                ? installed.signingInfo == null ? null : installed.signingInfo.getApkContentsSigners()
                : installed.signatures;
        Signature[] b = Build.VERSION.SDK_INT >= 28
                ? candidate.signingInfo == null ? null : candidate.signingInfo.getApkContentsSigners()
                : candidate.signatures;
        if (a == null || b == null || a.length == 0 || b.length == 0)
            throw new SecurityException("Missing APK signature");
        Set<Signature> expected = new HashSet<>(Arrays.asList(a));
        Set<Signature> actual = new HashSet<>(Arrays.asList(b));
        if (!expected.equals(actual)) throw new SecurityException("Different signing certificate");
    }

    private void launchInstaller(File file) {
        if (!canShow()) return;
        try {
            Uri uri = FileProvider.getUriForFile(host, host.getPackageName() + ".updates", file);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, APK_MIME);
            intent.setClipData(ClipData.newRawUri("STREAM TV APK", uri));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            returningInstaller = true;
            host.startActivity(intent);
        } catch (RuntimeException e) {
            returningInstaller = false;
            showMessage("Installatie niet geopend",
                    "Dit toestel kan de APK niet via STREAM TV installeren. "
                            + "Controleer je Android-instellingen of installeer de APK handmatig.");
        }
    }
}
