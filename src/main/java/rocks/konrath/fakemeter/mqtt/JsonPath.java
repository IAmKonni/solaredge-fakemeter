package rocks.konrath.fakemeter.mqtt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.core.JsonPointer;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Minimal path expression to select a single field from a JSON document.
 *
 * <p>Supported syntax:
 * <ul>
 *   <li>dot notation: {@code SML.Power_curr}, optionally prefixed with {@code $.}</li>
 *   <li>array indices: {@code ENERGY.Voltage[0]}, {@code data[2].value}</li>
 *   <li>quoted keys for names containing dots: {@code ['1.8.0'].value}</li>
 *   <li>JSON pointer (RFC 6901) when starting with {@code /}: {@code /SML/Power_curr}</li>
 * </ul>
 */
public final class JsonPath {

    private sealed interface Step permits Field, Index {
    }

    private record Field(String name) implements Step {
    }

    private record Index(int index) implements Step {
    }

    private final String expression;
    private final JsonPointer pointer;
    private final List<Step> steps;

    private JsonPath(String expression, JsonPointer pointer, List<Step> steps) {
        this.expression = expression;
        this.pointer = pointer;
        this.steps = steps;
    }

    public static JsonPath compile(String expression) {
        String expr = expression.trim();
        if (expr.startsWith("/")) {
            return new JsonPath(expression, JsonPointer.compile(expr), List.of());
        }
        if (expr.equals("$")) {
            return new JsonPath(expression, null, List.of());
        }
        if (expr.startsWith("$.")) {
            expr = expr.substring(2);
        } else if (expr.startsWith("$[")) {
            expr = expr.substring(1);
        }
        return new JsonPath(expression, null, parse(expr, expression));
    }

    private static List<Step> parse(String expr, String original) {
        List<Step> steps = new ArrayList<>();
        int i = 0;
        int n = expr.length();
        StringBuilder name = new StringBuilder();
        while (i < n) {
            char c = expr.charAt(i);
            if (c == '.') {
                flush(name, steps);
                i++;
            } else if (c == '[') {
                flush(name, steps);
                int close = expr.indexOf(']', i);
                if (close < 0) {
                    throw new IllegalArgumentException("Unclosed '[' in JSON path: " + original);
                }
                String inner = expr.substring(i + 1, close).trim();
                if ((inner.startsWith("'") && inner.endsWith("'") || inner.startsWith("\"") && inner.endsWith("\""))
                        && inner.length() >= 2) {
                    steps.add(new Field(inner.substring(1, inner.length() - 1)));
                } else {
                    try {
                        steps.add(new Index(Integer.parseInt(inner)));
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Invalid index '" + inner + "' in JSON path: " + original);
                    }
                }
                i = close + 1;
            } else {
                name.append(c);
                i++;
            }
        }
        flush(name, steps);
        if (steps.isEmpty()) {
            throw new IllegalArgumentException("Empty JSON path: " + original);
        }
        return List.copyOf(steps);
    }

    private static void flush(StringBuilder name, List<Step> steps) {
        if (!name.isEmpty()) {
            steps.add(new Field(name.toString().trim()));
            name.setLength(0);
        }
    }

    public Optional<JsonNode> select(JsonNode root) {
        if (pointer != null) {
            JsonNode node = root.at(pointer);
            return node.isMissingNode() ? Optional.empty() : Optional.of(node);
        }
        JsonNode node = root;
        for (Step step : steps) {
            if (node == null || node.isNull() || node.isMissingNode()) {
                return Optional.empty();
            }
            node = switch (step) {
                case Field f -> node.get(f.name());
                case Index idx -> node.isArray() ? node.get(idx.index() < 0 ? node.size() + idx.index() : idx.index()) : null;
            };
        }
        return Optional.ofNullable(node).filter(x -> !x.isMissingNode());
    }

    @Override
    public String toString() {
        return expression;
    }
}
