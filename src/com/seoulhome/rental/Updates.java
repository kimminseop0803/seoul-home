package com.seoulhome.rental;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Updates {
    interface Work<T> { T execute() throws Exception; }
    private static final long APK_LIMIT = 40L * 1024 * 1024;
    private static final ExecutorService NETWORK = Executors.newSingleThreadExecutor();
    static final String APK_NAME = "SeoulHome.apk";

    static final class Release {
        final String version, notes, address, digest;
        Release(String version, String notes, String address, String digest) {
            this.version = version; this.notes = notes; this.address = address; this.digest = digest;
        }
    }

    static <T> CompletableFuture<T> run(Work<T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try { return work.execute(); }
            catch (Exception error) { throw new java.util.concurrent.CompletionException(error); }
        }, NETWORK);
    }

    static CompletableFuture<Void> background(Context context) {
        Context app = context.getApplicationContext();
        return run(() -> {
            SharedPreferences prefs = Store.preferences(app);
            String repo = prefs.getString("releaseRepo", "");
            if (repo.isEmpty() || System.currentTimeMillis() - prefs.getLong("lastReleaseCheck", 0) < 6 * 60 * 60_000L) return null;
            try {
                Release found = latest(app, repo);
                if (!repo.equals(prefs.getString("releaseRepo", ""))) return null;
                prefs.edit().putLong("lastReleaseCheck", System.currentTimeMillis()).apply();
                if (found != null && !found.version.equals(prefs.getString("announcedVersion", "")) &&
                    app.getSystemService(android.app.NotificationManager.class).areNotificationsEnabled()) {
                    MonitorService.update(app, found.version);
                    prefs.edit().putString("announcedVersion", found.version).apply();
                }
            } catch (Exception ignored) { /* A temporary GitHub issue does not block the housing feed. */ }
            return null;
        });
    }

    static String repo(String input) {
        String clean = input.trim().replaceFirst("^https://github\\.com/", "").replaceFirst("/+$", "");
        if (!clean.matches("[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9_.-]{1,100}") ||
            clean.endsWith("/.") || clean.endsWith("/..")) return "";
        return clean;
    }

    static String current(Context context) throws Exception {
        return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
    }

    static Release latest(Context context, String repo) throws Exception {
        if (!repo.equals(repo(repo))) throw new IllegalArgumentException("GitHub 저장소 주소를 확인하세요.");
        HttpURLConnection response = connect("https://api.github.com/repos/" + repo + "/releases/latest", false);
        JSONObject json;
        try {
            int code = response.getResponseCode();
            if (code == 404) throw new IllegalStateException("공개 저장소와 정식 Release가 있는지 확인하세요.");
            if (code != 200) throw new IllegalStateException("GitHub 응답 " + code);
            try (InputStream in = response.getInputStream()) {
                json = new JSONObject(new String(readBytes(in, 1_500_000), StandardCharsets.UTF_8));
            }
        } finally { response.disconnect(); }
        return parse(json, repo, current(context));
    }

    static Release parse(JSONObject json, String repo, String installed) throws Exception {
        String tag = json.optString("tag_name");
        if (!tag.matches("v\\d{1,6}\\.\\d{1,6}\\.\\d{1,6}")) throw new IllegalStateException("Release 태그는 v1.0.0 형식이어야 합니다.");
        String version = tag.substring(1);
        if (compare(version, installed) <= 0) return null;
        JSONArray assets = json.getJSONArray("assets");
        String expected = "https://github.com/" + repo + "/releases/download/" + tag + "/" + APK_NAME;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            if (!APK_NAME.equals(asset.optString("name"))) continue;
            String address = asset.getString("browser_download_url");
            if (!address.equalsIgnoreCase(expected) || asset.optLong("size") < 1 || asset.optLong("size") > APK_LIMIT) continue;
            String digest = asset.optString("digest");
            if (!digest.isEmpty() && !digest.matches("sha256:[A-Fa-f0-9]{64}")) throw new IllegalStateException("APK 검증 정보를 읽을 수 없습니다.");
            return new Release(version, json.optString("body"), address, digest);
        }
        throw new IllegalStateException("Release에 " + APK_NAME + " 파일이 필요합니다.");
    }

    private static int compare(String a, String b) {
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");
        for (int i = 0; i < 3; i++) {
            int result = Integer.compare(i < x.length ? Integer.parseInt(x[i]) : 0, i < y.length ? Integer.parseInt(y[i]) : 0);
            if (result != 0) return result;
        }
        return 0;
    }

    private static HttpURLConnection connect(String address, boolean apk) throws Exception {
        URL url = new URL(address);
        String host = url.getHost().toLowerCase(java.util.Locale.ROOT);
        if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null ||
            !(apk ? "github.com".equals(host) || "release-assets.githubusercontent.com".equals(host) ||
                "objects.githubusercontent.com".equals(host) : "api.github.com".equals(host))) throw new SecurityException("배포 주소 확인 필요");
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", "SeoulHomeAndroid");
        if (!apk) conn.setRequestProperty("Accept", "application/vnd.github+json");
        return conn;
    }

    static File file(Context context) {
        return new File(context.getCacheDir(), APK_NAME);
    }

    static File download(Context context, Release release) throws Exception {
        File tmp = new File(context.getCacheDir(), "SeoulHome.download");
        String address = release.address;
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try {
            boolean success = false;
            for (int i = 0; i < 5 && !success; i++) {
                HttpURLConnection conn = connect(address, true);
                try {
                    int status = conn.getResponseCode();
                    if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                        address = new URL(new URL(address), conn.getHeaderField("Location")).toString();
                        continue;
                    }
                    if (status != 200) throw new IllegalStateException("APK 다운로드 응답 " + status);
                    try (InputStream input = conn.getInputStream(); FileOutputStream output = new FileOutputStream(tmp)) {
                        byte[] buffer = new byte[16384];
                        long size = 0;
                        for (int count; (count = input.read(buffer)) != -1;) {
                            size += count;
                            if (size > APK_LIMIT) throw new IllegalStateException("APK 크기를 확인하세요.");
                            output.write(buffer, 0, count);
                            hash.update(buffer, 0, count);
                        }
                    }
                    success = true;
                } finally { conn.disconnect(); }
            }
            if (!success) throw new IllegalStateException("APK 다운로드 주소를 확인하세요.");
            if (!release.digest.isEmpty()) {
                StringBuilder actual = new StringBuilder("sha256:");
                for (byte b : hash.digest()) actual.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
                if (!release.digest.equalsIgnoreCase(actual.toString())) throw new SecurityException("APK 해시가 일치하지 않습니다.");
            }
            verify(context, tmp, release.version);
            File dest = file(context);
            if (!tmp.renameTo(dest)) throw new IllegalStateException("APK 저장 실패");
            return dest;
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }

    @SuppressWarnings("deprecation")
    private static void verify(Context context, File apk, String version) throws Exception {
        PackageManager pm = context.getPackageManager();
        int flag = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo current = pm.getPackageInfo(context.getPackageName(), flag);
        PackageInfo candidate = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flag);
        if (candidate == null || !current.packageName.equals(candidate.packageName) || !version.equals(candidate.versionName))
            throw new SecurityException("설치된 서울집과 APK 패키지 또는 버전이 다릅니다.");
        long installed = Build.VERSION.SDK_INT >= 28 ? current.getLongVersionCode() : current.versionCode;
        long next = Build.VERSION.SDK_INT >= 28 ? candidate.getLongVersionCode() : candidate.versionCode;
        Signature[] old = Build.VERSION.SDK_INT >= 28 ? current.signingInfo.getApkContentsSigners() : current.signatures;
        Signature[] incoming = Build.VERSION.SDK_INT >= 28 ? candidate.signingInfo.getApkContentsSigners() : candidate.signatures;
        if (next <= installed || old == null || incoming == null || !Arrays.equals(old, incoming))
            throw new SecurityException("APK 서명 또는 버전 코드가 일치하지 않습니다.");
    }

    static byte[] readBytes(InputStream input, int max) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] block = new byte[8192];
        for (int count; (count = input.read(block)) != -1;) {
            if (bytes.size() + count > max) throw new IllegalStateException("응답 크기 초과");
            bytes.write(block, 0, count);
        }
        return bytes.toByteArray();
    }
}
