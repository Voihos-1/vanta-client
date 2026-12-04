package dev.vanta.core;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** Dependency-free test runner. Exit code 1 on any failure. */
public final class Tests {
    private static int passed, failed;

    /** Test-only module; it is not a game feature. */
    static final class Probe extends Module {
        final Setting<Double> level = add(Setting.number("level", 1, 0, 10));
        final Setting<String> mode = add(Setting.choice("mode", "a", List.of("a", "b")));
        final Setting<Integer> color = add(Setting.color("color", 0xFFFFFFFF));
        int enables, disables;
        boolean explode;
        Probe(String id) { super(id, Category.VISUALS); }
        @Override protected void onEnable() throws Exception {
            enables++;
            if (explode) throw new Exception("boom");
        }
        @Override protected void onDisable() { disables++; }
    }

    interface Body { void run() throws Exception; }

    public static void main(String[] args) throws Exception {
        if (args.length == 2) { child(args[0], Path.of(args[1])); return; }

        test("restart in a new JVM restores everything", () -> {
            Path dir = temp();
            check(spawn("write", dir).waitFor() == 0, "writer failed");
            check(spawn("verify", dir).waitFor() == 0, "verify failed");
        });
        test("autosaved data survives halt() with no shutdown", () -> {
            Path dir = temp();
            check(spawn("halt", dir).waitFor() == 7, "expected halt");
            try (Opened o = open(dir)) { check(o.a.isEnabled(), "lost after halt"); }
        });
        test("files stay readable after repeated forced kills", () -> {
            Path dir = temp();
            Random random = new Random(1);
            for (int i = 0; i < 8; i++) {
                Path ready = dir.resolve("ready");
                Files.deleteIfExists(ready);
                Process p = spawn("churn", dir);
                for (int w = 0; w < 1000 && !Files.exists(ready); w++) Thread.sleep(10);
                check(Files.exists(ready), "churn did not start");
                Thread.sleep(20 + random.nextInt(200));
                p.destroyForcibly().waitFor();
                for (Path f : List.of(dir.resolve("settings.json"), dir.resolve("profiles/default.json"))) {
                    JsonStore.parse(Files.readString(f));
                }
            }
        });
        test("debounce, max delay", () -> {
            Path dir = temp();
            AtomicLong now = new AtomicLong(1_000);
            VantaCore core = new VantaCore(dir, now::get);
            Probe a = new Probe("a");
            core.modules.register(a);
            core.start();
            core.flush();
            core.modules.setEnabled("a", true);
            core.tick();
            check(!saved(dir).contains("\"enabled\": true"), "saved before debounce");
            now.addAndGet(VantaCore.DEBOUNCE_MS);
            core.tick();
            await(() -> saved(dir).contains("\"enabled\": true"));
            for (int i = 1; i <= 20; i++) { // continuous edits still get written
                a.level.set((double) (i % 9) + 0.5);
                now.addAndGet(300);
                core.tick();
            }
            await(() -> !saved(dir).contains("\"level\": 1.0"));
            core.close();
        });
        test("corrupted profile recovers from backup and keeps a copy", () -> {
            Path dir = temp();
            try (Opened o = open(dir)) {
                o.core.modules.setEnabled("a", true);
                o.core.flush();
                o.a.level.set(5.0);
            }
            Files.writeString(dir.resolve("profiles/default.json"), "{\"formatVersion\":1,\"da");
            try (Opened o = open(dir)) { check(o.a.isEnabled(), "not restored"); }
            try (var f = Files.list(dir.resolve("backups/corrupt"))) { check(f.count() == 1, "no corrupt copy"); }
        });
        test("empty file with no backup resets to defaults", () -> {
            Path dir = temp();
            Files.writeString(dir.resolve("settings.json"), "");
            try (Opened o = open(dir)) { check(o.core.activeProfile().equals("default"), "bad start"); }
        });
        test("newer-version file is never overwritten", () -> {
            Path dir = temp();
            Files.createDirectories(dir.resolve("profiles"));
            String future = "{\"formatVersion\":99,\"data\":{\"name\":\"Default\"}}";
            Files.writeString(dir.resolve("profiles/default.json"), future);
            Opened o = open(dir);
            o.core.modules.setEnabled("a", true);
            try { o.close(); check(false, "save should report failure"); } catch (IOException expected) { }
            check(Files.readString(dir.resolve("profiles/default.json")).equals(future), "overwritten");
        });
        test("invalid and unknown values", () -> {
            Path dir = temp();
            Files.createDirectories(dir.resolve("profiles"));
            Files.writeString(dir.resolve("profiles/default.json"), "{\"formatVersion\":1,\"data\":{\"name\":\"Default\","
                + "\"extra\":1,\"modules\":{\"a\":{\"enabled\":true,\"settings\":{\"level\":999,\"mode\":\"zzz\",\"old\":3}},"
                + "\"removed\":{\"enabled\":true}}}}");
            try (Opened o = open(dir)) {
                check(o.a.level.get() == 10 && o.a.mode.get().equals("a"), "validation");
                o.core.modules.setEnabled("b", true);
            }
            String text = saved(dir);
            check(text.contains("removed") && text.contains("\"old\"") && text.contains("\"extra\""), "data dropped");
        });
        test("failing module is isolated and keeps the saved choice", () -> {
            Path dir = temp();
            Opened o = open(dir);
            o.a.explode = true;
            o.core.modules.setEnabled("a", true);
            o.core.modules.setEnabled("b", true);
            check(o.a.isBroken() && !o.a.isRunning() && o.b.isRunning(), "isolation");
            o.close();
            try (Opened again = open(dir)) { check(again.a.isRunning(), "choice lost"); }
        });
        test("1000 toggle cycles stay balanced", () -> {
            try (Opened o = open(temp())) {
                for (int i = 0; i < 1000; i++) {
                    o.core.modules.setEnabled("a", true);
                    o.core.modules.setEnabled("a", true);
                    o.core.modules.setEnabled("a", false);
                }
                check(o.a.enables == 1000 && o.a.disables == 1000, "unbalanced");
            }
        });
        test("keybind conflicts are never silent", () -> {
            try (Opened o = open(temp())) {
                o.core.keybinds.bind("a", "key.keyboard.r", false);
                var r = o.core.keybinds.bind("b", "key.keyboard.r", false);
                check(!r.applied() && r.conflicts().equals(List.of("a")), "conflict");
                check(o.core.keybinds.keyOf("b").isEmpty(), "overwritten");
                check(o.core.keybinds.bind("b", "key.keyboard.r", true).applied(), "share");
            }
        });
        test("HUD layout survives resizing", () -> {
            HudLayout hud = new HudLayout();
            hud.moveTo("x", 1820, 1060, 100, 20, 1920, 1080);
            check(hud.resolve("x", 100, 20, 640, 360).equals(new HudLayout.Pixel(540, 340)), "small");
            check(hud.resolve("x", 100, 20, 1920, 1080).equals(new HudLayout.Pixel(1820, 1060)), "restore");
        });
        test("profile create/rename/duplicate/export/import/delete", () -> {
            Path dir = temp();
            try (Opened o = open(dir)) {
                o.core.modules.setEnabled("a", true);
                String pvp = o.core.createProfile("PvP");
                o.core.switchProfile(pvp);
                check(!o.a.isEnabled(), "state leaked into new profile");
                o.a.level.set(7.0);
                String copy = o.core.duplicateProfile(pvp, "Copy");
                o.core.renameProfile(copy, "Renamed");
                Path out = temp().resolve("x.json");
                o.core.exportProfile(copy, out);
                String imported = o.core.importProfile(out);
                check(!imported.equals(copy), "import replaced");
                o.core.switchProfile(imported);
                check(o.a.level.get() == 7, "import values");
                o.core.deleteProfile(imported);
                check(o.core.activeProfile().equals("default") && o.a.isEnabled(), "delete fallback");
                try { o.core.deleteProfile("default"); check(false, "deleted default"); } catch (IllegalStateException e) { }
                Path bad = temp().resolve("bad.json");
                Files.writeString(bad, "nonsense{");
                try { o.core.importProfile(bad); check(false, "bad import"); } catch (IOException e) { }
            }
            try (Opened o = open(dir)) { check(o.core.profiles().size() == 3, "profiles " + o.core.profiles()); }
        });
        test("server profile is temporary and restored on leave/restart", () -> {
            Path dir = temp();
            String smp;
            try (Opened o = open(dir)) {
                smp = o.core.createProfile("SMP");
                o.core.setAutoSwitch(true);
                o.core.bindScope("server:example.test", smp);
                o.core.join("server:example.test");
                o.core.modules.setEnabled("b", true);
                o.core.leave();
                check(o.core.activeProfile().equals("default") && !o.b.isEnabled(), "leave");
                o.core.join("server:example.test");
                check(o.b.isEnabled(), "server state");
            } // closed while still "on the server"
            try (Opened o = open(dir)) {
                check(o.core.activeProfile().equals("default"), "startup profile");
                o.core.join("server:other.test");
                check(o.core.activeProfile().equals("default"), "unbound server");
                o.core.join("server:example.test");
                check(o.core.activeProfile().equals(smp) && o.b.isEnabled(), "binding persisted");
            }
        });

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }

