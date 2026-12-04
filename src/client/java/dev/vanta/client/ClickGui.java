package dev.vanta.client;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import dev.vanta.core.Module;
import dev.vanta.core.Setting;
import dev.vanta.core.VantaCore;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.util.*;
import java.util.function.IntConsumer;

public final class ClickGui extends Screen {
    private static final int ROW = 18, SIDE = 92, PURPLE_TEXT = 0xFFB9B9C6;
    private static final int[] COLORS = {0xFFFFFFFF, 0xFFC026FF, 0xFF00E5FF, 0xFF55FF55, 0xFFFFFF55, 0xFFFF5555};

    /** A clickable area rebuilt every frame, so drawing and hit testing cannot drift apart. */
    private record Hit(int x1, int y1, int x2, int y2, IntConsumer action) {}

    private final VantaCore core = VantaClient.core();
    private final List<Hit> hits = new ArrayList<>();
    private Module.Category category = Module.Category.VISUALS;
    private String search = "", expanded, binding, shareCandidate;
    private int scroll;

    public ClickGui() {
        super(Component.literal("VANTA CLIENT"));
        JsonObject gui = core.gui();
        if (gui.has("category")) {
            try { category = Module.Category.valueOf(gui.get("category").getAsString()); }
            catch (IllegalArgumentException ignored) { }
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        hits.clear();
        int w = Math.min(420, width - 12), h = Math.min(250, height - 12);
        int x = (width - w) / 2, y = (height - h) / 2;
        g.fill(x, y, x + w, y + h, 0xF00B0B10);
        g.outline(x, y, w, h, Theme.accent());
        g.text(font, "VANTA", x + 8, y + 7, Theme.accent(), true);
        g.text(font, search.isEmpty() ? "Type to search..." : "Search: " + search + "_",
            x + SIDE + 6, y + 7, search.isEmpty() ? 0xFF666674 : 0xFFFFFFFF, false);

        int sideY = y + 24;
        for (Module.Category c : Module.Category.values()) {
            // Only categories that really contain modules are listed.
            if (core.modules.all().stream().noneMatch(m -> m.category() == c)) continue;
            if (c == category && search.isEmpty()) g.fill(x + 4, sideY, x + SIDE - 4, sideY + 14, 0xFF1D1D28);
            g.text(font, c.name(), x + 9, sideY + 3, c == category ? Theme.accent() : PURPLE_TEXT, false);
            hit(x + 4, sideY, x + SIDE - 4, sideY + 14, button -> selectCategory(c));
            sideY += 16;
        }

        int top = y + 22, bottom = y + h - 22, left = x + SIDE, right = x + w - 6;
        g.enableScissor(left, top, right, bottom);
        int rowY = top - scroll;
        for (Module m : core.modules.all()) {
            boolean match = search.isEmpty() ? m.category() == category
                : Modules.title(m.id()).toLowerCase(Locale.ROOT).contains(search.toLowerCase(Locale.ROOT));
            if (!match) continue;
            g.fill(left, rowY, right, rowY + ROW - 2, 0xFF16161F);
            g.text(font, Modules.title(m.id()), left + 6, rowY + 4, 0xFFFFFFFF, false);
            String state = m.isBroken() ? "ERROR" : m.isEnabled() ? "ON" : "OFF";
            g.fill(right - 34, rowY + 2, right - 4, rowY + 14, m.isEnabled() ? Theme.accent() : 0xFF333340);
            g.centeredText(font, state, right - 19, rowY + 4, 0xFFFFFFFF);
            row(right - 34, rowY, right, top, bottom, button -> core.modules.setEnabled(m.id(), !m.isEnabled()));
            row(left, rowY, right - 36, top, bottom, button -> expanded = m.id().equals(expanded) ? null : m.id());
            rowY += ROW;
            if (!m.id().equals(expanded)) continue;
            for (Setting<?> s : m.settings()) {
                detail(g, s.key(), describe(s), left, right, rowY);
                row(left, rowY, right, top, bottom, button -> change(s, button == 1 ? -1 : 1));
                rowY += ROW;
            }
            String bound = m.id().equals(binding) ? "press a key (Del = none)"
                : core.keybinds.keyOf(m.id()).map(k -> InputConstants.getKey(k).getDisplayName().getString()).orElse("none");
            detail(g, "toggle key", bound, left, right, rowY);
            row(left, rowY, right, top, bottom, button -> { binding = m.id(); shareCandidate = null; });
            rowY += ROW;
        }
        g.disableScissor();
        scroll = Math.max(0, Math.min(scroll, rowY + scroll - bottom));

        int bx = x + 6, by = y + h - 17;
        bx = footer(g, "HUD Editor", bx, by, button -> minecraft.gui.setScreen(new HudEditor(this)));
        bx = footer(g, "Theme: " + Theme.name(), bx, by, button -> Theme.next());
        bx = footer(g, "Profile: " + core.profiles().get(core.activeProfile()), bx, by, button -> nextProfile());
        footer(g, "+ New", bx, by, button -> newProfile());
    }

    private void detail(GuiGraphicsExtractor g, String name, String value, int left, int right, int rowY) {
        g.fill(left + 8, rowY, right, rowY + ROW - 2, 0xFF101017);
        g.text(font, name, left + 14, rowY + 4, PURPLE_TEXT, false);
        g.text(font, value, right - font.width(value) - 6, rowY + 4, 0xFFFFFFFF, false);
    }

    private int footer(GuiGraphicsExtractor g, String label, int x, int y, IntConsumer action) {
        int w = font.width(label) + 10;
        g.fill(x, y, x + w, y + 13, 0xFF1D1D28);
        g.text(font, label, x + 5, y + 3, 0xFFFFFFFF, false);
        hit(x, y, x + w, y + 13, action);
        return x + w + 4;
    }

    private void hit(int x1, int y1, int x2, int y2, IntConsumer action) { hits.add(new Hit(x1, y1, x2, y2, action)); }

    private void row(int x1, int rowY, int x2, int top, int bottom, IntConsumer action) {
        int y1 = Math.max(rowY, top), y2 = Math.min(rowY + ROW - 2, bottom);
        if (y2 > y1) hit(x1, y1, x2, y2, action);
    }

    private static String describe(Setting<?> s) {
        Object v = s.get();
        if (v instanceof Boolean b) return b ? "yes" : "no";
        if (v instanceof Double d) return String.format(Locale.ROOT, "%.0f", d);
        if (v instanceof Integer i) return String.format("#%06X", i & 0xFFFFFF);
        return v.toString();
    }

    @SuppressWarnings("unchecked")
    private void change(Setting<?> s, int direction) {
        Object v = s.get();
        if (v instanceof Boolean b) {
            ((Setting<Boolean>) s).set(!b);
        } else if (v instanceof Double d) {
            ((Setting<Double>) s).set(d + direction);
        } else if (v instanceof Integer color) {
            int i = 0;
            while (i < COLORS.length && COLORS[i] != color) i++;
            ((Setting<Integer>) s).set(COLORS[Math.floorMod(i + direction, COLORS.length)]);
        }
    }

    private void selectCategory(Module.Category c) {
        category = c;
        search = "";
        scroll = 0;
        JsonObject gui = core.gui();
        gui.addProperty("category", c.name());
        core.setGui(gui);
    }

    private void nextProfile() {
        List<String> ids = new ArrayList<>(core.profiles().keySet());
        String next = ids.get((ids.indexOf(core.activeProfile()) + 1) % ids.size());
        try { core.switchProfile(next); Hud.notify("Profile: " + core.profiles().get(next)); }
        catch (IOException e) { Hud.notify("Profile switch failed (see logs)"); }
    }

    private void newProfile() {
        try {
            // A copy of the current setup, so creating a profile never looks like a reset.
            String id = core.duplicateProfile(core.activeProfile(), "Profile " + (core.profiles().size() + 1));
            core.switchProfile(id);
            Hud.notify("Created " + core.profiles().get(id));
        } catch (IOException e) {
            Hud.notify("Could not create profile (see logs)");
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        for (Hit h : List.copyOf(hits)) {
            if (event.x() >= h.x1 && event.x() < h.x2 && event.y() >= h.y1 && event.y() < h.y2) {
                h.action.accept(event.button());
                return true;
            }
        }
        return super.mouseClicked(event, doubled);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        scroll = Math.max(0, scroll - (int) (vertical * ROW));
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (binding != null) {
            if (event.key() == InputConstants.KEY_ESCAPE) {
                binding = null;
            } else if (event.key() == InputConstants.KEY_DELETE) {
                core.keybinds.unbind(binding);
                binding = null;
            } else {
                String name = InputConstants.getKey(event).getName();
                var result = core.keybinds.bind(binding, name, name.equals(shareCandidate));
                if (result.applied()) {
                    binding = null;
                } else {
                    shareCandidate = name;
                    Hud.notify("Used by " + Modules.title(result.conflicts().get(0)) + ". Press again to share.");
                }
            }
            return true;
        }
        if (event.key() == InputConstants.KEY_BACKSPACE) {
            if (!search.isEmpty()) search = search.substring(0, search.length() - 1);
            return true;
        }
        if (VantaClient.openKey.matches(event)) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (binding == null && event.isAllowedChatCharacter() && search.length() < 30) {
            search += event.codepointAsString();
            scroll = 0;
        }
        return true;
    }
}
