package io.github.chronicle.journey;

import io.github.chronicle.core.play.EventSource;
import io.github.chronicle.core.progression.SourceLedger;
import io.github.chronicle.core.server.EventSources;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;

/** Publishes travel evidence through Core only when the final dock is durable. */
final class JourneyTravelEvents {
    static final String ARRIVAL = "chronicle_journey:ship_arrived";
    static final String PASSAGE = "chronicle_journey:passage_completed";
    private static final String AUTHORITY = "journeytravel:";

    private JourneyTravelEvents() { }

    static void register() {
        EventSources.registerProvider(ARRIVAL, "Ship arrived at island", "The crew's ship finished a passage to this island.",
                JourneyTravelEvents::islands, List.of(), false);
        EventSources.registerProvider(PASSAGE, "Journey passage completed", "The crew's ship finished this directed route.",
                JourneyTravelEvents::routes, List.of(), false);
        EventSources.registerAuthority(AUTHORITY, JourneyTravelEvents::committed);
    }

    private static List<EventSources.Choice> islands(MinecraftServer server) {
        var config = Journey.activeConfig(server);
        if (config == null) return List.of();
        return config.destinations().values().stream()
                .map(island -> new EventSources.Choice(island.id(), island.label(), island.id())).toList();
    }

    private static List<EventSources.Choice> routes(MinecraftServer server) {
        var config = Journey.activeConfig(server);
        if (config == null) return List.of();
        return config.routes().stream().map(route -> new EventSources.Choice(route.id(), config.destinations().get(route.to()).label(),
                "From " + config.destinations().get(route.from()).label() + " (" + route.id() + ")")).toList();
    }

    static void prepare(MinecraftServer server, TransferJournal.Prepared draft) {
        if (draft.leg() == null || !EventSources.activeOperation(server)) return;
        String authority = authority(draft.id());
        var pending = EventSources.pending(server);
        for (var source : List.of(new EventSource(ARRIVAL, draft.leg().to(), ""), new EventSource(PASSAGE, draft.route(), ""))) {
            String id = EventSources.id(authority, source.type(), source.target(), source.activity());
            // An interrupted confirmation retains the first accepted flag snapshot.
            if (pending.stream().anyMatch(receipt -> receipt.id().equals(id))) continue;
            EventSources.prepare(server, id, source, null, true, authority);
        }
    }

    static void publishCompleted(MinecraftServer server, TransferJournal.Prepared draft) {
        if (draft == null || draft.stage() != TransferJournal.Stage.COMPLETE || draft.passengers() == null || draft.leg() == null) return;
        String authority = authority(draft.id());
        for (var receipt : EventSources.pending(server)) {
            if (!authority.equals(receipt.authority())) continue;
            requireMatch(draft, receipt);
            EventSources.complete(server, receipt.id(), true);
        }
    }

    private static boolean committed(MinecraftServer server, SourceLedger.Receipt receipt) {
        UUID passage = UUID.fromString(receipt.authority().substring(AUTHORITY.length()));
        TransferJournal.Prepared draft;
        try {
            draft = Journey.requireJournal(server).current();
        } catch (IOException failure) {
            throw new IllegalStateException("Journey passage evidence is unavailable.", failure);
        }
        // A later draft may replace a completed one only after its Core evidence is published.
        if (draft == null || !draft.id().equals(passage) || draft.stage() == TransferJournal.Stage.DISCARDED) {
            EventSources.cancelAuthority(server, receipt.authority());
            return false;
        }
        requireMatch(draft, receipt);
        return draft.stage() == TransferJournal.Stage.COMPLETE;
    }

    private static void requireMatch(TransferJournal.Prepared draft, SourceLedger.Receipt receipt) {
        String target = switch (receipt.type()) {
            case ARRIVAL -> draft.leg() == null ? null : draft.leg().to();
            case PASSAGE -> draft.route();
            default -> null;
        };
        String id = EventSources.id(receipt.authority(), receipt.type(), receipt.target(), receipt.activity());
        if (draft.passengers() == null || draft.leg() == null || receipt.actor() != null || !receipt.activeOrigin()
                || !receipt.activity().isEmpty() || !receipt.target().equals(target) || !receipt.id().equals(id)) {
            throw new IllegalStateException("Journey Event source does not match the saved passage.");
        }
    }

    private static String authority(UUID id) {
        return AUTHORITY + id;
    }
}
