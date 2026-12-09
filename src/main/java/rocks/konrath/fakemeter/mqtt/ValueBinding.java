package rocks.konrath.fakemeter.mqtt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import rocks.konrath.fakemeter.config.FakeMeterConfig.ValueSource;
import rocks.konrath.fakemeter.model.Quantity;

import java.nio.charset.StandardCharsets;
import java.util.OptionalDouble;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Binds one MQTT topic (optionally one field inside a JSON payload) to a {@link Quantity}.
 */
public record ValueBinding(Quantity quantity, String topic, JsonPath path, double scale, double offset, boolean invert) {

    private static final Pattern NUMBER = Pattern.compile("[-+]?(?:\\d+(?:[.,]\\d*)?|[.,]\\d+)(?:[eE][-+]?\\d+)?");

    public static ValueBinding of(Quantity quantity, ValueSource source) {
        if (source.topic() == null || source.topic().isBlank()) {
            throw new IllegalArgumentException("fakemeter.values." + quantity.key() + ".topic must not be empty");
        }
        return new ValueBinding(quantity, source.topic().trim(),
                source.jsonPath().filter(p -> !p.isBlank()).map(JsonPath::compile).orElse(null),
                source.scale(), source.offset(), source.invert());
    }

    /**
     * Extracts and converts the value from a payload. {@code json} is the already parsed payload
     * (or {@code null} if it is not valid JSON).
     */
    public OptionalDouble extract(byte[] payload, JsonNode json) {
        OptionalDouble raw;
        if (path != null) {
            if (json == null) {
                return OptionalDouble.empty();
            }
            raw = path.select(json).map(ValueBinding::toDouble).orElse(OptionalDouble.empty());
        } else {
            raw = parseNumber(new String(payload, StandardCharsets.UTF_8));
        }
        if (raw.isEmpty()) {
            return raw;
        }
        double v = raw.getAsDouble() * scale + offset;
        return OptionalDouble.of(invert ? -v : v);
    }

    static OptionalDouble toDouble(JsonNode node) {
        if (node.isNumber()) {
            return OptionalDouble.of(node.doubleValue());
        }
        if (node.isBoolean()) {
            return OptionalDouble.of(node.booleanValue() ? 1 : 0);
        }
        if (node.isTextual()) {
            return parseNumber(node.textValue());
        }
        return OptionalDouble.empty();
    }

    /** Parses the first number found in a string, tolerating units ("230.4 V") and decimal commas. */
    static OptionalDouble parseNumber(String text) {
        if (text == null) {
            return OptionalDouble.empty();
        }
        String t = text.trim();
        if (t.startsWith("\"") && t.endsWith("\"") && t.length() >= 2) {
            t = t.substring(1, t.length() - 1);
        }
        Matcher m = NUMBER.matcher(t);
        if (!m.find()) {
            return OptionalDouble.empty();
        }
        try {
            double d = Double.parseDouble(m.group().replace(',', '.'));
            return Double.isFinite(d) ? OptionalDouble.of(d) : OptionalDouble.empty();
        } catch (NumberFormatException e) {
            return OptionalDouble.empty();
        }
    }

    static JsonNode tryParseJson(ObjectMapper mapper, byte[] payload) {
        if (payload.length == 0) {
            return null;
        }
        try {
            return mapper.readTree(payload);
        } catch (Exception e) {
            return null;
        }
    }
}
