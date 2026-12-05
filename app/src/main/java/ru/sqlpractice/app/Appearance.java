package ru.sqlpractice.app;

enum AppearanceMode {
    SYSTEM("system", "Как на телефоне"),
    LIGHT("light", "Светлая"),
    DARK("dark", "Тёмная"),
    BLACK("black", "Чёрная");

    final String id;
    final String label;

    AppearanceMode(String id, String label) {
        this.id = id;
        this.label = label;
    }

    AppearanceMode resolve(boolean systemDark) {
        return this == SYSTEM ? (systemDark ? DARK : LIGHT) : this;
    }

    static AppearanceMode fromId(String id) {
        for (AppearanceMode mode : values()) if (mode.id.equals(id)) return mode;
        return SYSTEM;
    }
}

enum Accent {
    GREEN("green", "Зелёный", 0xff17664b, 0xff82d7ad),
    BLUE("blue", "Синий", 0xff1e55a0, 0xff9ec5ff),
    VIOLET("violet", "Фиолетовый", 0xff654197, 0xffd0b6ff),
    AMBER("amber", "Янтарный", 0xff8a4b08, 0xffffc476),
    PINK("pink", "Розовый", 0xff9c3e68, 0xffffb1d1);

    final String id;
    final String label;
    final int fill;
    final int onDark;

    Accent(String id, String label, int fill, int onDark) {
        this.id = id;
        this.label = label;
        this.fill = fill;
        this.onDark = onDark;
    }

    static Accent fromId(String id) {
        for (Accent accent : values()) if (accent.id.equals(id)) return accent;
        return GREEN;
    }
}

final class Appearance {
    static final String THEME_KEY = "appearance.theme";
    static final String ACCENT_KEY = "appearance.accent";

    final boolean dark;
    final int page;
    final int surface;
    final int text;
    final int muted;
    final int error;
    final int accentText;
    final int filled;
    final int tinted;
    final int track;

    Appearance(AppearanceMode mode, Accent accent, boolean systemDark) {
        AppearanceMode resolved = mode.resolve(systemDark);
        dark = resolved != AppearanceMode.LIGHT;
        page = resolved == AppearanceMode.BLACK ? 0xff000000 : dark ? 0xff111a18 : 0xfff1f4ef;
        surface = resolved == AppearanceMode.BLACK ? 0xff161a19 : dark ? 0xff1d2a27 : 0xffffffff;
        text = dark ? 0xffeff7f3 : 0xff132823;
        muted = dark ? 0xffb7c8c0 : 0xff43574f;
        error = dark ? 0xffffb4a1 : 0xff802d1c;
        accentText = dark ? accent.onDark : accent.fill;
        filled = accent.fill;
        tinted = blend(accentText, surface, dark ? 18 : 14);
        track = blend(0xffffffff, filled, 30);
    }

    private static int blend(int front, int back, int percent) {
        int color = 0xff000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            int fg = (front >>> shift) & 255;
            int bg = (back >>> shift) & 255;
            color |= ((fg * percent + bg * (100 - percent)) / 100) << shift;
        }
        return color;
    }
}
