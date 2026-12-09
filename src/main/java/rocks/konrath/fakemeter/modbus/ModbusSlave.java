package rocks.konrath.fakemeter.modbus;

import rocks.konrath.fakemeter.config.FakeMeterConfig;
import rocks.konrath.fakemeter.config.FakeMeterConfig.StaleBehavior;
import rocks.konrath.fakemeter.model.MeterState;
import rocks.konrath.fakemeter.model.MeterValues;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Protocol logic of the emulated meter: turns a request frame into a response frame.
 * Independent of the serial transport, so it can be unit tested.
 */
@ApplicationScoped
public class ModbusSlave {

    private static final Logger LOG = Logger.getLogger(ModbusSlave.class);

    static final int ILLEGAL_FUNCTION = 0x01;
    static final int ILLEGAL_DATA_ADDRESS = 0x02;
    static final int ILLEGAL_DATA_VALUE = 0x03;

    @Inject
    FakeMeterConfig config;

    @Inject
    MeterState state;

    private RegisterMap registers;
    private final long startNanos = System.nanoTime();

    private final AtomicLong requests = new AtomicLong();
    private final AtomicLong responses = new AtomicLong();
    private final AtomicLong exceptions = new AtomicLong();
    private final AtomicLong suppressed = new AtomicLong();
    private volatile Instant lastRequest;
    private volatile boolean staleLogged;
    private final Set<String> loggedUnmapped = ConcurrentHashMap.newKeySet();

    @PostConstruct
    void init() {
        var meter = config.meter();
        registers = new RegisterMap(new RegisterMap.Settings(meter.serialNumber(), config.modbus().unitId(),
                meter.ctCurrent(), meter.modelCode(), meter.firmwareVersion(), meter.wordOrder()));
    }

    /**
     * Handles a CRC-checked request frame (address + PDU + CRC).
     *
     * @return the complete response frame, or {@code null} if no response must be sent
     */
    public byte[] handle(byte[] frame) {
        int address = frame[0] & 0xFF;
        int unitId = config.modbus().unitId();
        boolean broadcast = address == 0;
        if (address != unitId && !broadcast) {
            return null;
        }
        requests.incrementAndGet();
        lastRequest = Instant.now();
        int fc = frame[1] & 0xFF;

        boolean stale = state.isStale(config.meter().staleTimeout());
        if (stale != staleLogged) {
            staleLogged = stale;
            if (stale) {
                LOG.warnf("No fresh power values from MQTT for more than %s - %s",
                        config.meter().staleTimeout(),
                        config.meter().staleBehavior() == StaleBehavior.SILENT
                                ? "not answering the inverter (fail-safe)" : "serving last known values");
            } else {
                LOG.info("Fresh power values available - serving inverter requests");
            }
        }
        if (stale && config.meter().staleBehavior() == StaleBehavior.SILENT) {
            suppressed.incrementAndGet();
            return null;
        }

        byte[] response = switch (fc) {
            case 0x03, 0x04 -> readRegisters(frame, fc);
            case 0x06 -> writeSingle(frame);
            case 0x10 -> writeMultiple(frame);
            default -> exception(unitId, fc, ILLEGAL_FUNCTION);
        };
        if (broadcast) {
            return null;
        }
        responses.incrementAndGet();
        return response;
    }

    private byte[] readRegisters(byte[] frame, int fc) {
        int unitId = frame[0] & 0xFF;
        int start = u16(frame, 2);
        int count = u16(frame, 4);
        if (count < 1 || count > 125) {
            return exception(unitId, fc, ILLEGAL_DATA_VALUE);
        }
        MeterValues values = MeterValues.compute(state.values(),
                config.meter().nominalVoltage(), config.meter().nominalFrequency());
        short[] regs = registers.read(start, count, values, uptimeSeconds());
        if (regs == null) {
            if (loggedUnmapped.add(fc + ":" + start + ":" + count)) {
                LOG.infof("Inverter read unmapped registers FC%d %d..%d - answering with 'illegal data address'",
                        fc, start, start + count - 1);
            }
            return exception(unitId, fc, ILLEGAL_DATA_ADDRESS);
        }
        byte[] pdu = new byte[3 + count * 2];
        pdu[0] = (byte) unitId;
        pdu[1] = (byte) fc;
        pdu[2] = (byte) (count * 2);
        for (int i = 0; i < count; i++) {
            pdu[3 + 2 * i] = (byte) (regs[i] >>> 8);
            pdu[4 + 2 * i] = (byte) regs[i];
        }
        return Crc16.append(pdu);
    }

    private byte[] writeSingle(byte[] frame) {
        int unitId = frame[0] & 0xFF;
        int address = u16(frame, 2);
        short value = (short) u16(frame, 4);
        if (!registers.write(address, new short[]{value})) {
            return exception(unitId, 0x06, ILLEGAL_DATA_ADDRESS);
        }
        LOG.infof("Inverter wrote register %d = %d", address, value);
        // echo of the request
        byte[] pdu = new byte[6];
        System.arraycopy(frame, 0, pdu, 0, 6);
        return Crc16.append(pdu);
    }

    private byte[] writeMultiple(byte[] frame) {
        int unitId = frame[0] & 0xFF;
        int start = u16(frame, 2);
        int count = u16(frame, 4);
        int byteCount = frame[6] & 0xFF;
        if (count < 1 || count > 123 || byteCount != count * 2) {
            return exception(unitId, 0x10, ILLEGAL_DATA_VALUE);
        }
        short[] values = new short[count];
        for (int i = 0; i < count; i++) {
            values[i] = (short) u16(frame, 7 + 2 * i);
        }
        if (!registers.write(start, values)) {
            return exception(unitId, 0x10, ILLEGAL_DATA_ADDRESS);
        }
        LOG.infof("Inverter wrote %d registers starting at %d", count, start);
        byte[] pdu = new byte[6];
        System.arraycopy(frame, 0, pdu, 0, 6);
        return Crc16.append(pdu);
    }

    private byte[] exception(int unitId, int fc, int code) {
        exceptions.incrementAndGet();
        return Crc16.append(new byte[]{(byte) unitId, (byte) (fc | 0x80), (byte) code});
    }

    private static int u16(byte[] b, int offset) {
        return ((b[offset] & 0xFF) << 8) | (b[offset + 1] & 0xFF);
    }

    long uptimeSeconds() {
        return (System.nanoTime() - startNanos) / 1_000_000_000L;
    }

    /** For diagnostics: current register content without the stale check. */
    public short[] peek(int start, int count) {
        MeterValues values = MeterValues.compute(state.values(),
                config.meter().nominalVoltage(), config.meter().nominalFrequency());
        return registers.read(start, count, values, uptimeSeconds());
    }

    public long requestCount() {
        return requests.get();
    }

    public long responseCount() {
        return responses.get();
    }

    public long exceptionCount() {
        return exceptions.get();
    }

    public long suppressedCount() {
        return suppressed.get();
    }

    public Instant lastRequest() {
        return lastRequest;
    }
}
