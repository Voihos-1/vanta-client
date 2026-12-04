package dev.vanta.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.*;

/** Action -> key name (e.g. "key.keyboard.r", "key.mouse.4"). Never overwrites silently. */
public final class Keybinds {
    public record Result(boolean applied, List<String> conflicts) {}

    private final Map<String, String> binds = new TreeMap<>();
    private final Set<String> sharedKeys = new TreeSet<>();
    private Runnable listener = () -> {};

    public Result bind(String action, String key, boolean allowShare) {
        List<String> others = actionsFor(key).stream().filter(a -> !a.equals(action)).toList();
        if (!others.isEmpty() && !allowShare) return new Result(false, others);
        if (!others.isEmpty()) sharedKeys.add(key);
        binds.put(action, key);
        listener.run();
        return new Result(true, others);
    }

    public void unbind(String action) {
        if (binds.remove(action) != null) listener.run();
    }

    public Optional<String> keyOf(String action) { return Optional.ofNullable(binds.get(action)); }

    public List<String> actionsFor(String key) {
        return binds.entrySet().stream().filter(e -> e.getValue().equals(key)).map(Map.Entry::getKey).toList();
    }

    void onChange(Runnable r) { listener = r; }

    JsonObject capture() {
        JsonObject map = new JsonObject();
        binds.forEach(map::addProperty);
        JsonArray shared = new JsonArray();
        sharedKeys.forEach(shared::add);
        JsonObject out = new JsonObject();
        out.add("binds", map);
        out.add("sharedKeys", shared);
        return out;
    }

    void apply(JsonObject data) {
        binds.clear();
        sharedKeys.clear();
        if (data.has("binds") && data.get("binds").isJsonObject()) {
            data.getAsJsonObject("binds").entrySet().forEach(e -> {
                if (e.getValue().isJsonPrimitive()) binds.put(e.getKey(), e.getValue().getAsString());
            });
        }
        if (data.has("sharedKeys") && data.get("sharedKeys").isJsonArray()) {
            data.getAsJsonArray("sharedKeys").forEach(e -> {
                if (e.isJsonPrimitive()) sharedKeys.add(e.getAsString());
            });
        }
    }
}
