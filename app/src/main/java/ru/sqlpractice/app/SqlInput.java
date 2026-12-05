package ru.sqlpractice.app;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class SqlInput {
    private static final Pattern TOKENS = Pattern.compile(
            "\\s+|--[^\\n]*|/\\*[\\s\\S]*?(?:\\*/|\\z)|'(?:[^']++|'')*+'|\"(?:[^\"]++|\"\")*+\""
            + "|`(?:[^`]++|``)*+`|\\[[^\\]]*\\]|[a-zA-Z_][a-zA-Z_0-9]*|[\\s\\S]");

    static final class Statement {
        final String sql;
        final boolean query;

        Statement(String sql, boolean query) {
            this.sql = sql;
            this.query = query;
        }
    }

    static Statement workspaceStatement(String input) {
        if (input.length() > SettingsData.MAX_DRAFT || input.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("SQL должен содержать до 8000 символов без символа NUL.");
        }
        Matcher matcher = TOKENS.matcher(input);
        List<String> tokens = new ArrayList<>();
        int end = -1;
        while (matcher.find()) {
            String token = matcher.group();
            if (token.trim().isEmpty() || token.startsWith("--") || token.startsWith("/*")) continue;
            if (end >= 0) throw new IllegalArgumentException("Выполни одну SQL-команду за раз.");
            if (";".equals(token)) {
                end = matcher.start();
                continue;
            }
            tokens.add(token.toUpperCase(Locale.ROOT));
        }
        if (tokens.isEmpty()) throw new IllegalArgumentException("Введи SQL-команду.");

        String verb = tokens.get(0);
        if ("WITH".equals(verb)) verb = withVerb(tokens);
        String sql = end < 0 ? input : input.substring(0, end);
        switch (verb) {
            case "SELECT": case "VALUES": case "EXPLAIN":
                return new Statement(sql, true);
            case "CREATE": case "ALTER": case "DROP":
            case "INSERT": case "UPDATE": case "DELETE": case "REPLACE":
                return new Statement(sql, false);
            default:
                throw new IllegalArgumentException("Здесь доступны SELECT, VALUES, EXPLAIN, CREATE, ALTER, DROP, INSERT, UPDATE, DELETE и REPLACE, в том числе запросы с WITH.");
        }
    }

    private static String withVerb(List<String> tokens) {
        int depth = 0;
        for (int i = 1; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if ("(".equals(token)) depth++;
            if (!")".equals(token)) continue;
            depth--;
            if (depth == 0 && i + 1 < tokens.size()) {
                String next = tokens.get(i + 1);
                // A column-name list is followed by AS. A CTE body is followed by a comma or the main statement.
                switch (next) {
                    case "SELECT": case "VALUES": case "INSERT": case "UPDATE": case "DELETE": case "REPLACE":
                        return next;
                }
            }
        }
        throw new IllegalArgumentException("После WITH нужна основная SQL-команда.");
    }

    static String prepare(String input) {
        if (input.length() > 8000) {
            throw new IllegalArgumentException("Запрос слишком длинный. Лимит — 8000 символов.");
        }
        Matcher matcher = TOKENS.matcher(input);
        boolean foundStart = false;
        int end = -1;
        while (matcher.find()) {
            String token = matcher.group();
            if (token.trim().isEmpty() || token.startsWith("--") || token.startsWith("/*")) {
                continue;
            }
            if (end != -1) {
                throw new IllegalArgumentException("Введи один SQL-запрос.");
            }
            if (!foundStart) {
                if (!token.equalsIgnoreCase("select") && !token.equalsIgnoreCase("with")) {
                    throw new IllegalArgumentException("Введи запрос на чтение: SELECT или WITH.");
                }
                foundStart = true;
            }
            if (";".equals(token)) {
                end = matcher.start();
            }
        }
        if (!foundStart) {
            throw new IllegalArgumentException("Введи SQL-запрос.");
        }
        String query = end < 0 ? input : input.substring(0, end);
        return "SELECT * FROM (\n" + query + "\n) LIMIT 101";
    }
}
