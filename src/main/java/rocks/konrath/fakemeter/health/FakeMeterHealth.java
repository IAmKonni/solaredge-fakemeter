package rocks.konrath.fakemeter.health;

import rocks.konrath.fakemeter.config.FakeMeterConfig;
import rocks.konrath.fakemeter.model.MeterState;
import rocks.konrath.fakemeter.modbus.ModbusRtuServer;
import rocks.konrath.fakemeter.mqtt.MqttIngest;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;

/**
 * Ready = MQTT connected, serial port open and power values fresh.
 * Exposed at /q/health/ready (liveness at /q/health/live is provided by Quarkus).
 */
@Readiness
@ApplicationScoped
public class FakeMeterHealth implements HealthCheck {

    @Inject
    FakeMeterConfig config;

    @Inject
    MeterState state;

    @Inject
    MqttIngest mqtt;

    @Inject
    ModbusRtuServer server;

    @Override
    public HealthCheckResponse call() {
        boolean mqttOk = !mqtt.isEnabled() || mqtt.isConnected();
        boolean serialOk = !server.isEnabled() || server.isPortOpen();
        boolean fresh = !state.isStale(config.meter().staleTimeout());
        return HealthCheckResponse.named("fakemeter")
                .status(mqttOk && serialOk && fresh)
                .withData("mqttConnected", mqtt.isConnected())
                .withData("serialPortOpen", server.isPortOpen())
                .withData("dataFresh", fresh)
                .build();
    }
}
