package rocks.konrath.fakemeter.api;

import rocks.konrath.fakemeter.config.FakeMeterConfig;
import rocks.konrath.fakemeter.model.MeterState;
import rocks.konrath.fakemeter.model.MeterValues;
import rocks.konrath.fakemeter.modbus.ModbusRtuServer;
import rocks.konrath.fakemeter.modbus.ModbusSlave;
import rocks.konrath.fakemeter.mqtt.MqttIngest;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.core.MediaType;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Read-only diagnostics: what was received via MQTT, what is served to the inverter.
 */
@Path("/api")
@Produces(MediaType.APPLICATION_JSON)
public class StatusResource {

    @Inject
    FakeMeterConfig config;

    @Inject
    MeterState state;

    @Inject
    MqttIngest mqtt;

    @Inject
    ModbusSlave slave;

    @Inject
    ModbusRtuServer server;

    public record RawValue(double value, Instant timestamp, double ageSeconds) {
    }

    public record MqttStatus(boolean enabled, boolean connected, long messages, long unparsableValues) {
    }

    public record ModbusStatus(boolean enabled, boolean portOpen, String port, int unitId, long requests,
                               long responses, long exceptions, long suppressedWhileStale, Instant lastRequest) {
    }

    public record Status(boolean fresh, Instant lastPowerUpdate, MqttStatus mqtt, ModbusStatus modbus,
                         Map<String, RawValue> raw, MeterValues served) {
    }

    public record Register(int address, int value, String hex) {
    }

    @GET
    @Path("/status")
    public Status status() {
        Instant now = Instant.now();
        Map<String, RawValue> raw = new LinkedHashMap<>();
        state.samples().forEach((q, s) -> raw.put(q.key(), new RawValue(s.value(), s.timestamp(),
                Duration.between(s.timestamp(), now).toMillis() / 1000.0)));
        var m = config.modbus();
        return new Status(
                !state.isStale(config.meter().staleTimeout()),
                state.lastPowerUpdate().orElse(null),
                new MqttStatus(mqtt.isEnabled(), mqtt.isConnected(), mqtt.messageCount(), mqtt.unparsableCount()),
                new ModbusStatus(server.isEnabled(), server.isPortOpen(), m.port(), m.unitId(),
                        slave.requestCount(), slave.responseCount(), slave.exceptionCount(),
                        slave.suppressedCount(), slave.lastRequest()),
                raw,
                MeterValues.compute(state.values(), config.meter().nominalVoltage(),
                        config.meter().nominalFrequency()));
    }

    /** Raw register dump as the inverter would read it, e.g. /api/registers?start=1000&count=34 */
    @GET
    @Path("/registers")
    public List<Register> registers(@QueryParam("start") @DefaultValue("1000") int start,
                                    @QueryParam("count") @DefaultValue("34") int count) {
        if (count < 1 || count > 200) {
            throw new BadRequestException("count must be between 1 and 200");
        }
        short[] regs = slave.peek(start, count);
        if (regs == null) {
            throw new BadRequestException("Range " + start + ".." + (start + count - 1) + " is not mapped");
        }
        List<Register> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int v = regs[i] & 0xFFFF;
            result.add(new Register(start + i, v, String.format("0x%04X", v)));
        }
        return result;
    }
}
