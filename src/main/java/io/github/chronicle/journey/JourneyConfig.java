package io.github.chronicle.journey;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.authoring.BlockPosition;
import io.github.chronicle.core.books.BookConfig;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Startup-only authored expedition definitions. Live state belongs to the campaign save separately. */
record JourneyConfig(Map<String, Destination> destinations, List<Route> routes, List<Component> requiredComponents, Vessel vessel) {
    static final int MAX_BYTES = 128 * 1024;

    JourneyConfig {
        destinations = Collections.unmodifiableMap(new LinkedHashMap<>(destinations));
        routes = List.copyOf(routes);
        requiredComponents = List.copyOf(requiredComponents);
    }

    record Destination(String id, String label, String dimension, String landingPoint, long pointRevision) {}
    record Route(String id, String from, String to, Map<String, Integer> costs, Discovery discovery) {
        Route {
            costs = Collections.unmodifiableMap(new LinkedHashMap<>(costs));
        }
    }

    record Discovery(String event, String book) {}

    record Component(String label, List<RequiredBlock> blocks) {
        Component { blocks = List.copyOf(blocks); }
    }

    record RequiredBlock(BlockPosition offset, String block) {}

    record Vessel(String name, String initialDestination, String region, long regionRevision, List<BlockPosition> stores) {
        static final int MAX_STORES = 16;
        Vessel { stores = List.copyOf(stores); }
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
        JsonObject json = BookConfig.strictObject(text);
        long schema = integer(json.get("schema"), "schema", 1, 4);
        JsonObject root = switch ((int) schema) {
            case 1 -> object(json, "configuration", "schema", "destinations", "routes");
            case 4 -> object(json, "configuration", "schema", "destinations", "routes", "requiredComponents", "vessel");
            default -> object(json, "configuration", "schema", "destinations", "routes", "requiredComponents");
        };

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
            boolean gated = schema >= 3 && entry.isJsonObject() && entry.getAsJsonObject().has("discovery");
            JsonObject row = gated ? object(entry, "route", "id", "from", "to", "costs", "discovery")
                    : object(entry, "route", "id", "from", "to", "costs");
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
            routes.add(new Route(id, from, to, costs, gated ? discovery(row.get("discovery")) : null));
        }
        Vessel vessel = schema == 4 ? vessel(root.get("vessel"), destinations) : null;
        return new JourneyConfig(destinations, routes, schema == 1 ? List.of() : components(root), vessel);
    }

    private static Vessel vessel(JsonElement entry, Map<String, Destination> destinations) {
        JsonObject row = object(entry, "vessel", "name", "initialDestination", "region", "regionRevision", "stores");
        String initial = siteId(row, "initialDestination");
        if (!destinations.containsKey(initial)) throw new IllegalArgumentException("The vessel needs a configured initial destination.");
        var stores = new ArrayList<BlockPosition>();
        for (JsonElement value : array(row, "stores", Vessel.MAX_STORES)) {
            var store = object(value, "vessel store", "x", "y", "z");
            var position = new BlockPosition(offset(store, "x"), offset(store, "y"), offset(store, "z"));
            if (stores.contains(position)) throw new IllegalArgumentException("Repeated Journey supply store position.");
            stores.add(position);
        }
        return new Vessel(string(row, "name", 80), initial, siteId(row, "region"),
                integer(row.get("regionRevision"), "regionRevision", 1, Long.MAX_VALUE), stores);
    }

    private static Discovery discovery(JsonElement entry) {
        JsonObject row = object(entry, "route discovery", "event", "book");
        return new Discovery(namespacedId(row, "event"), namespacedId(row, "book"));
    }

    private static List<Component> components(JsonObject root) {
        var result = new ArrayList<Component>();
        var labels = new HashSet<String>();
        for (JsonElement entry : array(root, "requiredComponents", 16)) {
            JsonObject row = object(entry, "required component", "label", "blocks");
            String label = string(row, "label", 80);
            if (!labels.add(label)) throw new IllegalArgumentException("Duplicate Journey component label: " + label);

            var blocks = new ArrayList<RequiredBlock>();
            var offsets = new HashSet<BlockPosition>();
            for (JsonElement value : array(row, "blocks", 64)) {
                JsonObject block = object(value, "required block", "x", "y", "z", "block");
                var offset = new BlockPosition(offset(block, "x"), offset(block, "y"), offset(block, "z"));
                if (!offsets.add(offset)) throw new IllegalArgumentException("Repeated block position for component " + label + ".");
                blocks.add(new RequiredBlock(offset, namespacedId(block, "block")));
            }
            if (blocks.isEmpty()) throw new IllegalArgumentException("Component " + label + " needs at least one block.");
            result.add(new Component(label, blocks));
        }
        return result;
    }

    private static int offset(JsonObject row, String axis) {
        return (int) integer(row.get(axis), axis, 0, AreaBounds.MAX_AXIS - 1);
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
        if (field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isNumber()) {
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
