package com.seoulhome.rental;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Store {
    private static final ExecutorService NETWORK = Executors.newSingleThreadExecutor();
    private static CompletableFuture<JSONObject> pending;

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("seoulhome", Context.MODE_PRIVATE);
    }

    static JSONObject read(Context context) {
        try { return new JSONObject(new String(file(context).readFully(), StandardCharsets.UTF_8)); }
        catch (Exception error) {
            try (InputStream in = context.getAssets().open("notices.json")) {
                return new JSONObject(new String(Updates.readBytes(in, 2_000_000), StandardCharsets.UTF_8));
            } catch (Exception ignored) { return new JSONObject(); }
        }
    }

    static synchronized CompletableFuture<JSONObject> refresh(Context context) {
        if (pending != null && !pending.isDone()) return pending;
        Context app = context.getApplicationContext();
        pending = CompletableFuture.supplyAsync(() -> {
            JSONObject previous = read(app);
            try {
                JSONObject next = Collector.collect(previous);
                AtomicFile file = file(app);
                FileOutputStream stream = file.startWrite();
                try {
                    stream.write(next.toString().getBytes(StandardCharsets.UTF_8));
                    file.finishWrite(stream);
                } catch (Exception error) {
                    file.failWrite(stream);
                    throw error;
                }
                newNotices(app, previous, next);
                return next;
            } catch (Exception error) { throw new java.util.concurrent.CompletionException(error); }
        }, NETWORK);
        return pending;
    }

    private static AtomicFile file(Context context) {
        return new AtomicFile(new File(context.getFilesDir(), "notices.json"));
    }

    private static void newNotices(Context context, JSONObject previous, JSONObject next) {
        SharedPreferences prefs = preferences(context);
        if (!prefs.getBoolean("noticesOn", false)) return;
        Set<String> old = new HashSet<>();
        for (Notice n : Notice.list(previous)) old.add(n.id);
        JSONObject sources = previous.optJSONObject("sources");
        LocalDateTime now = LocalDateTime.now(Notice.KOREA);
        List<Notice> arrivals = new ArrayList<>();
        for (Notice n : Notice.list(next)) {
            JSONObject past = sources == null ? null : sources.optJSONObject(n.agency);
            if (past == null || past.optString("lastSuccess").isEmpty() || old.contains(n.id) ||
                "접수 마감".equals(n.timing(now).status) || !matches(prefs, n)) continue;
            arrivals.add(n);
        }
        if (!arrivals.isEmpty()) MonitorService.notice(context, arrivals);
    }

    static boolean matches(SharedPreferences prefs, Notice n) {
        String audience = prefs.getString("audience", "청년 중심");
        String agency = prefs.getString("agency", "LH · SH");
        String type = prefs.getString("type", "전체 유형");
        return ("모든 대상".equals(audience) || n.hasGroup("청년 명시".equals(audience) ? "청년" : audience) ||
            "청년 중심".equals(audience) && (n.hasGroup("청년") || n.hasGroup("대상 확인"))) &&
            ("LH · SH".equals(agency) || agency.equals(n.agency)) &&
            ("전체 유형".equals(type) || type.equals(n.type)) && (!prefs.getBoolean("onlyPrice", false) || !n.price().isEmpty());
    }

    static List<Notice> favorites(Context context, List<Notice> live) {
        List<Notice> result = new ArrayList<>();
        try {
            JSONArray rows = new JSONArray(preferences(context).getString("favorites", "[]"));
            for (int i = 0; i < rows.length(); i++) {
                Notice saved = new Notice(rows.getJSONObject(i));
                Notice current = null;
                for (Notice n : live) if (n.id.equals(saved.id)) { current = n; break; }
                result.add(current == null ? saved : current);
            }
        } catch (Exception ignored) { /* No bookmarks available. */ }
        return result;
    }

    static boolean toggle(Context context, Notice notice, List<Notice> live) {
        List<Notice> favorites = favorites(context, live);
        boolean removed = favorites.removeIf(n -> n.id.equals(notice.id));
        if (!removed) favorites.add(0, notice);
        JSONArray stored = new JSONArray();
        for (Notice n : favorites) stored.put(n.raw);
        preferences(context).edit().putString("favorites", stored.toString()).apply();
        return !removed;
    }
}
