package dev.vanta.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import java.util.List;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/** A typed, validated, persistent value. */
public final class Setting<T> {
    private final String key;
    private final T fallback;
    private final Function<JsonElement, T> reader;
    private final Function<T, JsonElement> writer;
    private final UnaryOperator<T> validator;
    private T value;
    private Runnable listener = () -> {};

    private Setting(String key, T fallback, Function<JsonElement, T> reader,
                    Function<T, JsonElement> writer, UnaryOperator<T> validator) {
        this.key = key;
        this.fallback = fallback;
        this.value = fallback;
        this.reader = reader;
        this.writer = writer;
        this.validator = validator;
    }

    public static Setting<Boolean> bool(String key, boolean fallback) {
        return new Setting<>(key, fallback, e -> {
            if (!e.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException("not a boolean");
            return e.getAsBoolean();
        }, JsonPrimitive::new, v -> v);
    }

    public static Setting<Double> number(String key, double fallback, double min, double max) {
        return new Setting<>(key, fallback, JsonElement::getAsDouble, JsonPrimitive::new, v -> {
            if (!Double.isFinite(v)) throw new IllegalArgumentException("not finite");
            return Math.max(min, Math.min(max, v));
        });
    }

    public static Setting<String> text(String key, String fallback) {
        return new Setting<>(key, fallback, JsonElement::getAsString, JsonPrimitive::new, v -> v);
    }

    public static Setting<String> choice(String key, String fallback, List<String> options) {
        return new Setting<>(key, fallback, JsonElement::getAsString, JsonPrimitive::new, v -> {
            if (!options.contains(v)) throw new IllegalArgumentException("unknown option " + v);
            return v;
        });
    }

    /** ARGB color. */
    public static Setting<Integer> color(String key, int fallback) {
        return new Setting<>(key, fallback, JsonElement::getAsInt, JsonPrimitive::new, v -> v);
    }

    public String key() { return key; }
    public T get() { return value; }

    public void set(T next) {
        T checked = validator.apply(next);
        if (!checked.equals(value)) {
            value = checked;
            listener.run();
        }
    }

    void reset() { value = fallback; }
    void read(JsonElement json) { value = validator.apply(reader.apply(json)); }
    JsonElement write() { return writer.apply(value); }
    void onChange(Runnable r) { listener = r; }
}
