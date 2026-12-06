package no.entursanntid.android;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

final class DailyTip {
    private static final List<String> BUILT_IN = List.of(
            "Bussblikk viser førstkommende buss selv om den er utenfor tidsvinduet ditt.",
            "Du kan la samme widget bytte til en annen reise på et klokkeslett du velger.",
            "Du kan velge hvilke lagrede reiser som skal vises på forsiden.",
            "Klokkeslettet i widgeten viser når avgangsdataene sist ble hentet.");
    private static final String URL_PATH =
            "https://raw.githubusercontent.com/trondtorsoe/entur-sanntid-android/main/dagstips.txt";
    private final SharedPreferences data;

    DailyTip(Context context) {
        data = context.getSharedPreferences("daily_tip", Context.MODE_PRIVATE);
    }

    String today() {
        long day = LocalDate.now().toEpochDay();
        long start = data.getLong("first_day", day);
        if (!data.contains("first_day")) data.edit().putLong("first_day", start).apply();
        List<String> tips = new ArrayList<>(BUILT_IN);
        for (String tip : data.getString("tips", "").split("\\R")) {
            if (!tip.isBlank() && !tips.contains(tip)) tips.add(tip);
        }
        return tips.get((int) Math.floorMod(day - start, (long) tips.size()));
    }

    boolean refresh() {
        long day = LocalDate.now().toEpochDay();
        if (data.getLong("checked_day", Long.MIN_VALUE) == day) return false;
        data.edit().putLong("checked_day", day).apply();
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(URL_PATH).openConnection();
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(4000);
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return false;
            try (InputStream input = connection.getInputStream()) {
                byte[] buffer = new byte[16_385];
                int count = 0;
                while (count < buffer.length) {
                    int read = input.read(buffer, count, buffer.length - count);
                    if (read == -1) break;
                    count += read;
                }
                if (count == buffer.length) return false;
                List<String> valid = new ArrayList<>();
                for (String line : new String(buffer, 0, count, StandardCharsets.UTF_8).split("\\R")) {
                    String tip = line.trim();
                    if (!tip.isEmpty() && tip.length() <= 220) valid.add(tip);
                }
                if (valid.isEmpty()) return false;
                data.edit().putString("tips", String.join("\n", valid)).apply();
                return true;
            }
        } catch (IOException ignored) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
