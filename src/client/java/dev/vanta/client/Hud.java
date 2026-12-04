package dev.vanta.client;

import dev.vanta.core.HudLayout;
import dev.vanta.core.Module;
import dev.vanta.core.VantaCore;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import java.util.*;

/** Draws HUD modules; also used by the editor so both always agree on size and position. */
public final class Hud {
    public record Box(Modules.Info module, List<String> lines, int x, int y, int width, int height, double scale) {
        boolean contains(double px, double py) {
            return px >= x && py >= y && px < x + width * scale && py < y + height * scale;
        }
    }

    private static String message;
    private static long messageUntil;
    private static boolean attackWasDown, useWasDown;
    private static final Set<String> failed = new HashSet<>();

    public static void notify(String text) {
        message = text;
        messageUntil = System.currentTimeMillis() + 2500;
    }

    static void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("vanta", "hud"), (g, delta) -> render(g));
        HudElementRegistry.replaceElement(VanillaHudElements.CROSSHAIR, vanilla -> (g, delta) -> {
            if (VantaClient.enabled("crosshair")) crosshair(g);
            else vanilla.extractRenderState(g, delta);
        });
    }

    private static void render(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        trackClicks(mc);
        if (!(mc.gui.screen() instanceof HudEditor)) {
            for (Box box : layout(mc, g.guiWidth(), g.guiHeight())) draw(g, box);
        }
        if (message != null && System.currentTimeMillis() < messageUntil) {
            int w = mc.font.width(message) + 8;
            g.fill(g.guiWidth() - w - 4, 4, g.guiWidth() - 4, 18, 0xD0101014);
            g.text(mc.font, message, g.guiWidth() - w, 7, Theme.accent(), true);
        }
    }

    private static void trackClicks(Minecraft mc) {
        boolean attack = mc.options.keyAttack.isDown(), use = mc.options.keyUse.isDown();
        if (attack && !attackWasDown) Modules.leftClicks.add(System.currentTimeMillis());
        if (use && !useWasDown) Modules.rightClicks.add(System.currentTimeMillis());
        attackWasDown = attack;
        useWasDown = use;
        Modules.recent(Modules.leftClicks);
        Modules.recent(Modules.rightClicks);
    }

    static List<Box> layout(Minecraft mc, int screenW, int screenH) {
        VantaCore core = VantaClient.core();
        List<Box> boxes = new ArrayList<>();
        int stackY = 4;
        for (Module module : core.modules.all()) {
            if (!(module instanceof Modules.Info info) || !module.isRunning()) continue;
            try {
                boolean keys = module.id().equals("keystrokes");
                List<String> lines = info.lines.apply(mc);
                if (!keys && lines.isEmpty()) continue;
                int width = 62, height = 62;
                if (!keys) {
                    width = 0;
                    for (String line : lines) width = Math.max(width, mc.font.width(line));
                    width += 6;
                    height = lines.size() * 10 + 4;
                }
                HudLayout.Element element = core.hud.get(module.id());
                // Elements the user never moved are stacked down the left edge.
                HudLayout.Pixel at = core.hud.has(module.id())
                    ? core.hud.resolve(module.id(), width, height, screenW, screenH)
                    : new HudLayout.Pixel(4, stackY);
                if (!core.hud.has(module.id())) stackY += height + 2;
                boxes.add(new Box(info, lines, at.x(), at.y(), width, height, element.scale()));
            } catch (RuntimeException e) {
                if (failed.add(module.id())) VantaClient.LOG.error("HUD element {} failed", module.id(), e);
            }
        }
        return boxes;
    }

    static void draw(GuiGraphicsExtractor g, Box box) {
        Minecraft mc = Minecraft.getInstance();
        g.pose().pushMatrix();
        g.pose().translate((float) box.x(), (float) box.y());
        g.pose().scale((float) box.scale(), (float) box.scale());
        if (box.module().id().equals("keystrokes")) {
            key(g, "W", 21, 0, 20, mc.options.keyUp.isDown());
            key(g, "A", 0, 21, 20, mc.options.keyLeft.isDown());
            key(g, "S", 21, 21, 20, mc.options.keyDown.isDown());
            key(g, "D", 42, 21, 20, mc.options.keyRight.isDown());
            key(g, "SPACE", 0, 42, 62, mc.options.keyJump.isDown());
        } else {
            if (box.module().background.get()) g.fill(0, 0, box.width(), box.height(), 0x90000000);
            int y = 3;
            for (String line : box.lines()) {
                g.text(mc.font, line, 3, y, box.module().color.get(), box.module().shadow.get());
                y += 10;
            }
        }
        g.pose().popMatrix();
    }

    private static void key(GuiGraphicsExtractor g, String label, int x, int y, int width, boolean down) {
        g.fill(x, y, x + width, y + 20, down ? Theme.accent() : 0x90000000);
        g.centeredText(Minecraft.getInstance().font, label, x + width / 2, y + 6, 0xFFFFFFFF);
    }

    private static void crosshair(GuiGraphicsExtractor g) {
        int cx = g.guiWidth() / 2, cy = g.guiHeight() / 2;
        int size = Modules.crossSize.get().intValue(), gap = Modules.crossGap.get().intValue();
        int color = Modules.crossColor.get();
        g.fill(cx - gap - size, cy, cx - gap, cy + 1, color);
        g.fill(cx + gap + 1, cy, cx + gap + size + 1, cy + 1, color);
        g.fill(cx, cy - gap - size, cx + 1, cy - gap, color);
        g.fill(cx, cy + gap + 1, cx + 1, cy + gap + size + 1, color);
    }
}
