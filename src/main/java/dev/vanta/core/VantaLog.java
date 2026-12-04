package dev.vanta.core;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Appends timestamped lines to logs/. Logging failures never crash the game. */
public final class VantaLog {
    private final Path dir;

    public VantaLog(Path root) { this.dir = root.resolve("logs"); }

    public void info(String source, String message) { write("INFO", source, message, null); }
    public void warn(String source, String message) { write("WARN", source, message, null); }
    public void error(String source, String message, Throwable t) { write("ERROR", source, message, t); }

    private synchronized void write(String level, String source, String message, Throwable t) {
        StringBuilder line = new StringBuilder()
            .append(LocalDateTime.now()).append(' ').append(level)
            .append(" [").append(source).append("] ").append(message).append('\n');
        if (t != null) {
            StringWriter trace = new StringWriter();
            t.printStackTrace(new PrintWriter(trace));
            line.append(trace);
        }
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("vanta-" + LocalDate.now() + ".log"), line,
                StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("VANTA log failure: " + e + " | " + line);
        }
    }
}
