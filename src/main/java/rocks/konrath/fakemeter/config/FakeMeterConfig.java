package rocks.konrath.fakemeter.config;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/**
 * Typed view of all {@code fakemeter.*} settings. Defaults mirror src/main/resources/application.yaml.
 */
@ConfigMapping(prefix = "fakemeter")
public interface FakeMeterConfig {

    Mqtt mqtt();

    Modbus modbus();

    Meter meter();

    /** Value sources, keyed by quantity key (e.g. {@code power-total}). */
    Map<String, ValueSource> values();

    interface Mqtt {
        @WithDefault("true")
        boolean enabled();

        @WithDefault("tcp://localhost:1883")
        String brokerUrl();

        @WithDefault("solaredge-fakemeter")
        String clientId();

        Optional<String> username();

        Optional<String> password();

        @WithDefault("0")
        int qos();
    }

    interface Modbus {
        @WithDefault("true")
        boolean enabled();

        @WithDefault("/dev/ttyUSB0")
        String port();

        @WithDefault("9600")
        int baudRate();

        @WithDefault("8")
        int dataBits();

        @WithDefault("1")
        int stopBits();

        @WithDefault("none")
        Parity parity();

        @WithDefault("2")
        int unitId();

        @WithDefault("50ms")
        Duration frameGap();

        @WithDefault("false")
        boolean rs485Mode();

        @WithDefault("false")
        boolean logFrames();
    }

    interface Meter {
        @WithDefault("218170710")
        long serialNumber();

        @WithDefault("202")
        int modelCode();

        @WithDefault("31")
        int firmwareVersion();

        @WithDefault("100")
        int ctCurrent();

        @WithDefault("230")
        double nominalVoltage();

        @WithDefault("50")
        double nominalFrequency();

        @WithDefault("15s")
        Duration staleTimeout();

        @WithDefault("silent")
        StaleBehavior staleBehavior();

        @WithDefault("low-word-first")
        WordOrder wordOrder();
    }

    interface ValueSource {
        String topic();

        Optional<String> jsonPath();

        @WithDefault("1")
        double scale();

        @WithDefault("0")
        double offset();

        @WithDefault("false")
        boolean invert();
    }

    enum Parity {
        NONE, EVEN, ODD
    }

    enum StaleBehavior {
        /** Stop answering the inverter (fail-safe). */
        SILENT,
        /** Keep serving the last known values. */
        SERVE_LAST
    }

    enum WordOrder {
        LOW_WORD_FIRST, HIGH_WORD_FIRST
    }
}
