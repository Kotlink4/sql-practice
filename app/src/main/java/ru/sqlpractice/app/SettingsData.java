package ru.sqlpractice.app;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

final class SettingsData {
    static final int MAX_DRAFT = 8000;
    private static final String APP = "SqlPractice";
    private static final int FORMAT = 1;
    private static final int MAX_BACKUP_BYTES = 2 * 1024 * 1024;
    private static final int MAX_SETTINGS = 3000;

    static String exportJson(Map<String, ?> all) throws JSONException {
        JSONObject data = new JSONObject();
        for (Map.Entry<String, ?> entry : all.entrySet()) {
            if (isBackupKey(entry.getKey())) {
                validate(entry.getKey(), entry.getValue());
                data.put(entry.getKey(), entry.getValue());
            }
        }
        return new JSONObject().put("app", APP).put("version", FORMAT).put("data", data).toString(2);
    }

    static Map<String, Object> readBackup(InputStream stream) throws IOException, JSONException {
        JSONTokener tokens = new JSONTokener(readText(stream, MAX_BACKUP_BYTES));
        Object value = tokens.nextValue();
        if (!(value instanceof JSONObject) || tokens.nextClean() != 0) throw invalid();
        JSONObject file = (JSONObject) value;
        if (!APP.equals(file.opt("app")) || !Integer.valueOf(FORMAT).equals(file.opt("version"))) {
            throw invalid();
        }
        JSONObject data = file.getJSONObject("data");
        if (data.length() > MAX_SETTINGS) throw invalid();
        Map<String, Object> restored = new LinkedHashMap<>();
        for (Iterator<String> keys = data.keys(); keys.hasNext();) {
            String key = keys.next();
            Object item = data.get(key);
            validate(key, item);
            restored.put(key, item);
        }
        return restored;
    }

    static boolean isBackupKey(String key) {
        return Appearance.THEME_KEY.equals(key) || Appearance.ACCENT_KEY.equals(key)
                || key.matches("(?:solved|error|draft)\\.[a-z][a-z0-9_-]{0,62}");
    }

    static void validate(String key, Object value) throws JSONException {
        if (!isValidBackupEntry(key, value)) throw invalid();
    }

    static boolean isValidBackupEntry(String key, Object value) {
        if (!isBackupKey(key)) return false;
        if (Appearance.THEME_KEY.equals(key)) {
            return value instanceof String && AppearanceMode.fromId((String) value).id.equals(value);
        }
        if (Appearance.ACCENT_KEY.equals(key)) {
            return value instanceof String && Accent.fromId((String) value).id.equals(value);
        }
        if (key.startsWith("draft.")) {
            return value instanceof String && ((String) value).length() <= MAX_DRAFT;
        }
        return value instanceof Boolean;
    }

    static String readText(InputStream source, int limit) throws IOException {
        if (source == null) throw new IOException("Missing input stream");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int length;
        while ((length = source.read(chunk)) != -1) {
            if (length > limit - bytes.size()) throw new IOException("File too large");
            bytes.write(chunk, 0, length);
        }
        String text = StandardCharsets.UTF_8.newDecoder()
                .decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
        return text.startsWith("\ufeff") ? text.substring(1) : text;
    }

    static void csvRow(StringBuilder csv, String... columns) {
        for (int i = 0; i < columns.length; i++) {
            if (i > 0) csv.append(',');
            csv.append('"').append(columns[i].replace("\"", "\"\"")).append('"');
        }
        csv.append("\r\n");
    }

    private static JSONException invalid() {
        return new JSONException("Invalid SQL Practice backup");
    }
}
