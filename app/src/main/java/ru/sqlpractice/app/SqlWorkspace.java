package ru.sqlpractice.app;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.CancellationSignal;
import android.util.Base64;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

final class SqlWorkspace {
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}_ -]+");
    private static final String SUFFIX = ".sqlite";
    private static final int ENCODING = Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP;
    static final int MAX_ROWS = 50;
    static final int MAX_COLUMNS = 20;

    static final class Output {
        final SqlEngine.Result table;
        final boolean truncated;

        Output(SqlEngine.Result table, boolean truncated) {
            this.table = table;
            this.truncated = truncated;
        }
    }

    private final File directory;

    SqlWorkspace(Context context) {
        directory = context.getDir("sql-workspace", Context.MODE_PRIVATE);
    }

    List<String> databases() {
        String[] files = directory.list((dir, name) -> name.endsWith(SUFFIX));
        List<String> names = new ArrayList<>();
        if (files == null) return names;
        for (String file : files) {
            String encoded = file.substring(0, file.length() - SUFFIX.length());
            try {
                names.add(new String(Base64.decode(encoded, ENCODING), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException ignored) {
                // Skip files that were not created by this screen.
            }
        }
        Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    String create(String input) {
        String name = input.trim();
        if (name.length() > 48 || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Имя базы: до 48 букв, цифр, пробелов, дефисов или подчёркиваний.");
        }
        File file = file(name);
        synchronized (SqlWorkspace.class) {
            if (file.exists()) throw new IllegalArgumentException("База с таким именем уже есть.");
            try (SQLiteDatabase db = open(file, SQLiteDatabase.CREATE_IF_NECESSARY)) {
                db.setVersion(0);
            }
        }
        return name;
    }

    Output execute(String name, String input, CancellationSignal signal) {
        SqlInput.Statement statement = SqlInput.workspaceStatement(input);
        signal.throwIfCanceled();
        if (statement.query) {
            try (SQLiteDatabase db = open(file(name), SQLiteDatabase.OPEN_READONLY);
                 Cursor cursor = db.rawQuery(statement.sql, null, signal)) {
                return read(cursor, signal);
            }
        }
        try (SQLiteDatabase db = open(file(name), SQLiteDatabase.OPEN_READWRITE)) {
            db.setForeignKeyConstraintsEnabled(true);
            signal.throwIfCanceled();
            db.execSQL(statement.sql);
            return new Output(null, false);
        }
    }

    private File file(String name) {
        return new File(directory, Base64.encodeToString(name.getBytes(StandardCharsets.UTF_8), ENCODING) + SUFFIX);
    }

    private static SQLiteDatabase open(File file, int flags) {
        SQLiteDatabase.OpenParams params = new SQLiteDatabase.OpenParams.Builder()
                .setOpenFlags(flags)
                // Preserve the user's file so corruption is reported instead of deleting the database.
                .setErrorHandler(db -> {})
                .build();
        return SQLiteDatabase.openDatabase(file, params);
    }

    private static Output read(Cursor cursor, CancellationSignal signal) {
        String[] columns = cursor.getColumnNames();
        int shown = Math.min(columns.length, MAX_COLUMNS);
        SqlEngine.Result result = new SqlEngine.Result(Arrays.copyOf(columns, shown));
        while (result.rows.size() < MAX_ROWS && cursor.moveToNext()) {
            signal.throwIfCanceled();
            List<Object> row = new ArrayList<>(shown);
            for (int i = 0; i < shown; i++) {
                if (cursor.getType(i) == Cursor.FIELD_TYPE_BLOB) row.add("⟨BLOB⟩");
                else {
                    String value = cursor.getString(i);
                    row.add(value != null && value.length() > 160 ? value.substring(0, 159) + "…" : value);
                }
            }
            result.rows.add(row);
        }
        boolean moreRows = result.rows.size() == MAX_ROWS && cursor.moveToNext();
        return new Output(result, columns.length > shown || moreRows);
    }
}
