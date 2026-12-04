package ru.sqlpractice.app;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.CancellationSignal;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class SqlEngine {
    static final class Result {
        final String[] columns;
        final List<List<Object>> rows = new ArrayList<>();

        Result(String[] columns) {
            this.columns = columns;
        }
    }

    static final class Check {
        final Result actual;
        final Result expected;
        final String message;

        Check(Result actual, Result expected, String message) {
            this.actual = actual;
            this.expected = expected;
            this.message = message;
        }

        boolean passed() {
            return message == null;
        }
    }

    private final JSONObject course;

    SqlEngine(JSONObject course) {
        this.course = course;
    }

    Check check(String input, JSONObject exercise, CancellationSignal signal) {
        String query = SqlInput.prepare(input);
        String answer = SqlInput.prepare(exercise.optString("sql"));
        boolean ordered = exercise.optBoolean("ordered");
        Result visible;
        Result expected;
        try (SQLiteDatabase db = database(false)) {
            visible = execute(db, query, signal);
            expected = execute(db, answer, signal);
        }
        if (!same(visible, expected, ordered)) {
            return new Check(visible, expected, "Результат отличается. Сравни таблицы ниже.");
        }
        try (SQLiteDatabase db = database(true)) {
            if (!same(execute(db, query, signal), execute(db, answer, signal), ordered)) {
                return new Check(visible, expected, "На показанных данных результат совпал, но на дополнительном наборе есть различия. Проверь условия и сортировку.");
            }
        }
        return new Check(visible, expected, null);
    }

    Result sample(String table, CancellationSignal signal) {
        if (!"departments".equals(table) && !"employees".equals(table) && !"tickets".equals(table)) {
            throw new IllegalArgumentException("Неизвестная таблица.");
        }
        try (SQLiteDatabase db = database(false)) {
            return execute(db, "SELECT * FROM " + table + " ORDER BY id", signal);
        }
    }

    private SQLiteDatabase database(boolean variation) {
        SQLiteDatabase db = SQLiteDatabase.create(null);
        try {
            db.setForeignKeyConstraintsEnabled(true);
            load(db, course.getJSONArray("schema"));
            load(db, course.getJSONArray("sample"));
            if (variation) {
                load(db, course.getJSONArray("variation"));
            }
            db.execSQL("PRAGMA query_only = ON");
            return db;
        } catch (JSONException | RuntimeException error) {
            db.close();
            throw new IllegalStateException("Не удалось открыть учебную базу.", error);
        }
    }

    private void load(SQLiteDatabase db, JSONArray statements) throws JSONException {
        for (int i = 0; i < statements.length(); i++) {
            db.execSQL(statements.getString(i));
        }
    }

    private Result execute(SQLiteDatabase db, String sql, CancellationSignal signal) {
        try (Cursor cursor = db.rawQuery(sql, null, signal)) {
            Result result = new Result(cursor.getColumnNames());
            if (result.columns.length > 30) {
                throw new IllegalArgumentException("В результате больше 30 столбцов.");
            }
            while (cursor.moveToNext()) {
                signal.throwIfCanceled();
                if (result.rows.size() == 100) {
                    throw new IllegalArgumentException("В результате больше 100 строк. Уточни условия запроса.");
                }
                List<Object> row = new ArrayList<>(result.columns.length);
                for (int column = 0; column < result.columns.length; column++) {
                    row.add(value(cursor, column));
                }
                result.rows.add(row);
            }
            return result;
        }
    }

    private Object value(Cursor cursor, int column) {
        switch (cursor.getType(column)) {
            case Cursor.FIELD_TYPE_NULL:
                return null;
            case Cursor.FIELD_TYPE_INTEGER:
            case Cursor.FIELD_TYPE_FLOAT:
                String number = cursor.getString(column);
                try {
                    return new BigDecimal(number).stripTrailingZeros();
                } catch (NumberFormatException nonFinite) {
                    return cursor.getDouble(column);
                }
            case Cursor.FIELD_TYPE_BLOB:
                return new Blob(cursor.getBlob(column));
            default:
                return cursor.getString(column);
        }
    }

    private static final class Blob {
        final String encoded;

        Blob(byte[] bytes) {
            encoded = Base64.encodeToString(bytes, Base64.NO_WRAP);
        }

        @Override public String toString() { return "BLOB " + encoded; }
        @Override public int hashCode() { return encoded.hashCode(); }
        @Override public boolean equals(Object other) {
            return other instanceof Blob && encoded.equals(((Blob) other).encoded);
        }
    }

    static boolean same(Result actual, Result expected, boolean ordered) {
        if (actual.columns.length != expected.columns.length
                || actual.rows.size() != expected.rows.size()) {
            return false;
        }
        return ordered ? actual.rows.equals(expected.rows) : counts(actual).equals(counts(expected));
    }

    private static Map<List<Object>, Integer> counts(Result result) {
        Map<List<Object>, Integer> counts = new HashMap<>();
        for (List<Object> row : result.rows) {
            counts.merge(row, 1, Integer::sum);
        }
        return counts;
    }
}
