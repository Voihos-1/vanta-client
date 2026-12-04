package dev.vanta.core;

import com.google.gson.JsonObject;
import java.util.*;

/**
 * HUD positions stored as fractions of the free screen space, so resizing
 * the window never destroys the layout.
 */
public final class HudLayout {
    public record Element(double fx, double fy, double scale, double opacity, boolean visible) {
        public static final Element DEFAULT = new Element(0, 0, 1, 1, true);

        public Element {
            fx = clamp(fx, 0, 1);
            fy = clamp(fy, 0, 1);
            scale = clamp(scale, 0.25, 4);
            opacity = clamp(opacity, 0, 1);
        }

        private static double clamp(double v, double min, double max) {
            return Double.isFinite(v) ? Math.max(min, Math.min(max, v)) : min;
        }
    }

    public record Pixel(int x, int y) {}

    private final Map<String, Element> elements = new TreeMap<>();
    private Runnable listener = () -> {};

    public Element get(String id) { return elements.getOrDefault(id, Element.DEFAULT); }

    public boolean has(String id) { return elements.containsKey(id); }

    public void put(String id, Element element) {
        if (!element.equals(elements.put(id, element))) listener.run();
    }

    /** Called by a drag in the editor: pixel position back to fractions. */
    public void moveTo(String id, int x, int y, int width, int height, int screenW, int screenH) {
        Element e = get(id);
        double freeW = screenW - width * e.scale(), freeH = screenH - height * e.scale();
        put(id, new Element(freeW <= 0 ? 0 : x / freeW, freeH <= 0 ? 0 : y / freeH,
            e.scale(), e.opacity(), e.visible()));
    }

    public Pixel resolve(String id, int width, int height, int screenW, int screenH) {
        Element e = get(id);
        return new Pixel(
            (int) Math.round(e.fx() * Math.max(0, screenW - width * e.scale())),
            (int) Math.round(e.fy() * Math.max(0, screenH - height * e.scale())));
    }

    public void reset(String id) {
        if (elements.remove(id) != null) listener.run();
    }

    public void resetAll() {
        if (!elements.isEmpty()) {
            elements.clear();
            listener.run();
        }
    }

    void onChange(Runnable r) { listener = r; }

    JsonObject capture() {
        JsonObject out = new JsonObject();
        elements.forEach((id, e) -> {
            JsonObject o = new JsonObject();
            o.addProperty("fx", e.fx());
            o.addProperty("fy", e.fy());
            o.addProperty("scale", e.scale());
            o.addProperty("opacity", e.opacity());
            o.addProperty("visible", e.visible());
            out.add(id, o);
        });
        return out;
    }

    void apply(JsonObject data) {
        elements.clear();
        data.entrySet().forEach(entry -> {
            try {
                JsonObject o = entry.getValue().getAsJsonObject();
                elements.put(entry.getKey(), new Element(o.get("fx").getAsDouble(), o.get("fy").getAsDouble(),
                    o.get("scale").getAsDouble(), o.get("opacity").getAsDouble(), o.get("visible").getAsBoolean()));
            } catch (RuntimeException ignored) {
                // one bad element falls back to its default
            }
        });
    }
}
