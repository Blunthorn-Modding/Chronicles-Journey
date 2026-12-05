package io.github.chronicle.journey;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.books.BookConfig;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Startup-only authored expedition definitions. Live state belongs to the campaign save separately. */
record JourneyConfig(Map<String, Destination> destinations, List<Route> routes) {
    static final int MAX_BYTES = 128 * 1024;

    JourneyConfig {
        destinations = Collections.unmodifiableMap(new LinkedHashMap<>(destinations));
        routes = List.copyOf(routes);
    }

    record Destination(String id, String label, String dimension, String landingPoint, long pointRevision) {}
    record Route(String id, String from, String to, Map<String, Integer> costs) {
        Route {
            costs = Collections.unmodifiableMap(new LinkedHashMap<>(costs));
        }
    }

    static JourneyConfig decode(byte[] bytes) {
        if (bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("Journey configuration must contain 1 to 131,072 bytes.");
        }
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException badEncoding) {
            throw new IllegalArgumentException("Journey configuration must be UTF-8.", badEncoding);
        }
        JsonObject root = object(BookConfig.strictObject(text), "configuration", "schema", "destinations", "routes");
        integer(root.get("schema"), "schema", 1, 1);

        Map<String, Destination> destinations = new LinkedHashMap<>();
        for (JsonElement entry : array(root, "destinations", 24)) {
            JsonObject row = object(entry, "destination", "id", "label", "dimension", "landingPoint", "pointRevision");
            String id = siteId(row, "id");
            Destination destination = new Destination(id, string(row, "label", 80), namespacedId(row, "dimension"),
                    siteId(row, "landingPoint"), integer(row.get("pointRevision"), "pointRevision", 1, Long.MAX_VALUE));
            if (destinations.putIfAbsent(id, destination) != null) {
                throw new IllegalArgumentException("Duplicate destination: " + id);
            }
        }

        List<Route> routes = new ArrayList<>();
        for (JsonElement entry : array(root, "routes", 128)) {
            JsonObject row = object(entry, "route", "id", "from", "to", "costs");
            String id = siteId(row, "id");
            String from = siteId(row, "from");
            String to = siteId(row, "to");
            if (!destinations.containsKey(from) || !destinations.containsKey(to) || from.equals(to)) {
                throw new IllegalArgumentException("Route " + id + " needs two distinct configured destinations.");
            }
            if (routes.stream().anyMatch(route -> route.id().equals(id))) {
                throw new IllegalArgumentException("Duplicate route: " + id);
            }
            Map<String, Integer> costs = new LinkedHashMap<>();
            for (JsonElement cost : array(row, "costs", 16)) {
                JsonObject item = object(cost, "route cost", "item", "count");
                String itemId = namespacedId(item, "item");
                int count = (int) integer(item.get("count"), "count", 1, 65_536);
                if (costs.putIfAbsent(itemId, count) != null) {
                    throw new IllegalArgumentException("Duplicate cost item for route " + id + ": " + itemId);
                }
            }
            routes.add(new Route(id, from, to, costs));
        }
        return new JourneyConfig(destinations, routes);
    }

    private static JsonObject object(JsonElement value, String name, String... fields) {
        if (!value.isJsonObject() || !value.getAsJsonObject().keySet().equals(Set.of(fields))) {
            throw new IllegalArgumentException("Invalid Journey " + name + " fields. Expected " + List.of(fields));
        }
        return value.getAsJsonObject();
    }

    private static JsonArray array(JsonObject row, String name, int maximum) {
        JsonElement value = row.get(name);
        if (!value.isJsonArray() || value.getAsJsonArray().size() > maximum) {
            throw new IllegalArgumentException(name + " must be an array of at most " + maximum + " entries.");
        }
        return value.getAsJsonArray();
    }

    private static String string(JsonObject row, String name, int maximum) {
        JsonElement field = row.get(name);
        if (!field.isJsonPrimitive() || !field.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(name + " must be text.");
        }
        String value = field.getAsString();
        if (value.isBlank() || value.length() > maximum || value.codePoints().anyMatch(Character::isISOControl)
                || value.indexOf('\u00a7') >= 0) {
            throw new IllegalArgumentException(name + " must be plain text of 1–" + maximum + " characters.");
        }
        return value;
    }

    private static String siteId(JsonObject row, String name) {
        String value = string(row, name, 129);
        if (!AuthoringSite.ID.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " must be a Chronicle ID.");
        }
        return value;
    }

    private static String namespacedId(JsonObject row, String name) {
        String value = string(row, name, 128);
        if (!AuthoringSite.NAMESPACED_ID.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " must be a namespaced Minecraft ID.");
        }
        return value;
    }

    private static long integer(JsonElement field, String name, long minimum, long maximum) {
        if (field.isJsonPrimitive() && field.getAsJsonPrimitive().isNumber()) {
            String literal = field.toString();
            if (literal.matches("[0-9]{1,19}")) {
                try {
                    long value = Long.parseLong(literal);
                    if (value >= minimum && value <= maximum) return value;
                } catch (NumberFormatException ignored) {
                    // Report the same range error for out-of-range literals.
                }
            }
        }
        throw new IllegalArgumentException(name + " must be an integer from " + minimum + " to " + maximum + ".");
    }
}
