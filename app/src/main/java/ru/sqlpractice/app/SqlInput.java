package ru.sqlpractice.app;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class SqlInput {
    private static final Pattern TOKENS = Pattern.compile(
            "\\s+|--[^\\r\\n]*|/\\*[\\s\\S]*?\\*/|'(?:''|[^'])*'|\"(?:\"\"|[^\"])*\""
            + "|`(?:``|[^`])*`|\\[[^\\]]*\\]|[a-zA-Z_][a-zA-Z_0-9]*|[\\s\\S]");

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
