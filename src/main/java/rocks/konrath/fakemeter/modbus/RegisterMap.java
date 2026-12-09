package rocks.konrath.fakemeter.modbus;

import rocks.konrath.fakemeter.config.FakeMeterConfig.WordOrder;
import rocks.konrath.fakemeter.model.MeterValues;

/**
 * Register image of the SolarEdge SE-MTR-3Y-400V-A ("SolarEdge" meter protocol, WattNode
 * compatible layout). Addresses are 0-based protocol addresses.
 *
 * <pre>
 *  1000-1033  basic measurements (17 x float32)
 *  1100-1181  extended measurements (41 x float32)
 *  1600-1622  configuration (CT, averaging, ...)
 *  1650-1655  communication configuration
 *  1700-1719  identification (serial, uptime, model, firmware, ...)
 * </pre>
 *
 * Float32 values are IEEE 754, big-endian within each register, low word first by default.
 */
public final class RegisterMap {

    public static final int MEASUREMENT_START = 1000;
    public static final int MEASUREMENT_END = 1199;
    public static final int CONFIG_START = 1600;
    public static final int CONFIG_END = 1799;

    private final WordOrder wordOrder;
    private final short[] config = new short[CONFIG_END - CONFIG_START + 1];

    public record Settings(long serialNumber, int unitId, int ctCurrent, int modelCode, int firmwareVersion,
                           WordOrder wordOrder) {
    }

    public RegisterMap(Settings s) {
        this.wordOrder = s.wordOrder();
        // --- 1600: configuration block
        putInt32(config, CONFIG_START, 1600, 0);          // config passcode
        put16(config, CONFIG_START, 1602, s.ctCurrent()); // CT rated current (all)
        put16(config, CONFIG_START, 1603, s.ctCurrent()); // CT rated current L1
        put16(config, CONFIG_START, 1604, s.ctCurrent()); // CT rated current L2
        put16(config, CONFIG_START, 1605, s.ctCurrent()); // CT rated current L3
        put16(config, CONFIG_START, 1606, 0);             // CT inverted
        put16(config, CONFIG_START, 1607, 1);             // measurement averaging
        put16(config, CONFIG_START, 1608, 0);             // power scale
        put16(config, CONFIG_START, 1609, 15);            // demand period
        put16(config, CONFIG_START, 1610, 1);             // demand subintervals
        put16(config, CONFIG_START, 1611, 10000);         // power/energy adjustment L1
        put16(config, CONFIG_START, 1612, 10000);         // power/energy adjustment L2
        put16(config, CONFIG_START, 1613, 10000);         // power/energy adjustment L3
        put16(config, CONFIG_START, 1614, -1000);         // CT phase angle adjustment L1
        put16(config, CONFIG_START, 1615, -1000);         // CT phase angle adjustment L2
        put16(config, CONFIG_START, 1616, -1000);         // CT phase angle adjustment L3
        put16(config, CONFIG_START, 1617, 1500);          // minimum power reading
        put16(config, CONFIG_START, 1618, 120);           // phase offset
        put16(config, CONFIG_START, 1619, 0);             // reset energy
        put16(config, CONFIG_START, 1620, 0);             // reset demand
        put16(config, CONFIG_START, 1621, 20000);         // current scale
        put16(config, CONFIG_START, 1622, 0);             // I/O pin mode
        // --- 1650: communication configuration
        put16(config, CONFIG_START, 1650, 0);             // apply com config
        put16(config, CONFIG_START, 1651, s.unitId());    // modbus address
        put16(config, CONFIG_START, 1652, 4);             // baud rate code
        put16(config, CONFIG_START, 1653, 0);             // parity mode
        put16(config, CONFIG_START, 1654, 0);             // modbus mode
        put16(config, CONFIG_START, 1655, 5);             // message delay
        // --- 1700: identification
        putInt32(config, CONFIG_START, 1700, (int) s.serialNumber()); // serial number
        // 1702/1703 uptime and 1704/1705 total uptime are filled in dynamically
        put16(config, CONFIG_START, 1706, s.modelCode());
        put16(config, CONFIG_START, 1707, s.firmwareVersion());
    }

    /** Whether the whole range [start, start+count) is served. */
    public static boolean isMapped(int start, int count) {
        int end = start + count - 1;
        return (start >= MEASUREMENT_START && end <= MEASUREMENT_END)
                || (start >= CONFIG_START && end <= CONFIG_END);
    }

