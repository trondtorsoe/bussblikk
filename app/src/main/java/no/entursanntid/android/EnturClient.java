package no.entursanntid.android;

import android.net.Uri;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

final class EnturClient {
    record Stop(String id, String name) {}
    record Choice(String key, String label) {}
    private static final String BASE = "https://api.entur.io";
    private static final String PLAN = "/journey-planner/v3/graphql";
    private static final String GPS = "/realtime/v2/vehicles/graphql";
    private static final String BOARD = """
        query Board($id: String!, $filters: [EstimatedCallFilterInput!]!,
                    $start: DateTime, $seconds: Int!, $perLine: Int) {
          stopPlace(id: $id) {
            estimatedCalls(startTime: $start, timeRange: $seconds, numberOfDepartures: 500,
              numberOfDeparturesPerLineAndDestinationDisplay: $perLine, filters: $filters) {
              date stopPositionInPattern forBoarding cancellation notExpectedArrival
              notExpectedDeparture realtime aimedDepartureTime expectedDepartureTime
              quay { id publicCode }
              scheduledQuay { id }
              serviceJourney { id directionType line { id name publicCode transportMode } }
              destinationDisplay { frontText }
            }
          }
        }
        """;
    private static final String TRIP = """
        query Trip($id: String!, $date: Date!) {
          serviceJourney(id: $id) {
            estimatedCalls(date: $date) {
              stopPositionInPattern cancellation notExpectedArrival
              expectedArrivalTime actualArrivalTime actualDepartureTime
              quay { name stopPlace { name } }
            }
          }
        }
        """;
    private static final String POSITION = """
        query Position($id: String!, $date: String!) {
          vehicles(serviceJourneyId: $id, date: $date) {
            serviceJourney { id } lastUpdated location { latitude longitude }
          }
        }
        """;

    List<Stop> search(String name) throws Exception {
        return geocode("/geocoder/v3/autocomplete?layers=stopPlace&limit=20&q=" + Uri.encode(name));
    }

    List<Stop> nearby(double latitude, double longitude) throws Exception {
        return geocode("/geocoder/v3/reverse?layers=stopPlace&limit=15&radius=3"
                + "&lat=" + latitude + "&lon=" + longitude);
    }

    Map<String, double[]> stopCoordinates(List<String> ids) throws Exception {
        JSONArray features = request("/geocoder/v3/place?ids=" + Uri.encode(String.join(",", ids)), null)
                .getJSONArray("features");
        Map<String, double[]> points = new HashMap<>();
        for (int i = 0; i < features.length(); i++) {
            JSONObject feature = features.getJSONObject(i);
            String id = feature.getJSONObject("properties").optString("id");
            JSONArray coordinates = feature.getJSONObject("geometry").getJSONArray("coordinates");
            double lat = coordinates.optDouble(1);
            double lon = coordinates.optDouble(0);
            if (ids.contains(id) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180) {
                points.put(id, new double[]{lat, lon});
            }
        }
        return points;
    }

    private List<Stop> geocode(String path) throws Exception {
        JSONArray features = request(path, null).getJSONArray("features");
        Map<String, Stop> result = new LinkedHashMap<>();
        for (int i = 0; i < features.length(); i++) {
            JSONObject p = features.getJSONObject(i).getJSONObject("properties");
            String id = p.getString("id");
            JSONObject names = p.optJSONObject("names");
            if (id.startsWith("NSR:StopPlace:") && names != null) {
                String name = names.optString("display", names.optString("default"));
                if (!name.isBlank()) result.putIfAbsent(id, new Stop(id, name));
            }
        }
        return new ArrayList<>(result.values());
    }

    List<Choice> choices(String id) throws Exception {
        Map<String, Choice> result = new LinkedHashMap<>();
        Instant now = Instant.now();
        for (int day = 0; day < 7; day++) {
            for (JSONObject call : calls(id, Set.of(), now.plusSeconds(day * 86400L), 86400)) {
                String key = key(call);
                result.putIfAbsent(key, new Choice(key, label(call, "")));
            }
        }
        return result.values().stream().sorted(Comparator.comparing(Choice::label)).collect(java.util.stream.Collectors.toList());
    }

