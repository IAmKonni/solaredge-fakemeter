package rocks.konrath.fakemeter.modbus;

import com.fazecast.jSerialComm.SerialPort;
import rocks.konrath.fakemeter.config.FakeMeterConfig;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.util.HexFormat;

/**
 * Serial transport: reads Modbus RTU requests from the RS485 adapter and writes the responses.
 * Re-opens the port automatically if the adapter disappears (e.g. USB re-plug).
 */
@ApplicationScoped
public class ModbusRtuServer {

    private static final Logger LOG = Logger.getLogger(ModbusRtuServer.class);
    private static final HexFormat HEX = HexFormat.ofDelimiter(" ");

    @Inject
    FakeMeterConfig config;

    @Inject
    ModbusSlave slave;

    private volatile boolean running;
    private volatile SerialPort port;
    private Thread worker;

    void onStart(@Observes StartupEvent event) {
        if (!config.modbus().enabled()) {
            LOG.warn("Modbus RTU server is disabled (fakemeter.modbus.enabled=false)");
            return;
        }
        running = true;
        worker = Thread.ofPlatform().name("modbus-rtu").daemon().start(this::run);
    }

    void onStop(@Observes ShutdownEvent event) {
        running = false;
        // note: jSerialComm's own shutdown hook may already have closed the port at this point
        SerialPort p = port;
        if (p != null) {
            p.closePort();
        }
        if (worker != null) {
            worker.interrupt(); // wake up a pending reopen delay
            try {
                worker.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void run() {
        var cfg = config.modbus();
        boolean firstFailure = true;
        while (running) {
            SerialPort p = open();
            if (p == null) {
                if (firstFailure) {
                    LOG.errorf("Cannot open serial port %s - retrying every 5s. Available ports: %s",
                            cfg.port(), availablePorts());
                    firstFailure = false;
                }
                sleep(5000);
                continue;
            }
            firstFailure = true;
            port = p;
            LOG.infof("Listening on %s (%d baud, %d%s%d) as Modbus unit %d", cfg.port(), cfg.baudRate(),
                    cfg.dataBits(), cfg.parity().name().charAt(0), cfg.stopBits(), cfg.unitId());
            try {
                serve(p);
            } catch (RuntimeException e) {
                LOG.errorf(e, "Error on serial port %s", cfg.port());
            } finally {
                p.closePort();
                port = null;
            }
            if (running) {
                LOG.warnf("Serial port %s closed - reopening in 2s", cfg.port());
                sleep(2000);
            }
        }
    }

    private SerialPort open() {
        var cfg = config.modbus();
        try {
            SerialPort p = SerialPort.getCommPort(cfg.port());
            int parity = switch (cfg.parity()) {
                case NONE -> SerialPort.NO_PARITY;
                case EVEN -> SerialPort.EVEN_PARITY;
                case ODD -> SerialPort.ODD_PARITY;
            };
            int stopBits = cfg.stopBits() == 2 ? SerialPort.TWO_STOP_BITS : SerialPort.ONE_STOP_BIT;
            p.setComPortParameters(cfg.baudRate(), cfg.dataBits(), stopBits, parity);
            p.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED);
            int gapMs = (int) Math.max(5, cfg.frameGap().toMillis());
            p.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, gapMs, 0);
            if (cfg.rs485Mode()) {
                p.setRs485ModeParameters(true, true, false, false, 0, 0);
            }
            return p.openPort() ? p : null;
        } catch (RuntimeException e) {
            LOG.debugf(e, "Opening %s failed", cfg.port());
            return null;
        }
    }

    private void serve(SerialPort p) {
        boolean logFrames = config.modbus().logFrames();
        RtuFrameParser parser = new RtuFrameParser();
        byte[] chunk = new byte[256];
        while (running && p.isOpen()) {
            int n = p.readBytes(chunk, chunk.length);
            if (n < 0) {
                return; // device gone
            }
            if (n == 0) {
                // silence on the bus: whatever is left is an incomplete frame or garbage
                if (parser.buffered() > 0) {
                    LOG.debugf("Discarding %d incomplete bytes after bus silence", parser.buffered());
                    parser.clear();
                }
                continue;
            }
            parser.append(chunk, n);
            byte[] request;
            while ((request = parser.nextRequest()) != null) {
                byte[] response = slave.handle(request);
                if (logFrames) {
                    LOG.infof("RX %s", HEX.formatHex(request));
                }
                if (response != null) {
                    int written = p.writeBytes(response, response.length);
                    if (logFrames) {
                        LOG.infof("TX %s", HEX.formatHex(response));
                    }
                    if (written != response.length) {
                        LOG.warnf("Short write on serial port (%d of %d bytes)", written, response.length);
                    }
                }
            }
        }
    }

    private static String availablePorts() {
        StringBuilder sb = new StringBuilder();
        for (SerialPort sp : SerialPort.getCommPorts()) {
            if (!sb.isEmpty()) {
                sb.append(", ");
            }
            sb.append(sp.getSystemPortPath());
        }
        return sb.isEmpty() ? "none" : sb.toString();
    }

    private void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running = false;
        }
    }

    public boolean isEnabled() {
        return config.modbus().enabled();
    }

    public boolean isPortOpen() {
        SerialPort p = port;
        return p != null && p.isOpen();
    }
}
