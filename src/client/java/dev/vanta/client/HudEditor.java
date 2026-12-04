package dev.vanta.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.vanta.core.HudLayout;
import dev.vanta.core.VantaCore;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Drag to move, wheel to resize, right click to reset one, R to reset all. */
public final class HudEditor extends Screen {
    private final Screen parent;
    private final VantaCore core = VantaClient.core();
    private Hud.Box dragged;
    private double offsetX, offsetY;

    public HudEditor(Screen parent) {
        super(Component.literal("HUD Editor"));
        this.parent = parent;
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void onClose() { minecraft.gui.setScreen(parent); }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        for (Hud.Box box : Hud.layout(minecraft, width, height)) {
            Hud.draw(g, box);
            g.outline(box.x(), box.y(), (int) (box.width() * box.scale()), (int) (box.height() * box.scale()), Theme.accent());
        }
        g.centeredText(font, "Drag: move | Wheel: size", width / 2, height - 24, 0xFFFFFFFF);
        g.centeredText(font, "Right click: reset | R: reset all | Esc: back", width / 2, height - 12, 0xFFFFFFFF);
    }

    private Hud.Box at(double x, double y) {
        Hud.Box found = null;
        for (Hud.Box box : Hud.layout(minecraft, width, height)) {
            if (box.contains(x, y)) found = box;
        }
        return found;
    }

    private void move(Hud.Box box, double x, double y) {
        core.hud.moveTo(box.module().id(), (int) x, (int) y, box.width(), box.height(), width, height);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        Hud.Box box = at(event.x(), event.y());
        if (box == null) return false;
        if (event.button() == 1) {
            core.hud.reset(box.module().id());
        } else {
            dragged = box;
            offsetX = event.x() - box.x();
            offsetY = event.y() - box.y();
        }
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (dragged == null) return false;
        move(dragged, event.x() - offsetX, event.y() - offsetY);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        dragged = null;
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        Hud.Box box = at(x, y);
        if (box == null) return false;
        String id = box.module().id();
        if (!core.hud.has(id)) move(box, box.x(), box.y());
        HudLayout.Element e = core.hud.get(id);
        core.hud.put(id, new HudLayout.Element(e.fx(), e.fy(), e.scale() + Math.signum(vertical) * 0.25,
            e.opacity(), e.visible()));
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_R) {
            core.hud.resetAll();
            return true;
        }
        return super.keyPressed(event);
    }
}
