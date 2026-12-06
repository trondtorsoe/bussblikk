package no.entursanntid.android;

import android.app.job.*;
import android.content.*;
import android.os.PersistableBundle;
import java.util.concurrent.*;

public final class WidgetRefresh extends JobService {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    static void request(Context c, int widget) {
        PersistableBundle extras = new PersistableBundle();
        extras.putInt("widget", widget);
        c.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(widget,
                new ComponentName(c, WidgetRefresh.class)).setExtras(extras).setOverrideDeadline(0).build());
    }

    static void cancel(Context c, int widget) { c.getSystemService(JobScheduler.class).cancel(widget); }

    @Override public boolean onStartJob(JobParameters job) {
        int id = job.getExtras().getInt("widget");
        executor.execute(() -> {
            String notice = null;
            try {
                Store store = new Store(this);
                Store.Schedule schedule = store.schedule(id);
                Store.Profile profile = schedule == null ? null : store.profile(DeparturesWidget.active(schedule));
                if (profile != null) store.saveBoard(profile.id(), new EnturClient().board(profile));
                else notice = "Velg en lagret reise";
            } catch (Exception error) { notice = "Kunne ikke oppdatere · trykk ↻"; }
            try {
                DeparturesWidget.draw(this, id, notice);
            } finally {
                jobFinished(job, false);
            }
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) { return false; }
}
