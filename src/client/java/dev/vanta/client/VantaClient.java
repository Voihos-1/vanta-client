package dev.vanta.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.vanta.core.Module;
import dev.vanta.core.VantaCore;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

public final class VantaClient implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("vanta");
    private static VantaCore core;
    public static KeyMapping openKey;
    public static KeyMapping zoomKey;
    private static final Set<String> HELD = new HashSet<>();

    /** Called by the input mixin on every key or mouse state change. */
    public static void onKey(InputConstants.Key key, boolean down) {
        if (core == null) return;
        String name = key.getName();
        if (!down) {
            HELD.remove(name);
            return;
        }
        // key repeat reports "down" again; only the first one counts
        if (!HELD.add(name) || Minecraft.getInstance().gui.screen() != null) return;
        for (String id : core.keybinds.actionsFor(name)) {
            for (Module module : core.modules.all()) {
                if (!module.id().equals(id)) continue;
                core.modules.setEnabled(id, !module.isEnabled());
                Hud.notify(Modules.title(id) + (module.isEnabled() ? " enabled" : " disabled"));
            }
        }
    }

    /** Null if storage could not be opened; every caller must tolerate that. */
    public static VantaCore core() { return core; }

    public static boolean enabled(String id) {
        return core != null && core.modules.get(id).isRunning();
    }

    @Override
    public void onInitializeClient() {
        try {
            VantaCore created = new VantaCore(FabricLoader.getInstance().getConfigDir().resolve("vanta"));
            Modules.register(created);
            created.start();
            core = created;
        } catch (IOException | RuntimeException e) {
            // Leave the files untouched and run the game without the client.
            LOG.error("VANTA disabled: configuration could not be opened", e);
            return;
        }
        openKey = KeyMappingHelper.registerKeyMapping(
            new KeyMapping("key.vanta.open", InputConstants.KEY_RSHIFT, KeyMapping.Category.MISC));
        zoomKey = KeyMappingHelper.registerKeyMapping(
            new KeyMapping("key.vanta.zoom", InputConstants.KEY_C, KeyMapping.Category.MISC));
        Hud.register();
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> mc.execute(() -> join(mc)));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> mc.execute(() -> {
            try { core.leave(); } catch (IOException e) { LOG.error("Could not restore profile", e); }
        }));
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> {
            try { core.close(); } catch (IOException e) { LOG.error("Final save failed", e); }
        });
    }

    private static void join(Minecraft mc) {
        String scope = null;
        if (mc.getCurrentServer() != null) {
            scope = "server:" + mc.getCurrentServer().ip;
        } else if (mc.getSingleplayerServer() != null) {
            scope = "world:" + mc.getSingleplayerServer().getWorldData().getLevelName();
        }
        if (scope == null) return;
        try { core.join(scope); } catch (IOException e) { LOG.error("Could not load scoped profile", e); }
    }

    private void tick(Minecraft mc) {
        core.tick();
        while (openKey.consumeClick()) {
            if (mc.gui.screen() == null) mc.gui.setScreen(new ClickGui());
        }
    }
}
