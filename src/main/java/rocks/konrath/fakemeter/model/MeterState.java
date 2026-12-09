package rocks.konrath.fakemeter.model;

import jakarta.enterprise.context.ApplicationScoped;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread safe store of the latest raw values received via MQTT.
 */
@ApplicationScoped
public class MeterState {

    public record Sample(double value, Instant timestamp) {
    }

    private final Map<Quantity, Sample> samples = new ConcurrentHashMap<>();

    public void update(Quantity quantity, double value) {
        update(quantity, value, Instant.now());
    }

    public void update(Quantity quantity, double value, Instant timestamp) {
        samples.put(quantity, new Sample(value, timestamp));
    }

    public Map<Quantity, Sample> samples() {
        Map<Quantity, Sample> result = new EnumMap<>(Quantity.class);
        result.putAll(samples);
        return result;
    }

    public Map<Quantity, Double> values() {
        Map<Quantity, Double> result = new EnumMap<>(Quantity.class);
        samples.forEach((q, s) -> result.put(q, s.value()));
        return result;
    }

    /** Timestamp of the most recent active power sample. */
    public Optional<Instant> lastPowerUpdate() {
        return Quantity.ACTIVE_POWER.stream()
                .map(samples::get)
                .filter(s -> s != null)
                .map(Sample::timestamp)
                .max(Instant::compareTo);
    }

    public boolean isStale(Duration timeout) {
        return isStale(timeout, Instant.now());
    }

    public boolean isStale(Duration timeout, Instant now) {
        return lastPowerUpdate()
                .map(ts -> Duration.between(ts, now).compareTo(timeout) > 0)
                .orElse(true);
    }

    public void clear() {
        samples.clear();
    }
}
