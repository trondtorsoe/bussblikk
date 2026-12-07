package no.entursanntid.android;

import android.app.*;
import android.appwidget.*;
import android.content.*;
import android.net.Uri;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;
import org.json.*;
import java.time.*;
import java.time.format.DateTimeFormatter;

public final class DeparturesWidget extends AppWidgetProvider {
    static final long FRESH_MS = 120_000;
    static final String REFRESH = "no.entursanntid.android.REFRESH";
    static final String EXPIRE = "no.entursanntid.android.EXPIRE";
    static final String SWITCH = "no.entursanntid.android.SWITCH";
    static final String MAP = "no.entursanntid.android.MAP";

    @Override public void onUpdate(Context c, AppWidgetManager manager, int[] ids) {
        for (int id : ids) {
            WidgetRefresh.request(c, id);
        }
    }

    @Override public void onReceive(Context c, Intent intent) {
        String action = intent.getAction();
        int id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1);
        if (id != -1 && REFRESH.equals(action)) {
            WidgetRefresh.request(c, id);
        } else if (id != -1 && WidgetRefresh.TIMEOUT.equals(action)) {
            WidgetRefresh.timeout(c, id);
        } else if (id != -1 && EXPIRE.equals(action)) {
            draw(c, id);
        } else if (id != -1 && SWITCH.equals(action)) {
            WidgetRefresh.request(c, id);
        } else super.onReceive(c, intent);
    }

    @Override public void onDeleted(Context c, int[] ids) {
        Store store = new Store(c);
        AlarmManager manager = c.getSystemService(AlarmManager.class);
        for (int id : ids) {
            store.removeWidget(id);
            manager.cancel(event(c, id, EXPIRE));
            manager.cancel(event(c, id, SWITCH));
            WidgetRefresh.cancel(c, id);
        }
    }

    static String active(Store.Schedule schedule) {
        return schedule.active(LocalTime.now());
    }

    static PendingIntent event(Context c, int id, String action) {
        Intent intent = new Intent(c, DeparturesWidget.class).setAction(action)
                .setData(Uri.parse("entursanntid://widget/" + id + "/" + action))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        return PendingIntent.getBroadcast(c, id, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void draw(Context c, int id) {
        Store store = new Store(c);
        Store.Schedule schedule = store.schedule(id);
        if (schedule == null) return;
        Store.Profile profile = store.profile(active(schedule));
        JSONObject board = profile == null ? null : store.board(profile.id());
        long fetched = board == null ? 0 : board.optLong("fetched");
        long now = System.currentTimeMillis();
        boolean stale = fetched <= 0 || now - fetched >= FRESH_MS;
        RemoteViews view = new RemoteViews(c.getPackageName(), R.layout.widget);
        view.setTextViewText(R.id.title, profile == null ? "Velg reise" : profile.title());
        view.setViewVisibility(R.id.freshness, fetched > 0 ? View.VISIBLE : View.GONE);
        if (fetched > 0) {
            long age = Math.max(0, now - fetched);
            view.setChronometer(R.id.freshness, SystemClock.elapsedRealtime() - age,
                    "Sist hentet " + clock(fetched) + " · %s siden", true);
        }
        view.setOnClickPendingIntent(R.id.refresh, event(c, id, REFRESH));
        Intent open = new Intent(c, MainActivity.class).setData(Uri.parse("entursanntid://open/" + id));
        if (profile != null) open.putExtra("profile", profile.id());
        view.setOnClickPendingIntent(R.id.title, PendingIntent.getActivity(c, id, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        Intent rowsIntent = new Intent(c, MainActivity.class).setData(Uri.parse("entursanntid://rows/" + id));
        view.setPendingIntentTemplate(R.id.departures, PendingIntent.getActivity(c, id, rowsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE));

        RemoteViews.RemoteCollectionItems.Builder items = new RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1);
        JSONArray rows = board == null ? null : board.optJSONArray("rows");
        int visibleRows = 0;
        long nextRedraw = stale ? Long.MAX_VALUE : fetched + FRESH_MS;
        if (rows != null) {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject item = rows.optJSONObject(i);
                if (item == null) continue;
                long departure = departureMillis(item);
                if (departure <= now) continue;
                nextRedraw = Math.min(nextRedraw, departure);
                long minutes = (departure - now + 59_999) / 60_000;
                if (!stale) nextRedraw = Math.min(nextRedraw, departure - (minutes - 1) * 60_000);
                RemoteViews row = new RemoteViews(c.getPackageName(), R.layout.widget_row);
                int primary = stale ? 0xff9AA8B4 : 0xffFFF8E7;
                int secondary = stale ? 0xff9AA8B4 : 0xffBDD0DA;
                row.setTextColor(R.id.route, primary);
                row.setTextColor(R.id.detail, secondary);
                row.setTextColor(R.id.time, stale ? secondary : 0xffFFCB60);
                row.setTextColor(R.id.map, 0xffFFCB60);
                row.setTextViewText(R.id.route, item.optString("label"));
                row.setTextViewText(R.id.detail, detail(item));
                row.setTextViewText(R.id.time, departureLabel(departure)
                        + (stale ? "" : "\n" + minutes + " min"));
                row.setOnClickFillInIntent(R.id.row, new Intent().putExtra("profile", profile.id()));
                String map = item.optString("map");
                row.setViewVisibility(R.id.map, !stale && !map.isEmpty() ? View.VISIBLE : View.GONE);
                if (!stale && !map.isEmpty()) row.setOnClickFillInIntent(R.id.map,
                        new Intent().putExtra(MAP, map).putExtra("profile", profile.id()));
                items.addItem(i, row);
                visibleRows++;
            }
        }
        String status = store.widgetError(id);
        long request = store.widgetRequest(id);
        if (request > 0) status = WidgetRefresh.expired(request) ? WidgetRefresh.TIMED_OUT : "Henter fra Entur …";
        if (status == null) {
            if (profile == null) status = "Velg en lagret reise";
            else if (fetched <= 0) status = "Trykk ↻ for å hente avganger";
            else if (visibleRows == 0) status = "Ingen kommende avganger · trykk ↻";
            else if (stale) status = "Viser gamle data · trykk ↻";
        }
        view.setViewVisibility(R.id.status, status == null ? View.GONE : View.VISIBLE);
        view.setTextViewText(R.id.status, status);
        view.setRemoteAdapter(R.id.departures, items.build());
        AppWidgetManager.getInstance(c).updateAppWidget(id, view);

        AlarmManager alarm = c.getSystemService(AlarmManager.class);
        PendingIntent expiry = event(c, id, EXPIRE);
        if (nextRedraw == Long.MAX_VALUE) alarm.cancel(expiry);
        else alarm.set(AlarmManager.ELAPSED_REALTIME,
                SystemClock.elapsedRealtime() + Math.max(1, nextRedraw - System.currentTimeMillis()), expiry);
        if (!schedule.second().isEmpty()) {
            ZonedDateTime local = ZonedDateTime.now();
            ZonedDateTime change = local.toLocalDate().atTime(schedule.change()).atZone(local.getZone());
            ZonedDateTime midnight = local.toLocalDate().plusDays(1).atStartOfDay(local.getZone());
            alarm.set(AlarmManager.RTC, (change.isAfter(local) ? change : midnight).toInstant().toEpochMilli(),
                    event(c, id, SWITCH));
        } else alarm.cancel(event(c, id, SWITCH));
    }

    static String clock(long millis) {
        return Instant.ofEpochMilli(millis).atZone(BoardRules.OSLO).format(DateTimeFormatter.ofPattern("HH:mm"));
    }

    static long departureMillis(JSONObject row) {
        return row.optLong("departure", row.optLong("arrival"));
    }

    static String departureLabel(long millis) {
        ZonedDateTime arrival = Instant.ofEpochMilli(millis).atZone(BoardRules.OSLO);
        return arrival.toLocalDate().equals(LocalDate.now(BoardRules.OSLO)) ? clock(millis)
                : arrival.format(DateTimeFormatter.ofPattern("dd.MM. HH:mm"));
    }

    static String detail(JSONObject row) {
        String text = "Rutetid";
        if (row.optBoolean("live")) {
            long delay = row.optLong("delay");
            text = delay == 0 ? "I rute" : (Math.abs(delay) < 60 ? Math.abs(delay) + " sek" :
                    Math.round(Math.abs(delay) / 60.0) + " min") + (delay > 0 ? " forsinket" : " tidlig");
        }
        String platform = row.optString("platform");
        if (!platform.isBlank()) {
            text += (row.optBoolean("platformChanged") ? " · Ny plattform " : " · Plattform ") + platform;
        }
        if (row.has("nextStop")) text += " · " + row.optString("nextStop") + " · " +
                row.optInt("remaining") + " stopp" + (row.optBoolean("estimate") ? " (anslag)" : "");
        return text;
    }
}