    JSONObject board(Store.Profile profile) throws Exception {
        Set<String> keys = new HashSet<>();
        Set<String> lines = new HashSet<>();
        for (int i = 0; i < profile.lines().length(); i++) {
            JSONArray key = new JSONArray(profile.lines().getString(i));
            keys.add(key.toString());
            lines.add(key.getString(0));
        }
        List<JSONObject> raw = calls(profile.stop(), lines, null, 604800);
        Instant fetched = Instant.now();
        Set<String> seen = new HashSet<>();
        List<JSONObject> upcoming = new ArrayList<>();
        for (JSONObject call : raw.stream().sorted(Comparator.comparing(EnturClient::departure)).collect(java.util.stream.Collectors.toList())) {
            String trip = call.getString("date") + ":" + call.getJSONObject("serviceJourney").getString("id");
            if (!departure(call).isBefore(fetched) && keys.contains(key(call)) && seen.add(trip)) upcoming.add(call);
        }
        List<JSONObject> selected = BoardRules.window(upcoming, EnturClient::departure, fetched, profile.minutes());
        JSONArray rows = new JSONArray();
        Instant first = selected.isEmpty() ? null : departure(selected.get(0));
        for (int i = 0; i < selected.size(); i++) {
            JSONObject call = selected.get(i);
            Instant expected = departure(call);
            Instant planned = Instant.parse(call.getString("aimedDepartureTime"));
            JSONObject row = new JSONObject().put("label", label(call, profile.destination()))
                    .put("departure", expected.toEpochMilli()).put("plannedDeparture", planned.toEpochMilli())
                    .put("live", call.getBoolean("realtime")).put("group", expected.isBefore(first.plusSeconds(100)));
            if (call.getBoolean("realtime")) {
                row.put("delay", Duration.between(planned, expected).getSeconds());
            }
            JSONObject quay = call.optJSONObject("quay");
            JSONObject scheduled = call.optJSONObject("scheduledQuay");
            String platform = str(quay, "publicCode");
            if (!platform.isBlank()) {
                row.put("platform", platform);
                row.put("platformChanged", scheduled != null && !str(quay, "id").equals(str(scheduled, "id")));
            }
            if (i == 0) enrich(call, profile.stopName().split(", ", 2)[0], fetched, row);
            rows.put(row);
        }
        return new JSONObject().put("fetched", fetched.toEpochMilli()).put("rows", rows);
    }

    private void enrich(JSONObject target, String stop, Instant now, JSONObject row) throws JSONException {
        String id = target.getJSONObject("serviceJourney").getString("id");
        JSONObject variables = new JSONObject().put("id", id).put("date", target.getString("date"));
        try {
            JSONObject trip = graphql(PLAN, TRIP, variables).optJSONObject("serviceJourney");
            if (trip != null) addStops(trip.getJSONArray("estimatedCalls"), target, stop, now, row);
        } catch (Exception ignored) { }
        try {
            JSONArray vehicles = graphql(GPS, POSITION, variables).getJSONArray("vehicles");
            long latest = 0;
            for (int i = 0; i < vehicles.length(); i++) {
                JSONObject v = vehicles.getJSONObject(i);
                JSONObject journey = v.optJSONObject("serviceJourney");
                JSONObject loc = v.optJSONObject("location");
                if (journey == null || !id.equals(journey.optString("id")) || loc == null) continue;
                long when = Instant.parse(v.getString("lastUpdated")).toEpochMilli();
                double lat = loc.optDouble("latitude", Double.NaN), lon = loc.optDouble("longitude", Double.NaN);
                if (when > latest && Math.abs(lat) <= 90 && Math.abs(lon) <= 180) {
                    latest = when;
                    row.put("positionAt", when).put("map", "https://www.google.com/maps/search/?api=1&query=" + lat + "," + lon);
                }
            }
        } catch (Exception ignored) { }
    }

