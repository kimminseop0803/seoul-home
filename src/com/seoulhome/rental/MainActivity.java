package com.seoulhome.rental;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

public final class MainActivity extends Activity {
    private static final int PAPER = 0xfff3f7f3, WHITE = Color.WHITE, INK = 0xff19332a, SUB = 0xff4d675b;
    private static final int GREEN = 0xff185941, LINE = 0xffdce7df, MINT = 0xffe2f1e6;
    private static final int AMBER = 0xff775019, PALE_AMBER = 0xffffedd0, BLUE = 0xff295082, PALE_BLUE = 0xffe8effa;
    private static final String DEFAULT_REPO = "kimminseop0803/seoul-home";
    private static final String[] GROUPS = {"청년 중심","청년 명시","신혼·신생아","일반·기타","모든 대상"};
    private static final String[] AGENCIES = {"LH · SH","LH","SH"};
    private static final String[] STATES = {"모집 중·예정","접수 중","접수 예정","7일 내 마감","미확인","접수 마감","모든 상태"};
    private SharedPreferences prefs;
    private JSONObject state;
    private List<Notice> notices;
    private LinearLayout root, footer, page, list;
    private ScrollView scroll;
    private TextView sync, updateBanner;
    private int tab;
    private String query = "";
    private boolean refreshing, checking, downloading;
    private String refreshError = "", updateMessage = "";
    private Updates.Release update;
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!refreshing) {
                JSONObject cached = Store.read(MainActivity.this);
                if (!cached.optString("updated").equals(state.optString("updated"))) use(cached);
            }
            handler.postDelayed(this, 20_000);
        }
    };

    @Override public void onCreate(Bundle data) {
        super.onCreate(data);
        prefs = Store.preferences(this);
        if (!prefs.contains("releaseRepo")) prefs.edit().putString("releaseRepo", DEFAULT_REPO).apply();
        state = Store.read(this);
        notices = Notice.list(state);
        if (data != null) { tab = data.getInt("tab"); query = data.getString("query", ""); }
        root = column();
        root.setBackgroundColor(PAPER);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                android.graphics.Insets keyboard = insets.getInsets(android.view.WindowInsets.Type.ime());
                root.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, keyboard.bottom));
                return android.view.WindowInsets.CONSUMED;
            }
            root.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(), insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });
        setContentView(root);
        LinearLayout top = row();
        top.setGravity(Gravity.CENTER_VERTICAL);
        pad(top, 18, 7, 12, 7);
        root.addView(top);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_home);
        top.addView(icon, new LinearLayout.LayoutParams(dp(34), dp(34)));
        LinearLayout branding = column();
        pad(branding, 9, 0, 0, 0);
        top.addView(branding, new LinearLayout.LayoutParams(0, -2, 1));
        branding.addView(txt("서울집", 20, INK, true));
        sync = txt("", 11, SUB, false);
        branding.addView(sync);
        top.addView(button("↻  새로고침", false, () -> refresh(true)));
        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        page = column();
        page.setFocusableInTouchMode(true);
        pad(page, 16, 6, 16, 18);
        scroll.addView(page);
        footer = row();
        footer.setBackground(bg(WHITE, 0, LINE));
        pad(footer, 7, 3, 7, 3);
        root.addView(footer);
        render();
        MonitorService.schedule(this);
        handle(getIntent());
        refresh(false);
        checkUpdates(false);
    }
    @Override protected void onResume() { super.onResume(); handler.removeCallbacks(poll); handler.post(poll); }
    @Override protected void onPause() { handler.removeCallbacks(poll); super.onPause(); }
    @Override protected void onSaveInstanceState(Bundle data) {
        data.putInt("tab", tab); data.putString("query", query); super.onSaveInstanceState(data);
    }
    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); setIntent(intent); handle(intent); }
    private void handle(Intent intent) {
        if (intent == null) return;
        if (intent.getBooleanExtra("openUpdates", false)) { setTab(2); checkUpdates(true); }
        String id = intent.getStringExtra("openNotice");
        if (id != null) for (Notice n : notices) if (id.equals(n.id)) { setTab(0); details(n); break; }
        intent.removeExtra("openNotice"); intent.removeExtra("openUpdates");
    }

    private void refresh(boolean explicit) {
        if (refreshing) return;
        refreshing = true; refreshError = ""; updateHeader();
        Store.refresh(this).whenComplete((result, error) -> runOnUiThread(() -> {
            if (isDestroyed()) return;
            refreshing = false;
            if (error != null) {
                refreshError = "공고 수집이 지연되고 있습니다. 저장된 목록을 표시합니다.";
                updateHeader(); if (tab != 2) renderList(); if (explicit) toast(refreshError);
            } else { use(result); if (explicit) toast("공고 확인을 마쳤습니다."); }
        }));
    }

    private void use(JSONObject result) {
        state = result; notices = Notice.list(state); updateHeader();
        if (tab != 2 && list != null) renderList();
    }

    private void updateHeader() {
        String time = "";
        try {
            time = Instant.parse(state.optString("updated")).atZone(Notice.KOREA).format(DateTimeFormatter.ofPattern("M.d HH:mm"));
        } catch (Exception ignored) { }
        sync.setText(refreshing ? "공식 공고 확인 중" : time.isEmpty() ? "서울특별시" : "서울특별시  ·  수집 " + time);
        if (updateBanner != null) {
            updateBanner.setVisibility(update != null && tab != 2 ? View.VISIBLE : View.GONE);
            if (update != null) updateBanner.setText("서울집 " + update.version + " 업데이트 보기  ›");
        }
    }

    private void setTab(int view) { tab = view; query = ""; render(); scroll.scrollTo(0, 0); page.requestFocus(); }

    private void render() {
        page.removeAllViews(); footer.removeAllViews();
        String[] tabs = {"⌂  공고", "☆  저장", "⚙  설정"};
        for (int i = 0; i < tabs.length; i++) {
            final int index = i;
            TextView item = button(tabs[i], tab == i, () -> setTab(index));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1);
            params.setMargins(dp(3), 0, dp(3), 0); footer.addView(item, params);
        }
        if (tab == 2) { updateBanner = null; list = null; settings(); updateHeader(); return; }
        updateBanner = button("", false, () -> setTab(2)); append(page, updateBanner, 0, 8);
        if (tab == 0) hero(); else append(page, txt("저장한 공고", 25, INK, true), 5, 12);
        LinearLayout tools = row();
        EditText search = edit("공고명 또는 단지명 검색", query, InputType.TYPE_CLASS_TEXT);
        search.setSingleLine(true);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int a,int c,int f) { }
            @Override public void onTextChanged(CharSequence s,int a,int b,int c) { query = s.toString(); renderList(); }
            @Override public void afterTextChanged(Editable value) { }
        });
        search.setOnEditorActionListener((view, action, event) -> {
            getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(view.getWindowToken(), 0);
            view.clearFocus(); return true;
        });
        tools.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        if (tab == 0) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = dp(7); tools.addView(button("필터", false, this::filters), lp);
        }
        append(page, tools, 0, 9);
        if (tab == 0) {
            HorizontalScrollView strip = new HorizontalScrollView(this); strip.setHorizontalScrollBarEnabled(false);
            LinearLayout chips = row();
            for (String type : Notice.TYPES) {
                TextView b = button(type, type.equals(prefs.getString("type","전체 유형")), () -> {
                    prefs.edit().putString("type", type).apply(); render();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(42)); lp.rightMargin = dp(6); chips.addView(b, lp);
            }
            strip.addView(chips); append(page, strip, 0, 10);
        }
        list = column(); page.addView(list); updateHeader(); renderList(); page.requestFocus();
    }

    private void hero() {
        LinearLayout section = column();
        GradientDrawable gradient = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xff12382d, 0xff28624b});
        gradient.setCornerRadius(dp(20)); section.setBackground(gradient);
        pad(section, 18, 16, 18, 18);
        section.addView(txt("●  LH · SH  공식 공고", 12, 0xffbdddc9, true));
        append(section, txt("서울에서 찾는\n나의 공공임대주택", 26, WHITE, true), 7, 8);
        section.addView(txt("청년 매입임대부터 행복주택까지", 13, 0xffe2f0e6, false));
        append(page, section, 0, 12);
    }

    private void renderList() {
        if (list == null) return;
        list.removeAllViews();
        Set<String> read = prefs.getStringSet("read", new HashSet<>());
        List<Notice> favorites = Store.favorites(this, notices);
        Set<String> savedIds = new HashSet<>();
        for (Notice saved : favorites) savedIds.add(saved.id);
        LocalDateTime now = LocalDateTime.now(Notice.KOREA);
        String status = prefs.getString("status", STATES[0]);
        String q = query.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
        List<Notice> rows = tab == 1 ? favorites : new ArrayList<>(notices);
        if (tab == 0) {
            if (!refreshError.isEmpty()) warning(refreshError);
            JSONObject sources = state.optJSONObject("sources");
            if (sources != null) for (String agency : AGENCIES) {
                JSONObject info = sources.optJSONObject(agency);
                if (info != null && "error".equals(info.optString("status"))) warning(agency + " 공고 연결 지연 · 마지막 수집분 표시");
            }
            if (prefs.getBoolean("deadlineSort", false)) rows.sort(Comparator.comparing(n -> {
                Notice.Timing t = n.timing(now); return t.end.isEmpty() ? "9999" : t.end;
            }));
        }
        TextView countView = txt("", 12, SUB, true);
        pad(countView, 1, 3, 0, 9); list.addView(countView);
        int count = 0;
        for (Notice n : rows) {
            Notice.Timing t = n.timing(now);
            boolean unread = !read.contains(n.id) && !"접수 마감".equals(t.status);
            if (!q.isEmpty() && !(n.title + n.type + n.agency).toLowerCase(Locale.ROOT).replaceAll("\\s+", "").contains(q)) continue;
            if (tab == 0 && (!Store.matches(prefs,n) || !showStatus(status,t,unread))) continue;
            count++; append(list, card(n, t, unread, savedIds.contains(n.id)), 0, 9);
        }
        String summary = tab == 0 ? prefs.getString("audience", GROUPS[0]) + "  ·  " + status : "관심 공고";
        countView.setText(summary + "   " + count + "건");
        if (count == 0) {
            TextView empty = txt(tab == 1 ? "저장한 공고가 여기에 표시됩니다." : "조건에 맞는 공고가 없습니다. 필터나 검색어를 확인하세요.", 14, SUB, false);
            empty.setBackground(bg(WHITE, 13, LINE)); pad(empty, 15, 23, 15, 23); list.addView(empty);
        }
    }

    private void warning(String text) {
        TextView alert = txt(text,12,AMBER,true); alert.setBackground(bg(PALE_AMBER,8,0));
        pad(alert,10,8,10,8); append(list,alert,0,7);
    }

    private boolean showStatus(String selected, Notice.Timing t, boolean unread) {
        if (STATES[0].equals(selected)) return !"접수 마감".equals(t.status);
        if (STATES[3].equals(selected)) return t.soon();
        if (STATES[4].equals(selected)) return unread;
        return STATES[6].equals(selected) || selected.equals(t.status);
    }

    private LinearLayout card(Notice n, Notice.Timing timing, boolean unread, boolean saved) {
        LinearLayout card = panel();
        LinearLayout head = row(); head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(chip(n.agency,"LH".equals(n.agency) ? PALE_BLUE : 0xffefe9f9,"LH".equals(n.agency) ? BLUE : 0xff654584));
        placeChip(head, chip(n.type, MINT, GREEN));
        if (unread) placeChip(head, chip("새 공고", 0xffedf4ef, GREEN));
        head.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        TextView mark = button(saved ? "★" : "☆", false, () -> { Store.toggle(this,n,notices); renderList(); });
        mark.setContentDescription(saved ? "저장 취소" : "공고 저장");
        head.addView(mark, new LinearLayout.LayoutParams(dp(47), dp(47)));
        card.addView(head);
        TextView title = txt(n.title, 16, INK, true);
        append(card, title, 2, 4);
        card.addView(txt("서울  ·  " + n.audienceLabel(), 12, SUB, false));
        if (!n.price().isEmpty()) append(card, txt(n.price(), 12, GREEN, true), 7, 0);
        LinearLayout dates = row(), when = column(), posted = column();
        when.addView(txt("접수 일정", 11, SUB, false)); when.addView(txt(timing.display(), 14, INK, true));
        posted.addView(txt("게시일", 11, SUB, false)); posted.addView(txt(n.posted.replace('-', '.'), 14, INK, true));
        dates.addView(when, new LinearLayout.LayoutParams(0, -2, 1));
        dates.addView(posted, new LinearLayout.LayoutParams(0, -2, 1));
        append(card, dates, 10, 8);
        LinearLayout bottom = row(); bottom.setGravity(Gravity.CENTER_VERTICAL);
        boolean soon = timing.soon() || "접수 예정".equals(timing.status);
        bottom.addView(chip(timing.badge(), soon ? PALE_AMBER : MINT, soon ? AMBER : GREEN));
        bottom.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        bottom.addView(button("공고 보기  ›", false, () -> details(n)));
        card.addView(bottom); title.setOnClickListener(v -> details(n)); return card;
    }

    private void filters() {
        LinearLayout content = column(); pad(content, 19, 2, 19, 10);
        Spinner audience = select(content, "공급 대상", GROUPS, prefs.getString("audience", GROUPS[0]));
        Spinner agency = select(content, "공급 기관", AGENCIES, prefs.getString("agency", AGENCIES[0]));
        Spinner timing = select(content, "접수 상태", STATES, prefs.getString("status", STATES[0]));
        CheckBox price = check("시세 대비 비율이 적힌 공고만", prefs.getBoolean("onlyPrice",false));
        CheckBox sort = check("마감 날짜가 빠른 순으로 정렬", prefs.getBoolean("deadlineSort",false));
        content.addView(price); content.addView(sort);
        new AlertDialog.Builder(this).setTitle("공고 필터").setView(wrap(content)).setNegativeButton("취소", null)
            .setPositiveButton("적용", (d,w) -> {
                prefs.edit().putString("audience",audience.getSelectedItem().toString())
                    .putString("agency",agency.getSelectedItem().toString()).putString("status",timing.getSelectedItem().toString())
                    .putBoolean("onlyPrice",price.isChecked()).putBoolean("deadlineSort",sort.isChecked()).apply();
                renderList();
            }).show();
    }

    private void details(Notice n) {
        Set<String> read = new HashSet<>(prefs.getStringSet("read", new HashSet<>()));
        read.add(n.id); prefs.edit().putStringSet("read", read).apply(); renderList();
        LinearLayout content = column(); pad(content, 20, 5, 20, 15);
        content.addView(txt(n.agency + "  ·  " + n.type + "  ·  서울", 12, GREEN, true));
        append(content, txt(n.title, 20, INK, true), 5, 7);
        content.addView(txt(n.audienceLabel() + "  ·  게시 " + n.posted, 12, SUB, false));
        append(content, txt("접수 일정", 16, INK, true), 15, 3);
        JSONArray periods = n.detail.optJSONArray("periods");
        if (periods == null || periods.length() == 0) {
            content.addView(txt(n.timing(LocalDateTime.now(Notice.KOREA)).display() + " · 순위별 일정은 공식 공고를 확인하세요.", 14, SUB, false));
        } else for (int i = 0; i < periods.length(); i++) {
            JSONObject p = periods.optJSONObject(i);
            if (p != null) append(content, txt(p.optString("label") + "  " + p.optString("start") + " " + p.optString("startTime") +
                " ~ " + p.optString("end") + " " + p.optString("endTime"), 13, SUB, false), 0, 5);
        }
        append(content, txt("임대조건", 16, INK, true), 12, 3);
        JSONArray costs = n.detail.optJSONArray("costs");
        if (costs == null || costs.length() == 0) content.addView(txt("보증금과 월임대료는 공고문 첨부파일을 확인하세요.", 13, SUB, false));
        else for (int i = 0; i < costs.length(); i++) {
            JSONObject c = costs.optJSONObject(i);
            if (c != null) append(content, txt(c.optString("name") + " · 보증금 " + amount(c,"deposit") + " · 월 " + amount(c,"rent"), 13, SUB, false), 0, 5);
        }
        JSONArray notes = n.detail.optJSONArray("notes");
        if (notes != null) for (int i = 0; i < notes.length(); i++) append(content, txt(notes.optString(i), 13, SUB, false), 8, 0);
        new AlertDialog.Builder(this).setView(wrap(content)).setNegativeButton("닫기",null)
            .setNeutralButton("저장 전환",(d,w) -> { toast(Store.toggle(this,n,notices) ? "공고를 저장했습니다." : "저장을 취소했습니다."); renderList(); })
            .setPositiveButton("공식 공고",(d,w) -> open(n.link)).show();
    }

    private String amount(JSONObject obj, String key) {
        return obj.isNull(key) ? "원문 확인" : String.format(Locale.KOREA,"%,d원",obj.optLong(key));
    }

    private void settings() {
        append(page, txt("설정", 26, INK, true), 5, 13);
        LinearLayout release = panel();
        String installed = "";
        try { installed = Updates.current(this); } catch (Exception ignored) { }
        release.addView(txt("앱 업데이트", 18, INK, true));
        append(release, txt("설치 버전 " + installed, 13, SUB, false), 4, 3);
        String repo = prefs.getString("releaseRepo", "");
        append(release, txt(repo.isEmpty() ? "GitHub 배포 저장소를 연결하세요." : repo, 12, SUB, false), 0, 6);
        if (!updateMessage.isEmpty()) append(release, txt(updateMessage, 13, GREEN, true), 0, 6);
        append(release, button("업데이트 확인", false, () -> checkUpdates(true)), 0, 5);
        if (update != null) append(release, button("변경사항 및 설치  ›", true, this::updateDialog), 0, 5);
        append(release, button("배포 저장소 설정", false, this::repoDialog), 0, 2);
        append(page, release, 0, 10);

        LinearLayout alert = panel();
        alert.addView(txt("새 공고 알림", 18, INK, true));
        append(alert, txt("선택한 기관·유형·공급 대상에 맞는 새 공고를 알립니다. 안드로이드는 30분 간격으로 조회를 예약하며 절전 중에는 늦어질 수 있습니다.", 13, SUB, false), 4, 6);
        CheckBox allow = check("새 공고 알림 받기", prefs.getBoolean("noticesOn",false));
        allow.setOnCheckedChangeListener((button, enabled) -> {
            prefs.edit().putBoolean("noticesOn",enabled).apply();
            if (enabled && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 11);
        });
        alert.addView(allow);
        append(alert, button("안드로이드 알림 설정", false, () -> {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()); startActivity(i);
        }), 0, 2);
        append(page, alert, 0, 10);

        LinearLayout profile = panel();
        profile.addView(txt("내 조건 메모", 18, INK, true));
        append(profile, txt("서울 거주 기준으로 기기에 저장합니다. 신청 자격과 순위는 공식 공고문에서 확인하세요.", 13, SUB, false), 4, 7);
        profile.addView(button("연령 · 재직 · 소득 메모 편집", false, this::profileDialog));
        append(page, profile, 0, 10);

        LinearLayout source = panel();
        source.addView(txt("공식 공고 출처", 18, INK, true));
        append(source, button("LH 청약플러스  ↗", false, () -> open(Collector.LH+"selectWrtancList.do?mi=1026")), 5, 4);
        source.addView(button("SH 공사  ↗", false, () -> open(Collector.SH+"list.do?notType1=2")));
        page.addView(source);
    }

    private void profileDialog() {
        String[] keys = {"age","months","annual","monthly","rank"};
        String[] labels = {"만 나이","재직 기간 (개월)","연봉 (원)","건강보험 보수월액 (원)","순위 메모"};
        LinearLayout content = column(); pad(content,20,0,20,10);
        EditText[] fields = new EditText[keys.length];
        for (int i = 0; i < keys.length; i++) {
            fields[i] = edit(labels[i],prefs.getString(keys[i],""),i == keys.length-1 ? InputType.TYPE_CLASS_TEXT : InputType.TYPE_CLASS_NUMBER);
            append(content, txt(labels[i], 12, SUB, true), 5, 2); append(content, fields[i], 0, 4);
        }
        new AlertDialog.Builder(this).setTitle("내 조건 메모").setView(wrap(content)).setNegativeButton("취소",null)
            .setPositiveButton("저장",(d,w) -> {
                SharedPreferences.Editor change = prefs.edit();
                for (int i = 0; i < keys.length; i++) change.putString(keys[i], fields[i].getText().toString().trim());
                change.apply(); toast("메모를 저장했습니다.");
            }).show();
    }

    private void repoDialog() {
        LinearLayout fields = column(); pad(fields,19,0,19,10);
        EditText name = edit("계정/저장소",prefs.getString("releaseRepo",""),InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        name.setSingleLine(); fields.addView(name);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("GitHub 배포 저장소").setView(fields)
            .setNegativeButton("취소",null).setPositiveButton("저장",null).create();
        dialog.setOnShowListener(x -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> {
            String input = name.getText().toString().trim(), clean = Updates.repo(input);
            if (!input.isEmpty() && clean.isEmpty()) { name.setError("계정/저장소 형식으로 입력하세요."); return; }
            prefs.edit().putString("releaseRepo",clean).remove("lastReleaseCheck").remove("announcedVersion").apply();
            update = null; updateMessage = ""; dialog.dismiss(); render();
            if (!clean.isEmpty()) checkUpdates(true);
        }));
        dialog.show();
    }

    private void checkUpdates(boolean explicit) {
        String repo = prefs.getString("releaseRepo","");
        if (checking || repo.isEmpty()) { if (explicit && repo.isEmpty()) repoDialog(); return; }
        checking = true;
        if (explicit) { updateMessage = "새 버전 확인 중"; if (tab == 2) render(); }
        Updates.run(() -> Updates.latest(this, repo)).whenComplete((found, error) -> runOnUiThread(() -> {
            if (isDestroyed()) return;
            checking = false;
            if (!repo.equals(prefs.getString("releaseRepo",""))) { checkUpdates(false); return; }
            if (error == null) {
                update = found;
                updateMessage = found == null ? "최신 버전을 사용 중입니다." : "새 버전 " + found.version + "을 설치할 수 있습니다.";
                prefs.edit().putLong("lastReleaseCheck", System.currentTimeMillis()).apply();
            } else if (explicit) updateMessage = message(error, "배포 서버에 연결할 수 없습니다.");
            if (tab == 2) render(); else updateHeader();
        }));
    }

    private void updateDialog() {
        Updates.Release release = update;
        if (release == null) { checkUpdates(true); return; }
        new AlertDialog.Builder(this).setTitle("서울집 " + release.version)
            .setMessage(release.notes.trim().isEmpty() ? "새 버전이 준비되었습니다." : release.notes.trim())
            .setNegativeButton("나중에",null).setPositiveButton("받아서 설치",(d,w) -> install(release)).show();
    }

    private void install(Updates.Release release) {
        if (downloading) return;
        if (!getPackageManager().canRequestPackageInstalls()) {
            Intent permission = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()));
            new AlertDialog.Builder(this).setTitle("업데이트 설치 권한")
                .setMessage("안드로이드 설정에서 서울집의 앱 설치를 허용한 뒤, 이 화면에서 설치를 다시 누르세요.")
                .setNegativeButton("취소",null).setPositiveButton("설정 열기",(d,w) -> startActivity(permission)).show();
            return;
        }
        downloading = true; updateMessage = "APK 다운로드 및 서명 확인 중";
        if (tab == 2) render();
        Updates.run(() -> Updates.download(this,release)).whenComplete((file,error) -> runOnUiThread(() -> {
            if (isDestroyed()) return;
            downloading = false;
            if (error != null) { updateMessage = message(error,"업데이트 파일을 받지 못했습니다."); if (tab == 2) render(); return; }
            updateMessage = "설치 화면에서 업데이트를 확인하세요.";
            if (tab == 2) render();
            Intent installer = new Intent(Intent.ACTION_VIEW);
            installer.setDataAndType(UpdateFileProvider.URI, "application/vnd.android.package-archive");
            installer.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try { startActivity(installer); } catch (Exception failure) { toast("안드로이드 설치 화면을 열 수 없습니다."); }
        }));
    }

    private static String message(Throwable error, String fallback) {
        Throwable e = error.getCause() == null ? error : error.getCause();
        if (e instanceof IllegalStateException || e instanceof SecurityException || e instanceof IllegalArgumentException) return e.getMessage();
        return fallback;
    }

    private void open(String address) {
        Uri uri = Uri.parse(address);
        if (!"https".equals(uri.getScheme())) return;
        try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); }
        catch (Exception error) { toast("공식 공고를 열 브라우저가 필요합니다."); }
    }

    private Spinner select(LinearLayout parent, String label, String[] rows, String selected) {
        append(parent, txt(label, 12, SUB, true), 8, 1);
        Spinner spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,rows));
        spinner.setSelection(Math.max(0,Arrays.asList(rows).indexOf(selected)));
        spinner.setContentDescription(label);
        parent.addView(spinner, new LinearLayout.LayoutParams(-1,dp(43)));
        return spinner;
    }

    private CheckBox check(String text, boolean checked) {
        CheckBox value = new CheckBox(this);
        value.setText(text); value.setChecked(checked); value.setTextColor(INK); return value;
    }

    private EditText edit(String hint, String value, int input) {
        EditText edit = new EditText(this);
        edit.setTextSize(14); edit.setTextColor(INK); edit.setHintTextColor(SUB);
        edit.setInputType(input); edit.setHint(hint); edit.setText(value);
        edit.setBackground(bg(WHITE,9,LINE)); pad(edit,11,10,11,10); edit.setMinHeight(dp(46)); return edit;
    }

    private void placeChip(LinearLayout row, TextView chip) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2,-2);
        lp.leftMargin = dp(5); row.addView(chip,lp);
    }

    private TextView chip(String title, int background, int color) {
        TextView chip = txt(title,11,color,true);
        chip.setBackground(bg(background,6,0)); pad(chip,7,4,7,4); return chip;
    }

    private TextView button(String title, boolean filled, Runnable action) {
        TextView button = txt(title,13,filled ? WHITE : GREEN,true);
        button.setGravity(Gravity.CENTER); button.setMinHeight(dp(44)); pad(button,11,5,11,5);
        button.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x2528805f),
            bg(filled ? GREEN : WHITE,9,filled ? 0 : LINE),null));
        button.setFocusable(true); button.setOnClickListener(v -> action.run()); return button;
    }

    private LinearLayout panel() {
        LinearLayout item = column();
        pad(item,13,12,13,12); item.setBackground(bg(WHITE,15,LINE)); return item;
    }

    private ScrollView wrap(View child) { ScrollView view = new ScrollView(this); view.addView(child); return view; }
    private LinearLayout column() { LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); return v; }
    private LinearLayout row() { return new LinearLayout(this); }
    private void pad(View v,int a,int b,int c,int d) { v.setPadding(dp(a),dp(b),dp(c),dp(d)); }

    private void append(LinearLayout target,View view,int top,int bottom) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin = dp(top); lp.bottomMargin = dp(bottom); target.addView(view,lp);
    }

    private TextView txt(String value,int size,int color,boolean bold) {
        TextView text = new TextView(this);
        text.setText(value); text.setTextSize(size); text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.DEFAULT,Typeface.BOLD); return text;
    }

    private GradientDrawable bg(int fill,int radius,int stroke) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fill); bg.setCornerRadius(dp(radius)); if (stroke != 0) bg.setStroke(dp(1),stroke); return bg;
    }

    private int dp(float amount) { return Math.round(amount * getResources().getDisplayMetrics().density); }
    private void toast(String message) { Toast.makeText(this,message,Toast.LENGTH_SHORT).show(); }
}
