package rocks.konrath.fakemeter.modbus;

import rocks.konrath.fakemeter.config.FakeMeterConfig.WordOrder;
import rocks.konrath.fakemeter.model.MeterValues;
import rocks.konrath.fakemeter.model.Quantity;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RegisterMapTest {

    private static float floatAt(short[] regs, int index) {
        // low word first
        int bits = (regs[index] & 0xFFFF) | ((regs[index + 1] & 0xFFFF) << 16);
        return Float.intBitsToFloat(bits);
    }

    private static RegisterMap map() {
        return new RegisterMap(new RegisterMap.Settings(123456789L, 2, 100, 202, 31, WordOrder.LOW_WORD_FIRST));
    }

    private static MeterValues values() {
        Map<Quantity, Double> raw = new EnumMap<>(Quantity.class);
        raw.put(Quantity.POWER_TOTAL, -1500.0);
        raw.put(Quantity.IMPORT_ENERGY, 1234.5);
        raw.put(Quantity.EXPORT_ENERGY, 234.5);
        raw.put(Quantity.VOLTAGE_L1, 231.0);
        raw.put(Quantity.FREQUENCY, 49.98);
        return MeterValues.compute(raw, 230, 50);
    }

    @Test
    void basicBlockLayout() {
        short[] r = map().read(1000, 34, values(), 0);
        assertEquals(1000.0f, floatAt(r, 0));        // net energy
        assertEquals(1234.5f, floatAt(r, 2));        // import
        assertEquals(-1500.0f, floatAt(r, 8));       // total power @1008
        assertEquals(-500.0f, floatAt(r, 10));       // L1 derived
        assertEquals(231.0f, floatAt(r, 18));        // V L1 @1018
        assertEquals(230.0f, floatAt(r, 20));        // V L2 nominal
        assertEquals(49.98f, floatAt(r, 32), 1e-4);  // frequency @1032
    }

    @Test
    void extendedBlockLayout() {
        short[] r = map().read(1100, 82, values(), 0);
        assertEquals(234.5f, floatAt(r, 12));        // export @1112
        assertEquals(-1.0f, floatAt(r, 38), 1e-6);   // PF @1138
        assertEquals(500f / 231f, floatAt(r, 62), 1e-4); // current L1 @1162
    }

    @Test
    void identificationBlock() {
        short[] r = map().read(1700, 8, values(), 42);
        int serial = (r[0] & 0xFFFF) | ((r[1] & 0xFFFF) << 16);
        assertEquals(123456789, serial);
        assertEquals(42, (r[2] & 0xFFFF) | ((r[3] & 0xFFFF) << 16));
        assertEquals(202, r[6]);
        assertEquals(31, r[7]);
    }

    @Test
    void unmappedRangeAndWrites() {
        RegisterMap m = map();
        assertNull(m.read(40000, 2, values(), 0));
        assertNull(m.read(1190, 20, values(), 0));
        assertEquals(false, m.write(1008, new short[]{1}));
        assertEquals(true, m.write(1602, new short[]{250}));
        assertEquals(250, m.read(1602, 1, values(), 0)[0]);
    }
}
