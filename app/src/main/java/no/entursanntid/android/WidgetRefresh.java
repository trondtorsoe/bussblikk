package no.entursanntid.android;

import android.app.AlarmManager;
import android.app.job.*;
import android.content.*;
import android.os.*;
import android.util.Log;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.*;
import org.json.JSONObject;

public final class WidgetRefresh extends JobService {
    static final String TIMEOUT = "no.entursanntid.android.REFRESH_TIMEOUT";
    static final String TIMED_OUT = "Fikk ikke svar fra Entur i tide · trykk ↻";
    private static final long TIMEOUT_MS = 15_000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final Map<JobParameters, Future<?>> running = new HashMap<>();

    static void request(Context context, int widget) {
        Store store = new Store(context);
        if (store.schedule(widget) == null) return;
        long previous = store.widgetRequest(widget);
        if (previous > 0 && !expired(previous)) return;
        long request = System.currentTimeMillis();
        store.widgetRefreshState(widget, request, null);

        PersistableBundle extras = new PersistableBundle();
        extras.putInt("widget", widget);
        extras.putLong("request", request);
        JobInfo job = new JobInfo.Builder(widget, new ComponentName(context, WidgetRefresh.class))
                .setExtras(extras).setOverrideDeadline(0).build();
        try {
            if (context.getSystemService(JobScheduler.class).schedule(job) != JobScheduler.RESULT_SUCCESS) {
                complete(context, widget, request, "Android kunne ikke starte oppdateringen · trykk ↻");
                return;
            }
        } catch (RuntimeException error) {
            Log.w("Bussblikk", "Kunne ikke starte widgetjobben", error);
            complete(context, widget, request, "Android kunne ikke starte oppdateringen · trykk ↻");
            return;
        }
        DeparturesWidget.draw(context, widget);
        Context app = context.getApplicationContext();
        MAIN.postDelayed(() -> timeout(app, widget), TIMEOUT_MS);
        app.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + TIMEOUT_MS, DeparturesWidget.event(app, widget, TIMEOUT));
    }

    static boolean expired(long request) {
        long age = System.currentTimeMillis() - request;
        return age >= TIMEOUT_MS || age < 0;
    }

    static void timeout(Context context, int widget) {
        long request = new Store(context).widgetRequest(widget);
        if (request > 0 && expired(request)) {
            complete(context, widget, request, TIMED_OUT);
            cancel(context, widget);
        }
    }

    static void cancel(Context context, int widget) {
        context.getSystemService(JobScheduler.class).cancel(widget);
        context.getSystemService(AlarmManager.class)
                .cancel(DeparturesWidget.event(context, widget, TIMEOUT));
    }

    private static void complete(Context context, int widget, long request, String error) {
        Store store = new Store(context);
        if (request <= 0 || store.widgetRequest(widget) != request) return;
        store.widgetRefreshState(widget, 0, error);
        context.getSystemService(AlarmManager.class)
                .cancel(DeparturesWidget.event(context, widget, TIMEOUT));
        DeparturesWidget.draw(context, widget);
    }

    @Override public boolean onStartJob(JobParameters job) {
        int widget = job.getExtras().getInt("widget");
        long request = job.getExtras().getLong("request");
        Store store = new Store(this);
        if (request <= 0 || store.widgetRequest(widget) != request) return false;
        if (expired(request)) {
            complete(this, widget, request, TIMED_OUT);
            return false;
        }
        Store.Schedule schedule = store.schedule(widget);
        Store.Profile profile = schedule == null ? null : store.profile(DeparturesWidget.active(schedule));
        if (profile == null) {
            complete(this, widget, request, "Velg en lagret reise");
            return false;
        }
        running.put(job, executor.submit(() -> {
            JSONObject board = null;
            String error = null;
            try {
                board = new EnturClient().board(profile);
            } catch (SocketTimeoutException timeout) {
                error = TIMED_OUT;
            } catch (Exception failure) {
                Log.w("Bussblikk", "Kunne ikke hente widgetavganger", failure);
                error = "Kunne ikke hente fra Entur · trykk ↻";
            }
            JSONObject result = board;
            String notice = error;
            MAIN.post(() -> {
                if (running.remove(job) == null) return;
                try {
                    if (store.widgetRequest(widget) == request) {
                        if (expired(request)) {
                            complete(this, widget, request, TIMED_OUT);
                        } else {
                            if (result != null) store.saveBoard(profile.id(), result);
                            complete(this, widget, request, notice);
                        }
                        Store.Schedule current = store.schedule(widget);
                        if (current != null && !profile.id().equals(DeparturesWidget.active(current))) {
                            request(this, widget);
                        }
                    }
                } finally {
                    jobFinished(job, false);
                }
            });
        }));
        return true;
    }

    @Override public boolean onStopJob(JobParameters job) {
        Future<?> work = running.remove(job);
        if (work != null) work.cancel(true);
        complete(this, job.getExtras().getInt("widget"), job.getExtras().getLong("request"),
                "Oppdateringen ble avbrutt · trykk ↻");
        return false;
    }

    @Override public void onDestroy() {
        executor.shutdownNow();
        running.clear();
        super.onDestroy();
    }
}
