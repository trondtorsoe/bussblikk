package no.entursanntid.android;

import android.app.*;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.widget.*;
import java.time.LocalTime;
import java.util.*;

public final class WidgetSetup extends Activity {
    @Override public void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        int id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1);
        setResult(RESULT_CANCELED);
        if (id < 0) { finish(); return; }
        Store store = new Store(this);
        List<Store.Profile> profiles = store.profiles();
        if (profiles.isEmpty()) {
            new AlertDialog.Builder(this).setMessage("Lagre en reise i Bussblikk først.")
                    .setPositiveButton("Åpne appen", (d, w) -> {
                        startActivity(new Intent(this, MainActivity.class));
                        finish();
                    }).setOnCancelListener(d -> finish()).show();
            return;
        }
        Store.Schedule old = store.schedule(id);
        ArrayList<String> titles = new ArrayList<>();
        for (Store.Profile p : profiles) titles.add(p.title());
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        list.setPadding(pad, pad * 2, pad, pad);
        setContentView(list);
        label(list, "Én widget for tur og retur");
        label(list, "Reise før byttetidspunktet");
        Spinner first = spinner(list, titles);
        label(list, "Reise fra byttetidspunktet");
        ArrayList<String> options = new ArrayList<>(titles);
        options.add(0, "Samme reise hele dagen");
        Spinner second = spinner(list, options);
        label(list, "Bytt klokka");
        Button change = new Button(this);
        LocalTime[] time = { old == null ? LocalTime.NOON : old.change() };
        change.setText(time[0].toString());
        change.setOnClickListener(v -> new TimePickerDialog(this, (view,h,m) -> {
            time[0] = LocalTime.of(h,m);
            change.setText(time[0].toString());
        }, time[0].getHour(),time[0].getMinute(),true).show());
        list.addView(change);
        CheckBox hide = new CheckBox(this);
        hide.setText("Skjul avganger når dataene er eldre enn 2 minutter");
        hide.setChecked(old != null && old.hide());
        list.addView(hide);
        if (old != null) for (int i=0; i<profiles.size(); i++) {
            if (profiles.get(i).id().equals(old.first())) first.setSelection(i);
            if (profiles.get(i).id().equals(old.second())) second.setSelection(i+1);
        }
        Button save = new Button(this);
        save.setText("Lagre widget");
        list.addView(save);
        save.setOnClickListener(v -> {
            try {
                String before = profiles.get(first.getSelectedItemPosition()).id();
                int after = second.getSelectedItemPosition();
                store.schedule(id, new Store.Schedule(before, after == 0 ? "" : profiles.get(after-1).id(),
                        time[0], hide.isChecked()));
                DeparturesWidget.draw(this,id,null);
                WidgetRefresh.request(this,id);
                setResult(RESULT_OK,new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id));
                finish();
            } catch (Exception error) { Toast.makeText(this,"Kunne ikke lagre widget",Toast.LENGTH_SHORT).show(); }
        });
    }

    private void label(LinearLayout layout, String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(16);
        layout.addView(label);
    }

    private Spinner spinner(LinearLayout layout, List<String> items) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, items);
        spinner.setAdapter(adapter);
        layout.addView(spinner);
        return spinner;
    }
}
