package rocks.konrath.fakemeter.mqtt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import rocks.konrath.fakemeter.model.Quantity;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ValueBindingTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String JSON = """
            {"Time":"2026-12-09T10:00:00","SML":{"Power_curr":-1520,"Total_in":"1234,5"},
             "ENERGY":{"Voltage":[231.2,229.8,230.4]},"obis":{"1.8.0":{"value":42}},
             "data":[{"value":1},{"value":2}]}
            """;

    private static double extract(String path, String payload, double scale, boolean invert) {
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        JsonNode json = ValueBinding.tryParseJson(MAPPER, bytes);
        ValueBinding b = new ValueBinding(Quantity.POWER_TOTAL, "t",
                path == null ? null : JsonPath.compile(path), scale, 0, invert);
        var v = b.extract(bytes, json);
        assertTrue(v.isPresent(), "no value for " + path);
        return v.getAsDouble();
    }

    @Test
    void jsonPaths() {
        assertEquals(-1520, extract("SML.Power_curr", JSON, 1, false));
        assertEquals(-1520, extract("$.SML.Power_curr", JSON, 1, false));
        assertEquals(-1520, extract("/SML/Power_curr", JSON, 1, false));
        assertEquals(1234.5, extract("SML.Total_in", JSON, 1, false));
        assertEquals(229.8, extract("ENERGY.Voltage[1]", JSON, 1, false));
        assertEquals(230.4, extract("ENERGY.Voltage[-1]", JSON, 1, false));
        assertEquals(42, extract("obis['1.8.0'].value", JSON, 1, false));
        assertEquals(2, extract("data[1].value", JSON, 1, false));
    }

    @Test
    void primitivePayloads() {
        assertEquals(230.4, extract(null, "230.4", 1, false));
        assertEquals(230.4, extract(null, " 230,4 V\n", 1, false));
        assertEquals(1.5, extract(null, "1500", 0.001, false));
        assertEquals(-12.0, extract(null, "12", 1, true));
        assertEquals(5.0, extract(null, "\"5\"", 1, false));
    }

    @Test
    void missingFieldYieldsEmpty() {
        byte[] bytes = JSON.getBytes(StandardCharsets.UTF_8);
        ValueBinding b = new ValueBinding(Quantity.POWER_TOTAL, "t", JsonPath.compile("SML.nope"), 1, 0, false);
        assertTrue(b.extract(bytes, ValueBinding.tryParseJson(MAPPER, bytes)).isEmpty());
    }
}
