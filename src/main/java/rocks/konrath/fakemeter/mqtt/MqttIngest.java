package rocks.konrath.fakemeter.mqtt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import rocks.konrath.fakemeter.config.FakeMeterConfig;
import rocks.konrath.fakemeter.model.MeterState;
import rocks.konrath.fakemeter.model.Quantity;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.MqttTopic;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Subscribes to all configured topics and feeds received values into {@link MeterState}.
 */
@ApplicationScoped
public class MqttIngest implements MqttCallbackExtended {

    private static final Logger LOG = Logger.getLogger(MqttIngest.class);

    @Inject
    FakeMeterConfig config;

    @Inject
    MeterState state;

    @Inject
    ObjectMapper mapper;

    /** topic filter -> bindings */
    private final Map<String, List<ValueBinding>> bindings = new LinkedHashMap<>();
    private final AtomicLong messages = new AtomicLong();
    private final AtomicLong unparsable = new AtomicLong();
    private final Set<Quantity> warnedMissing = EnumSet.noneOf(Quantity.class);

    private volatile MqttClient client;
    private volatile boolean running;
    private Thread connectThread;

    void onStart(@Observes StartupEvent event) {
        buildBindings();
        if (!config.mqtt().enabled()) {
            LOG.warn("MQTT is disabled (fakemeter.mqtt.enabled=false)");
            return;
        }
        running = true;
        connectThread = Thread.ofVirtual().name("mqtt-connect").start(this::connectLoop);
    }

    void onStop(@Observes ShutdownEvent event) {
        running = false;
        if (connectThread != null) {
            connectThread.interrupt();
        }
        MqttClient c = client;
        if (c != null) {
            try {
                if (c.isConnected()) {
                    c.disconnect(1000);
                }
                c.close(true);
            } catch (MqttException e) {
                LOG.debugf("Error closing MQTT client: %s", e.getMessage());
            }
        }
    }

    void buildBindings() {
        bindings.clear();
        Set<Quantity> configured = EnumSet.noneOf(Quantity.class);
        List<String> errors = new ArrayList<>();
        config.values().forEach((key, source) -> {
            var quantity = Quantity.byKey(key);
            if (quantity.isEmpty()) {
                errors.add("Unknown value 'fakemeter.values." + key + "'. Valid keys: " + Quantity.allKeys());
                return;
            }
            try {
                ValueBinding binding = ValueBinding.of(quantity.get(), source);
                bindings.computeIfAbsent(binding.topic(), t -> new ArrayList<>()).add(binding);
                configured.add(quantity.get());
            } catch (IllegalArgumentException e) {
                errors.add(e.getMessage());
            }
        });
        boolean hasTotal = configured.contains(Quantity.POWER_TOTAL);
        boolean hasAllPhases = configured.containsAll(EnumSet.of(Quantity.POWER_L1, Quantity.POWER_L2, Quantity.POWER_L3));
        if (!hasTotal && !hasAllPhases) {
            errors.add("Active power source missing: configure 'fakemeter.values.power-total' "
                    + "or all of 'power-l1', 'power-l2', 'power-l3'");
        }
        if (!errors.isEmpty()) {
            throw new IllegalStateException("Invalid fakemeter configuration:\n  - " + String.join("\n  - ", errors));
        }
        bindings.forEach((topic, list) -> list.forEach(b -> LOG.infof("Mapping %-18s <- %s%s (scale=%s, offset=%s%s)",
                b.quantity().key(), topic, b.path() != null ? " @ " + b.path() : "",
                b.scale(), b.offset(), b.invert() ? ", inverted" : "")));
        if (!configured.contains(Quantity.IMPORT_ENERGY) || !configured.contains(Quantity.EXPORT_ENERGY)) {
            LOG.warn("import-energy and/or export-energy not configured - the inverter will see 0 kWh");
        }
    }

