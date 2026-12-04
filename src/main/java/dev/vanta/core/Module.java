package dev.vanta.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Base class for every module. Subclasses override the hooks. */
public class Module {
    public enum Category { COMBAT, MOVEMENT, VISUALS, DONUTSMP, MISC, NETWORK }

    private final String id;
    private final Category category;
    private final List<Setting<?>> settings = new ArrayList<>();
    boolean enabled;   // the user's saved choice
    boolean running;   // whether onEnable succeeded
    boolean broken;    // a hook threw during this session

    public Module(String id, Category category) {
        this.id = id;
        this.category = category;
    }

    protected final <T> Setting<T> add(Setting<T> setting) {
        settings.add(setting);
        return setting;
    }

    /** For simple modules built without a subclass; call before registering. */
    public final void attach(Setting<?> setting) { settings.add(setting); }

    public final String id() { return id; }
    public final Category category() { return category; }
    public final List<Setting<?>> settings() { return Collections.unmodifiableList(settings); }
    public final boolean isEnabled() { return enabled; }
    public final boolean isRunning() { return running; }
    public final boolean isBroken() { return broken; }

    protected void onInit() throws Exception {}
    protected void onEnable() throws Exception {}
    protected void onDisable() throws Exception {}
    protected void onCleanup() throws Exception {}
}