    private void addStops(JSONArray calls, JSONObject target, String stop, Instant now, JSONObject row) throws JSONException {
        int position = target.getInt("stopPositionInPattern");
        SortedMap<Integer, JSONObject> earlier = new TreeMap<>();
        for (int i = 0; i < calls.length(); i++) {
            JSONObject call = calls.getJSONObject(i);
            int index = call.getInt("stopPositionInPattern");
            if (index < position && !call.optBoolean("cancellation") && !call.optBoolean("notExpectedArrival"))
                earlier.put(index, call);
        }
        if (calls.length() == 0) return;
        List<JSONObject> stops = new ArrayList<>(earlier.values());
        int confirmed = -1, estimated = -1;
        for (int i = 0; i < stops.size(); i++) {
            JSONObject call = stops.get(i);
            if (passed(call, "actualArrivalTime", now) || passed(call, "actualDepartureTime", now)) confirmed = i;
            if (passed(call, "expectedArrivalTime", now)) estimated = i;
        }
        int next = (confirmed >= 0 ? confirmed : estimated) + 1;
        String nextName = stop;
        if (next < stops.size()) {
            JSONObject quay = stops.get(next).getJSONObject("quay");
            JSONObject place = quay.optJSONObject("stopPlace");
            nextName = (place == null ? quay : place).getString("name");
        }
        row.put("remaining", stops.size() - next + 1).put("nextStop", nextName).put("estimate", confirmed < 0);
    }

    private boolean passed(JSONObject call, String field, Instant now) {
        return !call.isNull(field) && !Instant.parse(call.optString(field)).isAfter(now);
    }

    private List<JSONObject> calls(String id, Set<String> lines, Instant start, int seconds) throws Exception {
        JSONObject select = new JSONObject().put("transportModes", new JSONArray()
                .put(new JSONObject().put("transportMode", "bus")).put(new JSONObject().put("transportMode", "rail")));
        if (!lines.isEmpty()) select.put("lines", new JSONArray(lines));
        JSONObject vars = new JSONObject().put("id", id).put("seconds", seconds)
                .put("start", start == null ? JSONObject.NULL : start.toString())
                .put("perLine", lines.isEmpty() ? 8 : JSONObject.NULL)
                .put("filters", new JSONArray().put(new JSONObject().put("select", new JSONArray().put(select))));
        JSONArray calls = graphql(PLAN, BOARD, vars).getJSONObject("stopPlace").getJSONArray("estimatedCalls");
        List<JSONObject> result = new ArrayList<>();
        for (int i = 0; i < calls.length(); i++) {
            JSONObject c = calls.getJSONObject(i);
            if (c.getBoolean("forBoarding") && !c.getBoolean("cancellation")
                    && !c.getBoolean("notExpectedArrival") && !c.getBoolean("notExpectedDeparture")) result.add(c);
        }
        return result;
    }

    private static Instant departure(JSONObject call) { return Instant.parse(call.optString("expectedDepartureTime")); }

    private String key(JSONObject call) throws JSONException {
        JSONObject j = call.getJSONObject("serviceJourney");
        return new JSONArray().put(j.getJSONObject("line").getString("id"))
                .put(str(j, "directionType")).put(str(call.optJSONObject("destinationDisplay"), "frontText")).toString();
    }

    private String label(JSONObject call, String alias) throws JSONException {
        JSONObject line = call.getJSONObject("serviceJourney").getJSONObject("line");
        String number = str(line, "publicCode");
        if (number.isEmpty()) number = str(line, "name");
        String destination = alias.isEmpty() ? str(call.optJSONObject("destinationDisplay"), "frontText") : alias;
        return ("rail".equals(str(line, "transportMode")) ? "Tog " : "Buss ") + number
                + (destination.isEmpty() ? "" : " mot " + destination);
    }

    private static String str(JSONObject object, String key) {
        return object == null || object.isNull(key) ? "" : object.optString(key);
    }

    private JSONObject graphql(String path, String query, JSONObject vars) throws Exception {
        JSONObject out = request(path, new JSONObject().put("query", query).put("variables", vars));
        if (out.has("errors")) throw new IOException("Entur: " + out.getJSONArray("errors").optJSONObject(0).optString("message"));
        return out.getJSONObject("data");
    }

    private JSONObject request(String path, JSONObject payload) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(BASE + path).openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(6000);
        conn.setRequestProperty("ET-Client-Name", "trondtorsoe-entur-sanntid-android");
        conn.setRequestProperty("Accept", "application/json");
        try {
            if (payload != null) {
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setDoOutput(true);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(payload.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            int status = conn.getResponseCode();
            if (status == 429) throw new IOException("Entur ber om en pause. Prøv igjen senere.");
            if (status != 200) throw new IOException("Entur svarte med HTTP " + status);
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int count; (count = in.read(buffer)) != -1; ) bytes.write(buffer, 0, count);
                return new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally { conn.disconnect(); }
    }
}