    private void connectLoop() {
        var mqtt = config.mqtt();
        while (running) {
            try {
                MqttClient c = new MqttClient(mqtt.brokerUrl(), mqtt.clientId(), new MemoryPersistence());
                c.setCallback(this);
                MqttConnectOptions options = new MqttConnectOptions();
                options.setAutomaticReconnect(true);
                options.setCleanSession(true);
                options.setConnectionTimeout(10);
                options.setKeepAliveInterval(30);
                options.setMaxReconnectDelay(30_000);
                mqtt.username().ifPresent(options::setUserName);
                mqtt.password().ifPresent(p -> options.setPassword(p.toCharArray()));
                LOG.infof("Connecting to MQTT broker %s as '%s'", mqtt.brokerUrl(), mqtt.clientId());
                c.connect(options);
                client = c;
                subscribeAll(c);
                return; // automatic reconnect takes over from here
            } catch (MqttException e) {
                LOG.warnf("MQTT connection to %s failed: %s - retrying in 5s", mqtt.brokerUrl(), e.getMessage());
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    @Override
    public void connectComplete(boolean reconnect, String serverURI) {
        LOG.infof("MQTT %s to %s", reconnect ? "reconnected" : "connected", serverURI);
        MqttClient c = client;
        // the initial subscription is done in connectLoop(); clean sessions lose them on reconnect
        if (reconnect && c != null) {
            // do not block the Paho callback thread
            Thread.ofVirtual().name("mqtt-resubscribe").start(() -> subscribeAll(c));
        }
    }

    private void subscribeAll(MqttClient c) {
        for (String topic : bindings.keySet()) {
            try {
                c.subscribe(topic, config.mqtt().qos());
                LOG.debugf("Subscribed to %s", topic);
            } catch (MqttException e) {
                LOG.errorf("Subscribing to %s failed: %s", topic, e.getMessage());
            }
        }
    }

    @Override
    public void connectionLost(Throwable cause) {
        LOG.warnf("MQTT connection lost: %s", cause == null ? "unknown" : cause.getMessage());
    }

    @Override
    public void messageArrived(String topic, MqttMessage message) {
        try {
            handle(topic, message.getPayload());
        } catch (RuntimeException e) {
            LOG.errorf(e, "Error processing message on %s", topic);
        }
    }

    @Override
    public void deliveryComplete(IMqttDeliveryToken token) {
        // we never publish
    }

    /** Processes one message; public for tests and for the REST simulation endpoint. */
    public void handle(String topic, byte[] payload) {
        messages.incrementAndGet();
        JsonNode json = null;
        boolean jsonParsed = false;
        for (var entry : bindings.entrySet()) {
            if (!matches(entry.getKey(), topic)) {
                continue;
            }
            for (ValueBinding binding : entry.getValue()) {
                if (binding.path() != null && !jsonParsed) {
                    json = ValueBinding.tryParseJson(mapper, payload);
                    jsonParsed = true;
                }
                OptionalDouble value = binding.extract(payload, json);
                if (value.isPresent()) {
                    state.update(binding.quantity(), value.getAsDouble());
                    LOG.tracef("%s = %f", binding.quantity().key(), value.getAsDouble());
                } else {
                    unparsable.incrementAndGet();
                    warnOnce(binding, topic, payload);
                }
            }
        }
    }

    private void warnOnce(ValueBinding binding, String topic, byte[] payload) {
        synchronized (warnedMissing) {
            if (warnedMissing.add(binding.quantity())) {
                String p = new String(payload, java.nio.charset.StandardCharsets.UTF_8);
                LOG.warnf("Could not read %s from topic %s%s, payload: %s (further warnings suppressed)",
                        binding.quantity().key(), topic,
                        binding.path() != null ? " with path " + binding.path() : "",
                        p.length() > 300 ? p.substring(0, 300) + "..." : p);
            }
        }
    }

    private static boolean matches(String filter, String topic) {
        if (filter.equals(topic)) {
            return true;
        }
        if (filter.indexOf('+') < 0 && filter.indexOf('#') < 0) {
            return false;
        }
        return MqttTopic.isMatched(filter, topic);
    }

    public boolean isConnected() {
        MqttClient c = client;
        return c != null && c.isConnected();
    }

    public boolean isEnabled() {
        return config.mqtt().enabled();
    }

    public long messageCount() {
        return messages.get();
    }

    public long unparsableCount() {
        return unparsable.get();
    }
}
