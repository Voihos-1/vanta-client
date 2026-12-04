package dev.vanta.client;

import com.google.gson.JsonObject;

/** Named accent presets, stored per profile. */
public final class Theme {
    private static final String[] NAMES = {"Vanta Dark", "Purple Neon", "Cyan Cyber", "Minimal Black"};
    private static final int[] ACCENTS = {0xFF8A5CFF, 0xFFC026FF, 0xFF00D5E8, 0xFF8C8C96};

    private static int index() {
        JsonObject theme = VantaClient.core().theme();
        if (theme.has("preset")) {
            for (int i = 0; i < NAMES.length; i++) {
                if (NAMES[i].equals(theme.get("preset").getAsString())) return i;
            }
        }
        return 0;
    }

    public static String name() { return NAMES[index()]; }
    public static int accent() { return ACCENTS[index()]; }

    public static void next() {
        JsonObject theme = VantaClient.core().theme();
        theme.addProperty("preset", NAMES[(index() + 1) % NAMES.length]);
        VantaClient.core().setTheme(theme);
    }
}
