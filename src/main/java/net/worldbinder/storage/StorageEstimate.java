package net.worldbinder.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.worldbinder.WorldBinder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Remaining time of a save from what is left to do instead of from fixed percentages. Every part of the work has an
 * amount and a speed. Speeds come from earlier saves on this computer, are corrected by the parts already finished in
 * this save, and by the measured progress of the running part.
 */
public final class StorageEstimate {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    /** Shorter parts say more about timer noise than about speed. */
    private static final double MIN_MEASURED_MILLIS = 40;

    /** Amount of work, share already done and time spent on it. Parts may alternate, one dimension after the other. */
    private static final class Part { double units, fraction, millis; }

    private final Map<StorageWork, Part> parts = new EnumMap<>(StorageWork.class);
    private final Map<StorageWork, Double> speeds = new EnumMap<>(StorageWork.class);
    private StorageWork current;
    private long since;

    StorageEstimate(Map<StorageWork, Double> learned) {
        for (StorageWork work : StorageWork.values()) {
            Double known = learned.get(work);
            speeds.put(work, known != null && Double.isFinite(known) && known > 0 ? known : work.defaultMillis);
        }
    }

    synchronized void plan(Map<StorageWork, Double> units) {
        parts.entrySet().removeIf(entry -> entry.getValue().millis == 0 && !units.containsKey(entry.getKey()));
        units.forEach((work, amount) -> { if (amount != null && amount > 0) parts.computeIfAbsent(work, k -> new Part()).units = amount; });
    }

    synchronized boolean planned() { return !parts.isEmpty(); }

    synchronized void work(StorageWork work, double done, long now) {
        spend(now);
        if (current != work) { leave(); current = work; }
        Part part = parts.get(work);
        if (part != null) part.fraction = Math.max(part.fraction, Math.min(1, Math.max(0, done)));
    }

    private void spend(long now) {
        Part part = current == null ? null : parts.get(current);
        if (part != null) part.millis += Math.max(0, now - since) / 1_000_000.0;
        since = now;
    }

    /** A part without progress of its own is finished as soon as the next one starts. */
    private void leave() {
        Part part = current == null ? null : parts.get(current);
        if (part != null && part.fraction == 0) part.fraction = 1;
    }

    private double expected(StorageWork work, Part part) { return part.units * speeds.get(work); }

    /** How much slower (above 1) or faster this save runs than the known speeds. */
    private double correction() {
        double actual = 0, predicted = 0;
        for (var entry : parts.entrySet()) if (entry.getValue().fraction > 0) {
            actual += entry.getValue().millis; predicted += expected(entry.getKey(), entry.getValue()) * entry.getValue().fraction;
        }
        return predicted <= 0 || actual < MIN_MEASURED_MILLIS ? 1 : Math.max(0.05, Math.min(20, actual / predicted));
    }

    synchronized double remainingMillis(long now) {
        spend(now);
        double correction = correction(), remaining = 0;
        for (var entry : parts.entrySet()) {
            Part part = entry.getValue();
            double expected = expected(entry.getKey(), part) * correction;
            if (part.fraction == 0) { remaining += entry.getKey() == current ? Math.max(expected - part.millis, expected * 0.05) : expected; continue; }
            // Known speed first, this part's own speed as soon as it says something.
            double trust = part.millis < MIN_MEASURED_MILLIS ? 0 : Math.min(1, part.fraction * 3);
            remaining += (expected * (1 - trust) + part.millis / part.fraction * trust) * (1 - part.fraction);
        }
        return remaining;
    }

    /** New speeds after a completed save, blended with the known ones. */
    synchronized Map<StorageWork, Double> learned(long now) {
        spend(now); leave(); current = null;
        Map<StorageWork, Double> result = new EnumMap<>(speeds);
        parts.forEach((work, part) -> {
            if (part.fraction < 0.5) return;
            // Small jobs mostly measure fixed costs, so they change the stored speed only a little.
            double seen = Math.max(1e-6, part.millis / part.fraction / part.units), weight = 0.9 * part.units / (part.units + 200);
            result.merge(work, seen, (old, measured) -> old * (1 - weight) + measured * weight);
        });
        return result;
    }

    // Speeds survive a restart. Losing the file only makes the first estimate less exact.

    static Map<StorageWork, Double> read(Path file) {
        Map<StorageWork, Double> result = new EnumMap<>(StorageWork.class);
        if (file == null || !Files.isRegularFile(file)) return result;
        try {
            Map<?, ?> stored = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Map.class);
            if (stored != null) for (StorageWork work : StorageWork.values()) if (stored.get(work.name()) instanceof Number value) result.put(work, value.doubleValue());
        } catch (IOException | RuntimeException unreadable) { WorldBinder.LOGGER.debug("Ignoring unreadable export speeds", unreadable); }
        return result;
    }

    static void write(Path file, Map<StorageWork, Double> speeds) {
        if (file == null) return;
        Map<String, Double> values = new TreeMap<>();
        speeds.forEach((work, millis) -> values.put(work.name(), millis));
        try { Files.createDirectories(file.getParent()); Files.writeString(file, GSON.toJson(values), StandardCharsets.UTF_8); }
        catch (IOException unwritable) { WorldBinder.LOGGER.debug("Export speeds were not stored", unwritable); }
    }
}
