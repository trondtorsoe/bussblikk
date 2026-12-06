package no.entursanntid.android;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

record ReleaseUpdate(String version, String downloadUrl) {
    private static final String REPOSITORY = "trondtorsoe/entur-sanntid-android";
    private static final String API = "https://api.github.com/repos/" + REPOSITORY + "/releases/latest";
    private static final Pattern VERSION = Pattern.compile("[0-9]{1,9}\\.[0-9]{1,9}\\.[0-9]{1,9}");

    static ReleaseUpdate find(String installed) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(API).openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "Bussblikk-Android");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            try (InputStream body = connection.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                for (int count; (count = body.read(buffer)) != -1;) {
                    if (bytes.size() + count > 256 * 1024) return null;
                    bytes.write(buffer, 0, count);
                }
                return fromRelease(new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8)), installed);
            }
        } catch (java.io.IOException | org.json.JSONException ignored) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static ReleaseUpdate fromRelease(JSONObject release, String installed) {
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null;
        String tag = release.optString("tag_name");
        String version = tag.startsWith("v") ? tag.substring(1) : tag;
        if (!isNewer(version, installed)) return null;

        JSONArray assets = release.optJSONArray("assets");
        if (assets == null) return null;
        String file = "Bussblikk-" + version + ".apk";
        String url = "https://github.com/" + REPOSITORY + "/releases/download/" + tag + "/" + file;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset != null && file.equals(asset.optString("name"))
                    && "uploaded".equals(asset.optString("state"))
                    && url.equals(asset.optString("browser_download_url"))) {
                return new ReleaseUpdate(version, url);
            }
        }
        return null;
    }

    private static boolean isNewer(String candidate, String installed) {
        if (!VERSION.matcher(candidate).matches() || !VERSION.matcher(installed).matches()) return false;
        String[] candidateParts = candidate.split("\\.");
        String[] installedParts = installed.split("\\.");
        for (int i = 0; i < candidateParts.length; i++) {
            int comparison = Integer.compare(Integer.parseInt(candidateParts[i]), Integer.parseInt(installedParts[i]));
            if (comparison != 0) return comparison > 0;
        }
        return false;
    }
}
