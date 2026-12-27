package com.seoulhome.rental;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Collector {
    static final String LH = "https://apply.lh.or.kr/lhapply/apply/wt/wrtanc/";
    static final String SH = "https://www.i-sh.co.kr/main/lay2/program/S1T294C295/www/brd/m_241/";
    private static final Pattern FULL = Pattern.compile("(?:(20\\d\\d)\\s*[.\\-/년]\\s*)?(\\d{1,2})\\s*[.\\-/월]\\s*(\\d{1,2})(?:\\s*[.일])?");
    private static final Pattern TIME = Pattern.compile("\\b\\d{1,2}:\\d{2}\\b");
    private static final Pattern TOPIC = Pattern.compile("^(?:[○■□▶-]\\s*)?(?:\\[([^\\]]{1,25})\\]|([^:：]{0,26}?(?:접수|신청|청약)(?:\\s*(?:기간|일시|일|일정))?))\\s*[:：]?\\s*(?=(?:20\\d\\d|\\d{1,2}\\s*[.월]))");
    private static final String[] SOURCES = {"LH", "SH"};
    private static final String[][] TYPES = {
        {"기숙사형","기숙사|희망하우징"}, {"청년안심주택","청년안심주택|역세권청년주택"},
        {"행복주택","행복주택"}, {"매입임대","매입(?:형|다가구)?임대"}, {"전세임대","전세임대"},
        {"장기전세","장기전세|미리내집"}, {"공공임대","국민임대|공공임대|영구임대|재개발임대|장기안심주택"}
    };

    static JSONObject collect(JSONObject previous) throws Exception {
        String updated = Instant.now().toString();
        LocalDate today = LocalDate.now(Notice.KOREA);
        Map<String, Notice> old = new LinkedHashMap<>();
        for (Notice n : Notice.list(previous)) old.put(n.id, n);
        JSONObject previousSources = previous.optJSONObject("sources");
        JSONObject sources = new JSONObject();
        ExecutorService pool = Executors.newFixedThreadPool(6);
        List<Notice> merged = new ArrayList<>();
        try {
            Future<Map<String, JSONObject>> lh = pool.submit(() -> lhList(today));
            Future<Map<String, JSONObject>> sh = pool.submit(() -> shList(today));
            for (String agency : SOURCES) {
                JSONObject source = new JSONObject();
                int count = 0;
                try {
                    Map<String, JSONObject> entries = ("LH".equals(agency) ? lh : sh).get();
                    List<Callable<Notice>> tasks = new ArrayList<>();
                    for (JSONObject row : entries.values()) tasks.add(() -> enrich(row, old.get(row.optString("id")), updated));
                    for (Future<Notice> future : pool.invokeAll(tasks)) {
                        Notice n = future.get();
                        if (n != null) { merged.add(n); ++count; }
                    }
                    source.put("status", "ok").put("lastSuccess", updated);
                } catch (InterruptedException e) {
                    throw e;
                } catch (Exception e) {
                    System.err.println("SeoulHome " + agency + ": " + e.getMessage());
                    for (Notice n : old.values()) if (n.agency.equals(agency)) { merged.add(n); ++count; }
                    JSONObject last = previousSources == null ? null : previousSources.optJSONObject(agency);
                    source.put("status", "error");
                    if (last != null) source.put("lastSuccess", last.optString("lastSuccess"));
                }
                source.put("count", count);
                sources.put(agency, source);
            }
        } finally {
            pool.shutdownNow();
        }
        merged.sort(Comparator.comparing((Notice n) -> n.posted).thenComparing(n -> n.id).reversed());
        JSONArray rows = new JSONArray();
        for (Notice n : merged) rows.put(n.raw);
        return new JSONObject().put("notices", rows).put("sources", sources).put("updated", updated);
    }

    private static Map<String, JSONObject> lhList(LocalDate today) throws Exception {
        Map<String, JSONObject> rows = new LinkedHashMap<>();
        for (int p = 1; p <= 4; p++) {
            String params = "mi=1026&cnpCd=11&srchUppAisTpCd=061339&srchFilter=Y&listCo=50&panSs=&startDt=" +
                today.minusDays(90) + "&endDt=" + today + "&currPage=" + p;
            Document doc = get(LH + "selectWrtancList.do?" + params);
            if (doc.selectFirst("form[name=pagingForm]") == null) throw new IllegalStateException("LH 목록");
            int count = 0;
            for (Element link : doc.select("a.wrtancInfoBtn[data-id1]")) {
                count++;
                Element row = link.closest("tr");
                if (row == null || row.childrenSize() < 8) continue;
                if (!row.child(3).text().contains("서울")) continue;
                Element label = link.clone();
                label.select("em").remove();
                String title = label.text();
                String type = category(title, row.child(1).text());
                if (type == null || "청년안심주택".equals(type) && !title.replace(" ", "").contains("공공임대")) continue;
                String posted = dateFrom(row.child(5).text());
                if (posted.isEmpty()) continue;
                String id = link.attr("data-id1");
                String address = LH + "selectWrtancInfo.do?mi=1026&panId=" + id +
                    "&ccrCnntSysDsCd=" + link.attr("data-id2") + "&uppAisTpCd=" + link.attr("data-id3") + "&aisTpCd=" + link.attr("data-id4");
                JSONObject record = record("LH", id, title, type, posted, address)
                    .put("listedEnd", dateFrom(row.child(6).text())).put("sourceStatus", row.child(7).text());
                rows.put(record.getString("id"), record);
            }
            if (count == 0 && doc.selectFirst("table tbody td[colspan]") == null) throw new IllegalStateException("LH 공고 구조");
            if (count < 50 || doc.selectFirst("[onclick*=goPaging(" + (p + 1) + ")]") == null) break;
        }
        return rows;
    }

    private static Map<String, JSONObject> shList(LocalDate today) throws Exception {
        Map<String, JSONObject> rows = new LinkedHashMap<>();
        Set<String> seen = new LinkedHashSet<>();
        String cutoff = today.minusDays(90).toString();
        Pattern key = Pattern.compile("getDetailView\\('(\\d+)'\\)");
        for (int p = 1; p <= 12; p++) {
            Document doc = get(SH + "list.do?notType1=2&page=" + p);
            if (doc.selectFirst("#mainform") == null) throw new IllegalStateException("SH 목록");
            int count = 0;
            int fresh = 0;
            String oldest = today.toString();
            for (Element link : doc.select("a[onclick*=getDetailView]")) {
                Matcher m = key.matcher(link.attr("onclick"));
                if (!m.find()) continue;
                count++;
                String id = m.group(1);
                if (!seen.add(id)) continue;
                fresh++;
                Element row = link.closest("tr");
                if (row == null || row.childrenSize() < 4) continue;
                String posted = dateFrom(row.child(row.childrenSize() - 2).text());
                if (posted.isEmpty()) continue;
                if (posted.compareTo(oldest) < 0) oldest = posted;
                String title = link.text();
                String type = category(title, "");
                if (type == null || posted.compareTo(cutoff) < 0) continue;
                JSONObject record = record("SH", id, title, type, posted, SH + "view.do?seq=" + id);
                rows.put(record.getString("id"), record);
            }
            if (count == 0 && p == 1 || count > 0 && fresh == 0) throw new IllegalStateException("SH 공고 구조");
            if (count < 10 || oldest.compareTo(cutoff) < 0 || doc.selectFirst("[onclick*=getPaging(" + (p + 1) + ",]") == null) break;
        }
        return rows;
    }

    private static JSONObject record(String source, String id, String title, String type, String posted, String address) throws Exception {
        return new JSONObject().put("id", source + "-" + id).put("source", source).put("title", title)
            .put("type", type).put("posted", posted).put("link", address).put("audiences", audiences(title, type, ""));
    }

    private static Notice enrich(JSONObject row, Notice old, String updated) throws Exception {
        Notice n = new Notice(row);
        JSONObject detail = old == null ? null : old.raw.optJSONObject("detail");
        long checked = old == null ? 0 : old.raw.optLong("detailChecked");
        boolean changed = old == null || !n.title.equals(old.title) ||
            !n.raw.optString("sourceStatus").equals(old.raw.optString("sourceStatus")) ||
            !n.raw.optString("listedEnd").equals(old.raw.optString("listedEnd"));
        if (detail == null || changed || System.currentTimeMillis() - checked >= 6 * 60 * 60_000L) {
            try {
                Document doc = get(n.link);
                detail = "LH".equals(n.agency) ? lhDetail(doc, n) : shDetail(doc, n);
                checked = System.currentTimeMillis();
            } catch (Exception ignored) { /* The official listing and any older detail stay available. */ }
        }
        if ("SH".equals(n.agency) && "청년안심주택".equals(n.type) &&
            !n.title.replace(" ", "").contains("공공임대") && (detail == null || !detail.optBoolean("publicYouth"))) return null;
        if (detail != null) row.put("detail", detail).put("audiences", detail.optJSONArray("audiences")).put("detailChecked", checked);
        row.put("firstSeen", old == null ? updated : old.raw.optString("firstSeen", updated));
        return new Notice(row);
    }

    private static Document get(String address) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(12000);
        connection.setReadTimeout(12000);
        connection.setRequestProperty("User-Agent", "SeoulHome/1.0 (personal public housing monitor)");
        connection.setRequestProperty("Accept", "text/html,application/xhtml+xml");
        try {
            int code = connection.getResponseCode();
            if (code != 200) throw new IllegalStateException("HTTP " + code + " at " + address);
            try (InputStream input = connection.getInputStream()) {
                return Jsoup.parse(new String(Updates.readBytes(input, 5_000_000), StandardCharsets.UTF_8), address);
            }
        } finally { connection.disconnect(); }
    }

    private static JSONObject lhDetail(Document doc, Notice n) throws Exception {
        Element label = doc.selectFirst("#sta_acpDt");
        if (label == null) throw new IllegalStateException("LH 상세");
        String text = label.text();
        if (text.isEmpty()) {
            String body = doc.html();
            text = variable(body,"sbscAcpStDt") + " " + variable(body,"sbscAcpStHm") + " ~ " +
                variable(body,"sbscAcpClsgDt") + " " + variable(body,"sbscAcpClsgHm");
        }
        JSONObject period = range(text, n.posted, "접수기간");
        JSONArray periods = new JSONArray();
        if (period != null) periods.put(period);
        JSONArray notes = new JSONArray();
        StringBuilder groups = new StringBuilder();
        for (Element h : doc.select("th")) if (h.text().matches(".*형\\s*\\(.{1,35}\\).*")) groups.append(h.text()).append(' ');
        for (Element pre : doc.select("pre")) {
            String line = pre.text();
            if (line.length() < 500 && find(line, "시중\\s*시세|시중\\s*임대료|감정평가")) notes.put(line);
        }
        JSONArray costs = new JSONArray();
        for (Element table : doc.select("table:has(thead)")) {
            int deposit = -1, rent = -1, col = 0;
            for (Element h : table.select("thead th")) {
                if (h.text().contains("임대보증금")) deposit = col;
                if (h.text().contains("월임대료")) rent = col;
                col++;
            }
            if (deposit < 0 || rent < 0) continue;
            for (Element row : table.select("tbody tr")) {
                if (row.childrenSize() <= Math.max(deposit, rent)) continue;
                String a = row.child(deposit).text().replace(",", "");
                String b = row.child(rent).text().replace(",", "");
                if (!a.matches("\\d{1,12}") && !b.matches("\\d{1,12}")) continue;
                costs.put(new JSONObject().put("name",row.child(0).text())
                    .put("deposit",a.matches("\\d{1,12}") ? Long.valueOf(a) : JSONObject.NULL)
                    .put("rent",b.matches("\\d{1,12}") ? Long.valueOf(b) : JSONObject.NULL));
                if (costs.length() >= 100) break;
            }
            if (costs.length() >= 100) break;
        }
        return new JSONObject().put("periods", periods).put("notes", notes).put("costs", costs)
            .put("audiences", audiences(n.title, n.type, groups.toString()));
    }

    private static JSONObject shDetail(Document doc, Notice n) throws Exception {
        Element content = doc.selectFirst("td.cont");
        if (content == null) throw new IllegalStateException("SH 상세");
        String text = content.html().replaceAll("(?s)<!--.*?-->", "")
            .replaceAll("(?i)<br\\s*/?\\s*>|</(?:p|div|tr|li)>", "\n");
        String groups = "";
        boolean heading = false;
        boolean publicYouth = find(n.title + " " + content.text(), "청년안심주택.{0,30}공공\\s*(?:임대|공급)|공공\\s*임대.{0,20}청년안심주택");
        JSONArray periods = new JSONArray();
        JSONArray notes = new JSONArray();
        for (String html : text.split("\n")) {
            String line = Jsoup.parseBodyFragment(html).text();
            if (line.isEmpty()) continue;
            if (find(line, "신청자격.{0,5}[:：]")) groups = line;
            if (line.length() < 450 && notes.length() < 8 && find(line, "공급호수|신청자격|시중\\s*(?:시세|임대료)|^.{0,10}(?:월임대료|임대보증금)")) notes.put(line);
            if (find(line,"^[■□▶]")) heading = find(line,"청약\\s*신청\\s*일정|접수\\s*(?:일|기간)|신청\\s*기간");
            Matcher m = TOPIC.matcher(line);
            if (!m.find()) continue;
            String tag = m.group(1) == null ? m.group(2).trim() : m.group(1).trim();
            if (find(tag,"서류|계약|당첨|심사|결과|발표") || m.group(1) != null && !heading && !find(tag,"접수|신청|청약")) continue;
            JSONObject period = range(line.substring(m.end()), n.posted, tag);
            if (period != null) periods.put(period);
        }
        return new JSONObject().put("periods", periods).put("notes", notes).put("audiences", audiences(n.title,n.type,groups))
            .put("publicYouth", publicYouth);
    }

    private static String category(String title, String label) {
        String words = (title + " " + label).replaceAll("\\s+", "");
        if (find(words, "민간임대|민간공급|민간지원|분양전환|분양주택|임대상가|입주권|취소공고|당첨자(?:및예비자)?발표|예비입주자발표|서류(?:심사|제출)?대상자|최종결과|접수결과|청약결과|경쟁률|입주안내|계약안내|소득기준안내") || !find(words, "모집|수시접수|선착순")) return null;
        for (String[] pair : TYPES) if (find(words, pair[1])) return pair[0];
        return null;
    }

    private static JSONArray audiences(String title, String type, String detail) {
        Set<String> groups = new LinkedHashSet<>();
        String words = title.replaceAll("\\s+","");
        if (find(words + detail, "청년|대학생|희망하우징")) groups.add("청년");
        if (find(words + detail, "신혼|신생아|미리내집")) groups.add("신혼·신생아");
        if (groups.isEmpty()) groups.add("행복주택".equals(type) ? "대상 확인" : "일반·기타");
        return new JSONArray(new ArrayList<>(groups));
    }

    private static String variable(String text, String name) {
        Matcher m = Pattern.compile("\\bvar " + name + "\\s*=\\s*'([\\d.: -]+)'").matcher(text);
        return m.find() ? m.group(1) : "";
    }

    private static boolean find(String text, String rule) { return Pattern.compile(rule).matcher(text).find(); }

    private static String dateFrom(String text) {
        Matcher m = FULL.matcher(text);
        if (!m.find() || m.group(1) == null) return "";
        try { return date(Integer.parseInt(m.group(1)),m).toString(); }
        catch (RuntimeException e) { return ""; }
    }

    private static LocalDate date(int year, Matcher m) {
        return LocalDate.of(year,Integer.parseInt(m.group(2)),Integer.parseInt(m.group(3)));
    }

    private static JSONObject range(String line, String posted, String label) {
        String[] parts = line.replaceAll("\\([^)]*점심시간[^)]*\\)", "").split("[~∼～]", 3);
        if (parts.length < 2) return null;
        Matcher a = FULL.matcher(parts[0]);
        Matcher b = FULL.matcher(parts[1]);
        if (!a.find()) return null;
        boolean nextDay = b.find();
        if (!nextDay && !find(parts[1].trim(), "^\\d{1,2}:\\d{2}")) return null;
        try {
            LocalDate origin = LocalDate.parse(posted);
            int year = a.group(1) == null ? origin.getYear() + (Integer.parseInt(a.group(2)) < origin.getMonthValue() - 6 ? 1 : 0) : Integer.parseInt(a.group(1));
            LocalDate start = date(year, a);
            int endYear = !nextDay ? year : b.group(1) == null ? year + (Integer.parseInt(b.group(2)) < start.getMonthValue() ? 1 : 0) : Integer.parseInt(b.group(1));
            LocalDate end = nextDay ? date(endYear, b) : start;
            if (end.isBefore(start) || end.isAfter(start.plusDays(90))) return null;
            Matcher at = TIME.matcher(parts[0]);
            Matcher bt = TIME.matcher(parts.length > 2 ? parts[2] : parts[1]);
            JSONObject result = new JSONObject().put("start",start.toString()).put("end",end.toString()).put("label",label);
            if (at.find()) result.put("startTime",at.group());
            else if (parts.length > 2) {
                Matcher third = TIME.matcher(parts[1]);
                if (third.find()) result.put("startTime",third.group());
            }
            if (bt.find()) result.put("endTime",bt.group());
            return result;
        } catch (Exception e) { return null; }
    }
}
