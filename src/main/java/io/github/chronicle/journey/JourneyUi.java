package io.github.chronicle.journey;

import com.google.gson.Gson;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Journey's private editor and filtered crew chart transport. */
final class JourneyUi {
    private static final Gson JSON = new Gson();
    private static final int MAX_VIEW = 768 * 1024;

    private JourneyUi() {}

    static void register() {
        PayloadTypeRegistry.playC2S().register(Request.ID, Request.CODEC);
        PayloadTypeRegistry.playS2C().register(View.ID, View.CODEC);
    }

    enum Action { SELECT, REFRESH, REVIEW, CONFIRM, BACK, SAVE, CONTINUE, BIND_LOOT, CLEAR_LOOT, CLOSE_EDITOR, LOAD_DOCK }

    record Request(Action action, UUID token, String value) implements CustomPayload {
        static final Id<Request> ID = new Id<>(Identifier.of("chronicle_journey", "ui_request_v13"));
        static final PacketCodec<RegistryByteBuf, Request> CODEC = PacketCodec.ofStatic((buf, value) -> {
            buf.writeEnumConstant(value.action);
            buf.writeUuid(value.token);
            buf.writeString(value.value, value.action == Action.SAVE ? JourneyConfig.MAX_BYTES : 256);
        }, buf -> {
            Action action = buf.readEnumConstant(Action.class);
            return new Request(action, buf.readUuid(), buf.readString(action == Action.SAVE ? JourneyConfig.MAX_BYTES : 256));
        });

        @Override public Id<Request> getId() { return ID; }
    }

    record View(boolean editor, boolean open, String data) implements CustomPayload {
        static final Id<View> ID = new Id<>(Identifier.of("chronicle_journey", "ui_view_v13"));
        static final PacketCodec<RegistryByteBuf, View> CODEC = PacketCodec.ofStatic((buf, value) -> {
            buf.writeBoolean(value.editor);
            buf.writeBoolean(value.open);
            buf.writeString(value.data, MAX_VIEW);
        }, buf -> new View(buf.readBoolean(), buf.readBoolean(), buf.readString(MAX_VIEW)));

        static View chart(Chart state, boolean open) { return new View(false, open, JSON.toJson(state)); }
        static View editor(Editor state, boolean open) { return new View(true, open, JSON.toJson(state)); }
        Chart chart() { return JSON.fromJson(data, Chart.class); }
        Editor editorState() { return JSON.fromJson(data, Editor.class); }
        @Override public Id<View> getId() { return ID; }
    }

    record Chart(UUID token, String vessel, String dock, String selected, List<Node> nodes, List<Edge> edges,
                 List<Supply> supplies, List<VesselReadiness.Condition> condition, List<String> aboard, List<String> ashore,
                 String notice, boolean canReview, boolean reviewing, boolean canContinue, boolean canLoadDock, boolean loadingDock) {
        Chart(UUID token, String vessel, String dock, String selected, List<Node> nodes, List<Edge> edges,
              List<Supply> supplies, List<VesselReadiness.Condition> condition, List<String> aboard, List<String> ashore,
              String notice, boolean canReview, boolean reviewing, boolean canContinue) {
            this(token, vessel, dock, selected, nodes, edges, supplies, condition, aboard, ashore, notice, canReview, reviewing, canContinue, false, false);
        }
        Chart(UUID token, String vessel, String dock, String selected, List<Node> nodes, List<Edge> edges,
              List<Supply> supplies, List<VesselReadiness.Condition> condition, List<String> aboard, List<String> ashore,
              String notice, boolean canReview, boolean reviewing) {
            this(token, vessel, dock, selected, nodes, edges, supplies, condition, aboard, ashore, notice, canReview, reviewing, false);
        }
    }
    record Node(String id, String label, int x, int y, boolean visited, List<ChartNote> notes) {
        Node { notes = List.copyOf(notes); }
    }
    record ChartNote(String kind, String title, String text) {}
    record Edge(String id, String from, String to, int distance, String danger) {}
    record Supply(String item, long aboard, long cost, long remaining, List<Debit> food) {}
    record Debit(String item, int count) {}

    enum Section {
        EXPEDITION("expedition", "Journey expedition", "Edit the chart, discovery clues and voyage goal."),
        VESSEL("vessel", "Ship", "Register the crew's ship, supplies, respawn Points and components."),
        PIRATES("pirate_ship", "Pirate ship", "Choose the raider's Region and manage its loot, cannons and guards."),
        RULES("rules", "Journey rules", "Configure boarding, departure, respawns and resource growth.");

        final String id;
        final String label;
        final String description;
        Section(String id, String label, String description) {
            this.id = id;
            this.label = label;
            this.description = description;
        }

        String savedNotice() {
            return (this == EXPEDITION ? "Expedition" : label) + " saved.";
        }
    }

    record Editor(UUID token, String revision, String config, List<Site> sites, String notice, boolean editable,
                  List<DiscoveryChoice> discoveryChoices, List<LoreBook> books, Section section, Pirates pirates) {
        Editor {
            discoveryChoices = discoveryChoices == null ? List.of() : List.copyOf(discoveryChoices);
            books = books == null ? List.of() : List.copyOf(books);
            section = section == null ? Section.EXPEDITION : section;
            pirates = pirates == null ? new Pirates("", "", false, List.of(), List.of(), List.of()) : pirates;
        }
    }

    record LoreBook(String id, String title, String author) {}
    record Pirates(String region, String status, boolean published, List<LootChest> loot, List<Cannon> cannons,
                   List<LootChoice> tables) {
        Pirates {
            loot = List.copyOf(loot);
            cannons = List.copyOf(cannons);
            tables = List.copyOf(tables);
        }
    }
    record LootChest(String key, String label, String position, String table, String status, long revision, boolean editable) {}
    record Cannon(String label, String position, String facing, String status) {}
    record LootChoice(String id, String label) {}
    record DiscoveryChoice(String event, String eventLabel, String book, String bookLabel, boolean onOpening) {}
    enum SiteKind { POINT, REGION, CONTAINER }
    record Site(String id, String dimension, long revision, SiteKind kind) {}
}
