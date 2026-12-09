package rocks.konrath.fakemeter.model;

import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MeterValuesTest {

    @Test
    void derivesTotalFromPhases() {
        Map<Quantity, Double> raw = new EnumMap<>(Quantity.class);
        raw.put(Quantity.POWER_L1, 100.0);
        raw.put(Quantity.POWER_L2, -300.0);
        raw.put(Quantity.POWER_L3, 50.0);
        MeterValues v = MeterValues.compute(raw, 230, 50);
        assertEquals(-150.0, v.powerTotal, 1e-9);
        assertEquals(300.0 / 230, v.current[1], 1e-9);
    }

    @Test
    void distributesMissingPhases() {
        Map<Quantity, Double> raw = new EnumMap<>(Quantity.class);
        raw.put(Quantity.POWER_TOTAL, 1000.0);
        raw.put(Quantity.POWER_L1, 400.0);
        MeterValues v = MeterValues.compute(raw, 230, 50);
        assertEquals(400.0, v.power[0], 1e-9);
        assertEquals(300.0, v.power[1], 1e-9);
        assertEquals(300.0, v.power[2], 1e-9);
    }

    @Test
    void derivesLineToLineVoltageAndEnergies() {
        Map<Quantity, Double> raw = new EnumMap<>(Quantity.class);
        raw.put(Quantity.POWER_TOTAL, 0.0);
        raw.put(Quantity.IMPORT_ENERGY, 300.0);
        raw.put(Quantity.EXPORT_ENERGY, 900.0);
        MeterValues v = MeterValues.compute(raw, 230, 50);
        assertEquals(230 * Math.sqrt(3), v.voltageLl[0], 1e-9);
        assertEquals(-600.0, v.netEnergy, 1e-9);
        assertEquals(100.0, v.importEnergyPhase[2], 1e-9);
        assertEquals(1.0, v.powerFactor, 1e-9);
    }

    @Test
    void usesMeasuredCurrentForApparentPower() {
        Map<Quantity, Double> raw = new EnumMap<>(Quantity.class);
        raw.put(Quantity.POWER_L1, 2000.0);
        raw.put(Quantity.POWER_L2, 0.0);
        raw.put(Quantity.POWER_L3, 0.0);
        raw.put(Quantity.VOLTAGE_L1, 230.0);
        raw.put(Quantity.CURRENT_L1, 10.0);
        MeterValues v = MeterValues.compute(raw, 230, 50);
        assertEquals(2300.0, v.apparentPowerPhase[0], 1e-9);
        assertEquals(2000.0 / 2300.0, v.powerFactorPhase[0], 1e-9);
    }
}
