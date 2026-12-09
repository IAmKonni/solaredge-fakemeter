package rocks.konrath.fakemeter.api;

import rocks.konrath.fakemeter.model.MeterState;
import rocks.konrath.fakemeter.modbus.Crc16;
import rocks.konrath.fakemeter.modbus.ModbusSlave;
import rocks.konrath.fakemeter.mqtt.MqttIngest;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** End-to-end inside Quarkus: MQTT payload -> state -> Modbus response / REST. */
@QuarkusTest
class FakeMeterTest {

    @Inject
    MqttIngest mqtt;

    @Inject
    ModbusSlave slave;

    @Inject
    MeterState state;

    @BeforeEach
    void reset() {
        state.clear();
    }

    private static byte[] read(int unit, int fc, int start, int count) {
        return Crc16.append(new byte[]{(byte) unit, (byte) fc, (byte) (start >> 8), (byte) start,
                (byte) (count >> 8), (byte) count});
    }

    private static float floatAt(byte[] resp, int register) {
        int o = 3 + register * 2;
        int lo = ((resp[o] & 0xFF) << 8) | (resp[o + 1] & 0xFF);
        int hi = ((resp[o + 2] & 0xFF) << 8) | (resp[o + 3] & 0xFF);
        return Float.intBitsToFloat((hi << 16) | lo);
    }

    @Test
    void servesMqttValuesViaModbus() {
        mqtt.handle("test/sml", "{\"SML\":{\"Power_curr\":-2400,\"Total_in\":1000.5,\"Total_out\":2000}}"
                .getBytes(StandardCharsets.UTF_8));
        mqtt.handle("test/voltage/l1", "232.5".getBytes(StandardCharsets.UTF_8));
        mqtt.handle("test/freq", "4998".getBytes(StandardCharsets.UTF_8));

        byte[] resp = slave.handle(read(2, 3, 1000, 34));
        assertNotNull(resp);
        assertEquals(3 + 68 + 2, resp.length);
        assertEquals(-999.5f, floatAt(resp, 0));
        assertEquals(-2400f, floatAt(resp, 8));
        assertEquals(232.5f, floatAt(resp, 18));
        assertEquals(49.98f, floatAt(resp, 32), 1e-4);

        // input registers deliver the same content
        byte[] resp4 = slave.handle(read(2, 4, 1112, 2));
        assertEquals(2000f, floatAt(resp4, 0));

        // other unit ids are ignored
        assertNull(slave.handle(read(1, 3, 1000, 2)));

        // unmapped -> exception 02
        byte[] ex = slave.handle(read(2, 3, 40000, 2));
        assertEquals((byte) 0x83, ex[1]);
        assertEquals(2, ex[2]);

        given().when().get("/api/status").then()
                .statusCode(200)
                .body("fresh", is(true))
                .body("served.powerTotal", equalTo(-2400.0f));
    }

    @Test
    void silentWhenNoData() {
        assertNull(slave.handle(read(2, 3, 1000, 34)));
    }
}
