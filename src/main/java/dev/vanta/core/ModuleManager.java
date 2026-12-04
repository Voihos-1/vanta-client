package dev.vanta.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.*;

/** Registry and lifecycle. A failing module is isolated and logged, never fatal. */
public final class ModuleManager {
    private final Map<String, Module> modules = new LinkedHashMap<>();
    private final VantaLog log;
    private Runnable listener = () -> {};
    /** Last applied JSON, so data for unknown modules/settings is carried forward. */
    private JsonObject retained = new JsonObject();
    private boolean initialized;

    ModuleManager(VantaLog log) { this.log = log; }

    public void register(Module module) {
        if (initialized) throw new IllegalStateException("Register modules before start()");
        if (modules.putIfAbsent(module.id(), module) != null) {
            throw new IllegalArgumentException("Duplicate module id " + module.id());
        }
        module.settings().forEach(s -> s.onChange(() -> listener.run()));
    }

    public Module get(String id) {
        return Objects.requireNonNull(modules.get(id), () -> "Unknown module " + id);
    }

    public Collection<Module> all() { return Collections.unmodifiableCollection(modules.values()); }

    public void setEnabled(String id, boolean enabled) {
        Module module = get(id);
        if (module.enabled == enabled) return;
        module.enabled = enabled;
        sync(module);
        listener.run();
    }

    void onChange(Runnable r) { listener = r; }

    void initAll() {
        if (initialized) return;
        initialized = true;
        for (Module m : modules.values()) guard(m, "init", m::onInit);
    }

    void shutdown() {
        for (Module m : modules.values()) {
            if (m.running) {
                m.running = false;
                guard(m, "disable", m::onDisable);
            }
            guard(m, "cleanup", m::onCleanup);
        }
    }

    JsonObject capture() {
        JsonObject out = retained.deepCopy();
        for (Module m : modules.values()) {
            JsonObject entry = out.has(m.id()) && out.get(m.id()).isJsonObject()
                ? out.getAsJsonObject(m.id()) : new JsonObject();
            JsonObject values = entry.has("settings") && entry.get("settings").isJsonObject()
                ? entry.getAsJsonObject("settings") : new JsonObject();
            for (Setting<?> s : m.settings()) values.add(s.key(), s.write());
            entry.addProperty("enabled", m.enabled);
            entry.add("settings", values);
            out.add(m.id(), entry);
        }
        return out;
    }

    /** Replaces all module state; anything absent returns to its default (no leaks between profiles). */
    void apply(JsonObject data) {
        retained = data.deepCopy();
        for (Module m : modules.values()) {
            m.settings().forEach(Setting::reset);
            boolean enabled = false;
            JsonElement raw = data.get(m.id());
            if (raw != null) {
                try {
                    JsonObject entry = raw.getAsJsonObject();
                    enabled = entry.has("enabled") && entry.get("enabled").getAsBoolean();
                    JsonObject values = entry.has("settings") ? entry.getAsJsonObject("settings") : new JsonObject();
                    for (Setting<?> s : m.settings()) {
                        if (!values.has(s.key())) continue;
                        try {
                            s.read(values.get(s.key()));
                        } catch (RuntimeException e) {
                            log.warn(m.id(), "Invalid value for '" + s.key() + "', using default");
                        }
                    }
                } catch (RuntimeException e) {
                    log.error(m.id(), "Invalid module data, using defaults", e);
                }
            }
            m.enabled = enabled;
            sync(m);
        }
    }

    private void sync(Module m) {
        if (m.enabled && !m.running && !m.broken) {
            m.running = guard(m, "enable", m::onEnable);
            if (!m.running) guard(m, "disable", m::onDisable); // release partial resources
        } else if (!m.enabled) {
            if (m.running) {
                m.running = false;
                guard(m, "disable", m::onDisable);
            }
            m.broken = false; // switching off allows a retry
        }
    }

    private interface Hook { void run() throws Exception; }

    private boolean guard(Module m, String phase, Hook hook) {
        try {
            hook.run();
            return true;
        } catch (Exception | LinkageError e) {
            m.broken = true;
            log.error(m.id(), "Module failed during " + phase, e);
            return false;
        }
    }
}
