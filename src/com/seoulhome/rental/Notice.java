package com.seoulhome.rental;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Notice {
    static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    static final String[] TYPES = {"전체 유형", "행복주택", "매입임대", "전세임대", "기숙사형", "청년안심주택", "공공임대", "장기전세"};
    private static final Pattern PRICE = Pattern.compile("(?:시중(?:\\s*시세|\\s*임대료)?|주변\\s*시세)[^\\d%]{0,18}(\\d{1,2})(?:\\s*[~∼～–-]\\s*(\\d{1,2}))?\\s*%");
    final JSONObject raw;
    final String id, agency, title, type, posted, link;
    final JSONObject detail;
    final JSONArray groups;

    Notice(JSONObject raw) {
        this.raw = raw;
        id = raw.optString("id");
        agency = raw.optString("source");
        title = raw.optString("title");
        type = raw.optString("type");
        posted = raw.optString("posted");
        link = raw.optString("link");
        detail = raw.optJSONObject("detail") == null ? new JSONObject() : raw.optJSONObject("detail");
        groups = raw.optJSONArray("audiences") == null ? new JSONArray() : raw.optJSONArray("audiences");
    }

    static List<Notice> list(JSONObject state) {
        List<Notice> result = new ArrayList<>();
        JSONArray array = state.optJSONArray("notices");
        if (array == null) return result;
        for (int i = 0; i < array.length(); i++) {
            JSONObject row = array.optJSONObject(i);
            if (row != null && !row.optString("id").isEmpty()) result.add(new Notice(row));
        }
        return result;
    }

    boolean hasGroup(String value) {
        for (int i = 0; i < groups.length(); i++) if (value.equals(groups.optString(i))) return true;
        return false;
    }

    String audienceLabel() {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < groups.length(); i++) names.add(groups.optString(i));
        return String.join(" · ", names);
    }

    String price() {
        JSONArray notes = detail.optJSONArray("notes");
        if (notes == null) return "";
        for (int i = 0; i < notes.length(); i++) {
            Matcher match = PRICE.matcher(notes.optString(i));
            if (match.find()) return "공고 기준 시세의 " + match.group(1) +
                (match.group(2) == null ? "" : "–" + match.group(2)) + "%";
        }
        return "";
    }

    static final class Timing {
        String status = "일정 확인";
        String start = "";
        String end = "";
        long days = Long.MAX_VALUE;
        boolean soon() { return days >= 0 && days <= 7 && ("접수 예정".equals(status) || "접수 중".equals(status)); }
        String badge() {
            if (!soon()) return status;
            return days == 0 ? "오늘 마감" : status + " · D-" + days;
        }
        String display() {
            if (end.isEmpty()) return "원문 확인";
            if (start.isEmpty()) return "마감 " + shortDate(end);
            return start.equals(end) ? shortDate(start) : shortDate(start) + " – " + shortDate(end);
        }
    }

    Timing timing(LocalDateTime now) {
        Timing result = new Timing();
        JSONArray periods = detail.optJSONArray("periods");
        JSONObject current = null, future = null, past = null;
        if (periods != null) for (int i = 0; i < periods.length(); i++) {
            JSONObject period = periods.optJSONObject(i);
            if (period == null) continue;
            try {
                LocalDateTime start = dateTime(period.optString("start"), period.optString("startTime"), LocalTime.MIN);
                LocalDateTime end = dateTime(period.optString("end"), period.optString("endTime"), LocalTime.MAX);
                if (end.isBefore(now)) {
                    if (past == null || period.optString("end").compareTo(past.optString("end")) > 0) past = period;
                } else if (start.isAfter(now)) {
                    if (future == null || period.optString("start").compareTo(future.optString("start")) < 0) future = period;
                } else if (current == null || period.optString("end").compareTo(current.optString("end")) < 0) current = period;
            } catch (RuntimeException ignored) { /* This block has no usable application dates. */ }
        }
        JSONObject chosen = current != null ? current : future != null ? future : past;
        if (chosen != null) {
            result.start = chosen.optString("start");
            result.end = chosen.optString("end");
            result.status = current != null ? "접수 중" : future != null ? "접수 예정" : "접수 마감";
        }
        if ("LH".equals(agency)) {
            String status = raw.optString("sourceStatus");
            if (result.end.isEmpty()) result.end = raw.optString("listedEnd");
            if (status.contains("마감") || status.contains("당첨자발표") || status.contains("종료") ||
                (!result.end.isEmpty() && result.end.compareTo(now.toLocalDate().toString()) < 0)) result.status = "접수 마감";
            else if (chosen == null && status.contains("접수중")) result.status = "접수 중";
        }
        if (!result.end.isEmpty()) result.days = ChronoUnit.DAYS.between(now.toLocalDate(), LocalDate.parse(result.end));
        return result;
    }

    private static LocalDateTime dateTime(String date, String time, LocalTime fallback) {
        if (time.length() == 4) time = "0" + time;
        return LocalDate.parse(date).atTime(time.isEmpty() ? fallback : LocalTime.parse(time));
    }

    private static String shortDate(String date) { return date.length() < 10 ? date : date.substring(5).replace('-', '.'); }
}