    static void child(String mode, Path dir) throws Exception {
        Opened o = open(dir);
        switch (mode) {
            case "write" -> {
                String id = o.core.createProfile("Mine");
                o.core.switchProfile(id);
                o.core.modules.setEnabled("a", true);
                o.core.modules.setEnabled("b", true);
                o.a.level.set(4.5);
                o.a.mode.set("b");
                o.a.color.set(0xFF8A2BE2);
                o.core.keybinds.bind("a", "key.mouse.4", false);
                o.core.hud.put("fps", new HudLayout.Element(.25, .75, 1.5, .8, true));
                JsonObject theme = new JsonObject();
                theme.addProperty("preset", "Purple Neon");
                o.core.setTheme(theme);
                JsonObject gui = new JsonObject();
                gui.addProperty("category", "VISUALS");
                o.core.setGui(gui);
                o.close();
            }
            case "verify" -> {
                check(o.core.profiles().get(o.core.activeProfile()).equals("Mine"), "profile");
                check(o.a.isRunning() && o.b.isRunning(), "modules");
                check(o.a.level.get() == 4.5 && o.a.mode.get().equals("b") && o.a.color.get() == 0xFF8A2BE2, "settings");
                check(o.core.keybinds.keyOf("a").orElseThrow().equals("key.mouse.4"), "keybind");
                check(o.core.hud.get("fps").equals(new HudLayout.Element(.25, .75, 1.5, .8, true)), "hud");
                check(o.core.theme().get("preset").getAsString().equals("Purple Neon"), "theme");
                check(o.core.gui().get("category").getAsString().equals("VISUALS"), "gui");
                o.close();
            }
            case "halt" -> {
                o.core.modules.setEnabled("a", true);
                long end = System.currentTimeMillis() + 1_500;
                while (System.currentTimeMillis() < end) { o.core.tick(); Thread.sleep(50); }
                Runtime.getRuntime().halt(7);
            }
            case "churn" -> {
                o.core.flush();
                Files.createFile(dir.resolve("ready"));
                for (long i = 0; ; i++) { o.a.level.set((double) (i % 10)); o.core.flush(); }
            }
            default -> throw new IllegalArgumentException(mode);
        }
    }

    record Opened(VantaCore core, Probe a, Probe b) implements AutoCloseable {
        public void close() throws IOException { core.close(); }
    }

    static Opened open(Path dir) throws IOException {
        VantaCore core = new VantaCore(dir);
        Probe a = new Probe("a"), b = new Probe("b");
        core.modules.register(a);
        core.modules.register(b);
        core.start();
        return new Opened(core, a, b);
    }

    static Process spawn(String mode, Path dir) throws IOException {
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-cp", System.getProperty("java.class.path"), Tests.class.getName(), mode, dir.toString())
            .inheritIO().start();
    }

    static String saved(Path dir) {
        try { return Files.readString(dir.resolve("profiles/default.json")); }
        catch (IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 300; i++) {
            if (condition.getAsBoolean()) return;
            Thread.sleep(10);
        }
        throw new AssertionError("timed out");
    }

    static Path temp() throws IOException { return Files.createTempDirectory("vanta-test"); }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static void test(String name, Body body) {
        try { body.run(); passed++; System.out.println("PASS  " + name); }
        catch (Throwable t) { failed++; System.out.println("FAIL  " + name + ": " + t); }
    }
}
