package ru.sqlpractice.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.SQLException;
import android.database.sqlite.SQLiteException;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsetsController;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

public final class MainActivity extends Activity {
    private static final int GAP = 12;
    private static final int EXPORT_JSON = 1;
    private static final int IMPORT_JSON = 2;
    private static final int EXPORT_CSV = 3;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService workspaceWorker = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private SharedPreferences progress;
    private SharedPreferences workspaceState;
    private SqlWorkspace workspace;
    private AppearanceMode themeMode;
    private Accent accent;
    private Appearance palette;
    private JSONObject course;
    private JSONArray exercises;
    private SqlEngine engine;
    private LinearLayout content;
    private String screen = "home";
    private int generation;
    private CancellationSignal running;
    private boolean repeat;
    private boolean fromReference;
    private int selected = -1;
    private String searchText = "";

    @Override public void onCreate(Bundle state) {
        progress = getSharedPreferences("sql-practice-v1", MODE_PRIVATE);
        themeMode = AppearanceMode.fromId(progress.getString(Appearance.THEME_KEY, "system"));
        accent = Accent.fromId(progress.getString(Appearance.ACCENT_KEY, "green"));
        int systemMode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        palette = new Appearance(themeMode, accent, systemMode == Configuration.UI_MODE_NIGHT_YES);
        if (palette.dark) setTheme(android.R.style.Theme_Material_NoActionBar);
        super.onCreate(state);
        try {
            course = loadCourse();
            exercises = course.getJSONArray("exercises");
            engine = new SqlEngine(course);
        } catch (IOException | JSONException error) {
            page("error", "SQL Практика", false);
            content.addView(label("Не удалось загрузить учебные материалы.", 16, palette.error, false));
            return;
        }
        if (state != null) {
            repeat = state.getBoolean("repeat");
            fromReference = state.getBoolean("fromReference");
            selected = state.getInt("selected", -1);
            searchText = state.getString("search", "");
            switch (state.getString("screen", "home")) {
                case "exercise":
                    if (selected >= 0 && selected < exercises.length()) {
                        exercise(selected);
                        return;
                    }
                    break;
                case "practice":
                    practice(repeat);
                    return;
                case "reference":
                    reference();
                    return;
                case "sqlite":
                    sqlite();
                    return;
                case "settings":
                    settings();
                    return;
                case "updates":
                    updateHistory();
                    return;
            }
        }
        home();
    }

    private void applyWindowColors(View root) {
        getWindow().setBackgroundDrawable(new ColorDrawable(palette.page));
        getWindow().setStatusBarColor(palette.page);
        getWindow().setNavigationBarColor(palette.page);
        getWindow().setNavigationBarContrastEnforced(false);

        if (root.isAttachedToWindow()) {
            applyBarIcons(root);
            return;
        }
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                view.removeOnAttachStateChangeListener(this);
                applyBarIcons(view);
            }

