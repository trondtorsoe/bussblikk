package no.entursanntid.android;

import android.app.*;
import android.Manifest;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.appwidget.AppWidgetManager;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
    private static final int INK = 0xff172a3b, PAPER = 0xfff7f2e8, ACCENT = 0xfff0bd51;
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Store store;
    private LinearLayout root;
    private final Map<String, TextView> homeDepartures = new LinkedHashMap<>();
    private final Set<String> loadingHome = new HashSet<>();
    private String activeId;
    private boolean showAllTrips;
    private boolean sortByDistance;
    private String tripQuery = "";
    private boolean tripSearchVisible;
    private CancellationSignal sortLocation;
    private final Map<String, double[]> stopCoordinates = new HashMap<>();
    private Map<String, Float> stopDistances = Map.of();
    private String loadingId;
    private static final int NEARBY_PERMISSION = 21;
    private static final int SORT_LOCATION_PERMISSION = 22;
    private CancellationSignal nearbyLocation;
    private boolean visible;
    private boolean checkingForUpdate;
    private long nextUpdateCheck;
    private String offeredVersion;
    private String installedVersion;
    private ReleaseUpdate pendingUpdate;
    private boolean downloadingUpdate;
    private static final int INSTALL_PERMISSION = 23;
    private static final String WIDGET_INFO = "Én widget for tur og retur";
    private static final String WIDGET_GUIDE = "Legg til Bussblikk på Android-startskjermen. Velg to reiser i widgetoppsettet og når widgeten skal bytte, for eksempel til hjemreisen kl. 15.00.";
    private final Runnable poll = () -> refresh(false);

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        try {
            installedVersion = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            installedVersion = null;
        }
        getWindow().setDecorFitsSystemWindows(false);
        activeId = getIntent().getStringExtra("profile");
        openMap(getIntent().getStringExtra(DeparturesWidget.MAP));
        render(null);
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        refresh(false);
        checkForUpdate();
    }

    @Override protected void onStop() {
        visible = false;
        handler.removeCallbacks(poll);
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (nearbyLocation != null) nearbyLocation.cancel();
        if (sortLocation != null) sortLocation.cancel();
        io.shutdownNow();
        super.onDestroy();
    }

    private void checkForUpdate() {
        if (installedVersion == null || checkingForUpdate || SystemClock.elapsedRealtime() < nextUpdateCheck) return;
        checkingForUpdate = true;
        io.execute(() -> {
            ReleaseUpdate update = ReleaseUpdate.find(installedVersion);
            runOnUiThread(() -> {
                checkingForUpdate = false;
                if (!visible || isFinishing() || isDestroyed()) return;
                nextUpdateCheck = SystemClock.elapsedRealtime() + 300_000;
                if (update == null || downloadingUpdate || update.version().equals(offeredVersion)) return;
                offeredVersion = update.version();
                new AlertDialog.Builder(this)
                        .setTitle("Bussblikk " + update.version() + " er tilgjengelig")
                        .setMessage("Vil du oppdatere Bussblikk nå?")
                        .setNegativeButton("Senere", null)
                        .setPositiveButton("Oppdater", (dialog, which) -> updateApp(update)).show();
            });
        });
    }

    private void updateApp(ReleaseUpdate update) {
        if (downloadingUpdate) return;
        if (!getPackageManager().canRequestPackageInstalls()) {
            pendingUpdate = update;
            try {
                startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.fromParts("package", getPackageName(), null)), INSTALL_PERMISSION);
            } catch (ActivityNotFoundException error) {
                pendingUpdate = null;
                offeredVersion = null;
                toast("Kunne ikke åpne tillatelsen for appinstallasjon");
            }
            return;
        }
        downloadingUpdate = true;
        AlertDialog progress = new AlertDialog.Builder(this).setMessage("Laster ned Bussblikk …")
                .setCancelable(false).show();
        io.execute(() -> {
            Intent installer = null;
            try {
                installer = UpdateApk.download(this, update);
            } catch (java.io.IOException | SecurityException error) {
                android.util.Log.w("Bussblikk", "Oppdateringen kunne ikke lastes ned", error);
            }
            Intent result = installer;
            runOnUiThread(() -> {
                downloadingUpdate = false;
                if (isDestroyed() || isFinishing()) return;
                progress.dismiss();
                offeredVersion = null;
                if (result == null) {
                    toast("Kunne ikke laste ned oppdateringen. Prøv igjen senere.");
                    return;
                }
                try {
                    startActivity(result);
                } catch (ActivityNotFoundException | SecurityException error) {
                    toast("Kunne ikke åpne Androids installasjonsdialog");
                }
            });
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != INSTALL_PERMISSION || pendingUpdate == null) return;
        ReleaseUpdate update = pendingUpdate;
        pendingUpdate = null;
        if (getPackageManager().canRequestPackageInstalls()) updateApp(update);
        else {
            offeredVersion = null;
            toast("Tillat installasjon fra Bussblikk for å oppdatere i appen");
        }
    }

    private Store.Profile current() {
        return activeId == null ? null : store.profile(activeId);
    }

    private void render(String status) {
        homeDepartures.clear();
        Store.Profile profile = current();
        boolean allTrips = profile == null && showAllTrips;
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(24));
        View.OnApplyWindowInsetsListener insets = (v, i) -> {
            android.graphics.Insets safe = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(safe.left+dp(20), safe.top+dp(24), safe.right+dp(20), safe.bottom+dp(24));
            return i;
        };
        root.setOnApplyWindowInsetsListener(insets);
        if (allTrips) {
            root.setBackgroundColor(PAPER);
            setContentView(root);
        } else {
            ScrollView scroll = new ScrollView(this);
            scroll.setFillViewport(true);
            scroll.setBackgroundColor(PAPER);
            scroll.addView(root);
            setContentView(scroll);
        }
        root.requestApplyInsets();

        LinearLayout mast = new LinearLayout(this);
        mast.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.app_icon);
        icon.setContentDescription("Forside");
        icon.setTooltipText("Forside");
        setBorderlessBackground(icon);
        icon.setOnClickListener(v -> showHome());
        mast.addView(icon, new LinearLayout.LayoutParams(dp(54),dp(54)));
        TextView heading = text(getString(R.string.app_name), 29, INK, true);
        heading.setPadding(dp(12),0,0,0);
        mast.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        if (profile == null && !store.profiles().isEmpty()) {
            String label = sortByDistance ? "GPS-sortering på. Vis alfabetisk" : "Vis nærmeste reiser først";
            ImageButton sort = iconButton(android.R.drawable.ic_menu_mylocation, label, v -> toggleDistanceSort());
            if (sortByDistance) sort.setColorFilter(0xff176044);
            mast.addView(sort, iconSize());
        }
        mast.addView(iconButton(R.drawable.ic_menu, "Meny", this::showMenu), iconSize());
        root.addView(mast);

        if (allTrips) {
            renderAllTrips();
        } else if (profile == null) {
            renderHome();
        } else {
            renderTrip(profile, status);
        }
    }

    private void showAbout() {
        String version = installedVersion == null ? "" : "\n\nVersjon " + installedVersion;
        DailyTip tips = new DailyTip(this);
        String about = "Bussblikk er en gave til verden fra Trond Torsøe.\n\n"
                + "Bussblikk er en uavhengig app. Sanntidsdata leveres av Entur AS (NLOD)." + version;
        new AlertDialog.Builder(this)
                .setTitle("Om Bussblikk")
                .setMessage(about + "\n\n" + WIDGET_INFO + "\n" + WIDGET_GUIDE + "\n\nVisste du at …?\n" + tips.next())
                .setNegativeButton("Lukk", null)
                .setPositiveButton("Åpne GitHub", (clicked, which) -> {
                    Uri project = Uri.parse("https://github.com/trondtorsoe/bussblikk");
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, project));
                    } catch (ActivityNotFoundException error) {
                        toast("Ingen nettleser kan åpne GitHub");
                    }
                }).show();
        io.execute(tips::refresh);
    }

    private void shareApp() {
        Intent share = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Bussblikk for Android")
                .putExtra(Intent.EXTRA_TEXT, "Bussblikk viser buss- og togavganger på Android-startskjermen.\n"
                        + "Last ned: https://github.com/trondtorsoe/bussblikk/releases/latest");
        startActivity(Intent.createChooser(share, "Del Bussblikk"));
    }

    private void showMenu(View anchor) {
        LinearLayout items = new LinearLayout(this);
        items.setOrientation(LinearLayout.VERTICAL);
        items.setPadding(dp(8), dp(4), dp(8), dp(4));
        PopupWindow menu = new PopupWindow(items, dp(192), -2, true);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xF5FFF8E7);
        background.setCornerRadius(dp(14));
        menu.setBackgroundDrawable(background);
        menu.setElevation(dp(8));
        menu.setOutsideTouchable(true);
        if (activeId != null || showAllTrips) {
            addMenuItem(items, menu, android.R.drawable.ic_menu_revert, "Forside", this::showHome);
        }
        addMenuItem(items, menu, android.R.drawable.ic_menu_agenda, "Reiser", this::choose);
        addMenuItem(items, menu, android.R.drawable.ic_input_add, "Ny reise", this::search);
        addMenuItem(items, menu, android.R.drawable.ic_menu_share, "Del appen", this::shareApp);
        addMenuItem(items, menu, android.R.drawable.ic_menu_info_details, "Om Bussblikk", this::showAbout);
        menu.showAsDropDown(anchor, 0, dp(4), Gravity.END);
    }

    private void addMenuItem(LinearLayout items, PopupWindow menu, int icon, String label, Runnable action) {
        Button item = button(label, v -> {
            menu.dismiss();
            action.run();
        });
        setBorderlessBackground(item);
        item.setTextColor(INK);
        item.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        item.setMinimumHeight(dp(48));
        item.setPaddingRelative(dp(12), 0, dp(12), 0);
        item.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        item.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(INK));
        item.setCompoundDrawablePadding(dp(12));
        items.addView(item, new LinearLayout.LayoutParams(-1, -2));
    }

    private void renderHome() {
        List<Store.Profile> all = sortedTrips();
        if (all.isEmpty()) {
            LinearLayout welcome = new LinearLayout(this);
            welcome.setGravity(Gravity.CENTER_VERTICAL);
            welcome.setPadding(0, dp(20), 0, dp(28));
            welcome.addView(text("Velg «Ny reise» i menyen for å følge avganger.", 17, INK, false),
                    new LinearLayout.LayoutParams(0, -2, 1));
            TextView arrow = text("↑", 27, INK, true);
            arrow.setGravity(Gravity.CENTER);
            arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            welcome.addView(arrow, new LinearLayout.LayoutParams(dp(48), -2));
            root.addView(welcome);
        }
        if (!store.widgetGuideDismissed()) {
            LinearLayout guide = new LinearLayout(this);
            guide.setOrientation(LinearLayout.VERTICAL);
            LinearLayout heading = new LinearLayout(this);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.addView(text(WIDGET_INFO, 18, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
            Button close = button("×", v -> {
                store.dismissWidgetGuide();
                root.removeView(guide);
            });
            setBorderlessBackground(close);
            close.setContentDescription("Lukk widgetinformasjon");
            heading.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
            guide.addView(heading);
            guide.addView(text(WIDGET_GUIDE, 14, INK, false));
            root.addView(guide);
        }
        boolean hasPinnedTrip = false;
        for (Store.Profile profile : all) {
            if (!profile.showOnHome()) continue;
            hasPinnedTrip = true;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            setBorderlessBackground(card);
            card.setOnClickListener(v -> openTrip(profile.id()));
            card.setFocusable(true);
            card.addView(text(profile.title(), 18, INK, true));
            TextView departure = text(homeDeparture(store.board(profile.id()), false), 14, INK, false);
            homeDepartures.put(profile.id(), departure);
            card.addView(departure);
            root.addView(card);
        }
        if (!hasPinnedTrip && !all.isEmpty()) {
            root.addView(text("Ingen reiser vises på forsiden. Velg en reise under Reiser for å endre valget.",
                    17, INK, false));
        }
    }

    private void showHome() {
        showAllTrips = false;
        activeId = null;
        render(null);
        refresh(false);
    }

    private String homeDeparture(JSONObject board, boolean failed) {
        if (board == null) return failed ? "Kunne ikke hente avganger" : "Henter avganger …";
        long now = System.currentTimeMillis();
        boolean stale = now - board.optLong("fetched") >= DeparturesWidget.FRESH_MS;
        JSONArray rows = board.optJSONArray("rows");
        if (rows != null) {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                long time = DeparturesWidget.departureMillis(row);
                if (time < now) continue;
                return DeparturesWidget.departureLabel(time) + " · " + row.optString("label")
                        + (stale || failed ? " · kan være utdatert" : "");
            }
        }
        if (failed) return "Kunne ikke hente avganger";
        return stale ? "Henter avganger …" : "Ingen kommende avganger";
    }

    private void refreshHome() {
        for (Map.Entry<String, TextView> card : homeDepartures.entrySet()) {
            String id = card.getKey();
            JSONObject cached = store.board(id);
            card.getValue().setText(homeDeparture(cached, false));
            if (cached != null && System.currentTimeMillis() - cached.optLong("fetched") < DeparturesWidget.FRESH_MS) continue;
            Store.Profile profile = store.profile(id);
            if (profile == null || !loadingHome.add(id)) continue;
            io.execute(() -> {
                JSONObject result = null;
                try { result = new EnturClient().board(profile); }
                catch (Exception ignored) { }
                JSONObject board = result;
                runOnUiThread(() -> {
                    loadingHome.remove(id);
                    if (isDestroyed() || !sameConfiguration(profile, store.profile(id))) return;
                    JSONObject current = store.board(id);
                    if (board != null && (current == null || board.optLong("fetched") >= current.optLong("fetched"))) {
                        store.saveBoard(id, board);
                    }
                    TextView departure = homeDepartures.get(id);
                    if (departure != null) departure.setText(homeDeparture(store.board(id), board == null));
                });
            });
        }
    }

    private void openTrip(String id) {
        activeId = id;
        render(null);
        refresh(false);
    }

    private void renderTrip(Store.Profile profile, String status) {
        LinearLayout tripHeader = new LinearLayout(this);
        tripHeader.setGravity(Gravity.CENTER_VERTICAL);
        tripHeader.setPadding(0, dp(10), 0, 0);
        tripHeader.addView(text(profile.title(), 23, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        tripHeader.addView(iconButton(android.R.drawable.ic_popup_sync, "Oppdater", v -> refresh(true)), iconSize());
        tripHeader.addView(iconButton(android.R.drawable.ic_menu_edit, "Rediger", v ->
                loadConnections(new EnturClient.Stop(profile.stop(), profile.stopName()), profile)), iconSize());
        root.addView(tripHeader);
        root.addView(text(profile.stopName() + "  ·  " + profile.minutes() + " min",14,INK,false));
        JSONObject board = store.board(profile.id());
        long fetched = board == null ? 0 : board.optLong("fetched");
        String age = fetched == 0 ? "Venter på avganger" : "Sist hentet " + DeparturesWidget.clock(fetched)
                + (System.currentTimeMillis()-fetched >= DeparturesWidget.FRESH_MS ? " · kan være utdatert" : "");
        root.addView(text(status == null ? age : status + " · " + age, 13, INK, false));
        if (board == null) return;
        JSONArray rows = board.optJSONArray("rows");
        if (rows == null || rows.length()==0) {
            root.addView(text("Ingen kommende avganger for de valgte linjene.",16,INK,false));
            return;
        }
        boolean inFirst = true;
        root.addView(text("Førstkommende",16,INK,true));
        for (int i=0; i<rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (!row.optBoolean("group") && inFirst) {
                root.addView(text("Deretter",16,INK,true));
                inFirst = false;
            }
            root.addView(rowView(row));
        }
    }

    private View rowView(JSONObject row) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(14),dp(12),dp(14),dp(12));
        GradientDrawable background = new GradientDrawable();
        background.setColor(INK);
        background.setCornerRadius(dp(16));
        tile.setBackground(background);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1,-2);
        params.setMargins(0,dp(7),0,dp(3));
        tile.setLayoutParams(params);
        LinearLayout top = new LinearLayout(this);
        top.addView(text(row.optString("label"),17,PAPER,true),new LinearLayout.LayoutParams(0,-2,1));
        top.addView(text(DeparturesWidget.departureLabel(DeparturesWidget.departureMillis(row)),20,ACCENT,true));
        tile.addView(top);
        long planned = row.optLong("plannedDeparture");
        String detail = DeparturesWidget.detail(row);
        if (planned > 0 && planned / 60_000 != DeparturesWidget.departureMillis(row) / 60_000) {
            detail = "Planlagt " + DeparturesWidget.departureLabel(planned) + " · " + detail;
        }
        tile.addView(text(detail,14,PAPER,false));
        long until = DeparturesWidget.departureMillis(row)-System.currentTimeMillis();
        if (until >= 0) tile.addView(text("Om "+((until+59999)/60000)+" min",14,PAPER,false));
        String map = row.optString("map");
        if (!map.isEmpty()) {
            TextView link = text("↗ Vis på kart · posisjon "+DeparturesWidget.clock(row.optLong("positionAt")),14,ACCENT,true);
            link.setPadding(0,dp(8),0,dp(5));
            link.setOnClickListener(v -> openMap(map));
            tile.addView(link);
        }
        return tile;
    }

    private void refresh(boolean showLoading) {
        handler.removeCallbacks(poll);
        if (!visible) return;
        Store.Profile profile = current();
        if (profile == null) {
            refreshHome();
            return;
        }
        if (profile.id().equals(loadingId)) return;
        loadingId = profile.id();
        if (showLoading) render("Henter fra Entur …");
        io.execute(() -> {
            JSONObject result = null;
            try { result = new EnturClient().board(profile); }
            catch (Exception ignored) { }
            JSONObject board = result;
            runOnUiThread(() -> {
                if (profile.id().equals(loadingId)) loadingId = null;
                if (isDestroyed()) return;
                if (board != null && profile.equals(store.profile(profile.id()))) {
                    store.saveBoard(profile.id(),board);
                    redrawWidgets();
                } else if (board != null && sameConfiguration(profile,store.profile(profile.id()))) {
                    store.saveBoard(profile.id(),board);
                    redrawWidgets();
                }
                if (!profile.id().equals(activeId)) return;
                render(board == null ? "Kunne ikke hente nye data" : null);
                JSONArray rows = board == null ? null : board.optJSONArray("rows");
                JSONObject row = rows == null ? null : rows.optJSONObject(0);
                long wait = row == null ? (board == null ? 60 : 900) : BoardRules.refreshSeconds(
                        Math.max(0,(DeparturesWidget.departureMillis(row)-System.currentTimeMillis())/1000),row.optBoolean("live"));
                if (visible) handler.postDelayed(poll,Math.max(5,wait)*1000);
            });
        });
    }

    private boolean sameConfiguration(Store.Profile a, Store.Profile b) {
        return b != null && a.stop().equals(b.stop()) && a.lines().toString().equals(b.lines().toString())
                && a.destination().equals(b.destination()) && a.minutes()==b.minutes();
    }

    private void redrawWidgets() {
        AppWidgetManager manager = AppWidgetManager.getInstance(this);
        for (int id : manager.getAppWidgetIds(new ComponentName(this,DeparturesWidget.class)))
            DeparturesWidget.draw(this, id);
    }

    private void choose() {
        activeId = null;
        showAllTrips = true;
        handler.removeCallbacks(poll);
        render(null);
    }

    private void renderAllTrips() {
        List<Store.Profile> all = sortedTrips();
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.addView(text("Alle reiser", 20, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(toolbar);

        EditText query = new EditText(this);
        query.setSingleLine();
        query.setHint("Søk etter reisenavn eller stoppested");
        query.setInputType(InputType.TYPE_CLASS_TEXT);
        query.setText(tripQuery);
        query.setVisibility(tripSearchVisible ? View.VISIBLE : View.GONE);
        root.addView(query);
        android.view.inputmethod.InputMethodManager keyboard = getSystemService(android.view.inputmethod.InputMethodManager.class);
        toolbar.addView(iconButton(android.R.drawable.ic_menu_search, "Søk i reiser", v -> {
            if (query.getVisibility() == View.VISIBLE) {
                keyboard.hideSoftInputFromWindow(query.getWindowToken(), 0);
                tripQuery = "";
                query.setText("");
                tripSearchVisible = false;
                query.setVisibility(View.GONE);
            } else {
                tripSearchVisible = true;
                query.setVisibility(View.VISIBLE);
                query.requestFocus();
                query.post(() -> keyboard.showSoftInput(query, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT));
            }
        }), iconSize());

        ListView list = new ListView(this);
        TextView empty = text("Ingen lagrede reiser", 16, INK, false);
        empty.setGravity(Gravity.CENTER);
        FrameLayout results = new FrameLayout(this);
        results.addView(list, new FrameLayout.LayoutParams(-1, -1));
        results.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        root.addView(results, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setEmptyView(empty);

        List<Store.Profile> filtered = new ArrayList<>();
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        list.setAdapter(adapter);
        Runnable filter = () -> {
            String term = query.getText().toString().strip().toLowerCase(Locale.ROOT);
            filtered.clear();
            adapter.setNotifyOnChange(false);
            adapter.clear();
            for (Store.Profile profile : all) {
                String label = profile.title() + "\n" + profile.stopName();
                if (!label.toLowerCase(Locale.ROOT).contains(term)) continue;
                filtered.add(profile);
                adapter.add(label);
            }
            empty.setText(all.isEmpty() ? "Ingen lagrede reiser" : "Ingen reiser matcher søket");
            adapter.notifyDataSetChanged();
            list.setSelection(0);
        };
        filter.run();
        query.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable text) { tripQuery = text.toString(); filter.run(); }
        });

        list.setOnItemClickListener((parent, row, position, id) -> {
            keyboard.hideSoftInputFromWindow(query.getWindowToken(), 0);
            openTrip(filtered.get(position).id());
        });
    }

    private void search() {
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setHint("Holdeplass eller stasjon");
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), 0, dp(20), 0);
        form.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Ny reise").setView(form)
                .setNegativeButton("Avbryt", null).setPositiveButton("Søk", (d, n) -> {
                    String query = input.getText().toString().trim();
                    if (!query.isEmpty()) findStops(() -> new EnturClient().search(query), "Velg stopp");
                }).create();
        form.addView(button("Finn stoppesteder i nærheten", v -> {
            dialog.dismiss();
            findNearby();
        }));
        dialog.show();
    }

    private List<Store.Profile> sortedTrips() {
        List<Store.Profile> trips = store.profiles();
        java.text.Collator norwegian = java.text.Collator.getInstance(Locale.forLanguageTag("nb-NO"));
        norwegian.setStrength(java.text.Collator.SECONDARY);
        Comparator<Store.Profile> alphabetical = Comparator.comparing(Store.Profile::title, norwegian);
        trips.sort(sortByDistance
                ? Comparator.<Store.Profile>comparingDouble(p -> stopDistances.getOrDefault(p.stop(), Float.POSITIVE_INFINITY))
                        .thenComparing(alphabetical)
                : alphabetical);
        return trips;
    }

    private String locationProvider(LocationManager manager) {
        String provider = manager.isProviderEnabled(LocationManager.FUSED_PROVIDER)
                ? LocationManager.FUSED_PROVIDER : LocationManager.NETWORK_PROVIDER;
        if (!manager.isProviderEnabled(provider)
                && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            provider = LocationManager.GPS_PROVIDER;
        }
        return provider;
    }

    private void toggleDistanceSort() {
        if (sortByDistance) {
            sortByDistance = false;
            if (sortLocation != null) sortLocation.cancel();
            stopDistances = Map.of();
            render(null);
            refresh(false);
        } else if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, SORT_LOCATION_PERMISSION);
        } else {
            locateForSorting();
        }
    }

    private void locateForSorting() {
        LocationManager manager = getSystemService(LocationManager.class);
        String provider = locationProvider(manager);
        if (!manager.isProviderEnabled(provider)) {
            toast("Slå på posisjon for å sortere etter avstand");
            return;
        }
        CancellationSignal signal = new CancellationSignal();
        sortLocation = signal;
        sortByDistance = true;
        render(null);
        refresh(false);
        toast("Finner nærmeste stoppesteder …");
        Runnable timeout = () -> {
            if (!signal.isCanceled() && !isDestroyed()) distanceSortFailed("Fant ingen posisjon");
        };
        handler.postDelayed(timeout, 15_000);
        try {
            manager.getCurrentLocation(provider, signal, getMainExecutor(), location -> {
                handler.removeCallbacks(timeout);
                if (signal.isCanceled() || isDestroyed()) return;
                if (location == null) {
                    distanceSortFailed("Fant ingen posisjon");
                    return;
                }
                loadStopDistances(location, signal);
            });
        } catch (IllegalArgumentException | SecurityException error) {
            handler.removeCallbacks(timeout);
            distanceSortFailed("Kunne ikke hente posisjon");
        }
    }

    private void loadStopDistances(android.location.Location location, CancellationSignal signal) {
        Set<String> ids = new LinkedHashSet<>();
        for (Store.Profile profile : store.profiles()) ids.add(profile.stop());
        Map<String, double[]> coordinates = new HashMap<>(stopCoordinates);
        List<String> missing = new ArrayList<>(ids);
        missing.removeAll(coordinates.keySet());
        io.execute(() -> {
            EnturClient client = new EnturClient();
            for (int first = 0; first < missing.size(); first += 25) {
                if (signal.isCanceled()) return;
                try {
                    coordinates.putAll(client.stopCoordinates(missing.subList(first, Math.min(first + 25, missing.size()))));
                } catch (Exception ignored) { }
            }
            Map<String, Float> distances = new HashMap<>();
            float[] distance = new float[1];
            for (String id : ids) {
                double[] point = coordinates.get(id);
                if (point == null) continue;
                android.location.Location.distanceBetween(location.getLatitude(), location.getLongitude(),
                        point[0], point[1], distance);
                distances.put(id, distance[0]);
            }
            runOnUiThread(() -> {
                if (signal.isCanceled() || isDestroyed()) return;
                stopCoordinates.putAll(coordinates);
                if (distances.isEmpty()) {
                    distanceSortFailed("Fant ingen koordinater for stoppestedene");
                    return;
                }
                stopDistances = distances;
                if (current() == null) {
                    render(null);
                    refresh(false);
                }
            });
        });
    }

    private void distanceSortFailed(String message) {
        sortLocation.cancel();
        sortByDistance = false;
        stopDistances = Map.of();
        toast(message + " · viser alfabetisk");
        if (current() == null) {
            render(null);
            refresh(false);
        }
    }

    private void findNearby() {
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, NEARBY_PERMISSION);
            return;
        }
        LocationManager manager = getSystemService(LocationManager.class);
        String provider = locationProvider(manager);
        if (!manager.isProviderEnabled(provider)) {
            toast("Slå på posisjon eller søk etter stoppnavn");
            search();
            return;
        }
        if (nearbyLocation != null) nearbyLocation.cancel();
        CancellationSignal signal = new CancellationSignal();
        nearbyLocation = signal;
        ProgressDialog progress = ProgressDialog.show(this, null, "Finner posisjonen din …", true, true,
                d -> signal.cancel());
        Runnable timeout = () -> {
            if (isDestroyed() || signal.isCanceled()) return;
            signal.cancel();
            failed(progress, "Fant ingen posisjon. Prøv igjen eller søk etter stoppnavn.");
            search();
        };
        handler.postDelayed(timeout, 15_000);
        try {
            manager.getCurrentLocation(provider, signal, getMainExecutor(), location -> {
                handler.removeCallbacks(timeout);
                if (signal.isCanceled() || isDestroyed()) return;
                progress.dismiss();
                if (location == null) {
                    toast("Fant ingen posisjon. Søk etter stoppnavn.");
                    search();
                    return;
                }
                double latitude = location.getLatitude();
                double longitude = location.getLongitude();
                findStops(() -> new EnturClient().nearby(latitude, longitude), "Stoppesteder i nærheten");
            });
        } catch (IllegalArgumentException | SecurityException error) {
            handler.removeCallbacks(timeout);
            progress.dismiss();
            toast("Kunne ikke hente posisjonen. Søk etter stoppnavn.");
            search();
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == SORT_LOCATION_PERMISSION) {
            if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                locateForSorting();
            } else {
                toast("Posisjon er avslått · viser alfabetisk");
            }
            return;
        }
        if (code != NEARBY_PERMISSION) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            findNearby();
        } else {
            toast("Du kan fortsatt søke etter stoppnavn");
            search();
        }
    }

    private void findStops(Callable<List<EnturClient.Stop>> lookup, String title) {
        ProgressDialog progress = ProgressDialog.show(this, null, "Søker etter stopp …", true, false);
        io.execute(() -> {
            try {
                List<EnturClient.Stop> stops = lookup.call();
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    progress.dismiss();
                    if (stops.isEmpty()) {
                        toast("Fant ingen stopp. Prøv å søke etter stoppnavn.");
                        search();
                        return;
                    }
                    new AlertDialog.Builder(this).setTitle(title)
                            .setItems(stops.stream().map(EnturClient.Stop::name).toArray(String[]::new),
                                    (dialog, i) -> loadConnections(stops.get(i), null))
                            .setNegativeButton("Avbryt", null).show();
                });
            } catch (Exception error) { failed(progress, "Søket hos Entur feilet."); }
        });
    }

    private void loadConnections(EnturClient.Stop stop, Store.Profile existing) {
        ProgressDialog progress = ProgressDialog.show(this,null,"Henter linjer for neste uke …",true,false);
        io.execute(() -> {
            try {
                List<EnturClient.Choice> routes = new EnturClient().choices(stop.id());
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    progress.dismiss();
                    if (routes.isEmpty()) { toast("Ingen buss- eller togavganger funnet"); return; }
                    boolean[] selected=new boolean[routes.size()];
                    if (existing != null) for(int i=0;i<routes.size();i++)
                        for(int j=0;j<existing.lines().length();j++)
                            if(routes.get(i).key().equals(existing.lines().optString(j))) selected[i]=true;
                    new AlertDialog.Builder(this).setTitle("Velg linjer og retninger")
                            .setMultiChoiceItems(routes.stream().map(EnturClient.Choice::label).toArray(String[]::new),
                                    selected,(d,i,checked)->selected[i]=checked)
                            .setNegativeButton("Avbryt",null).setPositiveButton("Neste",(d,i)-> {
                                JSONArray keys=new JSONArray();
                                for(int j=0;j<routes.size();j++) if(selected[j]) keys.put(routes.get(j).key());
                                if(keys.length()==0) { toast("Velg minst én linje"); return; }
                                finishSetup(stop,existing,keys);
                            }).show();
                });
            } catch (Exception error) { failed(progress,"Kunne ikke hente linjene fra Entur."); }
        });
    }

    private void finishSetup(EnturClient.Stop stop, Store.Profile old, JSONArray keys) {
        LinearLayout form=new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18),0,dp(18),0);
        EditText name=field(form,"Navn på reisen",old==null?stop.name().split(", ",2)[0]:old.title(),false);
        EditText dest=field(form,"Felles destinasjonstekst (valgfritt)",old==null?"":old.destination(),false);
        EditText time=field(form,"Tidsvindu i minutter",old==null?"15":Integer.toString(old.minutes()),true);
        CheckBox showOnHome = new CheckBox(this);
        showOnHome.setText("Vis på forsiden");
        showOnHome.setChecked(old == null || old.showOnHome());
        form.addView(showOnHome);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Reiseoppsett").setView(form)
                .setNegativeButton("Avbryt",null).setPositiveButton("Lagre",null).create();
        if(old!=null) dialog.setButton(AlertDialog.BUTTON_NEUTRAL,"Slett",(d,w)->
                new AlertDialog.Builder(this).setMessage("Slette denne lagrede reisen?")
                        .setNegativeButton("Avbryt",null).setPositiveButton("Slett",(dd,ww)->{
                            store.delete(old.id()); redrawWidgets(); showHome();
                        }).show());
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            int minutes;
            try { minutes=Integer.parseInt(time.getText().toString()); }
            catch(NumberFormatException error){ time.setError("Skriv et antall minutter"); return; }
            if(minutes<1 || minutes>1440){ time.setError("Velg fra 1 til 1440"); return; }
            String title=name.getText().toString().trim();
            if(title.isEmpty()) title=stop.name().split(", ",2)[0];
            try {
                String id=old==null?UUID.randomUUID().toString():old.id();
                store.save(new Store.Profile(id,title,stop.id(),stop.name(),keys,dest.getText().toString().trim(),minutes,showOnHome.isChecked()));
                activeId=id;
                dialog.dismiss();
                render(null);
                refresh(true);
            } catch (JSONException error) { toast("Kunne ikke lagre reisen"); }
        });
    }

    private EditText field(LinearLayout form,String label,String value,boolean number){
        form.addView(text(label,14,INK,true));
        EditText field=new EditText(this);
        field.setSingleLine();
        if(number)field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setText(value);
        form.addView(field);
        return field;
    }

    private void failed(ProgressDialog progress,String message){
        runOnUiThread(()->{if(!isDestroyed()){progress.dismiss();toast(message);}});
    }

    private void openMap(String url){
        if(url==null || !url.startsWith("https://www.google.com/maps/search/?api=1&query="))return;
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (ActivityNotFoundException e){ toast("Ingen app kan åpne kartlenken"); }
    }

    private LinearLayout.LayoutParams iconSize() {
        return new LinearLayout.LayoutParams(dp(48), dp(48));
    }

    private ImageButton iconButton(int icon, String label, View.OnClickListener click) {
        ImageButton button = new ImageButton(this);
        setBorderlessBackground(button);
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setImageResource(icon);
        button.setColorFilter(INK);
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setOnClickListener(click);
        return button;
    }

    private void setBorderlessBackground(View view) {
        android.util.TypedValue value = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, value, true);
        view.setBackgroundResource(value.resourceId);
    }

    private Button button(String label,View.OnClickListener click){
        Button button=new Button(this);button.setText(label);button.setAllCaps(false);button.setOnClickListener(click);return button;
    }
    private TextView text(String value,int size,int color,boolean bold){
        TextView text=new TextView(this);
        text.setText(value);text.setTextSize(size);text.setTextColor(color);
        if(bold)text.setTypeface(null,Typeface.BOLD);
        return text;
    }
    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private void toast(String value){Toast.makeText(this,value,Toast.LENGTH_SHORT).show();}
}
