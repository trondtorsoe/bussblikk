package no.entursanntid.android;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.*;
import java.time.*;
import java.util.*;

final class Store {
    record Profile(String id, String title, String stop, String stopName, JSONArray lines,
                   String destination, int minutes, boolean showOnHome) {}
    record Schedule(String first, String second, LocalTime change) {
        String active(LocalTime now) {
            return !second.isEmpty() && BoardRules.afternoon(now, change) ? second : first;
        }
    }

    private final SharedPreferences data;

    Store(Context context) {
        data = context.getSharedPreferences("entur", Context.MODE_PRIVATE);
    }

    List<Profile> profiles() {
        List<Profile> result = new ArrayList<>();
        try {
            JSONArray ids = new JSONArray(data.getString("profiles", "[]"));
            for (int i = 0; i < ids.length(); i++) {
                Profile profile = profile(ids.getString(i));
                if (profile != null) result.add(profile);
            }
        } catch (JSONException ignored) { }
        return result;
    }

    Profile profile(String id) {
        JSONObject j = read("profile_" + id);
        if (j == null) return null;
        return new Profile(id, j.optString("title"), j.optString("stop"), j.optString("stopName"),
                j.optJSONArray("lines"), j.optString("destination"), j.optInt("minutes", 15),
                j.optBoolean("showOnHome", true));
    }

    void save(Profile p) throws JSONException {
        JSONArray ids = new JSONArray();
        boolean existing = false;
        for (Profile item : profiles()) {
            ids.put(item.id());
            existing |= item.id().equals(p.id());
        }
        if (!existing) ids.put(p.id());
        JSONObject j = new JSONObject().put("title", p.title()).put("stop", p.stop())
                .put("stopName", p.stopName()).put("lines", p.lines()).put("destination", p.destination())
                .put("minutes", p.minutes()).put("showOnHome", p.showOnHome());
        data.edit().putString("profiles", ids.toString()).putString("profile_" + p.id(), j.toString()).apply();
    }

    void delete(String id) {
        JSONArray ids = new JSONArray();
        for (Profile item : profiles()) if (!item.id().equals(id)) ids.put(item.id());
        data.edit().putString("profiles", ids.toString()).remove("profile_" + id)
                .remove("board_" + id).apply();
    }

    JSONObject board(String id) { return read("board_" + id); }

    void saveBoard(String id, JSONObject board) {
        if (profile(id) != null) data.edit().putString("board_" + id, board.toString()).apply();
    }

    Schedule schedule(int widget) {
        JSONObject j = read("widget_" + widget);
        if (j == null) return null;
        return new Schedule(j.optString("first"), j.optString("second"),
                LocalTime.parse(j.optString("change", "12:00")));
    }

    void schedule(int widget, Schedule schedule) throws JSONException {
        JSONObject j = new JSONObject().put("first", schedule.first()).put("second", schedule.second())
                .put("change", schedule.change().toString());
        data.edit().putString("widget_" + widget, j.toString()).apply();
    }

    boolean widgetGuideDismissed() { return data.getBoolean("widgetGuideDismissed", false); }

    void dismissWidgetGuide() { data.edit().putBoolean("widgetGuideDismissed", true).apply(); }

    long widgetRequest(int widget) { return data.getLong("widget_request_" + widget, 0); }

    String widgetError(int widget) { return data.getString("widget_error_" + widget, null); }

    void widgetRefreshState(int widget, long request, String error) {
        data.edit().putLong("widget_request_" + widget, request)
                .putString("widget_error_" + widget, error).apply();
    }

    void removeWidget(int widget) {
        data.edit().remove("widget_" + widget).remove("widget_request_" + widget)
                .remove("widget_error_" + widget).apply();
    }

    private JSONObject read(String key) {
        String raw = data.getString(key, null);
        if (raw == null) return null;
        try { return new JSONObject(raw); }
        catch (JSONException ignored) { return null; }
    }
}
