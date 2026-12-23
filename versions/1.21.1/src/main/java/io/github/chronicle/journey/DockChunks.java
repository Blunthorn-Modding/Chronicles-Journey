package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.ChunkPos;

/** Warming a footprint grants temporary chunk access. Inspection still validates the live area. */
final class DockChunks {
    private static final int MAX_CHUNKS = 48;
    private static final int TICKET_TICKS = 600;
    private static final ChunkTicketType<ChunkPos> TICKET = ChunkTicketType.create("chronicle_journey:dock", java.util.Comparator.comparingLong(ChunkPos::toLong), TICKET_TICKS);
    private static final Map<MinecraftServer, Lease> LEASES = new IdentityHashMap<>();

    private DockChunks() { }

    static boolean tryRequest(MinecraftServer server, List<AreaBounds> footprints) {
        var chunks = new LinkedHashSet<Ticket>();
        for (var bounds : footprints) {
            var world = VesselInspection.worldFor(server, bounds);
            for (int x = bounds.min().x() >> 4; x <= bounds.max().x() >> 4; x++) {
                for (int z = bounds.min().z() >> 4; z <= bounds.max().z() >> 4; z++) {
                    chunks.add(new Ticket(world, new ChunkPos(x, z)));
                    if (chunks.size() > MAX_CHUNKS) {
                        throw new IllegalStateException("This crossing spans too many chunks for temporary loading. Ask an operator to load its footprints.");
                    }
                }
            }
        }
        int now = server.getTicks();
        var previous = LEASES.get(server);
        if (previous != null) {
            if (previous.chunks().equals(chunks) && now - previous.requestedAt() < TICKET_TICKS - 100) return true;
            if (!previous.chunks().equals(chunks) && now - previous.requestedAt() < 60) {
                return false;
            }
        }
        for (var chunk : chunks) chunk.world().getChunkManager().addTicket(TICKET, chunk.pos(), 0, chunk.pos());
        if (previous != null) {
            for (var chunk : previous.chunks()) if (!chunks.contains(chunk)) remove(chunk);
        }
        LEASES.put(server, new Lease(Set.copyOf(chunks), now));
        return true;
    }

    static void await(MinecraftServer server, List<AreaBounds> footprints) {
        try {
            for (var footprint : footprints) VesselInspection.loadedWorld(server, footprint);
        } catch (VesselInspection.UnloadedFootprint unloaded) {
            if (!tryRequest(server, footprints)) {
                throw new IllegalStateException("Another Journey dock is loading. Try again in a few seconds.");
            }
            throw new VesselInspection.UnloadedFootprint("Journey is loading the passage footprints. Try continuing in a moment.");
        }
    }

    static void close(MinecraftServer server) {
        var lease = LEASES.remove(server);
        if (lease != null) lease.chunks().forEach(DockChunks::remove);
    }

    private static void remove(Ticket chunk) {
        chunk.world().getChunkManager().removeTicket(TICKET, chunk.pos(), 0, chunk.pos());
    }

    private record Ticket(ServerWorld world, ChunkPos pos) { }
    private record Lease(Set<Ticket> chunks, int requestedAt) { }
}
