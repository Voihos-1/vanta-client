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

            float normal = context.computeOnClient(mc -> mc.gameRenderer.getMainCamera().getFov());
            context.getInput().holdKey(VantaClient.zoomKey);
            context.waitTicks(10);
            float zoomed = context.computeOnClient(mc -> mc.gameRenderer.getMainCamera().getFov());
            context.takeScreenshot("3-zoom");
            context.getInput().releaseKey(VantaClient.zoomKey);
            check(zoomed < normal / 3, "zoom: " + normal + " -> " + zoomed);

            context.getInput().pressKey(VantaClient.openKey);
            context.waitForScreen(ClickGui.class);
            context.waitTicks(5);
            context.takeScreenshot("4-clickgui");
            context.setScreen(() -> new HudEditor(null));
            context.waitTicks(5);
            context.takeScreenshot("5-hud-editor");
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

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
