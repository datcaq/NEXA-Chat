package com.nexa.chat.feature.translation;

import java.util.*;
import java.util.function.*;

/** One immutable admission, one foreground renderer. All callbacks run on its owner thread. */
public final class TranslationSession implements AutoCloseable {
    public enum Direction { EN_TO_VI, VI_TO_EN }
    public interface Engine extends AutoCloseable {
        // Read the original only after the local model is ready and the scope is rechecked.
        void translate(Direction direction, Supplier<String> source, Consumer<String> complete);
        @Override void close();
    }

    private static final class Entry {
        final Direction direction;
        String original, result;
        Entry(Direction direction, String body) {
            this.direction = direction;
            original = body;
        }
        void clear() { original = result = null; }
    }

    private final Engine engine;
    private final BooleanSupplier current;
    private final Predicate<UUID> visible;
    private final LinkedHashMap<UUID,Entry> cache = new LinkedHashMap<>();
    private boolean closed;

    public TranslationSession(Engine engine, BooleanSupplier current, Predicate<UUID> visible) {
        this.engine = Objects.requireNonNull(engine);
        this.current = Objects.requireNonNull(current);
        this.visible = Objects.requireNonNull(visible);
    }

    private boolean permitted(UUID id) {
        if (!closed && !current.getAsBoolean()) close();
        if (closed) return false;
        if (visible.test(id)) return !closed;
        remove(id);
        return false;
    }

    public void request(UUID id, String body, Direction direction, Consumer<Boolean> done) {
        if (id == null || body == null || body.trim().isEmpty() || direction == null || !permitted(id)) return;
        Entry old = cache.get(id);
        if (old != null && old.direction == direction && body.equals(old.original)) {
            if (old.result != null) done.accept(true);
            return;
        }
        remove(id);
        if (cache.size() >= 32) remove(cache.keySet().iterator().next());
        Entry entry = new Entry(direction,body);
        cache.put(id,entry);
        Supplier<String> source = () -> permitted(id) && cache.get(id) == entry ? entry.original : null;
        Consumer<String> complete = result -> {
            if (closed || cache.get(id) != entry || entry.result != null || !permitted(id)) return;
            boolean success = result != null && !result.trim().isEmpty();
            if (success) entry.result = result;
            else remove(id);
            done.accept(success);
        };
        try { engine.translate(direction,source,complete); }
        catch (RuntimeException unavailable) { complete.accept(null); }
    }

    public String result(UUID id, String original) {
        if (!permitted(id)) return null;
        Entry entry = cache.get(id);
        if (entry == null) return null;
        if (!entry.original.equals(original)) { remove(id); return null; }
        return entry.result;
    }

    public void remove(UUID id) {
        Entry entry = cache.remove(id);
        if (entry != null) entry.clear();
    }

    public void clear() {
        for (Entry entry : cache.values()) entry.clear();
        cache.clear();
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        clear();
        engine.close();
    }
}
