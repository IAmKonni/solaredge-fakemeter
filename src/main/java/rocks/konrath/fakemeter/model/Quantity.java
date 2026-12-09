package rocks.konrath.fakemeter.model;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * All measured quantities that can be fed via MQTT. The configuration key is the lower-case,
 * dash separated enum name, e.g. {@code POWER_TOTAL -> power-total}.
 *
 * <p>Units: power W / var / VA, voltage V, current A, frequency Hz, energy kWh.
 * Active power sign: positive = import from grid, negative = export to grid.
 */
public enum Quantity {
    POWER_TOTAL, POWER_L1, POWER_L2, POWER_L3,
    VOLTAGE_L1, VOLTAGE_L2, VOLTAGE_L3,
    VOLTAGE_L12, VOLTAGE_L23, VOLTAGE_L31,
    CURRENT_L1, CURRENT_L2, CURRENT_L3,
    FREQUENCY,
    IMPORT_ENERGY, EXPORT_ENERGY,
    IMPORT_ENERGY_L1, IMPORT_ENERGY_L2, IMPORT_ENERGY_L3,
    EXPORT_ENERGY_L1, EXPORT_ENERGY_L2, EXPORT_ENERGY_L3,
    POWER_FACTOR, POWER_FACTOR_L1, POWER_FACTOR_L2, POWER_FACTOR_L3,
    REACTIVE_POWER, REACTIVE_POWER_L1, REACTIVE_POWER_L2, REACTIVE_POWER_L3,
    APPARENT_POWER, APPARENT_POWER_L1, APPARENT_POWER_L2, APPARENT_POWER_L3,
    REACTIVE_ENERGY, APPARENT_ENERGY;

    public static final Set<Quantity> ACTIVE_POWER = EnumSet.of(POWER_TOTAL, POWER_L1, POWER_L2, POWER_L3);

    public String key() {
        return name().toLowerCase().replace('_', '-');
    }

    public static Optional<Quantity> byKey(String key) {
        return Arrays.stream(values()).filter(q -> q.key().equals(key)).findFirst();
    }

    public static String allKeys() {
        return Arrays.stream(values()).map(Quantity::key).collect(Collectors.joining(", "));
    }
}
