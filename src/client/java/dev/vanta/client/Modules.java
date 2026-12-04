package dev.vanta.client;

import dev.vanta.core.Module;
import dev.vanta.core.Module.Category;
import dev.vanta.core.Setting;
import dev.vanta.core.VantaCore;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;

/** The concrete modules. Everything here reads or draws; nothing acts for the player. */
public final class Modules {
    /** A module that shows lines of text on the HUD. */
    public static final class Info extends Module {
        public final Setting<Integer> color = add(Setting.color("color", 0xFFFFFFFF));
        public final Setting<Boolean> shadow = add(Setting.bool("shadow", true));
        public final Setting<Boolean> background = add(Setting.bool("background", true));
        public final Function<Minecraft, List<String>> lines;

        Info(String id, Category category, Function<Minecraft, List<String>> lines) {
            super(id, category);
            this.lines = lines;
        }
    }

    private static final Map<String, String> TITLES = new HashMap<>();
    private static final long STARTED = System.currentTimeMillis();
    static final Deque<Long> leftClicks = new ArrayDeque<>(), rightClicks = new ArrayDeque<>();

    public static Setting<Double> zoomFactor;
    public static Setting<Double> crossSize, crossGap;
    public static Setting<Integer> crossColor;

    public static String title(String id) { return TITLES.getOrDefault(id, id); }

    static void register(VantaCore core) {
        plain(core, "fullbright", "Fullbright", Category.VISUALS);

        Module zoom = new Module("zoom", Category.VISUALS);
        zoomFactor = addTo(zoom, Setting.number("factor", 4, 2, 10));
        put(core, zoom, "Zoom (hold C)");

        Module cross = new Module("crosshair", Category.VISUALS);
        crossSize = addTo(cross, Setting.number("size", 5, 1, 15));
        crossGap = addTo(cross, Setting.number("gap", 2, 0, 10));
        crossColor = addTo(cross, Setting.color("color", 0xFF00E5FF));
        put(core, cross, "Custom Crosshair");

        info(core, "keystrokes", "Keystrokes", Category.VISUALS, mc -> List.of()); // drawn as boxes
        info(core, "fps", "FPS", Category.VISUALS, mc -> List.of("FPS: " + mc.getFps()));
        info(core, "clock", "Time", Category.VISUALS,
            mc -> List.of(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))));
        info(core, "coordinates", "Coordinates", Category.MOVEMENT, mc -> player(mc, p -> String.format(Locale.ROOT,
            "XYZ: %.1f %.1f %.1f", p.getX(), p.getY(), p.getZ())));
        info(core, "direction", "Direction", Category.MOVEMENT,
            mc -> player(mc, p -> "Facing: " + p.getDirection().getName()));
        info(core, "speed", "Speed", Category.MOVEMENT, mc -> player(mc, p -> {
            double dx = p.getX() - p.xo, dz = p.getZ() - p.zo;
            return String.format(Locale.ROOT, "Speed: %.1f b/s", Math.sqrt(dx * dx + dz * dz) * 20);
        }));
        info(core, "sprint", "Sprint Status", Category.MOVEMENT,
            mc -> player(mc, p -> p.isSprinting() ? "Sprinting" : "Not sprinting"));
        info(core, "elytra", "Elytra Status", Category.MOVEMENT, mc -> player(mc, p -> {
            ItemStack chest = p.getItemBySlot(EquipmentSlot.CHEST);
            if (!chest.is(Items.ELYTRA)) return "Elytra: not worn";
            return "Elytra: " + (chest.getMaxDamage() - chest.getDamageValue()) + (p.isFallFlying() ? " (flying)" : "");
        }));
        info(core, "cps", "CPS Counter", Category.COMBAT,
            mc -> List.of("CPS: " + recent(leftClicks) + " | " + recent(rightClicks)));
        info(core, "armor", "Armor Durability", Category.COMBAT, mc -> {
            List<String> out = new ArrayList<>();
            if (mc.player == null) return out;
            for (EquipmentSlot slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
                ItemStack stack = mc.player.getItemBySlot(slot);
                if (!stack.isEmpty() && stack.isDamageableItem()) {
                    out.add(stack.getHoverName().getString() + ": " + (stack.getMaxDamage() - stack.getDamageValue()));
                }
            }
            return out;
        });
        info(core, "totems", "Totem Counter", Category.COMBAT, mc -> player(mc, p -> {
            int count = 0;
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
                ItemStack stack = p.getInventory().getItem(i);
                if (stack.is(Items.TOTEM_OF_UNDYING)) count += stack.getCount();
            }
            return "Totems: " + count;
        }));
        info(core, "ping", "Ping", Category.NETWORK, mc -> {
            if (mc.player == null || mc.getConnection() == null) return List.of();
            var entry = mc.getConnection().getPlayerInfo(mc.player.getUUID());
            return entry == null ? List.of() : List.of("Ping: " + entry.getLatency() + " ms");
        });
        info(core, "server", "Server Address", Category.NETWORK,
            mc -> List.of(mc.getCurrentServer() == null ? "Singleplayer" : mc.getCurrentServer().ip));
        info(core, "session", "Session Time", Category.MISC, mc -> {
            long s = (System.currentTimeMillis() - STARTED) / 1000;
            return List.of(String.format("Session: %02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60));
        });
    }

    static int recent(Deque<Long> clicks) {
        long limit = System.currentTimeMillis() - 1000;
        while (!clicks.isEmpty() && clicks.peekFirst() < limit) clicks.removeFirst();
        return clicks.size();
    }

    private static List<String> player(Minecraft mc, Function<LocalPlayer, String> text) {
        return mc.player == null ? List.of() : List.of(text.apply(mc.player));
    }

    private static <T> Setting<T> addTo(Module module, Setting<T> setting) {
        module.attach(setting);
        return setting;
    }

    private static void plain(VantaCore core, String id, String title, Category category) {
        put(core, new Module(id, category), title);
    }

    private static void info(VantaCore core, String id, String title, Category category,
                             Function<Minecraft, List<String>> lines) {
        put(core, new Info(id, category, lines), title);
    }

    private static void put(VantaCore core, Module module, String title) {
        TITLES.put(module.id(), title);
        core.modules.register(module);
    }
}
