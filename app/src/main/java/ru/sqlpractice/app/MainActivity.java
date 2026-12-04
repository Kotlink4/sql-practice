package ru.sqlpractice.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteException;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class MainActivity extends Activity {
    private static final int PAPER = Color.rgb(241, 244, 239);
    private static final int INK = Color.rgb(19, 40, 35);
    private static final int MUTED = Color.rgb(67, 87, 79);
    private static final int GREEN = Color.rgb(23, 102, 75);
    private static final int MINT = Color.rgb(220, 239, 226);
    private static final int WHITE = Color.WHITE;
    private static final int ERROR = Color.rgb(128, 45, 28);
    private static final int GAP = 12;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private SharedPreferences progress;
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
        super.onCreate(state);
        progress = getSharedPreferences("sql-practice-v1", MODE_PRIVATE);
        try {
            course = loadCourse();
            exercises = course.getJSONArray("exercises");
            engine = new SqlEngine(course);
        } catch (IOException | JSONException error) {
            page("error", "SQL Практика", false);
            content.addView(label("Не удалось загрузить учебные материалы.", 16, ERROR, false));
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
            }
        }
        home();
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
            case "practice": home(); break;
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
        root.setBackgroundColor(PAPER);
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
        header.addView(label(title, 24, INK, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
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
        LinearLayout hero = panel(GREEN);
        add(hero, label("Учебная база · SQLite", 15, MINT, true), 0);
        add(hero, label("Сотрудники\nи заявки", 36, WHITE, true), 8);
        add(hero, label(passed + " из " + exercises.length() + " задач решено", 16, WHITE, false), GAP);
        android.widget.ProgressBar bar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(exercises.length());
        bar.setProgress(passed);
        bar.setContentDescription("Решено " + passed + " из " + exercises.length());
        bar.setProgressTintList(ColorStateList.valueOf(MINT));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.rgb(59, 129, 102)));
        add(hero, bar, 8);
        add(content, hero, 0);
        add(content, button("Открыть справочник", false, this::reference), 18);
        add(content, button("Тренироваться", true, () -> practice(false)), GAP);
        Button retry = button("Повторить ошибки · " + errors, false, () -> practice(true));
        retry.setEnabled(errors > 0);
        add(content, retry, GAP);
    }

    private void reference() {
        page("reference", "Справочник", true);
        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setTextSize(16);
        search.setPadding(dp(14), dp(10), dp(14), dp(10));
        search.setBackground(round(WHITE, 12));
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
                add(results, label(group, 19, GREEN, true), 16);
                lastGroup = group;
            }
            LinearLayout card = panel(WHITE);
            add(card, label(title, 18, INK, true), 0);
            add(card, label(note, 15, MUTED, false), 6);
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
                add(card, label("Пример для PostgreSQL", 13, GREEN, true), 8);
            }
            add(results, card, GAP);
        }
        if (results.getChildCount() == 0) {
            add(results, label("Ничего не найдено.", 16, MUTED, false), 16);
        }
    }

    private void practice(boolean onlyErrors) {
        repeat = onlyErrors;
        fromReference = false;
        page("practice", repeat ? "Повтор ошибок" : "Тренировка", true);
        add(content, label("Запросы выполняются на учебной SQLite.", 15, MUTED, false), 0);
        ArrayList<Integer> available = available();
        String lastGroup = "";
        for (int index : available) {
            JSONObject item = exercises.optJSONObject(index);
            String id = item.optString("id");
            String group = item.optString("group");
            if (!group.equals(lastGroup)) {
                add(content, label(group, 19, GREEN, true), 18);
                lastGroup = group;
            }
            boolean error = progress.getBoolean("error." + id, false);
            boolean solved = progress.getBoolean("solved." + id, false);
            String status = error ? " · повторить" : solved ? " · решено" : "";
            add(content, button(item.optString("title") + status, false, () -> exercise(index)), 8);
        }
        if (available.isEmpty()) {
            add(content, label("Все ошибки отработаны.", 20, GREEN, true), 18);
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
        LinearLayout card = panel(WHITE);
        add(card, label(item.optString("title"), 22, INK, true), 0);
        add(card, label(item.optString("task"), 17, INK, false), 8);
        String order = item.optBoolean("ordered") ? "Порядок строк проверяется." : "Порядок строк свободный.";
        add(card, label(order + " Названия столбцов свободные.", 14, MUTED, false), 8);
        add(card, button("Таблицы и данные", false, this::showTables), GAP);
        add(content, card, 0);

        EditText editor = new EditText(this);
        editor.setContentDescription("Редактор SQL");
        editor.setHint("SELECT …");
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setTextSize(16);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setMinLines(4);
        editor.setMaxLines(9);
        editor.setFilters(new android.text.InputFilter[] { new android.text.InputFilter.LengthFilter(8000) });
        editor.setTextColor(INK);
        editor.setPadding(dp(14), dp(12), dp(14), dp(12));
        editor.setBackground(round(WHITE, 12));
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
            LinearLayout answer = panel(MINT);
            add(answer, label("Решение", 18, GREEN, true), 0);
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
            add(feedback, label("Введи SQL-запрос.", 16, ERROR, true), 0);
            return;
        }
        check.setEnabled(false);
        solution.setEnabled(false);
        add(feedback, label("Выполняю запрос…", 16, MUTED, false), 0);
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
                    add(feedback, label(finalError == null ? "Ошибка выполнения SQL." : finalError, 15, ERROR, false), 0);
                    showFeedback(feedback);
                    return;
                }
                boolean passed = finalResult.passed();
                SharedPreferences.Editor updates = progress.edit().putBoolean("error." + id, !passed);
                if (passed) updates.putBoolean("solved." + id, true);
                updates.apply();
                add(feedback, label(passed ? "Верно" : finalResult.message, 17, passed ? GREEN : ERROR, true), 0);
                add(feedback, label("Твой результат", 15, MUTED, true), GAP);
                add(feedback, table(finalResult.actual), 6);
                if (!passed) {
                    add(feedback, label("Ожидаемый результат на показанных данных", 15, MUTED, true), GAP);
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
        grid.setBackground(round(WHITE, 10));
        int[] widths = new int[result.columns.length];
        for (int i = 0; i < widths.length; i++) {
            int chars = result.columns[i].length();
            for (java.util.List<Object> row : result.rows) chars = Math.max(chars, display(row.get(i)).length());
            widths[i] = Math.max(82, Math.min(300, chars * 10 + 22));
        }
        LinearLayout headings = new LinearLayout(this);
        headings.setBackgroundColor(MINT);
        for (int i = 0; i < widths.length; i++) cell(headings, result.columns[i], widths[i], true);
        grid.addView(headings);
        for (java.util.List<Object> row : result.rows) {
            LinearLayout cells = new LinearLayout(this);
            for (int i = 0; i < widths.length; i++) cell(cells, display(row.get(i)), widths[i], false);
            grid.addView(cells);
        }
        if (result.rows.isEmpty()) {
            TextView empty = label("0 строк", 14, MUTED, false);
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
        TextView item = label(value, 14, INK, heading);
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
        TextView block = label(sql, 14, INK, false);
        block.setTypeface(Typeface.MONOSPACE);
        block.setTextIsSelectable(true);
        block.setPadding(dp(11), dp(10), dp(11), dp(10));
        block.setBackground(round(PAPER, 8));
        return block;
    }

    private Button button(String text, boolean primary, Runnable action) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(16);
        button.setTextColor(new ColorStateList(
                new int[][] {{-android.R.attr.state_enabled}, {}},
                new int[] {MUTED, primary ? WHITE : INK}));
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setBackground(new RippleDrawable(
                ColorStateList.valueOf(primary ? 0x33FFFFFF : 0x2017664B),
                round(primary ? GREEN : MINT, 12), null));
        if (action != null) button.setOnClickListener(v -> action.run());
        return button;
    }
}
