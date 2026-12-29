package io.github.chronicle.journey;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.authoring.BlockPosition;
import io.github.chronicle.core.books.BookConfig;
import io.github.chronicle.core.books.BookCatalog;
import io.github.chronicle.core.books.BookDefinition;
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

/** Authored expedition definitions. Live vessel state belongs to the transfer journal. */
record JourneyConfig(Map<String, Destination> destinations, List<Route> routes, List<Component> requiredComponents,
                     Vessel vessel, boolean allowAshore, boolean crewCanDepart, boolean shipRespawns,
                     Map<String, String> bookClues, PirateShip.Design pirateShip, boolean finiteResources, String finale, boolean returnRequired, List<HarvestPlot> harvestPlots) {
    static final int MAX_BYTES = 128 * 1024;
    /** Reserved route-cost selector for ordinary consumable food. */
    static final String FOOD_POOL = "#c:foods";
    static final int MAX_DESTINATIONS = 24;
    private static final int MAX_ROUTES = 128;
    static final int MAX_ROUTE_COSTS = 16;
    static final int MAX_DESTINATION_NOTES = 8;
    static final int MAX_NOTE_TITLE = 48;
    static final int MAX_NOTE_TEXT = 240;
    static final int MAX_HARVEST_PLOTS = 24;

    JourneyConfig {
        destinations = Collections.unmodifiableMap(new LinkedHashMap<>(destinations));
        routes = List.copyOf(routes);
        requiredComponents = List.copyOf(requiredComponents);
        bookClues = Collections.unmodifiableMap(new LinkedHashMap<>(bookClues));
        harvestPlots = List.copyOf(harvestPlots);
        if (harvestPlots.size() > MAX_HARVEST_PLOTS
                || harvestPlots.stream().map(HarvestPlot::region).distinct().count() != harvestPlots.size()) {
            throw new IllegalArgumentException("Choose up to 24 different Regions for the return harvest.");
        }
    }

    JourneyConfig(Map<String, Destination> destinations, List<Route> routes, List<Component> requiredComponents,
                  Vessel vessel, boolean allowAshore, boolean crewCanDepart, boolean shipRespawns,
                  Map<String, String> bookClues, PirateShip.Design pirateShip, boolean finiteResources, String finale,
                  boolean returnRequired) {
        this(destinations, routes, requiredComponents, vessel, allowAshore, crewCanDepart, shipRespawns, bookClues,
                pirateShip, finiteResources, finale, returnRequired, List.of());
    }

    JourneyConfig(Map<String, Destination> destinations, List<Route> routes, List<Component> requiredComponents,
                  Vessel vessel, boolean allowAshore, boolean crewCanDepart, boolean shipRespawns) {
        this(destinations, routes, requiredComponents, vessel, allowAshore, crewCanDepart, shipRespawns, Map.of());
    }

    JourneyConfig(Map<String, Destination> destinations, List<Route> routes, List<Component> requiredComponents,
                  Vessel vessel, boolean allowAshore, boolean crewCanDepart, boolean shipRespawns,
                  Map<String, String> bookClues) {
        this(destinations, routes, requiredComponents, vessel, allowAshore, crewCanDepart, shipRespawns, bookClues, null, false, null, false);
    }

    JourneyConfig(Map<String, Destination> destinations, List<Route> routes, List<Component> requiredComponents, Vessel vessel) {
        this(destinations, routes, requiredComponents, vessel, true, false, false);
    }

    JourneyConfig(Map<String, Destination> destinations, List<Route> routes, List<Component> requiredComponents,
                  Vessel vessel, boolean allowAshore, boolean crewCanDepart) {
        this(destinations, routes, requiredComponents, vessel, allowAshore, crewCanDepart, false);
    }

    record Destination(String id, String label, String dimension, String landingPoint, long pointRevision,
                       int x, int y, List<Note> notes) {
        Destination { notes = List.copyOf(notes); }

        Destination(String id, String label, String dimension, String landingPoint, long pointRevision, int x, int y) {
            this(id, label, dimension, landingPoint, pointRevision, x, y, List.of());
        }

        Destination(String id, String label, String dimension, String landingPoint, long pointRevision) {
            this(id, label, dimension, landingPoint, pointRevision, 500, 500);
        }
    }

    record Note(NoteKind kind, String title, String text, Discovery discovery) {}

    enum NoteKind {
        HISTORICAL_RECORD("historical_record", "Historical record"),
        RUMOUR("rumour", "Rumour"),
        LEARNED_FACT("learned_fact", "Learned fact");

        final String key;
        final String label;

        NoteKind(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    record Route(String id, String from, String to, int distance, List<Cost> supplies, Discovery discovery, RouteDanger danger) {
        Route { supplies = List.copyOf(supplies); }

        Route(String id, String from, String to, int distance, List<Cost> supplies, Discovery discovery) {
            this(id, from, to, distance, supplies, discovery, null);
        }

        Route(String id, String from, String to, Map<String, Integer> costs, Discovery discovery) {
            this(id, from, to, 1, costs.entrySet().stream()
                    .map(entry -> new Cost(entry.getKey(), entry.getValue(), false, Basis.FIXED)).toList(), discovery);
        }

        /** Legacy callers can use fixed item counts while newer callers use {@link #supplies()}. */
        Map<String, Integer> costs() {
            var costs = new LinkedHashMap<String, Integer>();
            for (Cost supply : supplies) costs.put(supply.item(), supply.count());
            return Collections.unmodifiableMap(costs);
        }
    }

    enum Basis { FIXED, DISTANCE, TRAVELER, DISTANCE_TRAVELER }
    record Cost(String item, int count, boolean stacks, Basis basis) {}
    record Discovery(String event, String book) {}

    record Component(String label, List<RequiredBlock> blocks, Attachment region, int minimumPercent, String replacementTag) {
        Component {
            blocks = List.copyOf(blocks);
            if (minimumPercent < 1 || minimumPercent > 100) {
                throw new IllegalArgumentException("Minimum integrity must be between 1 and 100 percent.");
            }
        }
        Component(String label, List<RequiredBlock> blocks, Attachment region) { this(label, blocks, region, 100, null); }
        Component(String label, List<RequiredBlock> blocks) { this(label, blocks, null); }
    }
    record RequiredBlock(BlockPosition offset, String block) {}
    record Attachment(String id, long revision, BlockPosition origin) {
        Attachment(String id, long revision) { this(id, revision, null); }
    }

    record HarvestPlot(String region, long revision) {}

    record Vessel(String name, String initialDestination, String region, long regionRevision, List<BlockPosition> stores,
                  List<Attachment> chests, List<Attachment> respawnPoints, Attachment aircraftDock) {
        static final int MAX_STORES = 16;
        static final int MAX_RESPAWN_POINTS = 32;
        Vessel { stores = List.copyOf(stores); chests = List.copyOf(chests); respawnPoints = List.copyOf(respawnPoints); }
        Vessel(String name, String initialDestination, String region, long regionRevision, List<BlockPosition> stores,
               List<Attachment> chests, List<Attachment> respawnPoints) {
            this(name, initialDestination, region, regionRevision, stores, chests, respawnPoints, null);
        }
        Vessel(String name, String initialDestination, String region, long regionRevision, List<BlockPosition> stores) {
            this(name, initialDestination, region, regionRevision, stores, List.of(), List.of());
        }
    }

    static JourneyConfig empty() { return new JourneyConfig(Map.of(), List.of(), List.of(), null, true, false, false); }

    TransferJournal.ReturnVoyage returnVoyage() {
        return returnRequired && vessel != null && finale != null && !vessel.initialDestination().equals(finale)
                ? new TransferJournal.ReturnVoyage(vessel.initialDestination(), finale, false) : null;
    }

    boolean stopsGrowthIn(String dimension) {
        if (!finiteResources) return false;
        if (JourneyTransit.WORLD.equals(dimension)) return true;
        for (Destination destination : destinations.values()) {
            if (destination.dimension().equals(dimension)) return true;
        }
        return false;
    }

    static JourneyConfig decode(byte[] bytes) {
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw new IllegalArgumentException("Journey configuration must contain 1 to 131,072 bytes.");
        String text;
        try { text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(); }
        catch (CharacterCodingException badEncoding) { throw new IllegalArgumentException("Journey configuration must be UTF-8.", badEncoding); }
        JsonObject json = BookConfig.strictObject(text);
        int schema = (int) integer(json.get("schema"), "schema", 1, 18);
        boolean editor = schema >= 5;
        JsonObject root = switch (schema) {
            case 1 -> object(json, "configuration", "schema", "destinations", "routes");
            case 4 -> object(json, "configuration", "schema", "destinations", "routes", "requiredComponents", "vessel");
            case 5, 6, 7 -> object(json, "configuration", "schema", "destinations", "routes", "requiredComponents", "vessel", "allowAshore", "crewCanDepart");
            case 8, 9 -> object(json, "configuration", "schema", "destinations", "routes", "requiredComponents", "vessel", "allowAshore", "crewCanDepart", "shipRespawns");
            case 10, 11, 12 -> object(json, "configuration", "schema", "destinations", "routes", "requiredComponents", "vessel", "allowAshore", "crewCanDepart", "shipRespawns", "bookClues");
            case 13 -> object(json, "configuration", "schema", "destinations", "routes", "requiredComponents", "vessel", "allowAshore", "crewCanDepart", "shipRespawns", "bookClues", "pirateShip");
            case 14 -> object(json, "configuration", "schema", "destinations", "routes", "requiredComponents", "vessel", "allowAshore", "crewCanDepart", "shipRespawns", "bookClues", "pirateShip", "finiteResources");
            case 15 -> object(json, "configuration", "schema", "destinations", "routes", "requiredComponents", "vessel", "allowAshore", "crewCanDepart", "shipRespawns", "bookClues", "pirateShip", "finiteResources", "finale");
            case 16 -> object(json, "configuration", "schema", "destinations", "routes", "requiredComponents", "vessel", "allowAshore", "crewCanDepart", "shipRespawns", "bookClues", "pirateShip", "finiteResources", "finale", "returnRequired");
            case 17, 18 -> object(json, "configuration", "schema", "destinations", "routes", "requiredComponents", "vessel", "allowAshore", "crewCanDepart", "shipRespawns", "bookClues", "pirateShip", "finiteResources", "finale", "returnRequired", "harvestPlots");
            default -> object(json, "configuration", "schema", "destinations", "routes", "requiredComponents");
        };

        Map<String, Destination> destinations = new LinkedHashMap<>();
        int destinationIndex = 0;
        for (JsonElement entry : array(root, "destinations", MAX_DESTINATIONS)) {
            JsonObject row;
            if (schema >= 9) row = object(entry, "destination", "id", "label", "dimension", "landingPoint", "pointRevision", "x", "y", "notes");
            else if (editor) row = object(entry, "destination", "id", "label", "dimension", "landingPoint", "pointRevision", "x", "y");
            else row = object(entry, "destination", "id", "label", "dimension", "landingPoint", "pointRevision");
            String id = siteId(row, "id");
            Destination destination = new Destination(id, string(row, "label", 80), namespacedId(row, "dimension"),
                    siteId(row, "landingPoint"), integer(row.get("pointRevision"), "pointRevision", 1, Long.MAX_VALUE),
                    editor ? coordinate(row, "x") : legacyX(destinationIndex), editor ? coordinate(row, "y") : legacyY(destinationIndex),
                    schema >= 9 ? notes(row) : List.of());
            if (destinations.putIfAbsent(id, destination) != null) throw new IllegalArgumentException("Duplicate destination: " + id);
            destinationIndex++;
        }

        List<Route> routes = new ArrayList<>();
        for (JsonElement entry : array(root, "routes", MAX_ROUTES)) {
            boolean gated = schema >= 3 && entry.isJsonObject() && entry.getAsJsonObject().has("discovery");
            JsonObject row = schema >= 12
                    ? (gated ? object(entry, "route", "id", "from", "to", "distance", "costs", "discovery", "danger")
                    : object(entry, "route", "id", "from", "to", "distance", "costs", "danger"))
                    : editor
                    ? (gated ? object(entry, "route", "id", "from", "to", "distance", "costs", "discovery")
                    : object(entry, "route", "id", "from", "to", "distance", "costs"))
                    : (gated ? object(entry, "route", "id", "from", "to", "costs", "discovery")
                    : object(entry, "route", "id", "from", "to", "costs"));
            String id = siteId(row, "id");
            String from = siteId(row, "from");
            String to = siteId(row, "to");
            if (!destinations.containsKey(from) || !destinations.containsKey(to) || from.equals(to)) {
                throw new IllegalArgumentException("Route " + id + " needs two distinct configured destinations.");
            }
            if (routes.stream().anyMatch(route -> route.id().equals(id))) throw new IllegalArgumentException("Duplicate route: " + id);
            routes.add(new Route(id, from, to, editor ? distance(row) : 1, costs(row, schema),
                    gated ? discovery(row.get("discovery")) : null, schema >= 12 ? danger(row.get("danger")) : null));
        }
        Vessel vessel = schema == 4 ? vessel(root.get("vessel"), destinations, schema) : editor ? nullableVessel(root.get("vessel"), destinations, schema) : null;
        String finale = schema >= 15 && (schema < 17 || !root.get("finale").isJsonNull()) ? siteId(root, "finale") : null;
        if (finale != null && !destinations.containsKey(finale)) throw new IllegalArgumentException("Choose a configured island for the final destination.");
        boolean returnRequired = schema >= 16 && bool(root, "returnRequired");
        if (returnRequired && finale == null) throw new IllegalArgumentException("Choose a final destination before requiring a return.");
        var plots = new ArrayList<HarvestPlot>();
        if (schema >= 17) {
            for (var entry : array(root, "harvestPlots", MAX_HARVEST_PLOTS)) {
                var row = object(entry, "return harvest plot", "region", "revision");
                plots.add(new HarvestPlot(siteId(row, "region"), integer(row.get("revision"), "revision", 1, Long.MAX_VALUE)));
            }
        }
        return new JourneyConfig(destinations, routes, schema == 1 ? List.of() : components(root, schema), vessel,
                editor ? bool(root, "allowAshore") : true, editor && bool(root, "crewCanDepart"), schema >= 8 && bool(root, "shipRespawns"),
                schema >= 10 ? bookClues(root, destinations, vessel) : Map.of(), schema >= 13 ? pirateShip(root.get("pirateShip")) : null,
                schema >= 14 && bool(root, "finiteResources"), finale, returnRequired, plots);
    }

    private static Map<String, String> bookClues(JsonObject root, Map<String, Destination> destinations, Vessel vessel) {
        var clues = new LinkedHashMap<String, String>();
        for (JsonElement entry : array(root, "bookClues", BookCatalog.MAX_BOOKS)) {
            var row = object(entry, "book clue", "book", "destination");
            String book = string(row, "book", BookDefinition.MAX_ID);
            if (!BookClueProgress.validBookId(book)) throw new IllegalArgumentException("Book clue must use a namespaced book ID.");
            String destination = siteId(row, "destination");
            if (!destinations.containsKey(destination)) throw new IllegalArgumentException("Choose a configured island for " + book + ".");
            if (vessel != null && vessel.initialDestination().equals(destination)) {
                throw new IllegalArgumentException("The initial dock must be visible from the start.");
            }
            if (clues.putIfAbsent(book, destination) != null) throw new IllegalArgumentException("Repeated Journey book clue: " + book);
        }
        return clues;
    }

    byte[] encode() {
        var root = new JsonObject();
        int schema = vessel != null && vessel.aircraftDock() != null ? 18 : !harvestPlots.isEmpty() ? 17 : finale != null ? (returnRequired ? 16 : 15) : finiteResources ? 14 : pirateShip == null ? 12 : 13;
        root.addProperty("schema", schema);
        var destinationsJson = new JsonArray();
        for (Destination destination : destinations.values()) {
            var row = new JsonObject();
            row.addProperty("id", destination.id()); row.addProperty("label", destination.label()); row.addProperty("dimension", destination.dimension());
            row.addProperty("landingPoint", destination.landingPoint()); row.addProperty("pointRevision", destination.pointRevision());
            row.addProperty("x", destination.x()); row.addProperty("y", destination.y());
            var notes = new JsonArray();
            for (Note note : destination.notes()) {
                var entry = new JsonObject();
                entry.addProperty("kind", note.kind().key);
                entry.addProperty("title", note.title());
                entry.addProperty("text", note.text());
                entry.add("discovery", encodeDiscovery(note.discovery()));
                notes.add(entry);
            }
            row.add("notes", notes);
            destinationsJson.add(row);
        }
        root.add("destinations", destinationsJson);
        var routesJson = new JsonArray();
        for (Route route : routes) {
            var row = new JsonObject();
            row.addProperty("id", route.id()); row.addProperty("from", route.from()); row.addProperty("to", route.to()); row.addProperty("distance", route.distance());
            var costs = new JsonArray();
            for (Cost cost : route.supplies()) {
                var supply = new JsonObject();
                supply.addProperty("item", cost.item()); supply.addProperty("count", cost.count());
                supply.addProperty("unit", cost.stacks() ? "stacks" : "items"); supply.addProperty("basis", cost.basis().name().toLowerCase(java.util.Locale.ROOT)); costs.add(supply);
            }
            row.add("costs", costs);
            if (route.discovery() != null) row.add("discovery", encodeDiscovery(route.discovery()));
            row.add("danger", encodeDanger(route.danger()));
            routesJson.add(row);
        }
        root.add("routes", routesJson);
        var componentsJson = new JsonArray();
        for (Component component : requiredComponents) {
            var row = new JsonObject(); row.addProperty("label", component.label()); var blocks = new JsonArray();
            for (RequiredBlock required : component.blocks()) {
                var block = new JsonObject();
                block.addProperty("x", required.offset().x()); block.addProperty("y", required.offset().y());
                block.addProperty("z", required.offset().z()); block.addProperty("block", required.block()); blocks.add(block);
            }
            row.add("blocks", blocks);
            row.add("region", component.region() == null ? JsonNull.INSTANCE : encodeAttachment(component.region()));
            row.addProperty("minimumPercent", component.minimumPercent());
            row.addProperty("replacementTag", component.replacementTag());
            componentsJson.add(row);
        }
        root.add("requiredComponents", componentsJson);
        root.add("vessel", vessel == null ? JsonNull.INSTANCE : encodeVessel(vessel));
        root.addProperty("allowAshore", allowAshore); root.addProperty("crewCanDepart", crewCanDepart); root.addProperty("shipRespawns", shipRespawns);
        var clues = new JsonArray();
        bookClues.forEach((book, island) -> {
            var row = new JsonObject();
            row.addProperty("book", book);
            row.addProperty("destination", island);
            clues.add(row);
        });
        root.add("bookClues", clues);
        if (pirateShip != null) root.add("pirateShip", encodePirateShip(pirateShip));
        if (schema >= 14) {
            if (pirateShip == null) root.add("pirateShip", JsonNull.INSTANCE);
            root.addProperty("finiteResources", finiteResources);
        }
        if (finale != null) root.addProperty("finale", finale);
        else if (schema >= 17) root.add("finale", JsonNull.INSTANCE);
        if (schema >= 16) root.addProperty("returnRequired", returnRequired);
        if (schema >= 17) {
            var plots = new JsonArray();
            for (var plot : harvestPlots) {
                var row = new JsonObject();
                row.addProperty("region", plot.region());
                row.addProperty("revision", plot.revision());
                plots.add(row);
            }
            root.add("harvestPlots", plots);
        }
        byte[] encoded = root.toString().getBytes(StandardCharsets.UTF_8);
        if (encoded.length > MAX_BYTES) throw new IllegalStateException("Journey configuration exceeds 131,072 bytes.");
        return encoded;
    }

    private static JsonObject encodeVessel(Vessel vessel) {
        var row = new JsonObject();
        row.addProperty("name", vessel.name()); row.addProperty("initialDestination", vessel.initialDestination()); row.addProperty("region", vessel.region());
        row.addProperty("regionRevision", vessel.regionRevision()); var stores = new JsonArray();
        for (BlockPosition position : vessel.stores()) {
            var store = new JsonObject(); store.addProperty("x", position.x()); store.addProperty("y", position.y()); store.addProperty("z", position.z()); stores.add(store);
        }
        row.add("stores", stores); row.add("chests", encodeAttachments(vessel.chests())); row.add("respawnPoints", encodeAttachments(vessel.respawnPoints()));
        if (vessel.aircraftDock() != null) row.add("aircraftDock", encodeAttachment(vessel.aircraftDock()));
        return row;
    }

    private static JsonObject encodePirateShip(PirateShip.Design ship) {
        var row = new JsonObject();
        row.add("region", encodeAttachment(ship.region()));
        row.add("guards", encodeAttachments(ship.guards()));
        row.add("cannons", encodeAttachments(ship.cannons()));
        row.add("capture", ship.capture() == null ? JsonNull.INSTANCE : new com.google.gson.JsonPrimitive(ship.capture()));
        return row;
    }

    private static JsonArray encodeAttachments(List<Attachment> attachments) {
        var result = new JsonArray();
        for (Attachment attachment : attachments) result.add(encodeAttachment(attachment));
        return result;
    }

    private static JsonObject encodeAttachment(Attachment attachment) {
        var row = new JsonObject(); row.addProperty("id", attachment.id()); row.addProperty("revision", attachment.revision());
        if (attachment.origin() == null) row.add("origin", JsonNull.INSTANCE);
        else {
            var origin = new JsonObject(); origin.addProperty("x", attachment.origin().x()); origin.addProperty("y", attachment.origin().y()); origin.addProperty("z", attachment.origin().z()); row.add("origin", origin);
        }
        return row;
    }

    private static List<Cost> costs(JsonObject row, int schema) {
        boolean editor = schema >= 5;
        var costs = new ArrayList<Cost>(); var items = new HashSet<String>();
        for (JsonElement cost : array(row, "costs", MAX_ROUTE_COSTS)) {
            JsonObject item = editor ? object(cost, "route cost", "item", "count", "unit", "basis") : object(cost, "route cost", "item", "count");
            String itemId = costItem(item, schema);
            int count = (int) integer(item.get("count"), "count", 1, 65_536);
            Basis pricing = editor ? basis(item, "basis") : Basis.FIXED;
            if (schema == 5 && pricing == Basis.TRAVELER && itemId.equals("minecraft:bread")) {
                pricing = Basis.DISTANCE_TRAVELER;
            }
            if (schema < 7 && pricing == Basis.DISTANCE_TRAVELER && itemId.equals("minecraft:bread")) {
                itemId = FOOD_POOL;
            }
            if (!items.add(itemId)) throw new IllegalArgumentException("Duplicate cost item for route " + row.get("id").getAsString() + ": " + itemId);
            costs.add(new Cost(itemId, count, editor && unit(item, "unit").equals("stacks"), pricing));
        }
        return List.copyOf(costs);
    }

    private static Vessel nullableVessel(JsonElement entry, Map<String, Destination> destinations, int schema) { return entry == null || entry.isJsonNull() ? null : vessel(entry, destinations, schema); }
    private static Vessel vessel(JsonElement entry, Map<String, Destination> destinations, int schema) {
        JsonObject row = schema >= 18
                ? object(entry, "vessel", "name", "initialDestination", "region", "regionRevision", "stores", "chests", "respawnPoints", "aircraftDock")
                : schema >= 8
                ? object(entry, "vessel", "name", "initialDestination", "region", "regionRevision", "stores", "chests", "respawnPoints")
                : object(entry, "vessel", "name", "initialDestination", "region", "regionRevision", "stores");
        String initial = siteId(row, "initialDestination");
        if (!destinations.containsKey(initial)) throw new IllegalArgumentException("The vessel needs a configured initial destination.");
        var stores = new ArrayList<BlockPosition>();
        for (JsonElement value : array(row, "stores", Vessel.MAX_STORES)) {
            var store = object(value, "vessel store", "x", "y", "z"); var position = new BlockPosition(offset(store, "x"), offset(store, "y"), offset(store, "z"));
            if (stores.contains(position)) throw new IllegalArgumentException("Repeated Journey supply store position.");
            stores.add(position);
        }
        List<Attachment> chests = schema >= 8 ? attachments(row, "chests", Vessel.MAX_STORES - stores.size()) : List.of();
        List<Attachment> respawnPoints = schema >= 8 ? attachments(row, "respawnPoints", Vessel.MAX_RESPAWN_POINTS) : List.of();
        Attachment aircraftDock = schema >= 18 ? attachment(row.get("aircraftDock"), "aircraft dock") : null;
        return new Vessel(string(row, "name", 80), initial, siteId(row, "region"),
                integer(row.get("regionRevision"), "regionRevision", 1, Long.MAX_VALUE), stores, chests, respawnPoints, aircraftDock);
    }

    private static List<Attachment> attachments(JsonObject row, String name, int maximum) {
        var result = new ArrayList<Attachment>(); var ids = new HashSet<String>();
        for (JsonElement entry : array(row, name, maximum)) {
            var attachment = attachment(entry, name);
            if (!ids.add(attachment.id())) throw new IllegalArgumentException("Repeated Journey " + name + " attachment: " + attachment.id());
            result.add(attachment);
        }
        return List.copyOf(result);
    }

    private static Attachment attachment(JsonElement entry, String name) {
        var row = object(entry, name + " attachment", "id", "revision", "origin");
        JsonElement value = row.get("origin");
        BlockPosition origin = value.isJsonNull() ? null : absolutePosition(object(value, name + " origin", "x", "y", "z"));
        return new Attachment(siteId(row, "id"), integer(row.get("revision"), "revision", 1, Long.MAX_VALUE), origin);
    }

    private static PirateShip.Design pirateShip(JsonElement value) {
        if (value.isJsonNull()) return null;
        var row = object(value, "pirate ship", "region", "guards", "cannons", "capture");
        var region = singleAttachment(row.get("region"), "pirate ship region");
        if (region == null) throw new IllegalArgumentException("Choose a pirate ship Region.");
        var guards = attachments(row, "guards", PirateShip.MAX_GUARDS);
        var cannons = attachments(row, "cannons", PirateShip.MAX_CANNONS);
        var ids = new HashSet<String>();
        for (var marker : guards) if (!ids.add(marker.id())) throw new IllegalArgumentException("Repeated pirate ship marker: " + marker.id());
        for (var marker : cannons) if (!ids.add(marker.id())) throw new IllegalArgumentException("Repeated pirate ship marker: " + marker.id());
        String capture = row.get("capture").isJsonNull() ? null : string(row, "capture", 64);
        if (capture != null && !capture.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Pirate ship capture must be a SHA-256 reference.");
        return new PirateShip.Design(region, guards, cannons, capture);
    }

    private static List<Note> notes(JsonObject destination) {
        var result = new ArrayList<Note>();
        for (JsonElement entry : array(destination, "notes", MAX_DESTINATION_NOTES)) {
            var row = object(entry, "destination note", "kind", "title", "text", "discovery");
            NoteKind kind = switch (string(row, "kind", 17)) {
                case "historical_record" -> NoteKind.HISTORICAL_RECORD;
                case "rumour" -> NoteKind.RUMOUR;
                case "learned_fact" -> NoteKind.LEARNED_FACT;
                default -> throw new IllegalArgumentException("Note kind must be historical_record, rumour or learned_fact.");
            };
            result.add(new Note(kind, string(row, "title", MAX_NOTE_TITLE), string(row, "text", MAX_NOTE_TEXT),
                    discovery(row.get("discovery"))));
        }
        return result;
    }

    private static Discovery discovery(JsonElement entry) {
        var row = object(entry, "book discovery", "event", "book");
        return new Discovery(namespacedId(row, "event"), namespacedId(row, "book"));
    }

    private static JsonObject encodeDiscovery(Discovery discovery) {
        var row = new JsonObject();
        row.addProperty("event", discovery.event());
        row.addProperty("book", discovery.book());
        return row;
    }
    private static List<Component> components(JsonObject root, int schema) {
        var result = new ArrayList<Component>(); var labels = new HashSet<String>();
        for (JsonElement entry : array(root, "requiredComponents", 16)) {
            JsonObject row = switch (schema) {
                case 8, 9, 10 -> object(entry, "required component", "label", "blocks", "region");
                case 11, 12, 13, 14, 15, 16, 17 -> object(entry, "required component", "label", "blocks", "region", "minimumPercent", "replacementTag");
                default -> object(entry, "required component", "label", "blocks");
            };
            String label = string(row, "label", 80);
            if (!labels.add(label)) throw new IllegalArgumentException("Duplicate Journey component label: " + label);
            var blocks = new ArrayList<RequiredBlock>(); var offsets = new HashSet<BlockPosition>();
            for (JsonElement value : array(row, "blocks", schema >= 8 ? 512 : 64)) {
                JsonObject block = object(value, "required block", "x", "y", "z", "block");
                var offset = new BlockPosition(offset(block, "x"), offset(block, "y"), offset(block, "z"));
                if (!offsets.add(offset)) throw new IllegalArgumentException("Repeated block position for component " + label + ".");
                blocks.add(new RequiredBlock(offset, namespacedId(block, "block")));
            }
            Attachment region = schema >= 8 ? singleAttachment(row.get("region"), "component region") : null;
            if (blocks.isEmpty() && region == null) throw new IllegalArgumentException("Component " + label + " needs at least one block or a region.");
            int minimum = schema >= 11 ? (int) integer(row.get("minimumPercent"), "minimumPercent", 1, 100) : 100;
            String tag = schema >= 11 && !row.get("replacementTag").isJsonNull() ? namespacedId(row, "replacementTag") : null;
            result.add(new Component(label, blocks, region, minimum, tag));
        }
        return List.copyOf(result);
    }

    private static Attachment singleAttachment(JsonElement value, String name) {
        if (value.isJsonNull()) return null;
        JsonObject row = object(value, name, "id", "revision", "origin");
        BlockPosition origin = row.get("origin").isJsonNull() ? null : absolutePosition(object(row.get("origin"), name + " origin", "x", "y", "z"));
        return new Attachment(siteId(row, "id"), integer(row.get("revision"), "revision", 1, Long.MAX_VALUE), origin);
    }

    private static int legacyX(int index) { return 100 + (index % 6) * 160; }
    private static int legacyY(int index) { return 125 + (index / 6) * 250; }
    private static int coordinate(JsonObject row, String name) { return (int) integer(row.get(name), name, 0, 1000); }
    private static int distance(JsonObject row) { return (int) integer(row.get("distance"), "distance", 1, 1000); }

    private static RouteDanger danger(JsonElement value) {
        if (value.isJsonNull()) return null;
        boolean hasDuration = value.isJsonObject() && value.getAsJsonObject().has("raidSeconds");
        var row = hasDuration ? object(value, "route danger", "level", "chance", "unknown", "raidSeconds")
                : object(value, "route danger", "level", "chance", "unknown");
        String name = string(row, "level", 8);
        var level = switch (name) {
            case "low" -> RouteDanger.Level.LOW;
            case "medium" -> RouteDanger.Level.MEDIUM;
            case "high" -> RouteDanger.Level.HIGH;
            case "pirates" -> RouteDanger.Level.PIRATES;
            default -> throw new IllegalArgumentException("Route danger level must be low, medium, high or pirates.");
        };
        int duration = hasDuration ? (int) integer(row.get("raidSeconds"), "raid duration in seconds",
                RouteDanger.MIN_RAID_SECONDS, RouteDanger.MAX_RAID_SECONDS) : RouteDanger.DEFAULT_RAID_SECONDS;
        if (hasDuration && level != RouteDanger.Level.PIRATES) throw new IllegalArgumentException("Only Pirate waters can set a raid duration.");
        return new RouteDanger(level, (int) integer(row.get("chance"), "incident chance", 0, 100), bool(row, "unknown"), duration);
    }

    private static JsonElement encodeDanger(RouteDanger danger) {
        if (danger == null) return JsonNull.INSTANCE;
        var row = new JsonObject();
        row.addProperty("level", danger.level().name().toLowerCase(java.util.Locale.ROOT));
        row.addProperty("chance", danger.chance());
        row.addProperty("unknown", danger.unknown());
        if (danger.level() == RouteDanger.Level.PIRATES) row.addProperty("raidSeconds", danger.raidSeconds());
        return row;
    }
    private static int offset(JsonObject row, String axis) { return (int) integer(row.get(axis), axis, 0, AreaBounds.MAX_AXIS - 1); }
    private static BlockPosition absolutePosition(JsonObject row) {
        return new BlockPosition(signedInteger(row.get("x"), "x", -BlockPosition.MAX_HORIZONTAL, BlockPosition.MAX_HORIZONTAL),
                signedInteger(row.get("y"), "y", -BlockPosition.MAX_VERTICAL, BlockPosition.MAX_VERTICAL),
                signedInteger(row.get("z"), "z", -BlockPosition.MAX_HORIZONTAL, BlockPosition.MAX_HORIZONTAL));
    }

    private static JsonObject object(JsonElement value, String name, String... fields) {
        if (!value.isJsonObject() || !value.getAsJsonObject().keySet().equals(Set.of(fields))) throw new IllegalArgumentException("Invalid Journey " + name + " fields. Expected " + List.of(fields));
        return value.getAsJsonObject();
    }
    private static JsonArray array(JsonObject row, String name, int maximum) {
        JsonElement value = row.get(name);
        if (!value.isJsonArray() || value.getAsJsonArray().size() > maximum) throw new IllegalArgumentException(name + " must be an array of at most " + maximum + " entries.");
        return value.getAsJsonArray();
    }
    private static String string(JsonObject row, String name, int maximum) {
        JsonElement field = row.get(name);
        if (!field.isJsonPrimitive() || !field.getAsJsonPrimitive().isString()) throw new IllegalArgumentException(name + " must be text.");
        String value = field.getAsString();
        if (value.isBlank() || value.length() > maximum || value.codePoints().anyMatch(Character::isISOControl) || value.indexOf('\u00a7') >= 0) throw new IllegalArgumentException(name + " must be plain text of 1–" + maximum + " characters.");
        return value;
    }
    private static String siteId(JsonObject row, String name) { String value = string(row, name, 129); if (!AuthoringSite.ID.matcher(value).matches()) throw new IllegalArgumentException(name + " must be a Chronicle ID."); return value; }
    private static String namespacedId(JsonObject row, String name) { String value = string(row, name, 128); if (!AuthoringSite.NAMESPACED_ID.matcher(value).matches()) throw new IllegalArgumentException(name + " must be a namespaced Minecraft ID."); return value; }
    private static String costItem(JsonObject row, int schema) {
        String value = string(row, "item", 128);
        if (schema >= 7 && value.equals(FOOD_POOL)) return value;
        if (!AuthoringSite.NAMESPACED_ID.matcher(value).matches()) throw new IllegalArgumentException("item must be a namespaced Minecraft ID.");
        return value;
    }
    private static String unit(JsonObject row, String name) { String value = string(row, name, 8); if (!value.equals("items") && !value.equals("stacks")) throw new IllegalArgumentException(name + " must be items or stacks."); return value; }
    private static Basis basis(JsonObject row, String name) {
        return switch (string(row, name, 17)) {
            case "fixed" -> Basis.FIXED;
            case "distance" -> Basis.DISTANCE;
            case "traveler" -> Basis.TRAVELER;
            case "distance_traveler" -> Basis.DISTANCE_TRAVELER;
            default -> throw new IllegalArgumentException(name + " must be fixed, distance, traveler or distance_traveler.");
        };
    }
    private static boolean bool(JsonObject row, String name) { JsonElement field = row.get(name); if (field == null || !field.isJsonPrimitive() || !field.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException(name + " must be true or false."); return field.getAsBoolean(); }
    private static long integer(JsonElement field, String name, long minimum, long maximum) {
        if (field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isNumber()) {
            String literal = field.toString();
            if (literal.matches("[0-9]{1,19}")) try { long value = Long.parseLong(literal); if (value >= minimum && value <= maximum) return value; } catch (NumberFormatException ignored) { }
        }
        throw new IllegalArgumentException(name + " must be an integer from " + minimum + " to " + maximum + ".");
    }
    private static int signedInteger(JsonElement field, String name, int minimum, int maximum) {
        if (field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isNumber()) {
            String literal = field.toString();
            if (literal.matches("0|[1-9][0-9]*|-[1-9][0-9]*")) try {
                long value = Long.parseLong(literal);
                if (value >= minimum && value <= maximum) return (int) value;
            } catch (NumberFormatException ignored) { }
        }
        throw new IllegalArgumentException(name + " must be an integer from " + minimum + " to " + maximum + ".");
    }
}
