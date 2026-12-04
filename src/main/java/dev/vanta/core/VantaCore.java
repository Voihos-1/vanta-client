package dev.vanta.core;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.LongSupplier;

/**
 * Owns all persistent state. Call every method from the client thread;
 * autosave disk writes run on one background thread.
 *
 * settings.json holds the selected/default profile and server/world bindings.
 * profiles/&lt;id&gt;.json holds modules, keybinds, hud, theme and gui.
 */
public final class VantaCore implements AutoCloseable {
    static final long DEBOUNCE_MS = 500, MAX_DELAY_MS = 5_000, PERIODIC_MS = 60_000;

    private final Path root;
    private final VantaLog log;
    private final JsonStore store;
    private final LongSupplier clock;
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "vanta-io");
        t.setDaemon(true);
        return t;
    });

    public final ModuleManager modules;
    public final Keybinds keybinds = new Keybinds();
    public final HudLayout hud = new HudLayout();

    private final Map<String, String> profileNames = new TreeMap<>();
    private final Map<String, String> bindings = new TreeMap<>();
    private String selected = "default", fallback = "default", loaded;
    private boolean autoSwitch;
    private JsonObject theme = new JsonObject(), gui = new JsonObject(), settingsRetained = new JsonObject();
    private JsonObject profileRetained = new JsonObject();

    private boolean started, dirty;
    private long firstChange, lastChange, lastSave, retryAt;
    private volatile boolean writeFailed;
    private Future<?> pending;

    public VantaCore(Path root) { this(root, System::currentTimeMillis); }

    VantaCore(Path root, LongSupplier clock) {
        this.root = root.toAbsolutePath();
        this.clock = clock;
        this.log = new VantaLog(this.root);
        this.store = new JsonStore(this.root, log);
        this.modules = new ModuleManager(log);
    }

    // ---------- lifecycle ----------

    /** Register modules first, then call once. */
    public void start() throws IOException {
        if (started) return;
        for (String dir : List.of("profiles", "backups", "logs", "cache")) Files.createDirectories(root.resolve(dir));
        JsonObject s = store.load(settingsFile(), captureSettings()).data();
        settingsRetained = s.deepCopy();
        selected = string(s, "selectedProfile", "default");
        fallback = string(s, "defaultProfile", "default");
        autoSwitch = s.has("autoSwitch") && s.get("autoSwitch").isJsonPrimitive() && s.get("autoSwitch").getAsBoolean();
        if (s.has("bindings") && s.get("bindings").isJsonObject()) {
            s.getAsJsonObject("bindings").entrySet().forEach(e -> bindings.put(e.getKey(), e.getValue().getAsString()));
        }
        scanProfiles();
        if (!profileNames.containsKey(fallback)) fallback = "default";
        if (!profileNames.containsKey(fallback)) {
            if (profileNames.isEmpty() || !Files.exists(profileFile("default"))) {
                JsonStore.Loaded d = store.load(profileFile("default"), named("Default"));
                profileNames.put("default", string(d.data(), "name", "Default"));
            }
        }
        if (!profileNames.containsKey(selected)) {
            log.warn("profiles", "Selected profile '" + selected + "' is missing, using default");
            selected = fallback;
        }
        modules.initAll();
        load(selected);
        modules.onChange(this::markDirty);
        keybinds.onChange(this::markDirty);
        hud.onChange(this::markDirty);
        lastSave = clock.getAsLong();
        started = true;
    }

    /** Call once per client tick. */
    public void tick() {
        long now = clock.getAsLong();
        if (writeFailed) {
            writeFailed = false;
            retryAt = now + MAX_DELAY_MS; // back off instead of retrying every debounce
            markDirty();
        }
        if (now < retryAt) return;
        if (pending != null && !pending.isDone()) return;
        boolean due = dirty && (now - lastChange >= DEBOUNCE_MS || now - firstChange >= MAX_DELAY_MS);
        if (due || now - lastSave >= PERIODIC_MS) submitSave();
    }

    /** Blocks until current state is on disk. */
    public void flush() throws IOException {
        submitSave();
        try {
            pending.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while saving", e);
        } catch (ExecutionException e) {
            throw new IOException("Save failed", e.getCause());
        }
    }

    @Override
    public void close() throws IOException {
        if (!started) return;
        try {
            flush();
        } finally {
            started = false;
            modules.shutdown(); // after saving: shutdown must not record modules as disabled
            io.shutdown();
        }
    }

    // ---------- gui / theme ----------

    public JsonObject theme() { return theme.deepCopy(); }
    public JsonObject gui() { return gui.deepCopy(); }
    public void setTheme(JsonObject value) { theme = value.deepCopy(); markDirty(); }
    public void setGui(JsonObject value) { gui = value.deepCopy(); markDirty(); }

    // ---------- profiles ----------

    public Map<String, String> profiles() { return Collections.unmodifiableMap(profileNames); }
    public String activeProfile() { return loaded; }
    public String defaultProfile() { return fallback; }

    /** Creates a profile with default (all off) state. Returns its id. */
    public String createProfile(String name) throws IOException {
        return addProfile(named(checkName(name)));
    }

    public String duplicateProfile(String id, String name) throws IOException {
        JsonObject copy = read(id);
        copy.addProperty("name", checkName(name));
        return addProfile(copy);
    }

    public void renameProfile(String id, String name) throws IOException {
        JsonObject data = read(id);
        data.addProperty("name", checkName(name));
        store.save(profileFile(id), data);
        profileNames.put(id, name.trim());
        if (id.equals(loaded)) profileRetained.addProperty("name", name.trim());
    }

    public void deleteProfile(String id) throws IOException {
        require(id);
        if (id.equals(fallback)) throw new IllegalStateException("Choose another default profile first");
        if (id.equals(loaded)) activate(fallback);
        if (id.equals(selected)) selected = fallback;
        flush();
        store.retire(profileFile(id));
        profileNames.remove(id);
        bindings.values().removeIf(id::equals);
        flush();
    }

    /** The user's explicit choice; it is what loads at the next launch. */
    public void switchProfile(String id) throws IOException {
        require(id);
        activate(id);
        selected = id;
        flush();
    }

    public void setDefaultProfile(String id) throws IOException {
        require(id);
        fallback = id;
        flush();
    }

    /** Exports one profile. Server/world bindings are never included. */
    public void exportProfile(String id, Path target) throws IOException {
        JsonObject data = read(id);
        if (Files.exists(target)) throw new FileAlreadyExistsException(target.toString());
        Files.writeString(target, JsonStore.render(data));
    }

    /** Imports as a new profile; never replaces an existing one. */
    public String importProfile(Path source) throws IOException {
        if (Files.size(source) > 2_000_000) throw new IOException("Profile file is too large");
        JsonObject data;
        try {
            JsonObject envelope = JsonStore.parse(Files.readString(source));
            if (envelope.get("formatVersion").getAsInt() > JsonStore.FORMAT_VERSION) {
                throw new IOException("Profile was made by a newer version");
            }
            data = envelope.getAsJsonObject("data");
            checkName(data.get("name").getAsString());
            for (String section : List.of("modules", "keybinds", "hud", "theme", "gui")) {
                if (data.has(section) && !data.get(section).isJsonObject()) {
                    throw new IOException("Invalid section: " + section);
                }
            }
        } catch (RuntimeException e) {
            throw new IOException("Not a valid VANTA profile", e);
        }
        return addProfile(data);
    }

    // ---------- server / world scopes ----------

    public void setAutoSwitch(boolean value) { autoSwitch = value; markDirty(); }

    /** scope is "server:address" or "world:folder". */
    public void bindScope(String scope, String profileId) {
        require(profileId);
        bindings.put(scope, profileId);
        markDirty();
    }

    public void unbindScope(String scope) {
        if (bindings.remove(scope) != null) markDirty();
    }

    /** Temporary override: the user's selected profile is not changed. */
    public void join(String scope) throws IOException {
        String bound = autoSwitch ? bindings.get(scope) : null;
        activate(bound != null && profileNames.containsKey(bound) ? bound : selected);
    }

    public void leave() throws IOException { activate(selected); }

    // ---------- internals ----------

    private void activate(String id) throws IOException {
        if (id.equals(loaded)) return;
        flush();          // save what we are leaving
        load(id);
    }

    private void load(String id) throws IOException {
        JsonStore.Loaded result = store.load(profileFile(id), named(profileNames.getOrDefault(id, id)));
        JsonObject data = result.data();
        profileRetained = data.deepCopy();
        loaded = id;
        modules.apply(object(data, "modules"));
        keybinds.apply(object(data, "keybinds"));
        hud.apply(object(data, "hud"));
        theme = object(data, "theme").deepCopy();
        gui = object(data, "gui").deepCopy();
        dirty = false;
    }

    private void markDirty() {
        long now = clock.getAsLong();
        if (!dirty) firstChange = now;
        lastChange = now;
        dirty = true;
    }

    private void submitSave() {
        // Snapshot on the caller (client) thread; only disk work leaves it.
        JsonObject settings = captureSettings();
        Path profilePath = profileFile(loaded);
        JsonObject profile = profileRetained.deepCopy();
        profile.addProperty("name", profileNames.get(loaded));
        profile.add("modules", modules.capture());
        profile.add("keybinds", keybinds.capture());
        profile.add("hud", hud.capture());
        profile.add("theme", theme.deepCopy());
        profile.add("gui", gui.deepCopy());
        dirty = false;
        lastSave = clock.getAsLong();
        pending = io.submit(() -> {
            IOException failure = null;
            for (var job : List.of(Map.entry(profilePath, profile), Map.entry(settingsFile(), settings))) {
                try {
                    store.save(job.getKey(), job.getValue());
                } catch (IOException e) {
                    log.error("storage", "Could not save " + job.getKey(), e);
                    failure = e;
                }
            }
            if (failure != null) {
                writeFailed = true;
                throw failure;
            }
            return null;
        });
    }

    private JsonObject captureSettings() {
        JsonObject s = settingsRetained.deepCopy();
        s.addProperty("selectedProfile", selected);
        s.addProperty("defaultProfile", fallback);
        s.addProperty("autoSwitch", autoSwitch);
        JsonObject map = new JsonObject();
        bindings.forEach(map::addProperty);
        s.add("bindings", map);
        return s;
    }

    private void scanProfiles() throws IOException {
        Set<String> ids = new TreeSet<>();
        try (var files = Files.list(root.resolve("profiles"))) {
            files.map(p -> p.getFileName().toString()).filter(n -> n.matches("[a-z0-9-]+\\.json"))
                .forEach(n -> ids.add(n.substring(0, n.length() - 5)));
        }
        for (String id : ids) {
            try {
                profileNames.put(id, string(store.load(profileFile(id), named(id)).data(), "name", id));
            } catch (IOException e) {
                log.error("profiles", "Cannot read profile " + id + ", left untouched", e);
            }
        }
    }

    private String addProfile(JsonObject data) throws IOException {
        String base = data.get("name").getAsString().toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        if (base.isEmpty()) base = "profile";
        if (base.length() > 40) base = base.substring(0, 40);
        String id = "p-" + base;
        for (int n = 2; profileNames.containsKey(id) || Files.exists(profileFile(id)); n++) id = "p-" + base + "-" + n;
        store.save(profileFile(id), data);
        profileNames.put(id, data.get("name").getAsString().trim());
        return id;
    }

    private JsonObject read(String id) throws IOException {
        require(id);
        if (id.equals(loaded)) flush();
        return store.load(profileFile(id), named(profileNames.get(id))).data();
    }

    private void require(String id) {
        if (!profileNames.containsKey(id)) throw new IllegalArgumentException("Unknown profile " + id);
    }

    private static String checkName(String name) {
        String trimmed = name.trim();
        if (trimmed.isEmpty() || trimmed.length() > 64) throw new IllegalArgumentException("Invalid profile name");
        return trimmed;
    }

    private static JsonObject named(String name) {
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        return o;
    }

    private static JsonObject object(JsonObject parent, String key) {
        return parent.has(key) && parent.get(key).isJsonObject() ? parent.getAsJsonObject(key) : new JsonObject();
    }

    private static String string(JsonObject parent, String key, String otherwise) {
        return parent.has(key) && parent.get(key).isJsonPrimitive() ? parent.get(key).getAsString() : otherwise;
    }

    private Path settingsFile() { return root.resolve("settings.json"); }
    private Path profileFile(String id) { return root.resolve("profiles").resolve(id + ".json"); }
}
