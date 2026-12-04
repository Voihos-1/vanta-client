package dev.vanta.test;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import dev.vanta.client.ClickGui;
import dev.vanta.client.HudEditor;
import dev.vanta.client.VantaClient;
import dev.vanta.core.HudLayout;
import dev.vanta.core.VantaCore;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Run twice: the first launch configures, the second must find everything restored. */
public final class ClientTest implements FabricClientGameTest {
    private static final String[] MODULES = {"fullbright", "zoom", "crosshair", "fps", "coordinates",
        "keystrokes", "totems", "armor", "ping", "session", "cps", "speed", "direction"};
    private static final HudLayout.Element MOVED = new HudLayout.Element(0.7, 0.4, 1.5, 1, true);

    @Override
    public void runTest(ClientGameTestContext context) {
        Path marker = FabricLoader.getInstance().getConfigDir().resolve("vanta/cache/selftest");
        try {
            if (Files.exists(marker)) {
                verify(context);
                VantaClient.LOG.info("SELFTEST PHASE 2 PASSED");
            } else {
                configure(context);
                Files.writeString(marker, "configured");
                VantaClient.LOG.info("SELFTEST PHASE 1 PASSED");
            }
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private void configure(ClientGameTestContext context) throws IOException {
        VantaCore core = VantaClient.core();
        check(core != null, "client did not start");
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getServer().runCommand("time set midnight");
            context.waitTicks(60);
            context.takeScreenshot("1-night-vanilla");

            context.runOnClient(mc -> {
                String id = core.createProfile("Mine");
                core.switchProfile(id);
                for (String module : MODULES) core.modules.setEnabled(module, true);
                core.keybinds.bind("fps", "key.keyboard.k", false);
                core.hud.put("coordinates", MOVED);
                JsonObject theme = new JsonObject();
                theme.addProperty("preset", "Cyan Cyber");
                core.setTheme(theme);
                dev.vanta.client.Modules.zoomFactor.set(6.0);
            });
            context.waitTicks(40);
            context.takeScreenshot("2-night-modules-on");

            // A real key press must toggle the bound module.
            context.getInput().pressKey(InputConstants.KEY_K);
            context.waitTicks(5);
            check(!core.modules.get("fps").isEnabled(), "keybind did not disable");
            context.getInput().pressKey(InputConstants.KEY_K);
            context.waitTicks(5);
            check(core.modules.get("fps").isEnabled(), "keybind did not enable");

            float normal = context.computeOnClient(mc -> mc.gameRenderer.mainCamera().getFov());
            context.getInput().holdKey(VantaClient.zoomKey);
            context.waitTicks(10);
            float zoomed = context.computeOnClient(mc -> mc.gameRenderer.mainCamera().getFov());
            context.takeScreenshot("3-zoom");
            context.getInput().releaseKey(VantaClient.zoomKey);
            check(zoomed < normal / 3, "zoom: " + normal + " -> " + zoomed);

            context.getInput().pressKey(VantaClient.openKey);
            context.waitForScreen(ClickGui.class);
            context.waitTicks(5);
            context.takeScreenshot("4-clickgui");

            // Click the first switch (Fullbright) off and on again.
            for (boolean expected : new boolean[] {false, true}) {
                context.runOnClient(mc -> {
                    Screen screen = mc.gui.screen();
                    int w = Math.min(420, screen.width - 12), h = Math.min(250, screen.height - 12);
                    int right = (screen.width - w) / 2 + w - 6, top = (screen.height - h) / 2 + 22;
                    screen.mouseClicked(click(right - 18, top + 8), false);
                });
                context.waitTicks(2);
                check(core.modules.get("fullbright").isEnabled() == expected, "click toggle " + expected);
            }
            context.setScreen(() -> new HudEditor(null));
            context.waitTicks(5);
            context.takeScreenshot("5-hud-editor");

            // Drag the coordinates box, then restore the position the restart check expects.
            context.runOnClient(mc -> {
                Screen screen = mc.gui.screen();
                var before = core.hud.get("coordinates");
                // a point just inside the box: its top-left is a fraction of the free space
                double x = before.fx() * (screen.width - 100) + 20, y = before.fy() * (screen.height - 21) + 5;
                check(screen.mouseClicked(click(x, y), false), "editor did not pick up the box");
                screen.mouseDragged(click(x - 60, y + 30), -60, 30);
                screen.mouseReleased(click(x - 60, y + 30));
                check(!core.hud.get("coordinates").equals(before), "drag did not move");
                core.hud.put("coordinates", before);
            });
            context.setScreen(() -> null);
        }
    }

    private void verify(ClientGameTestContext context) {
        VantaCore core = VantaClient.core();
        check(core != null, "client did not start");
        check("Mine".equals(core.profiles().get(core.activeProfile())), "profile");
        for (String module : MODULES) check(core.modules.get(module).isRunning(), "module " + module);
        check(core.keybinds.keyOf("fps").orElse("").equals("key.keyboard.k"), "keybind");
        check(core.hud.get("coordinates").equals(MOVED), "hud position");
        check(core.theme().get("preset").getAsString().equals("Cyan Cyber"), "theme");
        check(dev.vanta.client.Modules.zoomFactor.get() == 6.0, "setting");
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitTicks(40);
            context.takeScreenshot("6-after-restart");
        }
        for (String module : MODULES) check(core.modules.get(module).isEnabled(), "lost after leaving world: " + module);
    }

    private static MouseButtonEvent click(double x, double y) {
        return new MouseButtonEvent(x, y, new MouseButtonInfo(0, 0));
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
