package dev.vanta.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

/**
 * Versioned JSON files with atomic replacement, rotating backups and recovery.
 * File format: {"formatVersion": n, "data": {...}}
 */
public final class JsonStore {
    public static final int FORMAT_VERSION = 1;
    private static final int KEEP_BACKUPS = 10;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public enum Status { OK, CREATED, RECOVERED, RESET, NEWER_VERSION }
    public record Loaded(JsonObject data, Status status) {}

    private final Path root;
    private final VantaLog log;
    /** Files we must not overwrite (written by a newer client). */
    private final Set<Path> locked = new HashSet<>();
    /** Step n upgrades data from format n to n+1. Empty while FORMAT_VERSION is 1. */
    private final Map<Integer, java.util.function.UnaryOperator<JsonObject>> migrations = new HashMap<>();
    private long sequence;

    public JsonStore(Path root, VantaLog log) {
        this.root = root;
        this.log = log;
    }

    public synchronized Loaded load(Path file, JsonObject defaults) throws IOException {
        if (!Files.exists(file)) {
            // A missing file with backups means it was lost, not that this is a first run.
            JsonObject restored = newestValidBackup(file);
            if (restored != null) {
                save(file, restored);
                log.warn("storage", "Restored missing file from backup: " + file.getFileName());
                return new Loaded(restored, Status.RECOVERED);
            }
            save(file, defaults);
            return new Loaded(defaults.deepCopy(), Status.CREATED);
        }
        // An I/O error here propagates: an unreadable file must never be replaced by defaults.
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        try {
            JsonObject envelope = parse(text);
            int version = envelope.get("formatVersion").getAsInt();
            if (version > FORMAT_VERSION) {
                locked.add(file);
                log.warn("storage", file.getFileName() + " comes from a newer version; left untouched");
                return new Loaded(defaults.deepCopy(), Status.NEWER_VERSION);
            }
            JsonObject data = envelope.getAsJsonObject("data");
            for (int v = version; v < FORMAT_VERSION; v++) {
                data = Objects.requireNonNull(migrations.get(v), "No migration from " + v).apply(data);
            }
            return new Loaded(data, Status.OK);
        } catch (RuntimeException broken) {
            Path quarantine = root.resolve("backups").resolve("corrupt")
                .resolve(flatName(file) + "." + System.currentTimeMillis() + "." + (sequence++));
            Files.createDirectories(quarantine.getParent());
            Files.copy(file, quarantine);
            log.error("storage", "Corrupted " + file.getFileName() + ", copy kept at " + quarantine, broken);
            JsonObject restored = newestValidBackup(file);
            writeAtomically(file, render(restored != null ? restored : defaults));
            return new Loaded(restored != null ? restored : defaults.deepCopy(),
                restored != null ? Status.RECOVERED : Status.RESET);
        }
    }

    public synchronized void save(Path file, JsonObject data) throws IOException {
        if (locked.contains(file)) {
            throw new IOException("Refusing to overwrite newer-version file " + file.getFileName());
        }
        String text = render(data);
        if (Files.exists(file)) {
            String old = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            if (old.equals(text)) return;
            if (isValid(old)) backup(file);
        }
        writeAtomically(file, text);
    }

    /** Copies the file aside, then deletes it. Used for profile deletion. */
    public synchronized void retire(Path file) throws IOException {
        Path target = root.resolve("backups").resolve("deleted")
            .resolve(flatName(file) + "." + System.currentTimeMillis() + "." + (sequence++));
        Files.createDirectories(target.getParent());
        Files.copy(file, target);
        for (Path old : backupsOf(file)) {
            Files.move(old, target.resolveSibling(old.getFileName()), StandardCopyOption.REPLACE_EXISTING);
        }
        Files.delete(file);
    }

    static String render(JsonObject data) {
        JsonObject envelope = new JsonObject();
        envelope.addProperty("formatVersion", FORMAT_VERSION);
        envelope.add("data", data);
        return GSON.toJson(envelope);
    }

    static JsonObject parse(String text) {
        JsonElement element = JsonParser.parseString(text);
        JsonObject envelope = element.getAsJsonObject();
        if (!envelope.has("formatVersion") || !envelope.has("data") || !envelope.get("data").isJsonObject()
            || envelope.get("formatVersion").getAsInt() < 1) {
            throw new IllegalStateException("Not a VANTA data file");
        }
        return envelope;
    }

    private static boolean isValid(String text) {
        try { parse(text); return true; } catch (RuntimeException e) { return false; }
    }

    private void writeAtomically(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buffer = ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8));
            while (buffer.hasRemaining()) channel.write(buffer);
            channel.force(true);
        }
        try {
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private String flatName(Path file) {
        return root.relativize(file).toString().replace('\\', '/').replace("/", "__");
    }

    private void backup(Path file) throws IOException {
        Path dir = root.resolve("backups");
        Files.createDirectories(dir);
        String name = String.format("%s.%013d-%06d.bak", flatName(file), System.currentTimeMillis(), sequence++);
        Files.copy(file, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
        List<Path> all = backupsOf(file);
        for (int i = KEEP_BACKUPS; i < all.size(); i++) Files.delete(all.get(i));
    }

    /** Newest first. */
    private List<Path> backupsOf(Path file) throws IOException {
        Path dir = root.resolve("backups");
        if (!Files.isDirectory(dir)) return List.of();
        String prefix = flatName(file) + ".";
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> p.getFileName().toString().startsWith(prefix)
                    && p.getFileName().toString().endsWith(".bak"))
                .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed())
                .toList();
        }
    }

    private JsonObject newestValidBackup(Path file) throws IOException {
        for (Path candidate : backupsOf(file)) {
            try {
                JsonObject envelope = parse(new String(Files.readAllBytes(candidate), StandardCharsets.UTF_8));
                if (envelope.get("formatVersion").getAsInt() == FORMAT_VERSION) {
                    return envelope.getAsJsonObject("data");
                }
            } catch (RuntimeException ignored) {
                // try the next, older backup
            }
        }
        return null;
    }
}