            @Override public void onViewDetachedFromWindow(View view) {}
        });
    }

    private void applyBarIcons(View root) {
        WindowInsetsController controller = root.getWindowInsetsController();
        if (controller != null) {
            int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            controller.setSystemBarsAppearance(palette.dark ? 0 : lightBars, lightBars);
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("screen", screen);
        out.putBoolean("repeat", repeat);
        out.putBoolean("fromReference", fromReference);
        out.putInt("selected", selected);
        out.putString("search", searchText);
    }

    @Override protected void onDestroy() {
        generation++;
        if (running != null) timer.execute(running::cancel);
        worker.shutdownNow();
        workspaceWorker.shutdownNow();
        timer.shutdown();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        goBack();
    }

    private JSONObject loadCourse() throws IOException, JSONException {
        try (InputStream input = getAssets().open("course.json");
             ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[4096];
            int count;
            while ((count = input.read(chunk)) != -1) buffer.write(chunk, 0, count);
            return new JSONObject(new String(buffer.toByteArray(), StandardCharsets.UTF_8));
        }
    }

    private void goBack() {
        hideKeyboard();
        switch (screen) {
            case "exercise":
                if (fromReference) reference();
                else practice(repeat);
                break;
            case "reference":
            case "settings":
            case "sqlite":
            case "practice": home(); break;
            case "updates": settings(); break;
            default: finish();
        }
    }

    private void page(String id, String title, boolean back) {
        generation++;
        if (running != null) {
            timer.execute(running::cancel);
            running = null;
        }
        screen = id;
        LinearLayout root = column();
        root.setBackgroundColor(palette.page);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(6), dp(18), dp(6));
        if (back) {
            Button up = button("‹", false, this::goBack);
            up.setContentDescription("Назад");
            header.addView(up, new LinearLayout.LayoutParams(dp(48), dp(48)));
            View space = new View(this);
            header.addView(space, new LinearLayout.LayoutParams(dp(10), 1));
        }
        header.addView(label(title, 24, palette.text, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if ("home".equals(id)) {
            Button gear = button("⚙", false, this::settings);
            gear.setContentDescription("Настройки");
            gear.setTextSize(22);
            header.addView(gear, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        content = column();
        content.setPadding(dp(18), dp(10), dp(18), dp(24));
        content.setFocusableInTouchMode(true);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        applyWindowColors(root);
        content.requestFocus();
    }

    private void home() {
        page("home", "SQL Практика", false);
        int passed = 0;
        int errors = 0;
        for (int i = 0; i < exercises.length(); i++) {
            String id = exercises.optJSONObject(i).optString("id");
            if (progress.getBoolean("solved." + id, false)) passed++;
            if (progress.getBoolean("error." + id, false)) errors++;
        }
        LinearLayout hero = panel(palette.filled);
        add(hero, label("Учебная база · SQLite", 15, Color.WHITE, true), 0);
        add(hero, label("Сотрудники\nи заявки", 36, Color.WHITE, true), 8);
        add(hero, label(passed + " из " + exercises.length() + " задач решено", 16, Color.WHITE, false), GAP);
        android.widget.ProgressBar bar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(exercises.length());
        bar.setProgress(passed);
        bar.setContentDescription("Решено " + passed + " из " + exercises.length());
        bar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(palette.track));
        add(hero, bar, 8);
        add(content, hero, 0);
        add(content, button("Открыть справочник", false, this::reference), 18);
        add(content, button("Тренироваться", true, () -> practice(false)), GAP);
        add(content, button("SQLite · Свои базы", false, this::sqlite), GAP);
        Button retry = button("Повторить ошибки · " + errors, false, () -> practice(true));
        retry.setEnabled(errors > 0);
        add(content, retry, GAP);
    }

    private void sqlite() {
        if (workspace == null) {
            workspace = new SqlWorkspace(this);
            workspaceState = getSharedPreferences("sqlite-workspace", MODE_PRIVATE);
        }
        page("sqlite", "SQLite", true);
        List<String> databases = workspace.databases();
        String saved = workspaceState.getString("database", "");
        String name = databases.isEmpty() ? "" : databases.get(0);
        if (databases.contains(saved)) name = saved;
        showDatabase(databases, name);
    }

    private void showDatabase(List<String> databases, String name) {
        Button create = button("Создать базу", name.isEmpty(), this::createDatabase);
        if (name.isEmpty()) {
            add(content, label("Создай базу, чтобы добавлять таблицы и выполнять SQL.", 16, palette.text, false), 0);
            add(content, create, GAP);
            return;
        }

        Button choose = button("База: " + name + " ▾", false, () -> new AlertDialog.Builder(this)
                .setTitle("Выбрать базу")
                .setSingleChoiceItems(databases.toArray(new String[0]), databases.indexOf(name), (dialog, index) -> {
                    dialog.dismiss();
                    selectDatabase(databases.get(index));
                })
                .setNegativeButton("Отмена", null).show());
        add(content, choose, 0);
        add(content, create, 8);

        String draftKey = "sql." + name;
        EditText editor = sqlEditor("SELECT * FROM …");
        editor.setText(workspaceState.getString(draftKey, ""));
        change(editor, text -> workspaceState.edit().putString(draftKey, text).apply());
        add(content, label("Одна SQL-команда за запуск", 14, palette.muted, false), GAP);
        add(content, editor, 6);

        Button run = button("Выполнить SQL", true, null);
        Button tables = button("Показать таблицы", false, null);
        Button table = button("Создать таблицу", false, null);
        LinearLayout feedback = column();
        Button[] controls = {choose, create, run, tables, table};
        run.setOnClickListener(v -> runWorkspace(name, editor.getText().toString(), feedback, controls));
        tables.setOnClickListener(v -> runWorkspace(name,
                "SELECT name AS \"Таблица\" FROM sqlite_master WHERE type = 'table' "
                        + "AND name NOT GLOB 'sqlite_*' ORDER BY name", feedback, controls));
        table.setOnClickListener(v -> createTable(editor, sql -> runWorkspace(name, sql, feedback, controls)));
        add(content, run, 8);
        add(content, table, GAP);
        add(content, tables, 8);
        add(content, feedback, GAP);
    }

    private void selectDatabase(String name) {
        hideKeyboard();
        workspaceState.edit().putString("database", name).apply();
        sqlite();
    }

    private void createDatabase() {
        EditText name = dialogField("Имя базы", true);
        LinearLayout form = column();
        form.setPadding(dp(20), 0, dp(20), 0);
        add(form, name, 0);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Создать базу SQLite")
                .setView(form).setPositiveButton("Создать", null).setNegativeButton("Отмена", null).create();
        dialog.show();
        Button create = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        create.setOnClickListener(v -> {
            String input = name.getText().toString();
            int current = generation;
            create.setEnabled(false);
            dialog.setCancelable(false);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
            workspaceWorker.execute(() -> {
                try {
                    String database = workspace.create(input);
                    runOnUiThread(() -> {
                        if (current != generation) return;
                        dialog.dismiss();
                        selectDatabase(database);
                    });
                } catch (SQLException | IllegalArgumentException error) {
                    runOnUiThread(() -> {
                        if (current != generation) return;
                        name.setError(workspaceError(error));
                        create.setEnabled(true);
                        dialog.setCancelable(true);
                        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
                    });
                }
            });
        });
    }

    private EditText dialogField(String hint, boolean singleLine) {
        EditText field = new EditText(this);
        field.setContentDescription(hint);
        field.setHint(hint);
        field.setSingleLine(singleLine);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | (singleLine ? 0 : InputType.TYPE_TEXT_FLAG_MULTI_LINE));
        return field;
    }

    private void createTable(EditText editor, Change execute) {
        LinearLayout form = column();
        form.setPadding(dp(20), 0, dp(20), 0);
        EditText name = dialogField("Имя таблицы", true);
        EditText columns = dialogField("Столбцы и ограничения через запятую", false);
        columns.setText("id INTEGER PRIMARY KEY,\nname TEXT");
        add(form, name, 0);
        add(form, columns, GAP);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Создать таблицу")
                .setView(form).setPositiveButton("Создать", null).setNegativeButton("Отмена", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String table = name.getText().toString().trim();
            String definitions = columns.getText().toString().trim();
            if (table.isEmpty()) {
                name.setError("Введи имя таблицы.");
                return;
            }
            if (definitions.isEmpty()) {
                columns.setError("Укажи хотя бы один столбец.");
                return;
            }
            String sql = "CREATE TABLE \"" + table.replace("\"", "\"\"") + "\" (\n" + definitions + "\n);";
            if (sql.length() > SettingsData.MAX_DRAFT) {
                columns.setError("Сократи SQL до 8000 символов.");
                return;
            }
            editor.setText(sql);
            dialog.dismiss();
            execute.text(sql);
        });
    }

    private void runWorkspace(String name, String sql, LinearLayout feedback, Button[] controls) {
        hideKeyboard();
        for (Button control : controls) control.setEnabled(false);
        feedback.removeAllViews();
        add(feedback, label("Выполняется…", 15, palette.muted, false), 0);
        int current = generation;
        CancellationSignal signal = new CancellationSignal();
        running = signal;
        ScheduledFuture<?> timeout = timer.schedule(signal::cancel, 5, TimeUnit.SECONDS);
        workspaceWorker.execute(() -> {
            SqlWorkspace.Output output = null;
            String failure = null;
            try {
                output = workspace.execute(name, sql, signal);
            } catch (OperationCanceledException error) {
                failure = "Запрос остановлен по тайм-ауту.";
            } catch (SQLException | IllegalArgumentException error) {
                failure = workspaceError(error);
            } finally {
                timeout.cancel(false);
            }
            SqlWorkspace.Output result = output;
            String message = failure;
            runOnUiThread(() -> {
                if (current != generation) return;
                running = null;
                for (Button control : controls) control.setEnabled(true);
                feedback.removeAllViews();
                if (message != null) {
                    add(feedback, label(message, 15, palette.error, false), 0);
                } else if (result.table == null) {
                    add(feedback, label("Команда выполнена", 15, palette.text, true), 0);
                } else {
                    add(feedback, table(result.table), 0);
                    if (result.truncated) {
                        String limit = "Показано до " + SqlWorkspace.MAX_ROWS + " строк и "
                                + SqlWorkspace.MAX_COLUMNS + " столбцов.";
                        add(feedback, label(limit, 14, palette.muted, false), 8);
                    }
                }
                showFeedback(feedback);
            });
        });
    }

    private String workspaceError(Exception error) {
        return error.getMessage() == null ? "Не удалось выполнить операцию SQLite." : error.getMessage();
    }

    private void settings() {
        page("settings", "Настройки", true);
        add(content, label("Оформление", 19, palette.accentText, true), 0);
        AppearanceMode[] modes = AppearanceMode.values();
        String[] modeNames = new String[modes.length];
        for (int i = 0; i < modes.length; i++) modeNames[i] = modes[i].label;
        add(content, choice("Тема приложения", themeMode.ordinal(), modeNames,
                index -> setAppearance(Appearance.THEME_KEY, themeMode.id, modes[index].id)), GAP);
        Accent[] accents = Accent.values();
        String[] accentNames = new String[accents.length];
        for (int i = 0; i < accents.length; i++) accentNames[i] = accents[i].label;
        add(content, choice("Цвет акцента", accent.ordinal(), accentNames,
                index -> setAppearance(Appearance.ACCENT_KEY, accent.id, accents[index].id)), GAP);

        add(content, label("Перенос прогресса", 19, palette.accentText, true), 22);
        add(content, label("Копия JSON сохраняет решения, ошибки, черновики SQL и настройки оформления.",
                15, palette.muted, false), 6);
        add(content, button("Сохранить копию JSON", false,
                () -> pickFile(EXPORT_JSON, "application/json", "SqlPractice-backup.json")), GAP);
        add(content, button("Восстановить из файла", false,
                () -> pickFile(IMPORT_JSON, "*/*", null)), 8);
        add(content, button("Выгрузить прогресс в CSV", false,
                () -> pickFile(EXPORT_CSV, "text/csv", "SqlPractice-progress.csv")), 8);

        add(content, label("Обновления", 19, palette.accentText, true), 22);
        add(content, button("Версия " + installedVersion() + " · История обновлений",
                false, this::updateHistory), GAP);
        Button checkUpdate = button("Проверить обновления", false, null);
        checkUpdate.setOnClickListener(v -> checkForUpdate(checkUpdate));
        add(content, checkUpdate, 8);
    }

    private View choice(String title, int selected, String[] choices, IntConsumer changed) {
        LinearLayout card = panel(palette.surface);
        add(card, label(title, 15, palette.muted, true), 0);
        Button open = button(choices[selected], false, () -> new AlertDialog.Builder(this)
                .setTitle(title).setSingleChoiceItems(choices, selected, (dialog, index) -> {
                    dialog.dismiss();
                    changed.accept(index);
                }).setNegativeButton("Отмена", null).show());
        open.setContentDescription(title + ": " + choices[selected]);
        add(card, open, 8);
        return card;
    }

    private void setAppearance(String key, String previous, String next) {
        if (previous.equals(next)) return;
        progress.edit().putString(key, next).apply();
        recreate();
    }

    private void pickFile(int request, String mime, String filename) {
        Intent pick = new Intent(filename == null ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT);
        pick.setType(mime);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        if (filename != null) pick.putExtra(Intent.EXTRA_TITLE, filename);
        try {
            startActivityForResult(pick, request);
        } catch (ActivityNotFoundException unavailable) {
            toast("Системный выбор файла недоступен.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        if (request != EXPORT_JSON && request != IMPORT_JSON && request != EXPORT_CSV) return;
        Uri file = data.getData();
        int currentPage = generation;
        worker.execute(() -> {
            try {
                if (request == IMPORT_JSON) {
                    Map<String, Object> restored;
                    try (InputStream input = getContentResolver().openInputStream(file)) {
                        restored = SettingsData.readBackup(input);
                    }
                    runOnUiThread(() -> {
                        if (currentPage == generation) confirmBackup(restored);
                    });
                    return;
                }
                String contents = request == EXPORT_JSON ? SettingsData.exportJson(progress.getAll()) : progressCsv();
                try (OutputStream output = getContentResolver().openOutputStream(file, "wt")) {
                    if (output == null) throw new IOException("Missing output stream");
                    output.write(contents.getBytes(StandardCharsets.UTF_8));
                }
                runOnUiThread(() -> {
                    if (currentPage == generation) toast("Файл сохранён.");
                });
            } catch (IOException | JSONException | SecurityException error) {
                runOnUiThread(() -> {
                    if (currentPage == generation) toast(request == IMPORT_JSON
                            ? "Файл не распознан как резервная копия SQL Практики."
                            : "Не удалось сохранить файл.");
                });
            }
        });
    }

    private void confirmBackup(Map<String, Object> restored) {
        new AlertDialog.Builder(this).setTitle("Восстановить прогресс?")
                .setMessage("Текущие решения, ошибки, черновики и настройки оформления будут заменены данными из файла.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Восстановить", (dialog, which) -> {
                    SharedPreferences.Editor transaction = progress.edit();
                    for (String key : progress.getAll().keySet()) {
                        if (SettingsData.isBackupKey(key)) transaction.remove(key);
                    }
                    for (Map.Entry<String, Object> entry : restored.entrySet()) {
                        Object value = entry.getValue();
                        if (value instanceof Boolean) transaction.putBoolean(entry.getKey(), (Boolean) value);
                        else transaction.putString(entry.getKey(), (String) value);
                    }
                    transaction.apply();
                    toast("Прогресс восстановлен.");
                    recreate();
                }).show();
    }

    private String progressCsv() {
        StringBuilder csv = new StringBuilder("\ufeff");
        SettingsData.csvRow(csv, "Тема", "Упражнение", "Решено", "Нужно повторить");
        Map<String, ?> snapshot = progress.getAll();
        for (int i = 0; i < exercises.length(); i++) {
            JSONObject item = exercises.optJSONObject(i);
            String id = item.optString("id");
            SettingsData.csvRow(csv, item.optString("group"), item.optString("title"),
                    Boolean.TRUE.equals(snapshot.get("solved." + id)) ? "Да" : "Нет",
                    Boolean.TRUE.equals(snapshot.get("error." + id)) ? "Да" : "Нет");
        }
        return csv.toString();
    }

    private String installedVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private void updateHistory() {
        page("updates", "История обновлений", true);
        history("0.2.1", "Исправлено падение приложения при запуске.");
        history("0.2", "Настройки оформления, резервные копии прогресса, экспорт CSV и проверка обновлений.");
        history("0.1", "Первый выпуск. Справочник, 14 упражнений и повтор ошибок.");
    }

    private void history(String version, String description) {
        LinearLayout card = panel(palette.surface);
        add(card, label("Версия " + version, 19, palette.text, true), 0);
        add(card, label(description, 15, palette.muted, false), 6);
        add(content, card, GAP);
    }

    private void checkForUpdate(Button button) {
        button.setEnabled(false);
        button.setText("Проверяю…");
        int currentPage = generation;
        String installed = installedVersion();
        worker.execute(() -> {
            String version;
            try {
                String newest = ReleaseCheck.latestVersion();
                version = ReleaseCheck.newer(newest, installed) ? newest : "";
            } catch (IOException | JSONException | IllegalArgumentException unavailable) {
                version = null;
            }
            String update = version;
            runOnUiThread(() -> {
                if (currentPage != generation) return;
                button.setEnabled(true);
                button.setText("Проверить обновления");
                if (update == null) {
                    toast("Не удалось проверить обновления.");
                } else if (update.isEmpty()) {
                    toast("Обновлений нет.");
                } else {
                    new AlertDialog.Builder(this).setTitle("Доступна версия " + update)
                            .setMessage("Страница выпуска откроется в браузере.")
                            .setNegativeButton("Позже", null)
                            .setPositiveButton("Открыть GitHub", (dialog, which) -> {
                                try {
                                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(ReleaseCheck.page(update))));
                                } catch (ActivityNotFoundException unavailable) {
                                    toast("Браузер недоступен.");
                                }
                            }).show();
                }
            });
        });
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void reference() {
        page("reference", "Справочник", true);
        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setTextSize(16);
        search.setTextColor(palette.text);
        search.setHintTextColor(palette.muted);
        search.setPadding(dp(14), dp(10), dp(14), dp(10));
        search.setBackground(round(palette.surface, 12));
        search.setHint("Команда, тема или пример");
        search.setContentDescription("Поиск по справочнику");
        search.setText(searchText);
        add(content, search, 0);
        LinearLayout results = column();
        add(content, results, 4);
        showReference(results, searchText);
        change(search, value -> {
            searchText = value;
            showReference(results, value);
        });
    }

    private void showReference(LinearLayout results, String query) {
        results.removeAllViews();
        String filter = query.trim().toLowerCase(Locale.ROOT);
        String lastGroup = "";
        JSONArray extra = course.optJSONArray("reference");
        for (int i = 0; i < exercises.length() + extra.length(); i++) {
            boolean interactive = i < exercises.length();
            JSONObject item = interactive ? exercises.optJSONObject(i) : extra.optJSONObject(i - exercises.length());
            String group = item.optString("group");
            String title = item.optString("title");
            String note = item.optString("note");
            String sql = item.optString("sql");
            if (!(group + " " + title + " " + note + " " + sql).toLowerCase(Locale.ROOT).contains(filter)) continue;
            if (!group.equals(lastGroup)) {
                add(results, label(group, 19, palette.accentText, true), 16);
                lastGroup = group;
            }
            LinearLayout card = panel(palette.surface);
            add(card, label(title, 18, palette.text, true), 0);
            add(card, label(note, 15, palette.muted, false), 6);
            add(card, code(sql), GAP);
            if (interactive) {
                int index = i;
                add(card, button("К упражнению", false, () -> {
                    hideKeyboard();
                    repeat = false;
                    fromReference = true;
                    exercise(index);
                }), 8);
            } else {
                add(card, label("Пример для PostgreSQL", 13, palette.accentText, true), 8);
            }
            add(results, card, GAP);
        }
        if (results.getChildCount() == 0) {
            add(results, label("Ничего не найдено.", 16, palette.muted, false), 16);
        }
    }

    private void practice(boolean onlyErrors) {
        repeat = onlyErrors;
        fromReference = false;
        page("practice", repeat ? "Повтор ошибок" : "Тренировка", true);
        add(content, label("Запросы выполняются на учебной SQLite.", 15, palette.muted, false), 0);
        ArrayList<Integer> available = available();
        String lastGroup = "";
        for (int index : available) {
            JSONObject item = exercises.optJSONObject(index);
            String id = item.optString("id");
            String group = item.optString("group");
            if (!group.equals(lastGroup)) {
                add(content, label(group, 19, palette.accentText, true), 18);
                lastGroup = group;
            }
            boolean error = progress.getBoolean("error." + id, false);
            boolean solved = progress.getBoolean("solved." + id, false);
            String status = error ? " · повторить" : solved ? " · решено" : "";
            add(content, button(item.optString("title") + status, false, () -> exercise(index)), 8);
        }
        if (available.isEmpty()) {
            add(content, label("Все ошибки отработаны.", 20, palette.accentText, true), 18);
        }
    }

    private ArrayList<Integer> available() {
        ArrayList<Integer> result = new ArrayList<>();
        for (int i = 0; i < exercises.length(); i++) {
            String id = exercises.optJSONObject(i).optString("id");
            if (!repeat || progress.getBoolean("error." + id, false)) result.add(i);
        }
        return result;
    }

    private void exercise(int index) {
        selected = index;
        JSONObject item = exercises.optJSONObject(index);
        String id = item.optString("id");
        String draftKey = "draft." + id;
        page("exercise", item.optString("group"), true);
        LinearLayout card = panel(palette.surface);
        add(card, label(item.optString("title"), 22, palette.text, true), 0);
        add(card, label(item.optString("task"), 17, palette.text, false), 8);
        String order = item.optBoolean("ordered") ? "Порядок строк проверяется." : "Порядок строк свободный.";
        add(card, label(order + " Названия столбцов свободные.", 14, palette.muted, false), 8);
        add(card, button("Таблицы и данные", false, this::showTables), GAP);
        add(content, card, 0);

        EditText editor = sqlEditor("SELECT …");
        editor.setText(progress.getString(draftKey, ""));
        change(editor, text -> progress.edit().putString(draftKey, text).apply());
        add(content, editor, GAP);

        LinearLayout feedback = column();
        Button check = button("Проверить запрос", true, null);
        Button solution = button("Показать решение", false, null);
        check.setOnClickListener(v -> check(item, editor.getText().toString(), feedback, check, solution));
        solution.setOnClickListener(v -> {
            hideKeyboard();
            progress.edit().putBoolean("error." + id, true).apply();
            feedback.removeAllViews();
            LinearLayout answer = panel(palette.tinted);
            add(answer, label("Решение", 18, palette.accentText, true), 0);
            add(answer, code(item.optString("sql")), 8);
            add(feedback, answer, 0);
            showFeedback(feedback);
        });
        add(content, check, GAP);
        add(content, button("Подсказка", false, () -> new AlertDialog.Builder(this)
                .setTitle("Подсказка").setMessage(item.optString("hint"))
                .setPositiveButton("К запросу", null).show()), 8);
        add(content, solution, 8);
        add(content, feedback, GAP);
        add(content, button("Следующее упражнение", false, () -> {
            hideKeyboard();
            for (int next : available()) {
                if (next > index) {
                    exercise(next);
                    return;
                }
            }
            practice(repeat);
        }), GAP);
    }

    private void check(JSONObject item, String input, LinearLayout feedback, Button check, Button solution) {
        hideKeyboard();
        feedback.removeAllViews();
        if (input.trim().isEmpty()) {
            add(feedback, label("Введи SQL-запрос.", 16, palette.error, true), 0);
            return;
        }
        check.setEnabled(false);
        solution.setEnabled(false);
        add(feedback, label("Выполняю запрос…", 16, palette.muted, false), 0);
        CancellationSignal signal = new CancellationSignal();
        running = signal;
        int currentPage = generation;
        ScheduledFuture<?> timeout = timer.schedule(signal::cancel, 3, TimeUnit.SECONDS);
        worker.execute(() -> {
            SqlEngine.Check result = null;
            String error = null;
            try {
                result = engine.check(input, item, signal);
            } catch (OperationCanceledException stopped) {
                error = "Запрос выполнялся дольше трёх секунд.";
            } catch (SQLiteException | IllegalArgumentException badQuery) {
                error = badQuery.getMessage();
            } catch (RuntimeException unavailable) {
                error = "Не удалось выполнить запрос в учебной базе.";
            } finally {
                timeout.cancel(false);
            }
            SqlEngine.Check finalResult = result;
            String finalError = error;
            runOnUiThread(() -> {
                if (currentPage != generation) return;
                running = null;
                check.setEnabled(true);
                solution.setEnabled(true);
                feedback.removeAllViews();
                String id = item.optString("id");
                if (finalResult == null) {
                    progress.edit().putBoolean("error." + id, true).apply();
                    add(feedback, label(finalError == null ? "Ошибка выполнения SQL." : finalError, 15, palette.error, false), 0);
                    showFeedback(feedback);
                    return;
                }
                boolean passed = finalResult.passed();
                SharedPreferences.Editor updates = progress.edit().putBoolean("error." + id, !passed);
                if (passed) updates.putBoolean("solved." + id, true);
                updates.apply();
                add(feedback, label(passed ? "Верно" : finalResult.message, 17, passed ? palette.accentText : palette.error, true), 0);
                add(feedback, label("Твой результат", 15, palette.muted, true), GAP);
                add(feedback, table(finalResult.actual), 6);
                if (!passed) {
                    add(feedback, label("Ожидаемый результат на показанных данных", 15, palette.muted, true), GAP);
                    add(feedback, table(finalResult.expected), 6);
                }
                showFeedback(feedback);
            });
        });
    }

    private void showFeedback(LinearLayout feedback) {
        feedback.post(() -> {
            feedback.requestRectangleOnScreen(new Rect(0, 0, feedback.getWidth(), dp(56)));
            if (feedback.getChildCount() != 0 && feedback.getChildAt(0) instanceof TextView) {
                feedback.announceForAccessibility(((TextView) feedback.getChildAt(0)).getText());
            }
        });
    }

    private void showTables() {
        hideKeyboard();
        String[] names = {"departments", "employees", "tickets"};
        new AlertDialog.Builder(this).setTitle("Учебные таблицы").setItems(names, (dialog, index) -> {
            try {
                ScrollView scroll = new ScrollView(this);
                LinearLayout details = column();
                details.setPadding(dp(18), dp(12), dp(18), 0);
                add(details, code(course.optJSONArray("schema").optString(index)), 0);
                add(details, table(engine.sample(names[index], new CancellationSignal())), GAP);
                scroll.addView(details);
                new AlertDialog.Builder(this).setTitle(names[index]).setView(scroll)
                        .setNegativeButton("К списку", (d, w) -> showTables())
                        .setPositiveButton("К запросу", null).show();
            } catch (RuntimeException unavailable) {
                new AlertDialog.Builder(this).setMessage("Не удалось показать таблицу.")
                        .setPositiveButton("Закрыть", null).show();
            }
        }).setNegativeButton("К запросу", null).show();
    }

    private View table(SqlEngine.Result result) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout grid = column();
        scroll.addView(grid);
        grid.setBackground(round(palette.surface, 10));
        int[] widths = new int[result.columns.length];
        for (int i = 0; i < widths.length; i++) {
            int chars = result.columns[i].length();
            for (java.util.List<Object> row : result.rows) chars = Math.max(chars, display(row.get(i)).length());
            widths[i] = Math.max(82, Math.min(300, chars * 10 + 22));
        }
        LinearLayout headings = new LinearLayout(this);
        headings.setBackgroundColor(palette.tinted);
        for (int i = 0; i < widths.length; i++) cell(headings, result.columns[i], widths[i], true);
        grid.addView(headings);
        for (java.util.List<Object> row : result.rows) {
            LinearLayout cells = new LinearLayout(this);
            for (int i = 0; i < widths.length; i++) cell(cells, display(row.get(i)), widths[i], false);
            grid.addView(cells);
        }
        if (result.rows.isEmpty()) {
            TextView empty = label("0 строк", 14, palette.muted, false);
            empty.setPadding(dp(10), dp(8), dp(10), dp(8));
            grid.addView(empty);
        }
        return scroll;
    }

    private String display(Object value) {
        if (value == null) return "NULL";
        String text = value instanceof java.math.BigDecimal
                ? ((java.math.BigDecimal) value).toPlainString() : value.toString();
        return text.length() > 160 ? text.substring(0, 159) + "…" : text;
    }

    private void cell(LinearLayout line, String value, int width, boolean heading) {
        TextView item = label(value, 14, palette.text, heading);
        item.setTypeface(Typeface.MONOSPACE, heading ? Typeface.BOLD : Typeface.NORMAL);
        item.setPadding(dp(10), dp(7), dp(8), dp(7));
        line.addView(item, new LinearLayout.LayoutParams(dp(width), -2));
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus != null) {
            InputMethodManager keyboard = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            keyboard.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
    }

    private interface Change { void text(String value); }

    private EditText sqlEditor(String hint) {
        EditText editor = dialogField(hint, false);
        editor.setContentDescription("Редактор SQL");
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setTextSize(16);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setMinLines(4);
        editor.setMaxLines(9);
        editor.setFilters(new android.text.InputFilter[] {
                new android.text.InputFilter.LengthFilter(SettingsData.MAX_DRAFT)
        });
        editor.setTextColor(palette.text);
        editor.setHintTextColor(palette.muted);
        editor.setPadding(dp(14), dp(12), dp(14), dp(12));
        editor.setBackground(round(palette.surface, 12));
        return editor;
    }

    private void change(EditText field, Change action) {
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                action.text(s.toString());
            }
            @Override public void afterTextChanged(Editable s) {}
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private void add(LinearLayout parent, View view, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(margin);
        parent.addView(view, params);
    }

    private GradientDrawable round(int fill, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fill);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private LinearLayout panel(int fill) {
        LinearLayout panel = column();
        panel.setBackground(round(fill, 16));
        panel.setPadding(dp(16), dp(16), dp(16), dp(16));
        return panel;
    }

    private TextView label(String value, int size, int color, boolean bold) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextColor(color);
        label.setTextSize(size);
        label.setLineSpacing(dp(2), 1);
        if (bold) label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return label;
    }

    private TextView code(String sql) {
        TextView block = label(sql, 14, palette.text, false);
        block.setTypeface(Typeface.MONOSPACE);
        block.setTextIsSelectable(true);
        block.setPadding(dp(11), dp(10), dp(11), dp(10));
        block.setBackground(round(palette.page, 8));
        return block;
    }

    private Button button(String text, boolean primary, Runnable action) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(16);
        button.setTextColor(new ColorStateList(
                new int[][] {{-android.R.attr.state_enabled}, {}},
                new int[] {primary ? Color.WHITE : palette.muted, primary ? Color.WHITE : palette.text}));
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setBackground(new RippleDrawable(
                ColorStateList.valueOf(primary ? 0x33ffffff : (palette.accentText & 0x00ffffff) | 0x20000000),
                round(primary ? palette.filled : palette.tinted, 12), null));
        if (action != null) button.setOnClickListener(v -> action.run());
        return button;
    }
}
