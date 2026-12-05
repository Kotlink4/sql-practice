package ru.sqlpractice.app;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

final class ReleaseCheck {
    private static final String REPOSITORY = "Kotlink4/sql-practice";
    private static final String API = "https://api.github.com/repos/" + REPOSITORY + "/releases/latest";

    static String latestVersion() throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(API).openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new IOException("GitHub release unavailable");
            }
            try (InputStream input = connection.getInputStream()) {
                String tag = new JSONObject(SettingsData.readText(input, 256 * 1024)).getString("tag_name");
                if (!tag.matches("v[0-9]{1,9}(?:\\.[0-9]{1,9}){1,3}")) {
                    throw new IOException("Unexpected release tag");
                }
                return tag.substring(1);
            }
        } finally {
            connection.disconnect();
        }
    }

    static boolean newer(String latest, String installed) {
        String[] remote = latest.split("\\.");
        String[] local = installed.split("\\.");
        for (int i = 0; i < Math.max(remote.length, local.length); i++) {
            int a = i < remote.length ? Integer.parseInt(remote[i]) : 0;
            int b = i < local.length ? Integer.parseInt(local[i]) : 0;
            if (a != b) return a > b;
        }
        return false;
    }

    static String page(String version) {
        return "https://github.com/" + REPOSITORY + "/releases/tag/v" + version;
    }
}