    /** Reads {@code count} registers, or returns {@code null} if the range is not mapped. */
    public synchronized short[] read(int start, int count, MeterValues values, long uptimeSeconds) {
        if (!isMapped(start, count)) {
            return null;
        }
        short[] block;
        int base;
        if (start >= CONFIG_START) {
            block = config.clone();
            base = CONFIG_START;
            putInt32(block, base, 1702, (int) uptimeSeconds);
            putInt32(block, base, 1704, (int) uptimeSeconds);
        } else {
            block = measurements(values);
            base = MEASUREMENT_START;
        }
        short[] out = new short[count];
        System.arraycopy(block, start - base, out, 0, count);
        return out;
    }

    /** Writes to the configuration area. Returns {@code false} if the range is not writable. */
    public synchronized boolean write(int start, short[] values) {
        int end = start + values.length - 1;
        if (start < CONFIG_START || end > CONFIG_END) {
            return false;
        }
        System.arraycopy(values, 0, config, start - CONFIG_START, values.length);
        return true;
    }

    short[] measurements(MeterValues v) {
        short[] m = new short[MEASUREMENT_END - MEASUREMENT_START + 1];
        int b = MEASUREMENT_START;
        // --- 1000: basic block
        putFloat(m, b, 1000, v.netEnergy);          // total active energy (net)
        putFloat(m, b, 1002, v.importEnergy);       // imported active energy
        putFloat(m, b, 1004, v.netEnergy);          // total active energy, non-resettable
        putFloat(m, b, 1006, v.importEnergy);       // imported active energy, non-resettable
        putFloat(m, b, 1008, v.powerTotal);         // total active power
        putFloats(m, b, 1010, v.power);             // active power L1..L3
        putFloat(m, b, 1016, v.voltageLnAverage);   // average L-N voltage
        putFloats(m, b, 1018, v.voltage);           // L1-N .. L3-N
        putFloat(m, b, 1024, v.voltageLlAverage);   // average L-L voltage
        putFloats(m, b, 1026, v.voltageLl);         // L1-L2, L2-L3, L3-L1
        putFloat(m, b, 1032, v.frequency);          // frequency
        // --- 1100: extended block
        putFloats(m, b, 1100, v.netEnergyPhase);    // total active energy L1..L3
        putFloats(m, b, 1106, v.importEnergyPhase); // imported energy L1..L3
        putFloat(m, b, 1112, v.exportEnergy);       // exported active energy
        putFloat(m, b, 1114, v.exportEnergy);       // exported active energy, non-resettable
        putFloats(m, b, 1116, v.exportEnergyPhase); // exported energy L1..L3
        putFloat(m, b, 1122, v.reactiveEnergy);
        putFloats(m, b, 1124, v.reactiveEnergyPhase);
        putFloat(m, b, 1130, v.apparentEnergy);
        putFloats(m, b, 1132, v.apparentEnergyPhase);
        putFloat(m, b, 1138, v.powerFactor);
        putFloats(m, b, 1140, v.powerFactorPhase);
        putFloat(m, b, 1146, v.reactivePower);
        putFloats(m, b, 1148, v.reactivePowerPhase);
        putFloat(m, b, 1154, v.apparentPower);
        putFloats(m, b, 1156, v.apparentPowerPhase);
        putFloats(m, b, 1162, v.current);           // current L1..L3
        putFloat(m, b, 1168, v.powerTotal);         // demand
        putFloat(m, b, 1170, v.powerTotal);         // minimum demand
        putFloat(m, b, 1172, v.powerTotal);         // maximum demand
        putFloat(m, b, 1174, v.apparentPower);      // apparent demand
        putFloats(m, b, 1176, v.power);             // demand L1..L3
        return m;
    }

    private void putFloats(short[] regs, int base, int address, double[] values) {
        for (int i = 0; i < values.length; i++) {
            putFloat(regs, base, address + 2 * i, values[i]);
        }
    }

    private void putFloat(short[] regs, int base, int address, double value) {
        float f = Double.isFinite(value) ? (float) value : 0f;
        putInt32(regs, base, address, Float.floatToIntBits(f));
    }

    private void putInt32(short[] regs, int base, int address, int bits) {
        short hi = (short) (bits >>> 16);
        short lo = (short) bits;
        int i = address - base;
        if (wordOrder == WordOrder.LOW_WORD_FIRST) {
            regs[i] = lo;
            regs[i + 1] = hi;
        } else {
            regs[i] = hi;
            regs[i + 1] = lo;
        }
    }

    private static void put16(short[] regs, int base, int address, int value) {
        regs[address - base] = (short) value;
    }
}
